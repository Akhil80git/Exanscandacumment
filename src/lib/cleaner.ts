export type CleanMode = 'SIGNATURE' | 'THUMB_PRINT' | 'DOC_SCAN_BW';

/**
 * O(W*H) integral-image adaptive luminance cleaner that turns yellow/grey paper shadows
 * into pure #FFFFFF while keeping crisp ink strokes.
 */
export function cleanPaperCanvas(
  source: HTMLCanvasElement,
  mode: CleanMode = 'SIGNATURE',
  brightness = 15,
  contrast = 35,
  preserveInkHue = true,
  autoTrim = false
): HTMLCanvasElement {
  const w = source.width;
  const h = source.height;
  const srcCtx = source.getContext('2d')!;
  const imgData = srcCtx.getImageData(0, 0, w, h);
  const data = imgData.data;

  const luma = new Uint8Array(w * h);
  for (let i = 0; i < w * h; i++) {
    const p = i * 4;
    luma[i] = (data[p] * 77 + data[p + 1] * 150 + data[p + 2] * 29) >> 8;
  }

  const stride = w + 1;
  const integral = new Float64Array(stride * (h + 1));
  for (let y = 0; y < h; y++) {
    let rowSum = 0;
    const rowOff = y * w;
    const iRow = (y + 1) * stride;
    const prevRow = y * stride;
    for (let x = 0; x < w; x++) {
      rowSum += luma[rowOff + x];
      integral[iRow + x + 1] = integral[prevRow + x + 1] + rowSum;
    }
  }

  const ratio = mode === 'SIGNATURE' ? 0.08 : mode === 'THUMB_PRINT' ? 0.12 : 0.07;
  const radius = Math.min(80, Math.max(12, Math.floor(Math.min(w, h) * ratio)));
  const baseOffset = mode === 'SIGNATURE' ? 20 : mode === 'THUMB_PRINT' ? 14 : 18;
  const thresholdOffset = Math.max(4, Math.min(52, Math.round(baseOffset - brightness * 0.28)));
  const contrastGain = 1 + contrast / 45;

  let minX = w, minY = h, maxX = 0, maxY = 0;

  for (let y = 0; y < h; y++) {
    const y0 = Math.max(0, y - radius);
    const y1 = Math.min(h - 1, y + radius);
    const iy0 = y0 * stride;
    const iy1 = (y1 + 1) * stride;
    const rowOff = y * w;

    for (let x = 0; x < w; x++) {
      const x0 = Math.max(0, x - radius);
      const x1 = Math.min(w - 1, x + radius);
      const area = (x1 - x0 + 1) * (y1 - y0 + 1);
      const sum = integral[iy1 + x1 + 1] - integral[iy0 + x1 + 1] - integral[iy1 + x0] + integral[iy0 + x0];
      const localMean = sum / area;
      const idx = rowOff + x;
      const px = luma[idx];
      const p = idx * 4;

      if (px >= localMean - thresholdOffset) {
        data[p] = 255; data[p + 1] = 255; data[p + 2] = 255; data[p + 3] = 255;
      } else {
        const delta = localMean - thresholdOffset - px;
        const strength = Math.max(0, Math.min(1, (delta / Math.max(18, localMean * 0.45)) * contrastGain));
        if (strength < 0.08) {
          data[p] = 255; data[p + 1] = 255; data[p + 2] = 255; data[p + 3] = 255;
        } else {
          if (x < minX) minX = x;
          if (x > maxX) maxX = x;
          if (y < minY) minY = y;
          if (y > maxY) maxY = y;
          const inv = 1 - strength;
          if (preserveInkHue && mode !== 'DOC_SCAN_BW') {
            const r = Math.min(240, data[p] * (0.45 + 0.55 * inv));
            const g = Math.min(240, data[p + 1] * (0.45 + 0.55 * inv));
            const b = Math.min(245, data[p + 2] * (0.65 + 0.35 * inv));
            data[p] = Math.round(r * strength + 255 * inv);
            data[p + 1] = Math.round(g * strength + 255 * inv);
            data[p + 2] = Math.round(b * strength + 255 * inv);
            data[p + 3] = 255;
          } else {
            const gray = Math.round(255 * inv);
            data[p] = gray; data[p + 1] = gray; data[p + 2] = gray; data[p + 3] = 255;
          }
        }
      }
    }
  }

  const out = document.createElement('canvas');
  out.width = w;
  out.height = h;
  out.getContext('2d')!.putImageData(imgData, 0, 0);

  if (!autoTrim || minX >= maxX || minY >= maxY) return out;
  const pad = Math.max(14, Math.round(Math.min(w, h) * 0.03));
  const l = Math.max(0, minX - pad);
  const t = Math.max(0, minY - pad);
  const r = Math.min(w, maxX + pad);
  const b = Math.min(h, maxY + pad);
  const trimmed = document.createElement('canvas');
  trimmed.width = Math.max(1, r - l);
  trimmed.height = Math.max(1, b - t);
  trimmed.getContext('2d')!.drawImage(out, l, t, trimmed.width, trimmed.height, 0, 0, trimmed.width, trimmed.height);
  return trimmed;
}
