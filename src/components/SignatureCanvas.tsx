import React, { useEffect, useImperativeHandle, useRef, useState } from 'react';
import { Undo2, Redo2, Trash2 } from 'lucide-react';

interface Segment {
  x1: number; y1: number;
  cx: number; cy: number;
  x2: number; y2: number;
  width: number;
  color: string;
}

interface Stroke {
  segments: Segment[];
}

export interface SignatureCanvasHandle {
  exportCanvas: (autoTrim: boolean) => HTMLCanvasElement | null;
  hasStrokes: () => boolean;
}

interface Props {
  inkColor: string;
  thickness: number;
}

export const SignatureCanvas = React.forwardRef<SignatureCanvasHandle, Props>(
  ({ inkColor, thickness }, ref) => {
    const canvasRef = useRef<HTMLCanvasElement | null>(null);
    const strokesRef = useRef<Stroke[]>([]);
    const redoRef = useRef<Stroke[]>([]);
    const activeRef = useRef<Stroke | null>(null);
    const lastPt = useRef<{ x: number; y: number; mx: number; my: number; t: number; v: number } | null>(null);
    const [counts, setCounts] = useState({ undo: 0, redo: 0 });

    const redraw = () => {
      const canvas = canvasRef.current;
      if (!canvas) return;
      const ctx = canvas.getContext('2d')!;
      ctx.fillStyle = '#FFFFFF';
      ctx.fillRect(0, 0, canvas.width, canvas.height);

      // Baseline guide
      ctx.strokeStyle = '#CBD5E1';
      ctx.lineWidth = 1.5;
      ctx.beginPath();
      ctx.moveTo(canvas.width * 0.08, canvas.height * 0.74);
      ctx.lineTo(canvas.width * 0.92, canvas.height * 0.74);
      ctx.stroke();

      if (strokesRef.current.length === 0) {
        ctx.fillStyle = '#94A3B8';
        ctx.font = '500 18px "Manrope", sans-serif';
        ctx.textAlign = 'center';
        ctx.fillText('Sign here with mouse, finger, or stylus', canvas.width / 2, canvas.height * 0.48);
      }

      ctx.lineCap = 'round';
      ctx.lineJoin = 'round';
      for (const stroke of strokesRef.current) {
        for (const s of stroke.segments) {
          ctx.strokeStyle = s.color;
          ctx.lineWidth = s.width;
          ctx.beginPath();
          ctx.moveTo(s.x1, s.y1);
          ctx.quadraticCurveTo(s.cx, s.cy, s.x2, s.y2);
          ctx.stroke();
        }
      }
    };

    useEffect(() => {
      redraw();
    }, []);

    const getPoint = (e: React.PointerEvent<HTMLCanvasElement>) => {
      const canvas = canvasRef.current!;
      const rect = canvas.getBoundingClientRect();
      return {
        x: ((e.clientX - rect.left) / rect.width) * canvas.width,
        y: ((e.clientY - rect.top) / rect.height) * canvas.height,
        t: performance.now(),
      };
    };

    const syncCounts = () => setCounts({ undo: strokesRef.current.length, redo: redoRef.current.length });

    const onDown = (e: React.PointerEvent<HTMLCanvasElement>) => {
      e.currentTarget.setPointerCapture(e.pointerId);
      const pt = getPoint(e);
      redoRef.current = [];
      const stroke: Stroke = {
        segments: [{ x1: pt.x, y1: pt.y, cx: pt.x, cy: pt.y, x2: pt.x + 0.1, y2: pt.y + 0.1, width: thickness, color: inkColor }],
      };
      activeRef.current = stroke;
      strokesRef.current.push(stroke);
      lastPt.current = { x: pt.x, y: pt.y, mx: pt.x, my: pt.y, t: pt.t, v: 0 };
      redraw();
    };

    const onMove = (e: React.PointerEvent<HTMLCanvasElement>) => {
      const stroke = activeRef.current;
      const prev = lastPt.current;
      if (!stroke || !prev) return;
      const pt = getPoint(e);
      const dist = Math.hypot(pt.x - prev.x, pt.y - prev.y);
      if (dist < 1.5) return;
      const dt = Math.max(1, pt.t - prev.t);
      const v = prev.v * 0.7 + (dist / dt) * 0.3;
      const factor = Math.max(0.45, Math.min(1.15, 1.15 - v * 0.25));
      const mx = (prev.x + pt.x) / 2;
      const my = (prev.y + pt.y) / 2;
      stroke.segments.push({
        x1: prev.mx, y1: prev.my,
        cx: prev.x, cy: prev.y,
        x2: mx, y2: my,
        width: thickness * factor,
        color: inkColor,
      });
      lastPt.current = { x: pt.x, y: pt.y, mx, my, t: pt.t, v };
      redraw();
    };

    const onUp = (e: React.PointerEvent<HTMLCanvasElement>) => {
      const stroke = activeRef.current;
      const prev = lastPt.current;
      if (stroke && prev) {
        const pt = getPoint(e);
        stroke.segments.push({
          x1: prev.mx, y1: prev.my,
          cx: prev.x, cy: prev.y,
          x2: pt.x, y2: pt.y,
          width: thickness * 0.85,
          color: inkColor,
        });
      }
      activeRef.current = null;
      lastPt.current = null;
      syncCounts();
      redraw();
    };

    const undo = () => {
      const s = strokesRef.current.pop();
      if (s) redoRef.current.push(s);
      syncCounts();
      redraw();
    };

    const redo = () => {
      const s = redoRef.current.pop();
      if (s) strokesRef.current.push(s);
      syncCounts();
      redraw();
    };

    const clear = () => {
      strokesRef.current = [];
      redoRef.current = [];
      syncCounts();
      redraw();
    };

    useImperativeHandle(ref, () => ({
      hasStrokes: () => strokesRef.current.length > 0,
      exportCanvas: (autoTrim: boolean) => {
        const base = canvasRef.current;
        if (!base || strokesRef.current.length === 0) return null;
        const out = document.createElement('canvas');
        out.width = base.width;
        out.height = base.height;
        const ctx = out.getContext('2d')!;
        ctx.fillStyle = '#FFFFFF';
        ctx.fillRect(0, 0, out.width, out.height);
        ctx.lineCap = 'round';
        ctx.lineJoin = 'round';

        let minX = out.width, minY = out.height, maxX = 0, maxY = 0;
        for (const stroke of strokesRef.current) {
          for (const s of stroke.segments) {
            ctx.strokeStyle = s.color;
            ctx.lineWidth = s.width;
            ctx.beginPath();
            ctx.moveTo(s.x1, s.y1);
            ctx.quadraticCurveTo(s.cx, s.cy, s.x2, s.y2);
            ctx.stroke();
            const h = s.width * 0.7;
            minX = Math.min(minX, s.x1 - h, s.cx - h, s.x2 - h);
            minY = Math.min(minY, s.y1 - h, s.cy - h, s.y2 - h);
            maxX = Math.max(maxX, s.x1 + h, s.cx + h, s.x2 + h);
            maxY = Math.max(maxY, s.y1 + h, s.cy + h, s.y2 + h);
          }
        }

        if (!autoTrim || minX >= maxX || minY >= maxY) return out;
        const pad = 24;
        const l = Math.max(0, Math.floor(minX - pad));
        const t = Math.max(0, Math.floor(minY - pad));
        const r = Math.min(out.width, Math.ceil(maxX + pad));
        const b = Math.min(out.height, Math.ceil(maxY + pad));
        const trimmed = document.createElement('canvas');
        trimmed.width = Math.max(1, r - l);
        trimmed.height = Math.max(1, b - t);
        trimmed.getContext('2d')!.drawImage(out, l, t, trimmed.width, trimmed.height, 0, 0, trimmed.width, trimmed.height);
        return trimmed;
      },
    }));

    return (
      <div className="space-y-3">
        <div className="overflow-hidden rounded-xl border border-slate-700/80 bg-white">
          <canvas
            ref={canvasRef}
            width={840}
            height={300}
            onPointerDown={onDown}
            onPointerMove={onMove}
            onPointerUp={onUp}
            onPointerCancel={onUp}
            className="h-[220px] w-full touch-none cursor-crosshair block"
          />
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            onClick={undo}
            disabled={counts.undo === 0}
            className="inline-flex items-center gap-1.5 rounded-lg border border-slate-800 bg-[#131C30] px-3 py-2 text-xs font-medium text-slate-200 transition hover:border-slate-600 disabled:opacity-40 whitespace-nowrap"
          >
            <Undo2 className="h-3.5 w-3.5" /> Undo
          </button>
          <button
            type="button"
            onClick={redo}
            disabled={counts.redo === 0}
            className="inline-flex items-center gap-1.5 rounded-lg border border-slate-800 bg-[#131C30] px-3 py-2 text-xs font-medium text-slate-200 transition hover:border-slate-600 disabled:opacity-40 whitespace-nowrap"
          >
            <Redo2 className="h-3.5 w-3.5" /> Redo
          </button>
          <button
            type="button"
            onClick={clear}
            disabled={counts.undo === 0}
            className="inline-flex items-center gap-1.5 rounded-lg border border-slate-800 bg-[#131C30] px-3 py-2 text-xs font-medium text-slate-200 transition hover:border-rose-500/50 hover:text-rose-300 disabled:opacity-40 whitespace-nowrap"
          >
            <Trash2 className="h-3.5 w-3.5" /> Clear
          </button>
        </div>
      </div>
    );
  }
);
