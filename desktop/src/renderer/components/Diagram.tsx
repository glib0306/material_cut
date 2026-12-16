import React, { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import type { Kind, PartDemand, Pattern, Placement } from '../../core/types';
import { isRectShape, miterGeometry, normAngle, placedPolygon, polygonArea, Pt } from '../../core/shapes';
import { IMax, IZoomIn, IZoomOut } from './icons';
import { IconButton } from './ui';

export const PALETTE = ['#8b5cf6', '#1e88e5', '#10b981', '#f59e0b', '#ef4444', '#06b6d4', '#ec4899', '#84cc16', '#6366f1', '#f97316',
  '#14b8a6', '#a855f7', '#0ea5e9', '#22c55e', '#eab308', '#d946ef', '#64748b', '#fb7185', '#2dd4bf', '#a3e635'];

export function makeColorOf(partIds: string[]): (id: string) => string {
  const m = new Map(partIds.map((id, i) => [id, PALETTE[i % PALETTE.length]] as [string, string]));
  return (id) => m.get(id) || '#94a3b8';
}

function darker(hex: string, f = 0.7) {
  const n = parseInt(hex.slice(1), 16);
  const r = Math.round(((n >> 16) & 255) * f), g = Math.round(((n >> 8) & 255) * f), b = Math.round((n & 255) * f);
  return `rgb(${r},${g},${b})`;
}

export interface DiagramProps {
  kind: Kind;
  pattern: Pattern;
  trim: number;
  colorOf: (partId: string) => string;
  labelOf: (partId: string) => string;
  fmt: (mm: number) => string;
  unit: string;
  showLabels?: boolean;
  showCuts?: boolean;
  selected?: number | null;
  invalid?: Set<number>;
  /** Part definitions, to draw shaped outlines and mitred ends. Without it every part is drawn as its box. */
  partOf?: (partId: string) => PartDemand | undefined;
  /** 1D: profile height of the material (mitre geometry). */
  profileHeight?: number | null;
}

/** Area centroid of a polygon (label position). */
function centroid(pts: Pt[]): Pt {
  let a = 0, cx = 0, cy = 0;
  for (let i = 0; i < pts.length; i++) {
    const p = pts[i], q = pts[(i + 1) % pts.length];
    const c = p[0] * q[1] - q[0] * p[1];
    a += c; cx += (p[0] + q[0]) * c; cy += (p[1] + q[1]) * c;
  }
  if (Math.abs(a) < 1e-9) return pts[0];
  return [cx / (3 * a), cy / (3 * a)];
}

/** Outline of a placed part when it is not a plain rectangle, else null. */
export function placedOutline(kind: Kind, pl: Placement, part: PartDemand | undefined, barH: number, profileHeight?: number | null): Pt[] | null {
  if (!part || isRectShape(part.shape)) return null;
  if (kind === '2d') return placedPolygon(part, pl.x, pl.y, normAngle(pl.angle, pl.rotated));
  if (!profileHeight) return null;
  const g = miterGeometry(part, profileHeight, !!pl.flip);
  return [[pl.x + g.topStart, 0], [pl.x + g.topEnd, 0], [pl.x + g.botEnd, barH], [pl.x + g.botStart, barH]];
}

/** Geometry box of the drawing in mm, including room for dimension lines. */
export function diagramBox(kind: Kind, p: Pattern) {
  const L = p.stockLength;
  if (kind === '1d') {
    const H = Math.max(L * 0.07, 60);
    const m = L * 0.04;
    return { x: -m, y: -H * 1.2, w: L + 2 * m, h: H * 3.2, barH: H };
  }
  const W = p.stockWidth;
  const m = Math.max(L, W) * 0.06;
  return { x: -m * 1.6, y: -m * 0.4, w: L + m * 2.2, h: W + m * 1.9, barH: 0 };
}

export function PatternSvg(props: DiagramProps & { viewBox?: string; width?: number | string; height?: number | string; svgRef?: React.Ref<SVGSVGElement>; onPartDown?: (i: number, e: React.PointerEvent) => void; forExport?: boolean }) {
  const { kind, pattern: p, colorOf, labelOf, fmt } = props;
  const box = diagramBox(kind, p);
  const L = p.stockLength;
  const showLabels = props.showLabels !== false;
  const vb = props.viewBox || `${box.x} ${box.y} ${box.w} ${box.h}`;
  const uid = useMemo(() => Math.random().toString(36).slice(2, 8), []);
  const font = 'Segoe UI, Arial, sans-serif';

  if (kind === '1d') {
    const H = box.barH;
    const fs = Math.min(H * 0.36, L * 0.018);
    return (
      <svg ref={props.svgRef} viewBox={vb} width={props.width} height={props.height} xmlns="http://www.w3.org/2000/svg" className="diagram-svg" fontFamily={font}>
        <defs>
          <pattern id={`h${uid}`} width={H / 4} height={H / 4} patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
            <line x1="0" y1="0" x2="0" y2={H / 4} stroke="#16a34a" strokeWidth={H / 18} />
          </pattern>
          <pattern id={`s${uid}`} width={H / 4} height={H / 4} patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
            <line x1="0" y1="0" x2="0" y2={H / 4} stroke="#94a3b8" strokeWidth={H / 18} />
          </pattern>
        </defs>
        <rect x={0} y={0} width={L} height={H} fill="#334155" />
        {props.trim > 0 && <rect x={L - props.trim} y={0} width={props.trim} height={H} fill="#475569" />}
        {p.remnants.map((r, i) => (
          <g key={`r${i}`}>
            <rect x={r.x} y={0} width={r.len} height={H} fill={r.reusable ? '#dcfce7' : '#f1f5f9'} />
            <rect x={r.x} y={0} width={r.len} height={H} fill={`url(#${r.reusable ? 'h' : 's'}${uid})`} />
            {showLabels && r.len > fs * 4 && (
              <text x={r.x + r.len / 2} y={H / 2 + fs * 0.35} fontSize={fs * 0.85} textAnchor="middle" fill={r.reusable ? '#166534' : '#475569'} fontWeight={600}>
                {r.reusable ? 'Remnant ' : 'Scrap '}{fmt(r.len)}
              </text>
            )}
          </g>
        ))}
        {p.placements.map((pl, i) => {
          const c = colorOf(pl.partId);
          const sel = props.selected === i;
          const bad = props.invalid && props.invalid.has(i);
          return (
            <g key={i} onPointerDown={props.onPartDown ? (e) => props.onPartDown!(i, e) : undefined} style={props.onPartDown ? { cursor: 'pointer' } : undefined}>
              {(() => {
                const o = placedOutline('1d', pl, props.partOf && props.partOf(pl.partId), H, props.profileHeight);
                const st = { fill: c, stroke: bad ? '#dc2626' : sel ? '#0f172a' : darker(c), strokeWidth: sel || bad ? H / 14 : H / 40 };
                return o ? <polygon points={o.map((q) => q.join(',')).join(' ')} {...st} strokeLinejoin="round" /> : <rect x={pl.x} y={0} width={pl.len} height={H} {...st} />;
              })()}
              {showLabels && pl.len > fs * 2 && (
                <>
                  <text x={pl.x + pl.len / 2} y={H * 0.45} fontSize={fs} textAnchor="middle" fill="#fff" fontWeight={700}>{labelOf(pl.partId)}</text>
                  <text x={pl.x + pl.len / 2} y={H * 0.45 + fs * 1.15} fontSize={fs * 0.8} textAnchor="middle" fill="#fff">{fmt(pl.len)}</text>
                </>
              )}
            </g>
          );
        })}
        {props.showCuts && p.cuts.map((c) => (
          <g key={`c${c.seq}`}>
            {c.y2 === 1 && c.x2 !== c.x1
              ? <line x1={c.x1 - (c.x2 - c.x1) * 0.15} y1={-H * 0.15} x2={c.x2 + (c.x2 - c.x1) * 0.15} y2={H * 1.15} stroke="#dc2626" strokeWidth={H / 30} />
              : <line x1={c.x1} y1={-H * 0.15} x2={c.x1} y2={H * 1.15} stroke="#dc2626" strokeWidth={H / 30} />}
            <circle cx={c.x1} cy={-H * 0.42} r={fs * 0.55} fill="#dc2626" />
            <text x={c.x1} y={-H * 0.42 + fs * 0.27} fontSize={fs * 0.7} textAnchor="middle" fill="#fff" fontWeight={700}>{c.seq}</text>
          </g>
        ))}
        <DimLine x1={0} y1={H * 1.6} x2={L} y2={H * 1.6} label={`${fmt(L)} ${props.unit}`} fs={fs} />
      </svg>
    );
  }

  const W = p.stockWidth;
  const base = Math.max(L, W);
  const fsMax = base * 0.022;
  return (
    <svg ref={props.svgRef} viewBox={vb} width={props.width} height={props.height} xmlns="http://www.w3.org/2000/svg" className="diagram-svg" fontFamily={font}>
      <defs>
        <pattern id={`h${uid}`} width={base / 90} height={base / 90} patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
          <line x1="0" y1="0" x2="0" y2={base / 90} stroke="#16a34a" strokeWidth={base / 500} />
        </pattern>
        <pattern id={`s${uid}`} width={base / 90} height={base / 90} patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
          <line x1="0" y1="0" x2="0" y2={base / 90} stroke="#94a3b8" strokeWidth={base / 500} />
        </pattern>
      </defs>
      <rect x={0} y={0} width={L} height={W} fill="#e2e8f0" stroke="#0f172a" strokeWidth={base / 300} />
      {props.trim > 0 && (
        <rect x={props.trim} y={props.trim} width={L - 2 * props.trim} height={W - 2 * props.trim} fill="#f8fafc" stroke="#94a3b8" strokeDasharray={`${base / 150} ${base / 150}`} strokeWidth={base / 800} />
      )}
      {p.remnants.map((r, i) => {
        const fs = Math.min(fsMax * 0.8, Math.min(r.len, r.wid) * 0.16);
        return (
          <g key={`r${i}`}>
            <rect x={r.x} y={r.y} width={r.len} height={r.wid} fill={r.reusable ? '#dcfce7' : '#f1f5f9'} />
            <rect x={r.x} y={r.y} width={r.len} height={r.wid} fill={`url(#${r.reusable ? 'h' : 's'}${uid})`} stroke={r.reusable ? '#16a34a' : 'none'} strokeWidth={base / 1200} />
            {showLabels && r.reusable && fs > base * 0.006 && (
              <text x={r.x + r.len / 2} y={r.y + r.wid / 2 + fs * 0.35} fontSize={fs} textAnchor="middle" fill="#166534" fontWeight={600}>
                R {fmt(r.wid)} × {fmt(r.len)}
              </text>
            )}
          </g>
        );
      })}
      {p.placements.map((pl, i) => {
        const c = colorOf(pl.partId);
        const sel = props.selected === i;
        const bad = props.invalid && props.invalid.has(i);
        const part = props.partOf && props.partOf(pl.partId);
        const outline = placedOutline('2d', pl, part, 0);
        const shrink = outline ? Math.sqrt(Math.max(0.15, polygonArea(outline) / Math.max(1e-9, pl.len * pl.wid))) * 0.8 : 1;
        const fs = Math.min(fsMax * 1.5, Math.min(pl.len, pl.wid) * 0.22) * shrink;
        const fs2 = fs * 0.62;
        const [cx, cy] = outline ? centroid(outline) : [pl.x + pl.len / 2, pl.y + pl.wid / 2];
        const st = { fill: c, stroke: bad ? '#dc2626' : sel ? '#0f172a' : darker(c), strokeWidth: bad || sel ? base / 250 : base / 900 };
        const turned = normAngle(pl.angle, pl.rotated);
        return (
          <g key={i} onPointerDown={props.onPartDown ? (e) => props.onPartDown!(i, e) : undefined} style={props.onPartDown ? { cursor: 'move' } : undefined}>
            {outline ? <>
              <rect x={pl.x} y={pl.y} width={pl.len} height={pl.wid} fill="none" stroke="#94a3b8" strokeWidth={base / 1500} strokeDasharray={`${base / 300} ${base / 400}`} />
              <polygon points={outline.map((q) => q.join(',')).join(' ')} {...st} strokeLinejoin="round" />
            </> : <rect x={pl.x} y={pl.y} width={pl.len} height={pl.wid} {...st} />}
            {showLabels && fs > base * 0.005 && (
              <>
                <text x={cx} y={cy - fs2 * 0.1} fontSize={fs} textAnchor="middle" fill="#fff" fontWeight={700}>
                  {labelOf(pl.partId)}{turned ? ` ${turned === 180 ? '⟲' : '↻'}` : ''}
                </text>
                <text x={cx} y={cy + fs2 * 1.25} fontSize={fs2} textAnchor="middle" fill="#fff">
                  {fmt(pl.rotated ? pl.len : pl.wid)} × {fmt(pl.rotated ? pl.wid : pl.len)}
                </text>
              </>
            )}
          </g>
        );
      })}
      {props.showCuts && p.cuts.map((c) => {
        const fs = fsMax * 0.55;
        const mx = (c.x1 + c.x2) / 2, my = (c.y1 + c.y2) / 2;
        return (
          <g key={`c${c.seq}`}>
            <line x1={c.x1} y1={c.y1} x2={c.x2} y2={c.y2} stroke="#dc2626" strokeWidth={base / 500} strokeDasharray={`${base / 120} ${base / 240}`} />
            <circle cx={mx} cy={my} r={fs * 0.8} fill="#dc2626" />
            <text x={mx} y={my + fs * 0.35} fontSize={fs} textAnchor="middle" fill="#fff" fontWeight={700}>{c.seq}</text>
          </g>
        );
      })}
      <DimLine x1={0} y1={W + base * 0.05} x2={L} y2={W + base * 0.05} label={`${fmt(L)} ${props.unit}`} fs={fsMax} />
      <DimLine x1={-base * 0.05} y1={0} x2={-base * 0.05} y2={W} label={`${fmt(W)} ${props.unit}`} fs={fsMax} vertical />
    </svg>
  );
}

function DimLine(props: { x1: number; y1: number; x2: number; y2: number; label: string; fs: number; vertical?: boolean }) {
  const { x1, y1, x2, y2, fs } = props;
  const a = fs * 0.6;
  const sw = fs * 0.09;
  const mx = (x1 + x2) / 2, my = (y1 + y2) / 2;
  const tw = props.label.length * fs * 0.56 + fs;
  if (props.vertical)
    return (
      <g stroke="#0f172a" fill="#0f172a">
        <line x1={x1} y1={y1} x2={x2} y2={my - tw / 2} strokeWidth={sw} />
        <line x1={x1} y1={my + tw / 2} x2={x2} y2={y2} strokeWidth={sw} />
        <polygon points={`${x1},${y1} ${x1 - a / 2},${y1 + a} ${x1 + a / 2},${y1 + a}`} stroke="none" />
        <polygon points={`${x2},${y2} ${x2 - a / 2},${y2 - a} ${x2 + a / 2},${y2 - a}`} stroke="none" />
        <text x={mx} y={my} fontSize={fs} textAnchor="middle" dominantBaseline="central" transform={`rotate(-90 ${mx} ${my})`} stroke="none" fontWeight={700}>{props.label}</text>
      </g>
    );
  return (
    <g stroke="#0f172a" fill="#0f172a">
      <line x1={x1} y1={y1} x2={mx - tw / 2} y2={y2} strokeWidth={sw} />
      <line x1={mx + tw / 2} y1={y1} x2={x2} y2={y2} strokeWidth={sw} />
      <polygon points={`${x1},${y1} ${x1 + a},${y1 - a / 2} ${x1 + a},${y1 + a / 2}`} stroke="none" />
      <polygon points={`${x2},${y2} ${x2 - a},${y2 - a / 2} ${x2 - a},${y2 + a / 2}`} stroke="none" />
      <text x={mx} y={my} fontSize={fs} textAnchor="middle" dominantBaseline="central" stroke="none" fontWeight={700}>{props.label}</text>
    </g>
  );
}

/** Interactive viewer: mouse-wheel zoom around the pointer, drag to pan, optional part dragging (FR-12, FR-15). */
export function DiagramViewer(props: DiagramProps & {
  height?: number;
  editable?: boolean;
  onSelect?: (i: number | null) => void;
  onMove?: (i: number, x: number, y: number) => void;
}) {
  const box = diagramBox(props.kind, props.pattern);
  const [view, setView] = useState({ x: box.x, y: box.y, w: box.w, h: box.h });
  const svgRef = useRef<SVGSVGElement>(null);
  const wrapRef = useRef<HTMLDivElement>(null);
  const drag = useRef<null | { mode: 'pan' | 'part'; sx: number; sy: number; vx: number; vy: number; i?: number; ox?: number; oy?: number }>(null);
  const key = `${props.pattern.stockId}|${props.pattern.stockLength}|${props.pattern.stockWidth}|${props.kind}`;

  const fit = useCallback(() => setView({ x: box.x, y: box.y, w: box.w, h: box.h }), [box.x, box.y, box.w, box.h]);
  useLayoutEffect(() => { fit(); }, [key]); // reset when another stock size is shown

  const toSvg = (cx: number, cy: number) => {
    const svg = svgRef.current!;
    const pt = svg.createSVGPoint();
    pt.x = cx; pt.y = cy;
    const m = svg.getScreenCTM();
    if (!m) return { x: 0, y: 0 };
    const r = pt.matrixTransform(m.inverse());
    return { x: r.x, y: r.y };
  };

  useEffect(() => {
    const el = wrapRef.current;
    if (!el) return;
    const onWheel = (e: WheelEvent) => {
      e.preventDefault();
      const f = e.deltaY > 0 ? 1.15 : 1 / 1.15;
      const p = toSvg(e.clientX, e.clientY);
      setView((v) => {
        const w = Math.min(box.w * 4, Math.max(box.w / 40, v.w * f));
        const k = w / v.w;
        return { x: p.x - (p.x - v.x) * k, y: p.y - (p.y - v.y) * k, w, h: v.h * k };
      });
    };
    el.addEventListener('wheel', onWheel, { passive: false });
    return () => el.removeEventListener('wheel', onWheel);
  }, [box.w]);

  const zoom = (f: number) => setView((v) => {
    const cx = v.x + v.w / 2, cy = v.y + v.h / 2;
    const w = v.w * f, h = v.h * f;
    return { x: cx - w / 2, y: cy - h / 2, w, h };
  });

  const onPartDown = props.editable
    ? (i: number, e: React.PointerEvent) => {
        e.stopPropagation();
        (e.target as Element).setPointerCapture?.(e.pointerId);
        props.onSelect && props.onSelect(i);
        const pl = props.pattern.placements[i];
        const p = toSvg(e.clientX, e.clientY);
        drag.current = { mode: 'part', sx: p.x, sy: p.y, vx: 0, vy: 0, i, ox: pl.x, oy: pl.y };
      }
    : undefined;

  return (
    <div className="viewer" ref={wrapRef} style={{ height: props.height || 360 }}
      onPointerDown={(e) => {
        if (drag.current) return;
        if (props.editable && props.onSelect) props.onSelect(null);
        drag.current = { mode: 'pan', sx: e.clientX, sy: e.clientY, vx: view.x, vy: view.y };
        (e.currentTarget as Element).setPointerCapture(e.pointerId);
      }}
      onPointerMove={(e) => {
        const d = drag.current;
        if (!d) return;
        if (d.mode === 'pan') {
          const svg = svgRef.current!;
          const k = view.w / svg.clientWidth;
          setView((v) => ({ ...v, x: d.vx - (e.clientX - d.sx) * k, y: d.vy - (e.clientY - d.sy) * k }));
        } else if (props.onMove && d.i != null) {
          const p = toSvg(e.clientX, e.clientY);
          const nx = Math.round(d.ox! + (p.x - d.sx));
          const ny = props.kind === '1d' ? 0 : Math.round(d.oy! + (p.y - d.sy));
          props.onMove(d.i, nx, ny);
        }
      }}
      onPointerUp={() => { drag.current = null; }}
      onPointerCancel={() => { drag.current = null; }}
    >
      <PatternSvg {...props} svgRef={svgRef} viewBox={`${view.x} ${view.y} ${view.w} ${view.h}`} width="100%" height="100%" onPartDown={onPartDown} />
      <div className="viewer-tools">
        <IconButton label="Zoom in" onClick={() => zoom(1 / 1.3)}><IZoomIn /></IconButton>
        <IconButton label="Zoom out" onClick={() => zoom(1.3)}><IZoomOut /></IconButton>
        <IconButton label="Fit to view" onClick={fit}><IMax /></IconButton>
      </div>
    </div>
  );
}

/** Renders a pattern to PNG (base64) for reports, using the same SVG drawing as the screen. */
export async function patternToPng(props: DiagramProps, pixelWidth = 1800): Promise<{ png: string; width: number; height: number }> {
  const box = diagramBox(props.kind, props.pattern);
  const width = pixelWidth;
  const height = Math.max(120, Math.round((box.h / box.w) * width));
  const markup = renderToStaticMarkup(<PatternSvg {...props} width={width} height={height} forExport />);
  const svg = markup.includes('xmlns=') ? markup : markup.replace('<svg', '<svg xmlns="http://www.w3.org/2000/svg"');
  const url = URL.createObjectURL(new Blob([svg], { type: 'image/svg+xml' }));
  try {
    const img = new Image();
    await new Promise<void>((res, rej) => { img.onload = () => res(); img.onerror = () => rej(new Error('Diagram rendering failed')); img.src = url; });
    const canvas = document.createElement('canvas');
    canvas.width = width;
    canvas.height = height;
    const ctx = canvas.getContext('2d')!;
    ctx.fillStyle = '#ffffff';
    ctx.fillRect(0, 0, width, height);
    ctx.drawImage(img, 0, 0, width, height);
    const data = canvas.toDataURL('image/png');
    return { png: data.slice(data.indexOf(',') + 1), width, height };
  } finally {
    URL.revokeObjectURL(url);
  }
}

export type { Placement };
