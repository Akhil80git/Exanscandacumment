import React, { useMemo, useState } from 'react';
import { Check, Copy, Download, FileCode2, FolderGit2 } from 'lucide-react';
import { downloadAndroidProjectZip, getAndroidRepoFiles } from '../lib/androidBundle';

export const AndroidCodeTab: React.FC = () => {
  const files = useMemo(() => getAndroidRepoFiles(), []);
  const [selectedPath, setSelectedPath] = useState(files[0]?.path ?? '');
  const [copied, setCopied] = useState(false);
  const [zipping, setZipping] = useState(false);

  const selected = files.find((f) => f.path === selectedPath) ?? files[0];

  const handleCopy = async () => {
    if (!selected) return;
    try {
      await navigator.clipboard.writeText(selected.content);
      setCopied(true);
      setTimeout(() => setCopied(false), 1600);
    } catch {
      // Clipboard fallback omitted safely in sandbox
    }
  };

  const handleZip = async () => {
    setZipping(true);
    try {
      await downloadAndroidProjectZip();
    } finally {
      setZipping(false);
    }
  };

  return (
    <div className="space-y-6">
      <div className="rounded-2xl border border-slate-800/90 bg-[#0F172A] p-6">
        <div className="flex flex-col gap-4 lg:flex-row lg:items-center lg:justify-between">
          <div className="space-y-1.5">
            <h2 className="font-display text-xl font-semibold text-slate-50">
              Native Android Kotlin Project & GitHub Actions APK Builder
            </h2>
            <p className="text-sm text-slate-400">
              Kotlin 1.9.24 · AGP 8.5.2 · Gradle 8.7 · JDK 17 · SDK 24–34 · Pure Android SDK (zero external bloat, zero internet permission)
            </p>
          </div>
          <button
            type="button"
            onClick={handleZip}
            disabled={zipping}
            className="inline-flex items-center justify-center gap-2 rounded-xl bg-[#10B981] px-5 py-3 text-sm font-semibold text-[#041016] transition hover:bg-emerald-400 disabled:opacity-60 whitespace-nowrap shrink-0"
          >
            <Download className="h-4 w-4" />
            {zipping ? 'Preparing ZIP...' : 'Download Android Project ZIP'}
          </button>
        </div>

        <div className="mt-6 grid gap-4 border-t border-slate-800 pt-5 md:grid-cols-3">
          <div>
            <p className="text-xs font-semibold text-emerald-400">01. Upload to GitHub</p>
            <p className="mt-1 text-xs leading-relaxed text-slate-300">
              Download the ZIP above, unzip it, and push <span className="font-mono text-slate-100">android-project/</span> and{' '}
              <span className="font-mono text-slate-100">.github/workflows/build-apk.yml</span> to your GitHub repo.
            </p>
          </div>
          <div>
            <p className="text-xs font-semibold text-sky-400">02. Open GitHub Actions</p>
            <p className="mt-1 text-xs leading-relaxed text-slate-300">
              Go to your repo&apos;s <span className="font-semibold text-slate-100">Actions</span> tab.{' '}
              <span className="font-semibold text-slate-100">Build Exam Studio APK</span> runs automatically on push (or tap Run workflow).
            </p>
          </div>
          <div>
            <p className="text-xs font-semibold text-purple-400">03. Download app-debug.apk</p>
            <p className="mt-1 text-xs leading-relaxed text-slate-300">
              After the green check, open the run, download artifact <span className="font-mono text-slate-100">ExamStudio-APK</span>, unzip it, and install on Android.
            </p>
          </div>
        </div>
      </div>

      <div className="grid gap-5 lg:grid-cols-[310px_1fr]">
        <div className="rounded-2xl border border-slate-800/90 bg-[#0F172A] p-4">
          <div className="mb-3 flex items-center gap-2 text-xs font-semibold text-slate-300">
            <FolderGit2 className="h-4 w-4 text-emerald-400" />
            <span>Repository Files ({files.length})</span>
          </div>
          <div className="max-h-[540px] space-y-1 overflow-y-auto pr-1">
            {files.map((file) => {
              const active = file.path === selected?.path;
              const short = file.path.replace(/^android-project\/app\/src\/main\/java\/com\/examstudio\/app\//, '');
              return (
                <button
                  key={file.path}
                  type="button"
                  onClick={() => {
                    setSelectedPath(file.path);
                    setCopied(false);
                  }}
                  title={file.path}
                  className={`flex w-full items-center gap-2 rounded-lg px-2.5 py-2 text-left text-xs transition ${
                    active
                      ? 'bg-[#10B981]/15 font-medium text-emerald-300'
                      : 'text-slate-400 hover:bg-slate-800/70 hover:text-slate-200'
                  }`}
                >
                  <FileCode2 className="h-3.5 w-3.5 shrink-0" />
                  <span className="truncate font-mono">{short}</span>
                </button>
              );
            })}
          </div>
        </div>

        <div className="min-w-0 rounded-2xl border border-slate-800/90 bg-[#0F172A] overflow-hidden">
          <div className="flex items-center justify-between gap-4 border-b border-slate-800 px-4 py-3">
            <span className="truncate font-mono text-xs text-slate-300">{selected?.path}</span>
            <button
              type="button"
              onClick={handleCopy}
              className="inline-flex items-center gap-1.5 rounded-lg border border-slate-700 bg-[#131C30] px-3 py-1.5 text-xs font-medium text-slate-200 transition hover:border-emerald-500/60 whitespace-nowrap shrink-0"
            >
              {copied ? <Check className="h-3.5 w-3.5 text-emerald-400" /> : <Copy className="h-3.5 w-3.5" />}
              {copied ? 'Copied' : 'Copy file'}
            </button>
          </div>
          <pre className="max-h-[540px] overflow-auto bg-[#070A10] p-4 font-mono text-xs leading-relaxed text-slate-200">
            <code>{selected?.content}</code>
          </pre>
        </div>
      </div>
    </div>
  );
};
