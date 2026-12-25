import { PDFDocument } from 'pdf-lib';
import { cleanPaperCanvas } from './cleaner';
import { canvasToBytes } from './imageEngine';

export type SheetPaper = '4x6' | 'A4';

const SHEET_DIMS: Record<SheetPaper, { w: number; h: number; label: string }> = {
  '4x6': { w: 1200, h: 1800, label: '4×6 inch (300 DPI)' },
  A4: { w: 2480, h: 3508, label: 'A4 Sheet (300 DPI)' },
};

function scaleCanvas(src: HTMLCanvasElement, maxSide: number): HTMLCanvasElement {
  const largest = Math.max(src.width, src.height);
  if (largest <= maxSide) return src;
  const s = maxSide / largest;
  const out = document.createElement('canvas');
  out.width = Math.max(1, Math.round(src.width * s));
  out.height = Math.max(1, Math.round(src.height * s));
  const ctx = out.getContext('2d')!;
  ctx.imageSmoothingEnabled = true;
  ctx.imageSmoothingQuality = 'high';
  ctx.drawImage(src, 0, 0, out.width, out.height);
  return out;
}

async function renderPdf(pages: HTMLCanvasElement[], quality: number, maxSide: number): Promise<Uint8Array> {
  const pdf = await PDFDocument.create();
  for (const src of pages) {
    const isLand = src.width > src.height;
    const pageW = isLand ? 842 : 595;
    const pageH = isLand ? 595 : 842;
    const page = pdf.addPage([pageW, pageH]);

    const scaled = scaleCanvas(src, maxSide);
    const jpgBytes = await canvasToBytes(scaled, 'JPG', quality);
    const embedded = await pdf.embedJpg(jpgBytes);

    const margin = 18;
    const scale = Math.min((pageW - margin * 2) / embedded.width, (pageH - margin * 2) / embedded.height);
    const dw = embedded.width * scale;
    const dh = embedded.height * scale;
    page.drawImage(embedded, { x: (pageW - dw) / 2, y: (pageH - dh) / 2, width: dw, height: dh });
  }
  return await pdf.save();
}

function padPdfComment(bytes: Uint8Array, targetBytes: number): Uint8Array {
  const needed = targetBytes - bytes.length;
  if (needed < 4) return bytes;

  // Locate %%EOF near end
  const marker = new TextEncoder().encode('%%EOF');
  let eofIdx = -1;
  for (let i = bytes.length - marker.length; i >= 0; i--) {
    let ok = true;
    for (let j = 0; j < marker.length; j++) {
      if (bytes[i + j] !== marker[j]) { ok = false; break; }
    }
    if (ok) { eofIdx = i; break; }
  }
  const insertAt = eofIdx > 0 ? eofIdx : bytes.length;
  const padParts: number[] = [0x0a];
  let left = needed - 2;
  while (left > 0) {
    const lineLen = Math.min(left, 120);
    if (lineLen === 1) {
      padParts.push(0x20);
    } else {
      padParts.push(0x25); // '%'
      for (let i = 1; i < lineLen; i++) padParts.push(0x20);
    }
    left -= lineLen;
    if (left > 0) { padParts.push(0x0a); left--; }
  }
  padParts.push(0x0a);

  const out = new Uint8Array(bytes.length + padParts.length);
  out.set(bytes.subarray(0, insertAt), 0);
  out.set(padParts, insertAt);
  out.set(bytes.subarray(insertAt), insertAt + padParts.length);
  return out;
}

export async function buildTargetPdf(
  pages: HTMLCanvasElement[],
  applyBwScan: boolean,
  targetBytes: number | null
): Promise<{ bytes: Uint8Array; blob: Blob; actionNote: string }> {
  const prepared = applyBwScan
    ? pages.map((p) => cleanPaperCanvas(p, 'DOC_SCAN_BW', 18, 42, false, false))
    : pages;

  if (!targetBytes) {
    const bytes = await renderPdf(prepared, 0.85, 1800);
    return {
      bytes,
      blob: new Blob([bytes as Uint8Array<ArrayBuffer>], { type: 'application/pdf' }),
      actionNote: `PDF ready (${pages.length} page${pages.length > 1 ? 's' : ''})`,
    };
  }

  const target = Math.max(10 * 1024, Math.min(50 * 1024 * 1024, Math.round(targetBytes)));
  const high = await renderPdf(prepared, 0.94, 1900);
  if (high.length === target) {
    return { bytes: high, blob: new Blob([high as Uint8Array<ArrayBuffer>], { type: 'application/pdf' }), actionNote: 'Exact target matched' };
  }
  if (high.length < target) {
    const padded = padPdfComment(high, target);
    return { bytes: padded, blob: new Blob([padded as Uint8Array<ArrayBuffer>], { type: 'application/pdf' }), actionNote: 'Increased PDF to target' };
  }

  let best = high;
  for (const maxDim of [1700, 1350, 1050, 840, 680, 540]) {
    let low = 0.18;
    let hi = 0.9;
    let fit: Uint8Array | null = null;
    for (let i = 0; i < 6; i++) {
      const mid = (low + hi) / 2;
      const cand = await renderPdf(prepared, mid, maxDim);
      if (cand.length <= target) {
        fit = cand;
        best = cand;
        low = mid + 0.02;
      } else {
        if (cand.length < best.length) best = cand;
        hi = mid - 0.02;
      }
      if (hi - low < 0.03) break;
    }
    if (fit) {
      const out = target - fit.length > 20 && target - fit.length <= target / 6 ? padPdfComment(fit, target) : fit;
      return { bytes: out, blob: new Blob([out as Uint8Array<ArrayBuffer>], { type: 'application/pdf' }), actionNote: 'Compressed PDF to target' };
    }
  }
  return { bytes: best, blob: new Blob([best as Uint8Array<ArrayBuffer>], { type: 'application/pdf' }), actionNote: 'Compressed to smallest size' };
}

export function generatePassportSheetCanvas(
  photo: HTMLCanvasElement,
  paper: SheetPaper,
  count: number
): HTMLCanvasElement {
  const { w, h } = SHEET_DIMS[paper];
  const sheet = document.createElement('canvas');
  sheet.width = w;
  sheet.height = h;
  const ctx = sheet.getContext('2d')!;
  ctx.fillStyle = '#FFFFFF';
  ctx.fillRect(0, 0, w, h);

  const [cols, rows] =
    paper === '4x6'
      ? count === 4 ? [2, 2] : count === 6 ? [2, 3] : count === 8 ? [2, 4] : [3, 4]
      : count === 4 ? [2, 2] : count === 6 ? [3, 2] : count === 8 ? [4, 2] : [3, 4];

  const outer = w * 0.04;
  const gap = w * 0.025;
  const cellW = (w - outer * 2 - gap * (cols - 1)) / cols;
  const cellH = (h - outer * 2 - gap * (rows - 1)) / rows;
  const ratio = 3.5 / 4.5;
  let drawW = cellW;
  let drawH = drawW / ratio;
  if (drawH > cellH) {
    drawH = cellH;
    drawW = drawH * ratio;
  }

  const srcRatio = photo.width / photo.height;
  let sx = 0, sy = 0, sw = photo.width, sh = photo.height;
  if (srcRatio > ratio) {
    sw = Math.max(1, Math.round(photo.height * ratio));
    sx = Math.floor((photo.width - sw) / 2);
  } else {
    sh = Math.max(1, Math.round(photo.width / ratio));
    sy = Math.floor((photo.height - sh) / 2);
  }

  const totalW = cols * drawW + (cols - 1) * gap;
  const totalH = rows * drawH + (rows - 1) * gap;
  const startX = (w - totalW) / 2;
  const startY = (h - totalH) / 2;

  ctx.strokeStyle = 'rgba(100,116,139,0.5)';
  ctx.lineWidth = 2;
  ctx.setLineDash([10, 8]);

  let placed = 0;
  for (let r = 0; r < rows; r++) {
    for (let c = 0; c < cols; c++) {
      if (placed >= count) break;
      const x = startX + c * (drawW + gap);
      const y = startY + r * (drawH + gap);
      ctx.drawImage(photo, sx, sy, sw, sh, x, y, drawW, drawH);
      ctx.strokeRect(x, y, drawW, drawH);
      placed++;
    }
  }
  return sheet;
}
