import type { OutputFormat } from './imageEngine';

export type PresetTargetTab = 'PHOTO' | 'SIGN' | 'PDF';

export interface ExamPreset {
  id: string;
  examGroup: string;
  title: string;
  minKb: number;
  maxKb: number;
  widthPx: number | null;
  heightPx: number | null;
  format: OutputFormat;
  targetTab: PresetTargetTab;
  requireDop?: boolean;
  isPdf?: boolean;
  isCustom?: boolean;
  note?: string;
}

export const BUILT_IN_PRESETS: ExamPreset[] = [
  { id: 'ssc_photo', examGroup: 'SSC', title: 'SSC CGL / CHSL / GD Photo', minKb: 20, maxKb: 50, widthPx: null, heightPx: null, format: 'JPG', targetTab: 'PHOTO', note: 'Safe midpoint 35 KB' },
  { id: 'ssc_sign', examGroup: 'SSC', title: 'SSC CGL / CHSL / MTS Sign', minKb: 10, maxKb: 20, widthPx: 140, heightPx: 60, format: 'JPG', targetTab: 'SIGN', note: 'Safe midpoint 15 KB' },
  { id: 'upsc_photo', examGroup: 'UPSC', title: 'UPSC CSE / NDA / CDS Photo', minKb: 20, maxKb: 300, widthPx: 350, heightPx: 350, format: 'JPG', targetTab: 'PHOTO', note: '1:1 square · 160 KB midpoint' },
  { id: 'upsc_sign', examGroup: 'UPSC', title: 'UPSC CSE / NDA / CDS Sign', minKb: 20, maxKb: 300, widthPx: 350, heightPx: 150, format: 'JPG', targetTab: 'SIGN', note: 'Safe midpoint 160 KB' },
  { id: 'rrb_photo', examGroup: 'Railway', title: 'RRB NTPC / Group D Photo', minKb: 30, maxKb: 70, widthPx: 320, heightPx: 240, format: 'JPG', targetTab: 'PHOTO', note: 'Min 30 KB rule safe (50 KB)' },
  { id: 'rrb_sign', examGroup: 'Railway', title: 'RRB NTPC / Group D Sign', minKb: 30, maxKb: 70, widthPx: 140, heightPx: 60, format: 'JPG', targetTab: 'SIGN', note: 'Auto Increase safe (50 KB)' },
  { id: 'ibps_photo', examGroup: 'Bank', title: 'IBPS / SBI PO & Clerk Photo', minKb: 20, maxKb: 50, widthPx: 200, heightPx: 230, format: 'JPG', targetTab: 'PHOTO', note: 'Safe midpoint 35 KB' },
  { id: 'ibps_sign', examGroup: 'Bank', title: 'IBPS / SBI PO & Clerk Sign', minKb: 10, maxKb: 20, widthPx: 140, heightPx: 60, format: 'JPG', targetTab: 'SIGN', note: 'Safe midpoint 15 KB' },
  { id: 'ibps_thumb', examGroup: 'Bank', title: 'IBPS Left Thumb Impression', minKb: 20, maxKb: 50, widthPx: 240, heightPx: 240, format: 'JPG', targetTab: 'SIGN', note: 'Use Thumb Cleaner mode' },
  { id: 'neet_photo', examGroup: 'NEET / JEE', title: 'NEET UG Passport Photo', minKb: 10, maxKb: 200, widthPx: null, heightPx: null, format: 'JPG', targetTab: 'PHOTO', requireDop: true, note: 'With Name & DOP strip' },
  { id: 'neet_postcard', examGroup: 'NEET / JEE', title: 'NEET Postcard Photo (4×6)', minKb: 10, maxKb: 200, widthPx: 1200, heightPx: 1800, format: 'JPG', targetTab: 'PHOTO', requireDop: true, note: 'White background + DOP' },
  { id: 'jee_sign', examGroup: 'NEET / JEE', title: 'JEE Main / NEET Signature', minKb: 4, maxKb: 30, widthPx: null, heightPx: null, format: 'JPG', targetTab: 'SIGN', note: 'Safe midpoint 17 KB' },
  { id: 'up_police_photo', examGroup: 'State PSC', title: 'UP Police / State PSC Photo', minKb: 20, maxKb: 50, widthPx: null, heightPx: null, format: 'JPG', targetTab: 'PHOTO', requireDop: true, note: 'Name & DOP required' },
  { id: 'up_police_sign', examGroup: 'State PSC', title: 'UP Police / State PSC Sign', minKb: 5, maxKb: 20, widthPx: null, heightPx: null, format: 'JPG', targetTab: 'SIGN', note: 'Safe midpoint 13 KB' },
  { id: 'pan_photo', examGroup: 'ID Cards', title: 'PAN Card (NSDL / UTI) Photo', minKb: 20, maxKb: 50, widthPx: 213, heightPx: 213, format: 'JPG', targetTab: 'PHOTO', note: '200 DPI square photo' },
  { id: 'pan_sign', examGroup: 'ID Cards', title: 'PAN Card (NSDL / UTI) Sign', minKb: 10, maxKb: 50, widthPx: 400, heightPx: 200, format: 'JPG', targetTab: 'SIGN', note: '200 DPI crisp black ink' },
  { id: 'passport_photo', examGroup: 'ID Cards', title: 'Passport Seva / Aadhaar', minKb: 20, maxKb: 200, widthPx: 413, heightPx: 531, format: 'JPG', targetTab: 'PHOTO', note: '3.5×4.5 cm @ 300 DPI' },
  { id: 'doc_jpg', examGroup: 'Docs & PDF', title: 'Marksheet / Caste / Income JPG', minKb: 100, maxKb: 300, widthPx: null, heightPx: null, format: 'JPG', targetTab: 'PHOTO', note: '200 KB midpoint' },
  { id: 'doc_pdf_300', examGroup: 'Docs & PDF', title: 'Document / Certificate PDF', minKb: 100, maxKb: 300, widthPx: null, heightPx: null, format: 'JPG', targetTab: 'PDF', isPdf: true, note: 'Target 200 KB PDF' },
  { id: 'doc_pdf_1mb', examGroup: 'Docs & PDF', title: 'Multi-Page Marksheet PDF', minKb: 300, maxKb: 1024, widthPx: null, heightPx: null, format: 'JPG', targetTab: 'PDF', isPdf: true, note: 'Target 650 KB PDF' },
];

const KEY = 'exam_studio_custom_presets_v1';

export function safeTargetKb(p: ExamPreset): number {
  return Math.max(10, Math.round((p.minKb + p.maxKb) / 2));
}

export function loadCustomPresets(): ExamPreset[] {
  try {
    const raw = localStorage.getItem(KEY);
    return raw ? (JSON.parse(raw) as ExamPreset[]) : [];
  } catch {
    return [];
  }
}

export function saveCustomPreset(preset: ExamPreset): ExamPreset[] {
  const next = [{ ...preset, isCustom: true, examGroup: 'Custom' }, ...loadCustomPresets()];
  localStorage.setItem(KEY, JSON.stringify(next));
  return next;
}

export function deleteCustomPreset(id: string): ExamPreset[] {
  const next = loadCustomPresets().filter((p) => p.id !== id);
  localStorage.setItem(KEY, JSON.stringify(next));
  return next;
}
