import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  ArrowDown,
  ArrowUp,
  Calendar,
  Download,
  FileText,
  FlipHorizontal2,
  ImagePlus,
  Plus,
  RotateCw,
  Trash2,
  Upload,
} from 'lucide-react';
import { SignatureCanvas, type SignatureCanvasHandle } from './components/SignatureCanvas';
import { AndroidCodeTab } from './components/AndroidCodeTab';
import { downloadAndroidProjectZip } from './lib/androidBundle';
import { cleanPaperCanvas, type CleanMode } from './lib/cleaner';
import {
  CROP_RATIOS,
  FORMAT_META,
  convertDimToPx,
  formatBytes,
  loadImageFromFile,
  processImage,
  type CropRatioKey,
  type DimUnit,
  type OutputFormat,
  type ProcessResult,
  type SizeMode,
  type SizeUnit,
} from './lib/imageEngine';
import { buildTargetPdf, generatePassportSheetCanvas, type SheetPaper } from './lib/pdfEngine';
import {
  BUILT_IN_PRESETS,
  deleteCustomPreset,
  loadCustomPresets,
  safeTargetKb,
  saveCustomPreset,
  type ExamPreset,
} from './lib/presets';

type TabKey = 'photo' | 'sign' | 'pdf' | 'presets' | 'saved' | 'apk';
type SignSubMode = 'pad' | 'paper' | 'thumb';
type PdfSubMode = 'pdf' | 'sheet';

interface SavedRecord {
  id: string;
  name: string;
  mime: string;
  formatLabel: string;
  byteSize: number;
  width: number;
  height: number;
  thumbUrl: string | null;
  createdAt: number;
}

const SAVED_KEY = 'exam_studio_saved_v1';
const PRESET_GROUPS = ['All', 'SSC', 'UPSC', 'Railway', 'Bank', 'NEET / JEE', 'State PSC', 'ID Cards', 'Docs & PDF', 'Custom'];

const QUICK_SIZES: { label: string; value: string; unit: SizeUnit }[] = [
  { label: '10 KB', value: '10', unit: 'KB' },
  { label: '20 KB', value: '20', unit: 'KB' },
  { label: '50 KB', value: '50', unit: 'KB' },
  { label: '100 KB', value: '100', unit: 'KB' },
  { label: '200 KB', value: '200', unit: 'KB' },
  { label: '500 KB', value: '500', unit: 'KB' },
  { label: '1 MB', value: '1', unit: 'MB' },
  { label: '2 MB', value: '2', unit: 'MB' },
  { label: '5 MB', value: '5', unit: 'MB' },
  { label: '10 MB', value: '10', unit: 'MB' },
  { label: '20 MB', value: '20', unit: 'MB' },
];

function todayDdMmYyyy(): string {
  const d = new Date();
  const dd = String(d.getDate()).padStart(2, '0');
  const mm = String(d.getMonth() + 1).padStart(2, '0');
  return `${dd}-${mm}-${d.getFullYear()}`;
}

function triggerDownload(blob: Blob, filename: string) {
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  document.body.removeChild(a);
  setTimeout(() => URL.revokeObjectURL(url), 2500);
}

function makeThumbDataUrl(canvas: HTMLCanvasElement, maxSide = 140): string {
  const scale = Math.min(1, maxSide / Math.max(canvas.width, canvas.height));
  const t = document.createElement('canvas');
  t.width = Math.max(1, Math.round(canvas.width * scale));
  t.height = Math.max(1, Math.round(canvas.height * scale));
  t.getContext('2d')!.drawImage(canvas, 0, 0, t.width, t.height);
  return t.toDataURL('image/jpeg', 0.72);
}

export default function App() {
  const [tab, setTab] = useState<TabKey>('photo');
  const [busy, setBusy] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const blobStore = useRef<Map<string, Blob>>(new Map());

  const showToast = (msg: string) => {
    setNotice(msg);
    setTimeout(() => setNotice((prev) => (prev === msg ? null : prev)), 3200);
  };

  // Saved History
  const [savedItems, setSavedItems] = useState<SavedRecord[]>(() => {
    try {
      const raw = localStorage.getItem(SAVED_KEY);
      return raw ? (JSON.parse(raw) as SavedRecord[]) : [];
    } catch {
      return [];
    }
  });

  const recordSaved = (
    blob: Blob,
    name: string,
    formatLabel: string,
    width: number,
    height: number,
    thumbUrl: string | null
  ) => {
    const id = `${Date.now()}_${Math.random().toString(36).slice(2, 6)}`;
    blobStore.current.set(id, blob);
    const entry: SavedRecord = {
      id,
      name,
      mime: blob.type,
      formatLabel,
      byteSize: blob.size,
      width,
      height,
      thumbUrl,
      createdAt: Date.now(),
    };
    const next = [entry, ...savedItems].slice(0, 60);
    setSavedItems(next);
    try {
      localStorage.setItem(SAVED_KEY, JSON.stringify(next));
    } catch {
      // Ignore quota issues cleanly
    }
  };

  const deleteSaved = (id: string) => {
    blobStore.current.delete(id);
    const next = savedItems.filter((item) => item.id !== id);
    setSavedItems(next);
    localStorage.setItem(SAVED_KEY, JSON.stringify(next));
  };

  // ===== PHOTO TAB STATE =====
  const [photoSource, setPhotoSource] = useState<{
    canvas: HTMLCanvasElement;
    rawBytes: Uint8Array;
    width: number;
    height: number;
    format: OutputFormat | null;
    previewUrl: string;
    name: string;
  } | null>(null);
  const [photoResult, setPhotoResult] = useState<ProcessResult | null>(null);
  const [photoSizeMode, setPhotoSizeMode] = useState<SizeMode>('AUTO_FIT');
  const [photoFormat, setPhotoFormat] = useState<OutputFormat>('JPG');
  const [photoSizeUnit, setPhotoSizeUnit] = useState<SizeUnit>('KB');
  const [photoTarget, setPhotoTarget] = useState('35');
  const [photoDimUnit, setPhotoDimUnit] = useState<DimUnit>('PX');
  const [photoDpi, setPhotoDpi] = useState(200);
  const [photoW, setPhotoW] = useState('');
  const [photoH, setPhotoH] = useState('');
  const [photoCrop, setPhotoCrop] = useState<CropRatioKey>('FREE');
  const [photoRot, setPhotoRot] = useState(0);
  const [photoFlip, setPhotoFlip] = useState(false);
  const [dopEnabled, setDopEnabled] = useState(false);
  const [dopName, setDopName] = useState('');
  const [dopDate, setDopDate] = useState(todayDdMmYyyy());

  const handlePhotoPick = async (file: File | undefined) => {
    if (!file) return;
    setBusy('Loading image...');
    try {
      const loaded = await loadImageFromFile(file);
      setPhotoSource({
        canvas: loaded.canvas,
        rawBytes: loaded.rawBytes,
        width: loaded.width,
        height: loaded.height,
        format: loaded.detectedFormat,
        previewUrl: loaded.canvas.toDataURL('image/jpeg', 0.85),
        name: file.name,
      });
      setPhotoResult(null);
      setPhotoRot(0);
      setPhotoFlip(false);
    } catch {
      showToast('Could not read that image file.');
    } finally {
      setBusy(null);
    }
  };

  const handleProcessPhoto = async (alsoDownload: boolean) => {
    if (!photoSource) {
      showToast('Upload a photo first.');
      return;
    }
    const targetNum = Number(photoTarget.trim());
    const targetBytes =
      Number.isFinite(targetNum) && targetNum > 0
        ? Math.round(targetNum * (photoSizeUnit === 'MB' ? 1024 * 1024 : 1024))
        : null;

    setBusy('Processing image...');
    try {
      const res = await processImage(photoSource.canvas, photoSource.rawBytes, photoSource.format, {
        format: photoFormat,
        sizeMode: photoSizeMode,
        targetBytes,
        targetWidthPx: convertDimToPx(photoW, photoDimUnit, photoDpi),
        targetHeightPx: convertDimToPx(photoH, photoDimUnit, photoDpi),
        rotationDegrees: photoRot,
        flipHorizontal: photoFlip,
        cropRatio: photoCrop,
        dopEnabled,
        dopName,
        dopDate,
      });
      setPhotoResult(res);
      if (alsoDownload) {
        const fileName = `ExamPhoto_${Date.now()}.${FORMAT_META[res.format].ext}`;
        triggerDownload(res.blob, fileName);
        recordSaved(res.blob, fileName, res.format, res.finalWidth, res.finalHeight, res.previewUrl);
        showToast(`${res.actionNote} · ${formatBytes(res.blob.size)}`);
      }
    } catch {
      showToast('Processing failed. Try another target.');
    } finally {
      setBusy(null);
    }
  };

  // ===== SIGN / THUMB TAB STATE =====
  const sigRef = useRef<SignatureCanvasHandle | null>(null);
  const [signMode, setSignMode] = useState<SignSubMode>('pad');
  const [inkColor, setInkColor] = useState('#0A0A0A');
  const [thickness, setThickness] = useState(8);
  const [signAutoTrim, setSignAutoTrim] = useState(true);
  const [signSource, setSignSource] = useState<{ canvas: HTMLCanvasElement; previewUrl: string } | null>(null);
  const [cleanedCanvas, setCleanedCanvas] = useState<HTMLCanvasElement | null>(null);
  const [cleanedUrl, setCleanedUrl] = useState<string | null>(null);
  const [signBright, setSignBright] = useState(15);
  const [signContrast, setSignContrast] = useState(35);
  const [signPreserveHue, setSignPreserveHue] = useState(true);
  const [signFormat, setSignFormat] = useState<OutputFormat>('JPG');
  const [signSizeMode, setSignSizeMode] = useState<SizeMode>('AUTO_FIT');
  const [signTargetKb, setSignTargetKb] = useState('15');
  const [signW, setSignW] = useState('');
  const [signH, setSignH] = useState('');
  const [signResult, setSignResult] = useState<ProcessResult | null>(null);

  const runSignClean = (srcCanvas: HTMLCanvasElement, mode: SignSubMode) => {
    const cleanMode: CleanMode = mode === 'thumb' ? 'THUMB_PRINT' : 'SIGNATURE';
    const out = cleanPaperCanvas(srcCanvas, cleanMode, signBright, signContrast, signPreserveHue, signAutoTrim);
    setCleanedCanvas(out);
    setCleanedUrl(out.toDataURL('image/png'));
  };

  const handleSignPick = async (file: File | undefined) => {
    if (!file) return;
    setBusy('Cleaning paper background...');
    try {
      const loaded = await loadImageFromFile(file);
      setSignSource({ canvas: loaded.canvas, previewUrl: loaded.canvas.toDataURL('image/jpeg', 0.8) });
      runSignClean(loaded.canvas, signMode);
    } finally {
      setBusy(null);
    }
  };

  const handleExportSign = async () => {
    const baseCanvas =
      signMode === 'pad'
        ? sigRef.current?.exportCanvas(signAutoTrim) ?? null
        : cleanedCanvas ?? (signSource ? cleanPaperCanvas(signSource.canvas, signMode === 'thumb' ? 'THUMB_PRINT' : 'SIGNATURE', signBright, signContrast, signPreserveHue, signAutoTrim) : null);

    if (!baseCanvas) {
      showToast(signMode === 'pad' ? 'Draw your signature first.' : 'Upload a paper photo first.');
      return;
    }

    const kbNum = Number(signTargetKb.trim());
    const targetBytes = Number.isFinite(kbNum) && kbNum > 0 ? Math.round(kbNum * 1024) : null;
    setBusy('Exporting signature...');
    try {
      const res = await processImage(baseCanvas, null, null, {
        format: signFormat,
        sizeMode: signSizeMode,
        targetBytes,
        targetWidthPx: signW ? Number(signW) : null,
        targetHeightPx: signH ? Number(signH) : null,
        rotationDegrees: 0,
        flipHorizontal: false,
        cropRatio: 'FREE',
        dopEnabled: false,
        dopName: '',
        dopDate: '',
        preserveOriginalWhenUnedited: false,
      });
      setSignResult(res);
      const prefix = signMode === 'thumb' ? 'ExamThumb' : 'ExamSign';
      const fileName = `${prefix}_${Date.now()}.${FORMAT_META[res.format].ext}`;
      triggerDownload(res.blob, fileName);
      recordSaved(res.blob, fileName, res.format, res.finalWidth, res.finalHeight, res.previewUrl);
      showToast(`${res.actionNote} · ${formatBytes(res.blob.size)}`);
    } finally {
      setBusy(null);
    }
  };

  // ===== PDF & PASSPORT SHEET STATE =====
  const [pdfMode, setPdfMode] = useState<PdfSubMode>('pdf');
  const [pdfPages, setPdfPages] = useState<{ id: string; canvas: HTMLCanvasElement; previewUrl: string }[]>([]);
  const [pdfBwScan, setPdfBwScan] = useState(false);
  const [pdfTargetVal, setPdfTargetVal] = useState('200');
  const [pdfTargetUnit, setPdfTargetUnit] = useState<SizeUnit>('KB');
  const [pdfNote, setPdfNote] = useState<string | null>(null);

  const [sheetSource, setSheetSource] = useState<HTMLCanvasElement | null>(null);
  const [sheetPaper, setSheetPaper] = useState<SheetPaper>('4x6');
  const [sheetCount, setSheetCount] = useState(8);
  const [sheetPreviewUrl, setSheetPreviewUrl] = useState<string | null>(null);

  const handleAddPdfFiles = async (files: FileList | null) => {
    if (!files?.length) return;
    setBusy(`Loading ${files.length} page(s)...`);
    try {
      const added = await Promise.all(
        Array.from(files).map(async (f) => {
          const loaded = await loadImageFromFile(f);
          return {
            id: `${Date.now()}_${Math.random().toString(36).slice(2, 6)}`,
            canvas: loaded.canvas,
            previewUrl: makeThumbDataUrl(loaded.canvas, 180),
          };
        })
      );
      setPdfPages((prev) => [...prev, ...added]);
    } finally {
      setBusy(null);
    }
  };

  const rotatePdfPage = (index: number) => {
    setPdfPages((prev) =>
      prev.map((p, i) => {
        if (i !== index) return p;
        const rot = document.createElement('canvas');
        rot.width = p.canvas.height;
        rot.height = p.canvas.width;
        const ctx = rot.getContext('2d')!;
        ctx.translate(rot.width / 2, rot.height / 2);
        ctx.rotate(Math.PI / 2);
        ctx.drawImage(p.canvas, -p.canvas.width / 2, -p.canvas.height / 2);
        return { ...p, canvas: rot, previewUrl: makeThumbDataUrl(rot, 180) };
      })
    );
  };

  const movePdfPage = (index: number, delta: -1 | 1) => {
    setPdfPages((prev) => {
      const next = [...prev];
      const target = index + delta;
      if (target < 0 || target >= next.length) return prev;
      [next[index], next[target]] = [next[target], next[index]];
      return next;
    });
  };

  const handleBuildPdf = async () => {
    if (!pdfPages.length) {
      showToast('Add at least one document image first.');
      return;
    }
    const num = Number(pdfTargetVal.trim());
    const targetBytes =
      Number.isFinite(num) && num > 0
        ? Math.round(num * (pdfTargetUnit === 'MB' ? 1024 * 1024 : 1024))
        : null;
    setBusy('Building target-size PDF...');
    try {
      const res = await buildTargetPdf(
        pdfPages.map((p) => p.canvas),
        pdfBwScan,
        targetBytes
      );
      const fileName = `ExamDoc_${Date.now()}.pdf`;
      triggerDownload(res.blob, fileName);
      recordSaved(res.blob, fileName, `PDF · ${pdfPages.length}p`, 595, 842, pdfPages[0].previewUrl);
      setPdfNote(`${res.actionNote} · ${formatBytes(res.blob.size)}`);
      showToast(`PDF saved (${formatBytes(res.blob.size)})`);
    } finally {
      setBusy(null);
    }
  };

  useEffect(() => {
    const src = sheetSource ?? photoSource?.canvas ?? null;
    if (!src) {
      setSheetPreviewUrl(null);
      return;
    }
    const sheet = generatePassportSheetCanvas(src, sheetPaper, sheetCount);
    setSheetPreviewUrl(sheet.toDataURL('image/jpeg', 0.78));
  }, [sheetSource, photoSource, sheetPaper, sheetCount]);

  const handleDownloadSheet = async () => {
    const src = sheetSource ?? photoSource?.canvas;
    if (!src) {
      showToast('Pick a passport photo first.');
      return;
    }
    setBusy('Rendering 300 DPI sheet...');
    try {
      const sheet = generatePassportSheetCanvas(src, sheetPaper, sheetCount);
      const blob = await new Promise<Blob>((resolve, reject) =>
        sheet.toBlob((b) => (b ? resolve(b) : reject(new Error('Failed'))), 'image/jpeg', 0.95)
      );
      const fileName = `PassportSheet_${sheetCount}_${sheetPaper}_${Date.now()}.jpg`;
      triggerDownload(blob, fileName);
      recordSaved(blob, fileName, 'JPG Sheet', sheet.width, sheet.height, makeThumbDataUrl(sheet, 140));
      showToast(`Saved ${sheetCount}-photo sheet (${formatBytes(blob.size)})`);
    } finally {
      setBusy(null);
    }
  };

  // ===== PRESETS TAB STATE =====
  const [presetGroup, setPresetGroup] = useState('All');
  const [customPresets, setCustomPresets] = useState<ExamPreset[]>(() => loadCustomPresets());
  const [newPresetTitle, setNewPresetTitle] = useState('');
  const [newMinKb, setNewMinKb] = useState('20');
  const [newMaxKb, setNewMaxKb] = useState('50');
  const [newW, setNewW] = useState('');
  const [newH, setNewH] = useState('');

  const visiblePresets = useMemo(() => {
    const all = [...customPresets, ...BUILT_IN_PRESETS];
    return presetGroup === 'All' ? all : all.filter((p) => p.examGroup === presetGroup);
  }, [customPresets, presetGroup]);

  const applyPreset = (p: ExamPreset) => {
    const mid = String(safeTargetKb(p));
    if (p.targetTab === 'PHOTO') {
      setPhotoFormat(p.format);
      setPhotoSizeMode('AUTO_FIT');
      setPhotoSizeUnit('KB');
      setPhotoTarget(mid);
      setPhotoDimUnit('PX');
      setPhotoW(p.widthPx ? String(p.widthPx) : '');
      setPhotoH(p.heightPx ? String(p.heightPx) : '');
      setDopEnabled(Boolean(p.requireDop));
      if (p.requireDop && !dopDate) setDopDate(todayDdMmYyyy());
      setTab('photo');
    } else if (p.targetTab === 'SIGN') {
      setSignMode(p.title.toLowerCase().includes('thumb') ? 'thumb' : 'pad');
      setSignFormat(p.format);
      setSignSizeMode('AUTO_FIT');
      setSignTargetKb(mid);
      setSignW(p.widthPx ? String(p.widthPx) : '');
      setSignH(p.heightPx ? String(p.heightPx) : '');
      setTab('sign');
    } else {
      setPdfMode('pdf');
      setPdfTargetUnit('KB');
      setPdfTargetVal(mid);
      setTab('pdf');
    }
    showToast(`Applied ${p.title} (${mid} KB midpoint)`);
  };

  const handleCreateCustomPreset = (e: React.FormEvent) => {
    e.preventDefault();
    if (!newPresetTitle.trim()) return;
    const min = Math.max(1, Number(newMinKb) || 20);
    const max = Math.max(min, Number(newMaxKb) || 50);
    const next = saveCustomPreset({
      id: `custom_${Date.now()}`,
      examGroup: 'Custom',
      title: newPresetTitle.trim(),
      minKb: min,
      maxKb: max,
      widthPx: newW ? Number(newW) : null,
      heightPx: newH ? Number(newH) : null,
      format: 'JPG',
      targetTab: 'PHOTO',
      isCustom: true,
      note: `Safe midpoint ${Math.round((min + max) / 2)} KB`,
    });
    setCustomPresets(next);
    setNewPresetTitle('');
    setPresetGroup('Custom');
    showToast('Custom preset saved');
  };

  const navItems: { key: TabKey; label: string }[] = [
    { key: 'photo', label: 'Photo' },
    { key: 'sign', label: 'Sign' },
    { key: 'pdf', label: 'PDF & Scan' },
    { key: 'presets', label: 'Presets' },
    { key: 'saved', label: 'Saved' },
    { key: 'apk', label: 'APK & GitHub' },
  ];

  return (
    <div className="min-h-screen bg-[#070A10] text-slate-100 pb-20 md:pb-10">
      {/* Top Bar — clean 3-zone contract */}
      <header className="sticky top-0 z-30 border-b border-slate-800/80 bg-[#070A10]/90 backdrop-blur-md">
        <div className="mx-auto flex h-16 max-w-7xl items-center justify-between gap-8 px-4 sm:px-6">
          <button
            type="button"
            onClick={() => setTab('photo')}
            className="font-display text-lg font-bold tracking-tight text-slate-50 whitespace-nowrap shrink-0"
          >
            Exam Studio
          </button>

          <nav className="hidden md:flex items-center gap-6 text-sm font-medium text-slate-400">
            {navItems.map((item) => (
              <button
                key={item.key}
                type="button"
                onClick={() => setTab(item.key)}
                className={`whitespace-nowrap shrink-0 border-b-2 py-5 transition ${
                  tab === item.key
                    ? 'border-[#10B981] text-slate-50'
                    : 'border-transparent hover:text-slate-200'
                }`}
              >
                {item.label}
              </button>
            ))}
          </nav>

          <button
            type="button"
            onClick={() => void downloadAndroidProjectZip()}
            className="inline-flex items-center gap-2 rounded-lg bg-[#10B981] px-4 py-2 text-xs font-semibold text-[#041016] transition hover:bg-emerald-400 whitespace-nowrap shrink-0"
          >
            <Download className="h-3.5 w-3.5" />
            Download APK Zip
          </button>
        </div>
      </header>

      {/* Main Content */}
      <main className="mx-auto max-w-7xl px-4 py-6 sm:px-6">
        <div className="mb-6 flex flex-col gap-2 border-b border-slate-800/70 pb-5 sm:flex-row sm:items-end sm:justify-between">
          <div>
            <h1 className="font-display text-2xl font-semibold tracking-tight text-slate-50 sm:text-3xl">
              {tab === 'photo' && 'Photo & Exact Target Size Studio'}
              {tab === 'sign' && 'Signature & Thumb Impression Studio'}
              {tab === 'pdf' && 'Document PDF & Passport Sheet Studio'}
              {tab === 'presets' && 'Indian Government Exam Presets'}
              {tab === 'saved' && 'Saved Exports History'}
              {tab === 'apk' && 'Android Kotlin APK & GitHub Actions'}
            </h1>
            <p className="mt-1 text-sm text-slate-400">
              100% offline processing · Zero watermarks · Zero ads · Native Android APK included
            </p>
          </div>
          {notice && (
            <div className="rounded-lg border border-emerald-500/40 bg-emerald-950/60 px-3 py-2 text-xs font-medium text-emerald-300">
              {notice}
            </div>
          )}
        </div>

        {/* ===== TAB 1: PHOTO STUDIO ===== */}
        {tab === 'photo' && (
          <div className="grid gap-6 lg:grid-cols-[1.08fr_0.92fr]">
            <div className="space-y-5">
              {/* Upload */}
              <section className="rounded-2xl border border-slate-800/90 bg-[#0F172A] p-5">
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div>
                    <h2 className="text-sm font-semibold text-slate-100">1. Choose Photo</h2>
                    <p className="text-xs text-slate-400">Original resolution & ratio preserved up to 4096 px.</p>
                  </div>
                  <label className="inline-flex cursor-pointer items-center gap-2 rounded-lg bg-[#0EA5E9] px-4 py-2 text-xs font-semibold text-[#041016] transition hover:bg-sky-400 whitespace-nowrap">
                    <Upload className="h-3.5 w-3.5" />
                    Select Photo
                    <input
                      type="file"
                      accept="image/*"
                      className="hidden"
                      onChange={(e) => void handlePhotoPick(e.target.files?.[0])}
                    />
                  </label>
                </div>
              </section>

              {/* Size Mode & Exact Target */}
              <section className="rounded-2xl border border-slate-800/90 bg-[#0F172A] p-5 space-y-4">
                <h2 className="text-sm font-semibold text-slate-100">2. Target File Size (Compress or Increase)</h2>

                <div className="grid grid-cols-3 gap-2">
                  {(
                    [
                      ['AUTO_FIT', 'Auto Fit'],
                      ['COMPRESS', 'Compress ↓'],
                      ['INCREASE', 'Increase ↑'],
                    ] as const
                  ).map(([key, label]) => (
                    <button
                      key={key}
                      type="button"
                      onClick={() => setPhotoSizeMode(key)}
                      className={`rounded-lg border px-3 py-2 text-xs font-semibold transition whitespace-nowrap ${
                        photoSizeMode === key
                          ? key === 'INCREASE'
                            ? 'border-[#8B5CF6] bg-[#8B5CF6] text-white'
                            : 'border-[#10B981] bg-[#10B981] text-[#041016]'
                          : 'border-slate-800 bg-[#131C30] text-slate-300 hover:border-slate-600'
                      }`}
                    >
                      {label}
                    </button>
                  ))}
                </div>

                <div className="flex flex-wrap items-center gap-2">
                  <input
                    type="number"
                    min={1}
                    value={photoTarget}
                    onChange={(e) => setPhotoTarget(e.target.value)}
                    placeholder="Blank = keep original"
                    className="min-w-0 flex-1 rounded-lg border border-slate-800 bg-[#131C30] px-3 py-2.5 font-mono text-sm text-slate-100 tabular-nums focus:border-[#10B981] focus:outline-none"
                  />
                  {(['KB', 'MB'] as SizeUnit[]).map((u) => (
                    <button
                      key={u}
                      type="button"
                      onClick={() => setPhotoSizeUnit(u)}
                      className={`rounded-lg border px-3.5 py-2.5 text-xs font-semibold transition ${
                        photoSizeUnit === u
                          ? 'border-[#0EA5E9] bg-[#0EA5E9] text-[#041016]'
                          : 'border-slate-800 bg-[#131C30] text-slate-300'
                      }`}
                    >
                      {u}
                    </button>
                  ))}
                </div>

                <div className="flex flex-wrap gap-1.5">
                  {QUICK_SIZES.map((q) => {
                    const active = photoTarget === q.value && photoSizeUnit === q.unit;
                    return (
                      <button
                        key={q.label}
                        type="button"
                        onClick={() => {
                          setPhotoTarget(q.value);
                          setPhotoSizeUnit(q.unit);
                        }}
                        className={`rounded-md border px-2.5 py-1.5 font-mono text-[11px] tabular-nums transition ${
                          active
                            ? 'border-[#8B5CF6] bg-[#8B5CF6] text-white'
                            : 'border-slate-800 bg-[#131C30] text-slate-300 hover:border-slate-600'
                        }`}
                      >
                        {q.label}
                      </button>
                    );
                  })}
                </div>

                <div className="pt-1">
                  <p className="mb-2 text-xs text-slate-400">Output format (valid COM / CRC-32 tEXt / RIFF JUNK padding up to 50 MB)</p>
                  <div className="flex flex-wrap gap-2">
                    {(['JPG', 'JPEG', 'PNG', 'WEBP'] as OutputFormat[]).map((fmt) => (
                      <button
                        key={fmt}
                        type="button"
                        onClick={() => setPhotoFormat(fmt)}
                        className={`rounded-lg border px-4 py-1.5 text-xs font-semibold transition ${
                          photoFormat === fmt
                            ? 'border-[#0EA5E9] bg-[#0EA5E9] text-[#041016]'
                            : 'border-slate-800 bg-[#131C30] text-slate-300 hover:border-slate-600'
                        }`}
                      >
                        {fmt}
                      </button>
                    ))}
                  </div>
                </div>
              </section>

              {/* Dimensions, Crop & DOP */}
              <section className="rounded-2xl border border-slate-800/90 bg-[#0F172A] p-5 space-y-4">
                <div className="flex items-center justify-between gap-2">
                  <h2 className="text-sm font-semibold text-slate-100">3. Dimensions, Crop & DOP Strip</h2>
                  <button
                    type="button"
                    onClick={() => {
                      setPhotoW(''); setPhotoH(''); setPhotoCrop('FREE'); setPhotoRot(0); setPhotoFlip(false);
                    }}
                    className="text-xs font-medium text-sky-400 hover:text-sky-300"
                  >
                    Original Ratio Reset
                  </button>
                </div>

                <div className="flex flex-wrap items-center gap-2">
                  {(['PX', 'CM', 'MM'] as DimUnit[]).map((u) => (
                    <button
                      key={u}
                      type="button"
                      onClick={() => setPhotoDimUnit(u)}
                      className={`rounded-md border px-3 py-1.5 text-xs font-semibold ${
                        photoDimUnit === u
                          ? 'border-[#10B981] bg-[#10B981] text-[#041016]'
                          : 'border-slate-800 bg-[#131C30] text-slate-300'
                      }`}
                    >
                      {u.toLowerCase()}
                    </button>
                  ))}
                  {photoDimUnit !== 'PX' &&
                    [72, 150, 200, 300].map((d) => (
                      <button
                        key={d}
                        type="button"
                        onClick={() => setPhotoDpi(d)}
                        className={`rounded-md border px-2.5 py-1.5 font-mono text-[11px] tabular-nums ${
                          photoDpi === d
                            ? 'border-[#8B5CF6] bg-[#8B5CF6] text-white'
                            : 'border-slate-800 bg-[#131C30] text-slate-400'
                        }`}
                      >
                        {d} DPI
                      </button>
                    ))}
                </div>

                <div className="grid grid-cols-2 gap-3">
                  <input
                    type="number"
                    value={photoW}
                    onChange={(e) => setPhotoW(e.target.value)}
                    placeholder={`Width (${photoDimUnit.toLowerCase()}) — blank keeps`}
                    className="rounded-lg border border-slate-800 bg-[#131C30] px-3 py-2 font-mono text-xs text-slate-100 tabular-nums focus:border-[#10B981] focus:outline-none"
                  />
                  <input
                    type="number"
                    value={photoH}
                    onChange={(e) => setPhotoH(e.target.value)}
                    placeholder={`Height (${photoDimUnit.toLowerCase()}) — blank keeps`}
                    className="rounded-lg border border-slate-800 bg-[#131C30] px-3 py-2 font-mono text-xs text-slate-100 tabular-nums focus:border-[#10B981] focus:outline-none"
                  />
                </div>

                <div className="flex flex-wrap items-center gap-2">
                  {CROP_RATIOS.map((r) => (
                    <button
                      key={r.key}
                      type="button"
                      onClick={() => setPhotoCrop(r.key)}
                      className={`rounded-md border px-2.5 py-1.5 text-xs font-medium ${
                        photoCrop === r.key
                          ? 'border-[#10B981] bg-[#10B981] text-[#041016]'
                          : 'border-slate-800 bg-[#131C30] text-slate-300'
                      }`}
                    >
                      {r.label}
                    </button>
                  ))}
                  <button
                    type="button"
                    onClick={() => setPhotoRot((r) => (r + 90) % 360)}
                    className="inline-flex items-center gap-1 rounded-md border border-slate-800 bg-[#131C30] px-2.5 py-1.5 text-xs text-slate-300 hover:border-slate-600"
                  >
                    <RotateCw className="h-3.5 w-3.5" /> {photoRot}°
                  </button>
                  <button
                    type="button"
                    onClick={() => setPhotoFlip((f) => !f)}
                    className={`inline-flex items-center gap-1 rounded-md border px-2.5 py-1.5 text-xs ${
                      photoFlip ? 'border-[#0EA5E9] bg-[#0EA5E9]/20 text-sky-300' : 'border-slate-800 bg-[#131C30] text-slate-300'
                    }`}
                  >
                    <FlipHorizontal2 className="h-3.5 w-3.5" /> Flip
                  </button>
                </div>

                <div className="border-t border-slate-800 pt-3">
                  <label className="flex cursor-pointer items-center gap-2 text-xs font-semibold text-slate-200">
                    <input
                      type="checkbox"
                      checked={dopEnabled}
                      onChange={(e) => setDopEnabled(e.target.checked)}
                      className="h-4 w-4 accent-[#10B981]"
                    />
                    Add Name & Date of Photo (DOP) White Strip
                  </label>
                  {dopEnabled && (
                    <div className="mt-3 grid gap-2 sm:grid-cols-[1.2fr_1fr_auto]">
                      <input
                        type="text"
                        value={dopName}
                        onChange={(e) => setDopName(e.target.value)}
                        placeholder="FULL NAME"
                        className="rounded-lg border border-slate-800 bg-[#131C30] px-3 py-2 text-xs uppercase text-slate-100 focus:border-[#10B981] focus:outline-none"
                      />
                      <input
                        type="text"
                        value={dopDate}
                        onChange={(e) => setDopDate(e.target.value)}
                        placeholder="DD-MM-YYYY"
                        className="rounded-lg border border-slate-800 bg-[#131C30] px-3 py-2 font-mono text-xs text-slate-100 focus:border-[#10B981] focus:outline-none"
                      />
                      <button
                        type="button"
                        onClick={() => setDopDate(todayDdMmYyyy())}
                        className="inline-flex items-center justify-center gap-1 rounded-lg border border-slate-700 bg-[#131C30] px-3 py-2 text-xs font-medium text-slate-200 hover:border-emerald-500 whitespace-nowrap"
                      >
                        <Calendar className="h-3.5 w-3.5" /> Today
                      </button>
                    </div>
                  )}
                </div>
              </section>
            </div>

            {/* Right Column: Live Before -> After Preview */}
            <aside className="space-y-5">
              <section className="rounded-2xl border border-slate-800/90 bg-[#0F172A] p-5 space-y-4 lg:sticky lg:top-24">
                <h2 className="text-sm font-semibold text-slate-100">Live Before → After Preview</h2>

                <div className="grid grid-cols-2 gap-3">
                  <div className="rounded-xl border border-slate-800 bg-[#070A10] p-2.5">
                    <div className="flex h-44 items-center justify-center overflow-hidden rounded-lg bg-[#0B111E]">
                      {photoSource ? (
                        <img src={photoSource.previewUrl} alt="Original upload" className="max-h-full max-w-full object-contain" />
                      ) : (
                        <ImagePlus className="h-8 w-8 text-slate-700" />
                      )}
                    </div>
                    <p className="mt-2 text-[11px] font-medium text-slate-400">Original</p>
                    <p className="font-mono text-xs text-slate-200 tabular-nums">
                      {photoSource
                        ? `${formatBytes(photoSource.rawBytes.length)} · ${photoSource.width}×${photoSource.height}`
                        : 'No photo selected'}
                    </p>
                  </div>

                  <div className="rounded-xl border border-emerald-500/40 bg-[#070A10] p-2.5">
                    <div className="flex h-44 items-center justify-center overflow-hidden rounded-lg bg-[#0B111E]">
                      {photoResult ? (
                        <img src={photoResult.previewUrl} alt="Processed output" className="max-h-full max-w-full object-contain" />
                      ) : photoSource ? (
                        <img src={photoSource.previewUrl} alt="Preview pending" className="max-h-full max-w-full object-contain opacity-60" />
                      ) : (
                        <ImagePlus className="h-8 w-8 text-slate-700" />
                      )}
                    </div>
                    <p className="mt-2 text-[11px] font-medium text-emerald-400">
                      {photoResult ? photoResult.actionNote : 'Output preview'}
                    </p>
                    <p className="font-mono text-xs text-slate-100 tabular-nums">
                      {photoResult
                        ? `${formatBytes(photoResult.blob.size)} · ${photoResult.finalWidth}×${photoResult.finalHeight} · ${photoResult.format}`
                        : 'Tap Generate below'}
                    </p>
                  </div>
                </div>

                <div className="grid gap-2 sm:grid-cols-2">
                  <button
                    type="button"
                    onClick={() => void handleProcessPhoto(false)}
                    disabled={!photoSource || Boolean(busy)}
                    className="rounded-xl border border-slate-700 bg-[#131C30] px-4 py-3 text-xs font-semibold text-slate-100 transition hover:border-slate-500 disabled:opacity-40"
                  >
                    Preview Output
                  </button>
                  <button
                    type="button"
                    onClick={() => void handleProcessPhoto(true)}
                    disabled={!photoSource || Boolean(busy)}
                    className="inline-flex items-center justify-center gap-2 rounded-xl bg-[#10B981] px-4 py-3 text-xs font-semibold text-[#041016] transition hover:bg-emerald-400 disabled:opacity-40"
                  >
                    <Download className="h-3.5 w-3.5" />
                    Process & Download
                  </button>
                </div>
              </section>
            </aside>
          </div>
        )}

        {/* ===== TAB 2: SIGNATURE & THUMB STUDIO ===== */}
        {tab === 'sign' && (
          <div className="grid gap-6 lg:grid-cols-[1.15fr_0.85fr]">
            <section className="rounded-2xl border border-slate-800/90 bg-[#0F172A] p-5 space-y-4">
              <div className="flex flex-wrap gap-2">
                {(
                  [
                    ['pad', 'Live Signature Pad'],
                    ['paper', 'Paper Photo Cleaner'],
                    ['thumb', 'Thumbprint Cleaner'],
                  ] as const
                ).map(([k, lbl]) => (
                  <button
                    key={k}
                    type="button"
                    onClick={() => {
                      setSignMode(k);
                      setSignResult(null);
                      if (signSource && k !== 'pad') runSignClean(signSource.canvas, k);
                    }}
                    className={`rounded-lg border px-3.5 py-2 text-xs font-semibold transition ${
                      signMode === k
                        ? 'border-[#10B981] bg-[#10B981] text-[#041016]'
                        : 'border-slate-800 bg-[#131C30] text-slate-300'
                    }`}
                  >
                    {lbl}
                  </button>
                ))}
              </div>

              {signMode === 'pad' ? (
                <div className="space-y-4">
                  <SignatureCanvas ref={sigRef} inkColor={inkColor} thickness={thickness} />
                  <div className="flex flex-wrap items-center gap-4">
                    <div className="flex items-center gap-2">
                      {[
                        ['Black', '#0A0A0A'],
                        ['Blue', '#1D4ED8'],
                        ['Dark Navy', '#0F172A'],
                      ].map(([name, hex]) => (
                        <button
                          key={name}
                          type="button"
                          onClick={() => setInkColor(hex)}
                          className={`rounded-md border px-2.5 py-1.5 text-xs font-medium ${
                            inkColor === hex
                              ? 'border-[#0EA5E9] bg-[#0EA5E9] text-[#041016]'
                              : 'border-slate-800 bg-[#131C30] text-slate-300'
                          }`}
                        >
                          {name}
                        </button>
                      ))}
                    </div>
                    <label className="flex items-center gap-2 text-xs text-slate-300">
                      Stroke <span className="font-mono tabular-nums">{thickness}px</span>
                      <input
                        type="range"
                        min={2}
                        max={20}
                        value={thickness}
                        onChange={(e) => setThickness(Number(e.target.value))}
                        className="accent-[#10B981]"
                      />
                    </label>
                  </div>
                </div>
              ) : (
                <div className="space-y-4">
                  <label className="inline-flex cursor-pointer items-center gap-2 rounded-lg bg-[#0EA5E9] px-4 py-2 text-xs font-semibold text-[#041016]">
                    <Upload className="h-3.5 w-3.5" />
                    Upload {signMode === 'thumb' ? 'Thumbprint' : 'Signature'} Paper Photo
                    <input type="file" accept="image/*" className="hidden" onChange={(e) => void handleSignPick(e.target.files?.[0])} />
                  </label>

                  {signSource && (
                    <div className="grid grid-cols-2 gap-3">
                      <div className="rounded-xl border border-slate-800 bg-[#070A10] p-2">
                        <img src={signSource.previewUrl} alt="Original paper" className="h-36 w-full rounded object-contain" />
                        <p className="mt-1 text-[11px] text-slate-400">Original paper photo</p>
                      </div>
                      <div className="rounded-xl border border-emerald-500/40 bg-white p-2">
                        {cleanedUrl && <img src={cleanedUrl} alt="Cleaned white background" className="h-36 w-full rounded object-contain" />}
                        <p className="mt-1 text-[11px] font-medium text-emerald-700">Pure #FFFFFF background</p>
                      </div>
                    </div>
                  )}

                  <div className="grid gap-3 sm:grid-cols-2">
                    <label className="space-y-1 text-xs text-slate-300">
                      <div className="flex justify-between">
                        <span>Shadow Removal</span>
                        <span className="font-mono tabular-nums">{signBright}</span>
                      </div>
                      <input
                        type="range"
                        min={-40}
                        max={60}
                        value={signBright}
                        onChange={(e) => setSignBright(Number(e.target.value))}
                        className="w-full accent-[#10B981]"
                      />
                    </label>
                    <label className="space-y-1 text-xs text-slate-300">
                      <div className="flex justify-between">
                        <span>Ink Contrast</span>
                        <span className="font-mono tabular-nums">{signContrast}</span>
                      </div>
                      <input
                        type="range"
                        min={-20}
                        max={80}
                        value={signContrast}
                        onChange={(e) => setSignContrast(Number(e.target.value))}
                        className="w-full accent-[#10B981]"
                      />
                    </label>
                  </div>
                  <div className="flex flex-wrap items-center gap-4">
                    <label className="flex items-center gap-2 text-xs text-slate-300">
                      <input type="checkbox" checked={signPreserveHue} onChange={(e) => setSignPreserveHue(e.target.checked)} className="accent-[#10B981]" />
                      Preserve blue/black ink hue
                    </label>
                    <button
                      type="button"
                      disabled={!signSource}
                      onClick={() => signSource && runSignClean(signSource.canvas, signMode)}
                      className="rounded-lg border border-emerald-500/50 bg-[#131C30] px-3 py-1.5 text-xs font-semibold text-emerald-300 disabled:opacity-40"
                    >
                      Re-clean Background
                    </button>
                  </div>
                </div>
              )}

              <label className="flex items-center gap-2 text-xs text-slate-300">
                <input type="checkbox" checked={signAutoTrim} onChange={(e) => setSignAutoTrim(e.target.checked)} className="accent-[#10B981]" />
                Auto-trim extra white margins
              </label>
            </section>

            <section className="rounded-2xl border border-slate-800/90 bg-[#0F172A] p-5 space-y-4">
              <h2 className="text-sm font-semibold text-slate-100">Export Settings (Min KB Increase Supported)</h2>
              <div className="flex flex-wrap gap-1.5">
                {[
                  ['10–20 KB', '15', '', ''],
                  ['30–70 KB', '50', '', ''],
                  ['140×60', '15', '140', '60'],
                  ['350×150', '50', '350', '150'],
                ].map(([lbl, kb, w, h]) => (
                  <button
                    key={lbl}
                    type="button"
                    onClick={() => {
                      setSignTargetKb(kb); setSignW(w); setSignH(h);
                    }}
                    className="rounded-md border border-slate-800 bg-[#131C30] px-2.5 py-1.5 font-mono text-[11px] text-purple-300 hover:border-purple-500/50"
                  >
                    {lbl}
                  </button>
                ))}
              </div>

              <div className="grid grid-cols-3 gap-2">
                <input
                  type="number"
                  value={signTargetKb}
                  onChange={(e) => setSignTargetKb(e.target.value)}
                  placeholder="Target KB"
                  className="rounded-lg border border-slate-800 bg-[#131C30] px-3 py-2 font-mono text-xs text-slate-100 tabular-nums"
                />
                <input
                  type="number"
                  value={signW}
                  onChange={(e) => setSignW(e.target.value)}
                  placeholder="W px"
                  className="rounded-lg border border-slate-800 bg-[#131C30] px-3 py-2 font-mono text-xs text-slate-100 tabular-nums"
                />
                <input
                  type="number"
                  value={signH}
                  onChange={(e) => setSignH(e.target.value)}
                  placeholder="H px"
                  className="rounded-lg border border-slate-800 bg-[#131C30] px-3 py-2 font-mono text-xs text-slate-100 tabular-nums"
                />
              </div>

              <div className="flex flex-wrap gap-2">
                {(['AUTO_FIT', 'COMPRESS', 'INCREASE'] as SizeMode[]).map((m) => (
                  <button
                    key={m}
                    type="button"
                    onClick={() => setSignSizeMode(m)}
                    className={`rounded-md border px-2.5 py-1.5 text-[11px] font-semibold ${
                      signSizeMode === m ? 'border-[#10B981] bg-[#10B981] text-[#041016]' : 'border-slate-800 bg-[#131C30] text-slate-300'
                    }`}
                  >
                    {m === 'AUTO_FIT' ? 'Auto Fit' : m === 'COMPRESS' ? 'Compress ↓' : 'Increase ↑'}
                  </button>
                ))}
                {(['JPG', 'JPEG', 'PNG', 'WEBP'] as OutputFormat[]).map((f) => (
                  <button
                    key={f}
                    type="button"
                    onClick={() => setSignFormat(f)}
                    className={`rounded-md border px-2.5 py-1.5 text-[11px] font-semibold ${
                      signFormat === f ? 'border-[#0EA5E9] bg-[#0EA5E9] text-[#041016]' : 'border-slate-800 bg-[#131C30] text-slate-300'
                    }`}
                  >
                    {f}
                  </button>
                ))}
              </div>

              <button
                type="button"
                onClick={() => void handleExportSign()}
                className="w-full inline-flex items-center justify-center gap-2 rounded-xl bg-[#10B981] px-4 py-3 text-sm font-semibold text-[#041016] transition hover:bg-emerald-400"
              >
                <Download className="h-4 w-4" />
                Export & Download {signMode === 'thumb' ? 'Thumbprint' : 'Signature'}
              </button>

              {signResult && (
                <p className="font-mono text-xs text-emerald-400 tabular-nums">
                  {signResult.actionNote}: {formatBytes(signResult.blob.size)} · {signResult.finalWidth}×{signResult.finalHeight} · {signResult.format}
                </p>
              )}
            </section>
          </div>
        )}

        {/* ===== TAB 3: PDF & PASSPORT SHEET ===== */}
        {tab === 'pdf' && (
          <div className="space-y-5">
            <div className="flex gap-2">
              {(
                [
                  ['pdf', 'Image → PDF & Target Compressor'],
                  ['sheet', 'Passport Photo Sheet (4×6 / A4)'],
                ] as const
              ).map(([k, lbl]) => (
                <button
                  key={k}
                  type="button"
                  onClick={() => setPdfMode(k)}
                  className={`rounded-lg border px-4 py-2 text-xs font-semibold transition ${
                    pdfMode === k ? 'border-[#8B5CF6] bg-[#8B5CF6] text-white' : 'border-slate-800 bg-[#0F172A] text-slate-300'
                  }`}
                >
                  {lbl}
                </button>
              ))}
            </div>

            {pdfMode === 'pdf' ? (
              <div className="grid gap-6 lg:grid-cols-[1.2fr_0.8fr]">
                <section className="rounded-2xl border border-slate-800/90 bg-[#0F172A] p-5 space-y-4">
                  <div className="flex flex-wrap items-center justify-between gap-3">
                    <label className="inline-flex cursor-pointer items-center gap-2 rounded-lg bg-[#10B981] px-4 py-2 text-xs font-semibold text-[#041016]">
                      <Plus className="h-3.5 w-3.5" />
                      Add Marksheet / Doc Photos
                      <input type="file" accept="image/*" multiple className="hidden" onChange={(e) => void handleAddPdfFiles(e.target.files)} />
                    </label>
                    <label className="flex items-center gap-2 text-xs text-slate-300">
                      <input type="checkbox" checked={pdfBwScan} onChange={(e) => setPdfBwScan(e.target.checked)} className="accent-[#8B5CF6]" />
                      B&W Scan Filter
                    </label>
                  </div>

                  {pdfPages.length === 0 ? (
                    <div className="rounded-xl border border-dashed border-slate-700 bg-[#070A10] p-10 text-center text-xs text-slate-400">
                      Add one or more document photos to reorder, rotate, enhance, and export as an exact-size PDF.
                    </div>
                  ) : (
                    <div className="space-y-2">
                      {pdfPages.map((p, idx) => (
                        <div key={p.id} className="flex items-center gap-3 rounded-xl border border-slate-800 bg-[#070A10] p-2.5">
                          <img src={p.previewUrl} alt={`Page ${idx + 1}`} className="h-14 w-11 rounded object-cover" />
                          <span className="flex-1 text-xs font-semibold text-slate-200 tabular-nums">Page {idx + 1}</span>
                          <button type="button" onClick={() => movePdfPage(idx, -1)} className="rounded-md border border-slate-800 p-1.5 text-slate-300 hover:border-slate-600" aria-label="Move up">
                            <ArrowUp className="h-3.5 w-3.5" />
                          </button>
                          <button type="button" onClick={() => movePdfPage(idx, 1)} className="rounded-md border border-slate-800 p-1.5 text-slate-300 hover:border-slate-600" aria-label="Move down">
                            <ArrowDown className="h-3.5 w-3.5" />
                          </button>
                          <button type="button" onClick={() => rotatePdfPage(idx)} className="rounded-md border border-slate-800 p-1.5 text-slate-300 hover:border-slate-600" aria-label="Rotate">
                            <RotateCw className="h-3.5 w-3.5" />
                          </button>
                          <button type="button" onClick={() => setPdfPages((prev) => prev.filter((_, i) => i !== idx))} className="rounded-md border border-slate-800 p-1.5 text-rose-400 hover:border-rose-500/50" aria-label="Remove">
                            <Trash2 className="h-3.5 w-3.5" />
                          </button>
                        </div>
                      ))}
                    </div>
                  )}
                </section>

                <section className="rounded-2xl border border-slate-800/90 bg-[#0F172A] p-5 space-y-4">
                  <h2 className="text-sm font-semibold text-slate-100">Exact Target PDF Size</h2>
                  <div className="flex gap-2">
                    <input
                      type="number"
                      value={pdfTargetVal}
                      onChange={(e) => setPdfTargetVal(e.target.value)}
                      placeholder="Blank = auto"
                      className="min-w-0 flex-1 rounded-lg border border-slate-800 bg-[#131C30] px-3 py-2 font-mono text-sm text-slate-100 tabular-nums"
                    />
                    {(['KB', 'MB'] as SizeUnit[]).map((u) => (
                      <button
                        key={u}
                        type="button"
                        onClick={() => setPdfTargetUnit(u)}
                        className={`rounded-lg border px-3 py-2 text-xs font-semibold ${
                          pdfTargetUnit === u ? 'border-[#0EA5E9] bg-[#0EA5E9] text-[#041016]' : 'border-slate-800 bg-[#131C30] text-slate-300'
                        }`}
                      >
                        {u}
                      </button>
                    ))}
                  </div>
                  <div className="flex flex-wrap gap-1.5">
                    {['100 KB', '200 KB', '300 KB', '500 KB', '1 MB', '2 MB', '5 MB'].map((chip) => {
                      const [v, u] = chip.split(' ') as [string, SizeUnit];
                      return (
                        <button
                          key={chip}
                          type="button"
                          onClick={() => {
                            setPdfTargetVal(v); setPdfTargetUnit(u);
                          }}
                          className={`rounded-md border px-2.5 py-1.5 font-mono text-[11px] tabular-nums ${
                            pdfTargetVal === v && pdfTargetUnit === u
                              ? 'border-[#8B5CF6] bg-[#8B5CF6] text-white'
                              : 'border-slate-800 bg-[#131C30] text-slate-300'
                          }`}
                        >
                          {chip}
                        </button>
                      );
                    })}
                  </div>
                  <button
                    type="button"
                    onClick={() => void handleBuildPdf()}
                    className="w-full inline-flex items-center justify-center gap-2 rounded-xl bg-[#8B5CF6] px-4 py-3 text-sm font-semibold text-white transition hover:bg-violet-500"
                  >
                    <FileText className="h-4 w-4" />
                    Generate & Download PDF
                  </button>
                  {pdfNote && <p className="font-mono text-xs text-emerald-400 tabular-nums">{pdfNote}</p>}
                </section>
              </div>
            ) : (
              <div className="grid gap-6 lg:grid-cols-[0.85fr_1.15fr]">
                <section className="rounded-2xl border border-slate-800/90 bg-[#0F172A] p-5 space-y-4">
                  <h2 className="text-sm font-semibold text-slate-100">Printable Passport Photo Sheet (300 DPI)</h2>
                  <label className="inline-flex cursor-pointer items-center gap-2 rounded-lg bg-[#10B981] px-4 py-2 text-xs font-semibold text-[#041016]">
                    <Upload className="h-3.5 w-3.5" />
                    Choose Photo
                    <input
                      type="file"
                      accept="image/*"
                      className="hidden"
                      onChange={async (e) => {
                        const f = e.target.files?.[0];
                        if (!f) return;
                        const loaded = await loadImageFromFile(f);
                        setSheetSource(loaded.canvas);
                      }}
                    />
                  </label>
                  <div className="flex gap-2">
                    {([['4x6', '4×6 inch'], ['A4', 'A4 Sheet']] as const).map(([k, lbl]) => (
                      <button
                        key={k}
                        type="button"
                        onClick={() => setSheetPaper(k)}
                        className={`rounded-lg border px-3 py-2 text-xs font-semibold ${
                          sheetPaper === k ? 'border-[#0EA5E9] bg-[#0EA5E9] text-[#041016]' : 'border-slate-800 bg-[#131C30] text-slate-300'
                        }`}
                      >
                        {lbl}
                      </button>
                    ))}
                  </div>
                  <div className="flex gap-2">
                    {[4, 6, 8, 12].map((c) => (
                      <button
                        key={c}
                        type="button"
                        onClick={() => setSheetCount(c)}
                        className={`rounded-lg border px-3.5 py-2 font-mono text-xs font-semibold tabular-nums ${
                          sheetCount === c ? 'border-[#8B5CF6] bg-[#8B5CF6] text-white' : 'border-slate-800 bg-[#131C30] text-slate-300'
                        }`}
                      >
                        {c}
                      </button>
                    ))}
                  </div>
                  <button
                    type="button"
                    onClick={() => void handleDownloadSheet()}
                    className="w-full inline-flex items-center justify-center gap-2 rounded-xl bg-[#8B5CF6] px-4 py-3 text-sm font-semibold text-white hover:bg-violet-500"
                  >
                    <Download className="h-4 w-4" />
                    Download Printable Sheet
                  </button>
                </section>

                <section className="flex items-center justify-center rounded-2xl border border-slate-800/90 bg-[#0F172A] p-5">
                  {sheetPreviewUrl ? (
                    <img src={sheetPreviewUrl} alt="Passport photo sheet preview" className="max-h-[420px] rounded border border-slate-700 bg-white shadow-lg" />
                  ) : (
                    <p className="text-xs text-slate-400">Select a passport photo (or reuse the Photo tab image) to preview faint scissor cut lines.</p>
                  )}
                </section>
              </div>
            )}
          </div>
        )}

        {/* ===== TAB 4: PRESETS ===== */}
        {tab === 'presets' && (
          <div className="space-y-6">
            <div className="flex flex-wrap gap-2">
              {PRESET_GROUPS.map((g) => (
                <button
                  key={g}
                  type="button"
                  onClick={() => setPresetGroup(g)}
                  className={`rounded-lg border px-3 py-1.5 text-xs font-semibold transition ${
                    presetGroup === g ? 'border-[#10B981] bg-[#10B981] text-[#041016]' : 'border-slate-800 bg-[#0F172A] text-slate-300 hover:border-slate-600'
                  }`}
                >
                  {g}
                </button>
              ))}
            </div>

            <div className="grid gap-4 md:grid-cols-2 lg:grid-cols-3">
              {visiblePresets.map((p) => (
                <div key={p.id} className="flex flex-col justify-between rounded-2xl border border-slate-800/90 bg-[#0F172A] p-4">
                  <div>
                    <p className="text-[11px] font-medium text-slate-400">{p.examGroup}</p>
                    <h3 className="mt-0.5 text-sm font-semibold text-slate-100">{p.title}</h3>
                    <p className="mt-1.5 font-mono text-xs text-emerald-400 tabular-nums">
                      {p.minKb}–{p.maxKb} KB · {p.widthPx && p.heightPx ? `${p.widthPx}×${p.heightPx}px` : 'Original ratio'} · {p.isPdf ? 'PDF' : p.format}
                    </p>
                    {p.note && <p className="mt-1 text-xs text-slate-400">{p.note}</p>}
                  </div>
                  <div className="mt-4 flex items-center gap-2">
                    <button
                      type="button"
                      onClick={() => applyPreset(p)}
                      className={`flex-1 rounded-lg px-3 py-2 text-xs font-semibold transition ${
                        p.isPdf ? 'bg-[#8B5CF6] text-white hover:bg-violet-500' : 'bg-[#10B981] text-[#041016] hover:bg-emerald-400'
                      }`}
                    >
                      Apply ({safeTargetKb(p)} KB)
                    </button>
                    {p.isCustom && (
                      <button
                        type="button"
                        onClick={() => setCustomPresets(deleteCustomPreset(p.id))}
                        className="rounded-lg border border-slate-700 p-2 text-rose-400 hover:border-rose-500/50"
                        aria-label="Delete custom preset"
                      >
                        <Trash2 className="h-3.5 w-3.5" />
                      </button>
                    )}
                  </div>
                </div>
              ))}
            </div>

            <form onSubmit={handleCreateCustomPreset} className="rounded-2xl border border-slate-800/90 bg-[#0F172A] p-5">
              <h2 className="text-sm font-semibold text-slate-100">Save Custom Preset</h2>
              <div className="mt-3 grid gap-2 sm:grid-cols-6">
                <input
                  value={newPresetTitle}
                  onChange={(e) => setNewPresetTitle(e.target.value)}
                  placeholder="Preset Name (e.g. MP Patwari)"
                  className="rounded-lg border border-slate-800 bg-[#131C30] px-3 py-2 text-xs text-slate-100 sm:col-span-2"
                />
                <input type="number" value={newMinKb} onChange={(e) => setNewMinKb(e.target.value)} placeholder="Min KB" className="rounded-lg border border-slate-800 bg-[#131C30] px-3 py-2 font-mono text-xs text-slate-100 tabular-nums" />
                <input type="number" value={newMaxKb} onChange={(e) => setNewMaxKb(e.target.value)} placeholder="Max KB" className="rounded-lg border border-slate-800 bg-[#131C30] px-3 py-2 font-mono text-xs text-slate-100 tabular-nums" />
                <div className="grid grid-cols-2 gap-1.5">
                  <input type="number" value={newW} onChange={(e) => setNewW(e.target.value)} placeholder="W" className="rounded-lg border border-slate-800 bg-[#131C30] px-2 py-2 font-mono text-xs text-slate-100 tabular-nums" />
                  <input type="number" value={newH} onChange={(e) => setNewH(e.target.value)} placeholder="H" className="rounded-lg border border-slate-800 bg-[#131C30] px-2 py-2 font-mono text-xs text-slate-100 tabular-nums" />
                </div>
                <button type="submit" className="rounded-lg bg-[#0EA5E9] px-4 py-2 text-xs font-semibold text-[#041016] hover:bg-sky-400">
                  Save
                </button>
              </div>
            </form>
          </div>
        )}

        {/* ===== TAB 5: SAVED ===== */}
        {tab === 'saved' && (
          <div className="space-y-4">
            {savedItems.length === 0 ? (
              <div className="rounded-2xl border border-slate-800/90 bg-[#0F172A] p-10 text-center text-sm text-slate-400">
                No exports recorded yet. Process a photo, signature, PDF, or passport sheet to view it here.
              </div>
            ) : (
              <div className="grid gap-3 md:grid-cols-2">
                {savedItems.map((item) => {
                  const liveBlob = blobStore.current.get(item.id);
                  return (
                    <div key={item.id} className="flex items-center gap-3 rounded-2xl border border-slate-800/90 bg-[#0F172A] p-3.5">
                      <div className="flex h-14 w-14 shrink-0 items-center justify-center overflow-hidden rounded-lg bg-[#070A10]">
                        {item.thumbUrl ? (
                          <img src={item.thumbUrl} alt={item.name} className="h-full w-full object-cover" />
                        ) : (
                          <FileText className="h-5 w-5 text-slate-600" />
                        )}
                      </div>
                      <div className="min-w-0 flex-1">
                        <p className="truncate text-xs font-semibold text-slate-100">{item.name}</p>
                        <p className="font-mono text-[11px] text-emerald-400 tabular-nums">
                          {formatBytes(item.byteSize)} · {item.width}×{item.height} · {item.formatLabel}
                        </p>
                      </div>
                      <div className="flex items-center gap-1.5 shrink-0">
                        {liveBlob && (
                          <button
                            type="button"
                            onClick={() => triggerDownload(liveBlob, item.name)}
                            className="rounded-lg border border-slate-700 bg-[#131C30] p-2 text-slate-200 hover:border-emerald-500"
                            aria-label="Download"
                          >
                            <Download className="h-3.5 w-3.5" />
                          </button>
                        )}
                        <button
                          type="button"
                          onClick={() => deleteSaved(item.id)}
                          className="rounded-lg border border-slate-700 bg-[#131C30] p-2 text-rose-400 hover:border-rose-500/50"
                          aria-label="Delete"
                        >
                          <Trash2 className="h-3.5 w-3.5" />
                        </button>
                      </div>
                    </div>
                  );
                })}
              </div>
            )}
          </div>
        )}

        {/* ===== TAB 6: ANDROID APK & GITHUB ACTIONS ===== */}
        {tab === 'apk' && <AndroidCodeTab />}
      </main>

      {/* Mobile Bottom Nav */}
      <nav className="fixed bottom-0 left-0 right-0 z-30 grid grid-cols-6 border-t border-slate-800 bg-[#070A10]/95 backdrop-blur-md md:hidden">
        {navItems.map((item) => (
          <button
            key={item.key}
            type="button"
            onClick={() => setTab(item.key)}
            className={`py-3 text-[10px] font-semibold transition ${
              tab === item.key ? 'text-[#10B981]' : 'text-slate-400'
            }`}
          >
            {item.key === 'pdf' ? 'PDF' : item.key === 'apk' ? 'APK' : item.label}
          </button>
        ))}
      </nav>

      {/* Processing Overlay */}
      {busy && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 backdrop-blur-xs">
          <div className="rounded-2xl border border-slate-700 bg-[#0F172A] px-6 py-4 text-sm font-medium text-slate-100">
            {busy}
          </div>
        </div>
      )}
    </div>
  );
}
