export type SizeMode = 'AUTO_FIT' | 'COMPRESS' | 'INCREASE';
export type OutputFormat = 'JPG' | 'JPEG' | 'PNG' | 'WEBP';
export type CropRatioKey = 'FREE' | 'PASSPORT' | 'SQUARE' | 'POSTCARD' | 'SIGNATURE';
export type DimUnit = 'PX' | 'CM' | 'MM';
export type SizeUnit = 'KB' | 'MB';

export const CROP_RATIOS: { key: CropRatioKey; label: string; rw: number; rh: number }[] = [
  { key: 'FREE', label: 'Original', rw: 0, rh: 0 },
  { key: 'PASSPORT', label: '3.5×4.5 cm', rw: 3.5, rh: 4.5 },
  { key: 'SQUARE', label: '1:1', rw: 1, rh: 1 },
  { key: 'POSTCARD', label: '5×3.5 cm', rw: 5, rh: 3.5 },
  { key: 'SIGNATURE', label: '7×3', rw: 7, rh: 3 },
];

export const FORMAT_META: Record<OutputFormat, { ext: string; mime: string }> = {
  JPG: { ext: 'jpg', mime: 'image/jpeg' },
  JPEG: { ext: 'jpeg', mime: 'image/jpeg' },
  PNG: { ext: 'png', mime: 'image/png' },
  WEBP: { ext: 'webp', mime: 'image/webp' },
};

export interface ProcessOptions {
  format: OutputFormat;
  sizeMode: SizeMode;
  targetBytes: number | null;
  targetWidthPx: number | null;
  targetHeightPx: number | null;
  rotationDegrees: number;
  flipHorizontal: boolean;
  cropRatio: CropRatioKey;
  dopEnabled: boolean;
  dopName: string;
  dopDate: string;
  preserveOriginalWhenUnedited?: boolean;
}

export interface ProcessResult {
  bytes: Uint8Array;
  blob: Blob;
  previewUrl: string;
  finalWidth: number;
  finalHeight: number;
  format: OutputFormat;
  actionNote: string;
}

export const MAX_DIM = 4096;
export const MAX_TARGET_BYTES = 50 * 1024 * 1024;

// Precomputed IEEE CRC-32 table matching java.util.zip.CRC32
const CRC_TABLE = new Uint32Array(256);
for (let i = 0; i < 256; i++) {
  let c = i;
  for (let k = 0; k < 8; k++) {
    c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
  }
  CRC_TABLE[i] = c >>> 0;
}

export function crc32(parts: Uint8Array[]): number {
  let crc = 0xffffffff;
  for (const part of parts) {
    for (let i = 0; i < part.length; i++) {
      crc = CRC_TABLE[(crc ^ part[i]) & 0xff] ^ (crc >>> 8);
    }
  }
  return (crc ^ 0xffffffff) >>> 0;
}

export function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

export function convertDimToPx(value: string, unit: DimUnit, dpi: number): number | null {
  const num = Number(value.trim());
  if (!Number.isFinite(num) || num <= 0) return null;
  const px = unit === 'PX' ? num : unit === 'CM' ? (num / 2.54) * dpi : (num / 25.4) * dpi;
  return Math.max(16, Math.min(MAX_DIM, Math.round(px)));
}

export async function loadImageFromFile(file: File): Promise<{
  canvas: HTMLCanvasElement;
  rawBytes: Uint8Array;
  width: number;
  height: number;
  detectedFormat: OutputFormat | null;
}> {
  const buffer = await file.arrayBuffer();
  const rawBytes = new Uint8Array(buffer);
  const url = URL.createObjectURL(file);
  try {
    const img = await loadHtmlImage(url);
    const scale = Math.min(1, MAX_DIM / Math.max(img.naturalWidth, img.naturalHeight));
    const w = Math.max(1, Math.round(img.naturalWidth * scale));
    const h = Math.max(1, Math.round(img.naturalHeight * scale));
    const canvas = document.createElement('canvas');
    canvas.width = w;
    canvas.height = h;
    const ctx = canvas.getContext('2d')!;
    ctx.drawImage(img, 0, 0, w, h);

    const detectedFormat = sniffFormat(rawBytes);
    return { canvas, rawBytes, width: img.naturalWidth, height: img.naturalHeight, detectedFormat };
  } finally {
    URL.revokeObjectURL(url);
  }
}

export function loadHtmlImage(url: string): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const img = new Image();
    img.onload = () => resolve(img);
    img.onerror = () => reject(new Error('Could not decode image'));
    img.src = url;
  });
}

export function sniffFormat(bytes: Uint8Array): OutputFormat | null {
  if (bytes.length >= 3 && bytes[0] === 0xff && bytes[1] === 0xd8) return 'JPG';
  if (bytes.length >= 8 && bytes[0] === 0x89 && bytes[1] === 0x50 && bytes[2] === 0x4e && bytes[3] === 0x47) return 'PNG';
  if (
    bytes.length >= 12 &&
    bytes[0] === 0x52 && bytes[1] === 0x49 && bytes[2] === 0x46 && bytes[3] === 0x46 &&
    bytes[8] === 0x57 && bytes[9] === 0x45 && bytes[10] === 0x42 && bytes[11] === 0x50
  ) {
    return 'WEBP';
  }
  return null;
}

export function canvasToBytes(canvas: HTMLCanvasElement, format: OutputFormat, quality0to1: number): Promise<Uint8Array> {
  const mime = FORMAT_META[format].mime;
  return new Promise((resolve, reject) => {
    let target = canvas;
    if (format === 'JPG' || format === 'JPEG') {
      // Flatten alpha onto crisp white background for JPEG
      const flat = document.createElement('canvas');
      flat.width = canvas.width;
      flat.height = canvas.height;
      const ctx = flat.getContext('2d')!;
      ctx.fillStyle = '#FFFFFF';
      ctx.fillRect(0, 0, flat.width, flat.height);
      ctx.drawImage(canvas, 0, 0);
      target = flat;
    }
    target.toBlob(
      async (blob) => {
        if (!blob) return reject(new Error('Canvas encoding failed'));
        resolve(new Uint8Array(await blob.arrayBuffer()));
      },
      mime,
      format === 'PNG' ? undefined : Math.max(0.05, Math.min(1, quality0to1))
    );
  });
}

function applyTransform(src: HTMLCanvasElement, rotDeg: number, flipH: boolean): HTMLCanvasElement {
  const norm = ((rotDeg % 360) + 360) % 360;
  if (norm === 0 && !flipH) return src;
  const swap = norm === 90 || norm === 270;
  const out = document.createElement('canvas');
  out.width = swap ? src.height : src.width;
  out.height = swap ? src.width : src.height;
  const ctx = out.getContext('2d')!;
  ctx.translate(out.width / 2, out.height / 2);
  ctx.rotate((norm * Math.PI) / 180);
  if (flipH) ctx.scale(-1, 1);
  ctx.drawImage(src, -src.width / 2, -src.height / 2);
  return out;
}

function centerCrop(src: HTMLCanvasElement, rw: number, rh: number): HTMLCanvasElement {
  if (rw <= 0 || rh <= 0) return src;
  const targetRatio = rw / rh;
  const srcRatio = src.width / src.height;
  let sx = 0, sy = 0, sw = src.width, sh = src.height;
  if (srcRatio > targetRatio) {
    sw = Math.max(1, Math.round(src.height * targetRatio));
    sx = Math.floor((src.width - sw) / 2);
  } else {
    sh = Math.max(1, Math.round(src.width / targetRatio));
    sy = Math.floor((src.height - sh) / 2);
  }
  const out = document.createElement('canvas');
  out.width = sw;
  out.height = sh;
  out.getContext('2d')!.drawImage(src, sx, sy, sw, sh, 0, 0, sw, sh);
  return out;
}

function resizeCanvas(src: HTMLCanvasElement, w: number, h: number): HTMLCanvasElement {
  const out = document.createElement('canvas');
  out.width = Math.max(16, Math.min(MAX_DIM, Math.round(w)));
  out.height = Math.max(16, Math.min(MAX_DIM, Math.round(h)));
  const ctx = out.getContext('2d')!;
  ctx.imageSmoothingEnabled = true;
  ctx.imageSmoothingQuality = 'high';
  ctx.drawImage(src, 0, 0, out.width, out.height);
  return out;
}

export function applyDopStrip(src: HTMLCanvasElement, name: string, date: string): HTMLCanvasElement {
  const cleanName = name.trim().toUpperCase();
  const cleanDate = date.trim();
  if (!cleanName && !cleanDate) return src;

  const lines = cleanName && cleanDate ? 2 : 1;
  const stripH = Math.max(36, Math.round(src.height * (lines === 2 ? 0.19 : 0.11)));
  const out = document.createElement('canvas');
  out.width = src.width;
  out.height = src.height + stripH;
  const ctx = out.getContext('2d')!;
  ctx.fillStyle = '#FFFFFF';
  ctx.fillRect(0, 0, out.width, out.height);
  ctx.drawImage(src, 0, 0);

  ctx.strokeStyle = 'rgba(0,0,0,0.16)';
  ctx.lineWidth = Math.max(1, src.width * 0.002);
  ctx.beginPath();
  ctx.moveTo(0, src.height);
  ctx.lineTo(src.width, src.height);
  ctx.stroke();

  ctx.fillStyle = '#000000';
  ctx.textAlign = 'center';
  ctx.textBaseline = 'middle';
  const maxW = src.width * 0.9;

  const drawFitted = (text: string, cy: number, baseSize: number) => {
    let size = baseSize;
    ctx.font = `700 ${size}px "Manrope", Arial, sans-serif`;
    const measured = ctx.measureText(text).width;
    if (measured > maxW && measured > 0) {
      size = Math.max(9, size * (maxW / measured));
      ctx.font = `700 ${size}px "Manrope", Arial, sans-serif`;
    }
    ctx.fillText(text, src.width / 2, cy);
  };

  if (cleanName && cleanDate) {
    drawFitted(cleanName, src.height + stripH * 0.34, stripH * 0.34);
    drawFitted(`DOP: ${cleanDate}`, src.height + stripH * 0.72, stripH * 0.29);
  } else {
    drawFitted(cleanName || `DOP: ${cleanDate}`, src.height + stripH * 0.52, stripH * 0.45);
  }
  return out;
}

export function padToExactSize(bytes: Uint8Array, targetBytes: number, format: OutputFormat): Uint8Array {
  const needed = targetBytes - bytes.length;
  if (needed <= 0) return bytes;
  if (format === 'JPG' || format === 'JPEG') return padJpegCom(bytes, needed);
  if (format === 'PNG') return padPngText(bytes, needed);
  return padWebpJunk(bytes, needed);
}

function padJpegCom(jpeg: Uint8Array, needed: number): Uint8Array {
  if (jpeg.length < 2 || jpeg[0] !== 0xff || jpeg[1] !== 0xd8 || needed < 4) return jpeg;
  const out = new Uint8Array(jpeg.length + needed);
  out[0] = 0xff;
  out[1] = 0xd8;
  let pos = 2;
  let remaining = needed;

  while (remaining >= 4) {
    let chunkTotal = remaining <= 65537 ? remaining : 65537;
    if (remaining - chunkTotal > 0 && remaining - chunkTotal < 4) {
      chunkTotal = remaining - 4;
    }
    const payloadLen = chunkTotal - 4;
    const lenField = payloadLen + 2;
    out[pos++] = 0xff;
    out[pos++] = 0xfe;
    out[pos++] = (lenField >>> 8) & 0xff;
    out[pos++] = lenField & 0xff;
    out.fill(0x20, pos, pos + payloadLen);
    pos += payloadLen;
    remaining -= chunkTotal;
  }
  out.set(jpeg.subarray(2), pos);
  return out.subarray(0, pos + (jpeg.length - 2));
}

function padPngText(png: Uint8Array, needed: number): Uint8Array {
  let iendOffset = -1;
  let pos = 8;
  while (pos + 12 <= png.length) {
    const len = ((png[pos] << 24) | (png[pos + 1] << 16) | (png[pos + 2] << 8) | png[pos + 3]) >>> 0;
    if (
      png[pos + 4] === 0x49 && png[pos + 5] === 0x45 && png[pos + 6] === 0x4e && png[pos + 7] === 0x44
    ) {
      iendOffset = pos;
      break;
    }
    const next = pos + 12 + len;
    if (next <= pos || next > png.length) break;
    pos = next;
  }
  if (iendOffset < 0) return png;

  const typeBytes = new Uint8Array([0x74, 0x45, 0x58, 0x74]); // "tEXt"
  const keyword = new Uint8Array([0x43, 0x6f, 0x6d, 0x6d, 0x65, 0x6e, 0x74, 0x00]); // "Comment\0"
  const minChunk = 12 + keyword.length;
  if (needed < minChunk) return png;

  const spaceCount = needed - minChunk;
  const spaces = new Uint8Array(spaceCount);
  spaces.fill(0x20);
  const dataLen = keyword.length + spaceCount;
  const checksum = crc32([typeBytes, keyword, spaces]);

  const out = new Uint8Array(png.length + needed);
  out.set(png.subarray(0, iendOffset), 0);
  let p = iendOffset;
  out[p++] = (dataLen >>> 24) & 0xff;
  out[p++] = (dataLen >>> 16) & 0xff;
  out[p++] = (dataLen >>> 8) & 0xff;
  out[p++] = dataLen & 0xff;
  out.set(typeBytes, p); p += 4;
  out.set(keyword, p); p += keyword.length;
  out.set(spaces, p); p += spaces.length;
  out[p++] = (checksum >>> 24) & 0xff;
  out[p++] = (checksum >>> 16) & 0xff;
  out[p++] = (checksum >>> 8) & 0xff;
  out[p++] = checksum & 0xff;
  out.set(png.subarray(iendOffset), p);
  return out;
}

function padWebpJunk(webp: Uint8Array, needed: number): Uint8Array {
  if (webp.length < 12 || needed < 8) return webp;
  if (
    webp[0] !== 0x52 || webp[1] !== 0x49 || webp[2] !== 0x46 || webp[3] !== 0x46 ||
    webp[8] !== 0x57 || webp[9] !== 0x45 || webp[10] !== 0x42 || webp[11] !== 0x50
  ) {
    return webp;
  }

  const prefixPad = webp.length & 1;
  const eff = needed - prefixPad;
  if (eff < 8) return webp;

  const rawPayload = eff - 8;
  const payloadEven = rawPayload & ~1;
  const trailingPad = rawPayload !== payloadEven ? 1 : 0;

  const totalLen = webp.length + prefixPad + 8 + payloadEven + trailingPad;
  const out = new Uint8Array(totalLen);
  out.set(webp, 0);
  let p = webp.length;
  if (prefixPad) out[p++] = 0;
  out[p++] = 0x4a; out[p++] = 0x55; out[p++] = 0x4e; out[p++] = 0x4b; // "JUNK"
  out[p++] = payloadEven & 0xff;
  out[p++] = (payloadEven >>> 8) & 0xff;
  out[p++] = (payloadEven >>> 16) & 0xff;
  out[p++] = (payloadEven >>> 24) & 0xff;
  out.fill(0x20, p, p + payloadEven);
  p += payloadEven;
  if (trailingPad) out[p++] = 0;

  const riffSize = out.length - 8;
  out[4] = riffSize & 0xff;
  out[5] = (riffSize >>> 8) & 0xff;
  out[6] = (riffSize >>> 16) & 0xff;
  out[7] = (riffSize >>> 24) & 0xff;
  return out;
}

async function compressStrictly(
  src: HTMLCanvasElement,
  format: OutputFormat,
  targetBytes: number
): Promise<{ bytes: Uint8Array; width: number; height: number }> {
  if (format === 'PNG') {
    let scale = 1;
    let best = await canvasToBytes(src, 'PNG', 1);
    let bw = src.width, bh = src.height;
    while (scale >= 0.12) {
      const c = scale === 1 ? src : resizeCanvas(src, src.width * scale, src.height * scale);
      const b = await canvasToBytes(c, 'PNG', 1);
      best = b; bw = c.width; bh = c.height;
      if (b.length <= targetBytes) return { bytes: b, width: bw, height: bh };
      scale *= 0.85;
    }
    return { bytes: best, width: bw, height: bh };
  }

  let current = src;
  let bestBytes: Uint8Array | null = null;
  let bestW = src.width, bestH = src.height;

  for (let step = 0; step <= 8; step++) {
    let low = 0.12;
    let high = 0.98;
    let found: Uint8Array | null = null;
    let smallest: Uint8Array | null = null;

    for (let i = 0; i < 8; i++) {
      const mid = (low + high) / 2;
      const enc = await canvasToBytes(current, format, mid);
      if (!smallest || enc.length < smallest.length) smallest = enc;
      if (enc.length <= targetBytes) {
        found = enc;
        low = mid + 0.01;
      } else {
        high = mid - 0.01;
      }
      if (high - low < 0.02) break;
    }

    if (found) {
      return { bytes: found, width: current.width, height: current.height };
    }
    bestBytes = smallest;
    bestW = current.width;
    bestH = current.height;

    const factor = Math.pow(0.84, step + 1);
    current = resizeCanvas(src, src.width * factor, src.height * factor);
  }

  return { bytes: bestBytes ?? (await canvasToBytes(current, format, 0.12)), width: bestW, height: bestH };
}

export async function processImage(
  sourceCanvas: HTMLCanvasElement,
  originalBytes: Uint8Array | null,
  originalFormat: OutputFormat | null,
  opts: ProcessOptions
): Promise<ProcessResult> {
  const hasEdits =
    opts.rotationDegrees % 360 !== 0 ||
    opts.flipHorizontal ||
    opts.cropRatio !== 'FREE' ||
    opts.targetWidthPx !== null ||
    opts.targetHeightPx !== null ||
    (opts.dopEnabled && (opts.dopName.trim().length > 0 || opts.dopDate.trim().length > 0));

  const sameFormat =
    originalFormat !== null &&
    (originalFormat === opts.format ||
      (originalFormat === 'JPG' && opts.format === 'JPEG') ||
      (originalFormat === 'JPEG' && opts.format === 'JPG'));

  let working = applyTransform(sourceCanvas, opts.rotationDegrees, opts.flipHorizontal);
  const ratio = CROP_RATIOS.find((r) => r.key === opts.cropRatio);
  if (ratio && ratio.rw > 0) working = centerCrop(working, ratio.rw, ratio.rh);

  if (opts.targetWidthPx || opts.targetHeightPx) {
    const rw = opts.targetWidthPx;
    const rh = opts.targetHeightPx;
    const outW = rw ?? Math.round(((rh! / working.height) * working.width));
    const outH = rh ?? Math.round(((rw! / working.width) * working.height));
    working = resizeCanvas(working, outW, outH);
  }

  if (opts.dopEnabled && (opts.dopName.trim() || opts.dopDate.trim())) {
    working = applyDopStrip(working, opts.dopName, opts.dopDate);
  }

  const target = opts.targetBytes ? Math.max(1024, Math.min(MAX_TARGET_BYTES, Math.round(opts.targetBytes))) : null;
  const previewUrl = working.toDataURL('image/jpeg', 0.86);
  const mime = FORMAT_META[opts.format].mime;
  const useOriginal =
    !hasEdits && sameFormat && originalBytes !== null && (opts.preserveOriginalWhenUnedited ?? true);

  if (!target) {
    const bytes = useOriginal ? originalBytes! : await canvasToBytes(working, opts.format, 0.95);
    return {
      bytes,
      blob: new Blob([bytes as Uint8Array<ArrayBuffer>], { type: mime }),
      previewUrl,
      finalWidth: working.width,
      finalHeight: working.height,
      format: opts.format,
      actionNote: useOriginal ? 'Original kept' : hasEdits ? 'Edited & ready' : `Converted to ${opts.format}`,
    };
  }

  const baseline = useOriginal ? originalBytes! : await canvasToBytes(working, opts.format, 1.0);

  if (opts.sizeMode === 'INCREASE') {
    const out = baseline.length >= target ? baseline : padToExactSize(baseline, target, opts.format);
    const note = baseline.length >= target ? 'Original kept (≥ target)' : 'Increased to target';
    return {
      bytes: out,
      blob: new Blob([out as Uint8Array<ArrayBuffer>], { type: mime }),
      previewUrl,
      finalWidth: working.width,
      finalHeight: working.height,
      format: opts.format,
      actionNote: note,
    };
  }

  if (opts.sizeMode === 'COMPRESS') {
    if (baseline.length <= target) {
      return {
        bytes: baseline,
        blob: new Blob([baseline as Uint8Array<ArrayBuffer>], { type: mime }),
        previewUrl,
        finalWidth: working.width,
        finalHeight: working.height,
        format: opts.format,
        actionNote: useOriginal ? 'Original kept (fits)' : 'Already under target',
      };
    }
    const res = await compressStrictly(working, opts.format, target);
    return {
      bytes: res.bytes,
      blob: new Blob([res.bytes as Uint8Array<ArrayBuffer>], { type: mime }),
      previewUrl,
      finalWidth: res.width,
      finalHeight: res.height,
      format: opts.format,
      actionNote: 'Compressed',
    };
  }

  // AUTO_FIT
  if (baseline.length === target) {
    return {
      bytes: baseline,
      blob: new Blob([baseline as Uint8Array<ArrayBuffer>], { type: mime }),
      previewUrl,
      finalWidth: working.width,
      finalHeight: working.height,
      format: opts.format,
      actionNote: useOriginal ? 'Original kept' : 'Exact target matched',
    };
  }
  if (baseline.length < target) {
    const padded = padToExactSize(baseline, target, opts.format);
    return {
      bytes: padded,
      blob: new Blob([padded as Uint8Array<ArrayBuffer>], { type: mime }),
      previewUrl,
      finalWidth: working.width,
      finalHeight: working.height,
      format: opts.format,
      actionNote: 'Increased to target',
    };
  }
  const comp = await compressStrictly(working, opts.format, target);
  const adjusted =
    comp.bytes.length < target && target - comp.bytes.length <= target / 5
      ? padToExactSize(comp.bytes, target, opts.format)
      : comp.bytes;
  return {
    bytes: adjusted,
    blob: new Blob([adjusted as Uint8Array<ArrayBuffer>], { type: mime }),
    previewUrl,
    finalWidth: comp.width,
    finalHeight: comp.height,
    format: opts.format,
    actionNote: 'Compressed',
  };
}
