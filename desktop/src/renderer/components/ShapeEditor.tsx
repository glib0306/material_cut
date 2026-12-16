import React, { useRef, useState } from 'react';
import type { Units } from '../units';
import { Button, Field, NumInput } from './ui';
import {
  describeShape, isRectShape, miterGeometry, polygonArea, SHAPE_LABELS, shapeArea, shapePolygon, shapeProblems, ShapeSpec, ShapeType, SHAPES_2D,
} from '../../core/shapes';
import { parseDxfOutline } from '../../core/dxf';

/** Default parameters for a newly chosen shape, scaled to the part's size. */
export function defaultShape(type: ShapeType, L: number, W: number): ShapeSpec {
  const r = (v: number) => Math.round(v * 10) / 10;
  switch (type) {
    case 'triangle': return { type, apex: 0.5 };
    case 'trapezoid': return { type, top: r(L / 2), offset: r(L / 4) };
    case 'parallelogram': return { type, offset: r(L / 4) };
    case 'polygon': return { type, sides: 6 };
    case 'arch': return { type, rise: r(Math.min(L / 2, W)) };
    case 'lshape': return { type, cutLength: r(L / 2), cutWidth: r(W / 2) };
    case 'custom': return { type, points: [[0, 0], [L, 0], [L, W], [0, W]] };
    case 'miter': return { type, left: 45, right: 45 };
    case 'circle': return { type };
    case 'ellipse': return { type };
    default: return { type: 'rect' };
  }
}

const PRESETS_1D: Array<{ label: string; shape: ShapeSpec }> = [
  { label: 'Square ends', shape: { type: 'rect' } },
  { label: 'Frame 45° / 45°', shape: { type: 'miter', left: 45, right: 45 } },
  { label: '45° / square', shape: { type: 'miter', left: 45, right: 90 } },
  { label: 'Parallel 45°', shape: { type: 'miter', left: 45, right: 135 } },
];

/** Small icon of a shape type for the picker. */
function Thumb(props: { shape: ShapeSpec }) {
  const pts = shapePolygon(props.shape, 40, 28);
  return (
    <svg width={44} height={32} viewBox="-2 -2 44 32" aria-hidden>
      <polygon points={pts.map((p) => p.join(',')).join(' ')} fill="#bfdbfe" stroke="#1e3a8a" strokeWidth={1.5} />
    </svg>
  );
}

/** Pick and parametrise the outline (2D) or end cuts (1D) of a part. */
export function ShapeEditor(props: {
  kind: '1d' | '2d';
  length: number | null;
  width: number | null;
  shape: ShapeSpec | null;
  u: Units;
  profileHeight?: number | null;
  onChange: (s: ShapeSpec | null) => void;
  /** DXF import sets the size too. */
  onSize: (length: number, width: number) => void;
  onMessage: (text: string, kind?: 'ok' | 'err') => void;
}) {
  const { u } = props;
  const L = props.length || 0, W = props.width || 0;
  const s: ShapeSpec = props.shape || { type: 'rect' };
  const file = useRef<HTMLInputElement>(null);
  const [pointsText, setPointsText] = useState<string | null>(null);
  const len = (v: number | null | undefined, on: (x: number) => void, label: string, hint?: string) => (
    <Field label={label} hint={hint}>
      <NumInput value={v} onChange={on} format={u.toInput} parse={u.parse} unit={u.len} />
    </Field>
  );

  if (props.kind === '1d') {
    const m = s.type === 'miter' ? s : null;
    const geo = m && props.profileHeight && L > 0 ? miterGeometry({ id: '', name: '', materialId: '', kind: '1d', length: L, quantity: 1, shape: m }, props.profileHeight, false) : null;
    return (
      <div className="shape-editor">
        <div className="shape-presets">
          {PRESETS_1D.map((p) => (
            <button key={p.label} type="button" className={`chip ${JSON.stringify(p.shape) === JSON.stringify(isRectShape(s) ? { type: 'rect' } : s) ? 'active' : ''}`}
              onClick={() => props.onChange(isRectShape(p.shape) ? null : p.shape)}>{p.label}</button>
          ))}
        </div>
        {m && (
          <div className="form">
            <Field label="Left end angle" hint="90° = square. Below 90° the top edge is longer at this end, above 90° the bottom edge.">
              <NumInput value={m.left} onChange={(v) => props.onChange({ ...m, left: v })} unit="°" />
            </Field>
            <Field label="Right end angle">
              <NumInput value={m.right} onChange={(v) => props.onChange({ ...m, right: v })} unit="°" />
            </Field>
            {!props.profileHeight && <p className="alert warn field-wide">Set the material's profile height (Materials page) so mitres can be laid out.</p>}
            {geo && <p className="muted field-wide">Length is the long point. Short edge {u.fmtLen(Math.min(geo.topEnd - geo.topStart, geo.botEnd - geo.botStart), true)}; takes {u.fmtLen(geo.extent, true)} of the bar before nesting.</p>}
          </div>
        )}
      </div>
    );
  }

  const probs = L > 0 && W > 0 ? shapeProblems(s, '2d', L, W) : [];
  const importDxf = async (f: File) => {
    try {
      const text = await f.text();
      const out = parseDxfOutline(text);
      props.onSize(out.length, out.width);
      props.onChange(out.shape);
      setPointsText(null);
      props.onMessage(`Outline imported: ${u.fmtLen(out.width)} × ${u.fmtLen(out.length)} ${u.len}, ${out.shape.type === 'custom' ? out.shape.points.length : 0} points.${out.notes.length ? ' ' + out.notes.join(' ') : ''}`);
    } catch (e) {
      props.onMessage((e as Error).message, 'err');
    }
  };

  return (
    <div className="shape-editor">
      <div className="shape-grid" role="radiogroup" aria-label="Part shape">
        {SHAPES_2D.map((t) => (
          <button key={t} type="button" role="radio" aria-checked={s.type === t} className={`shape-btn ${s.type === t ? 'active' : ''}`}
            title={SHAPE_LABELS[t]}
            onClick={() => { setPointsText(null); props.onChange(t === 'rect' ? null : defaultShape(t, L || 1000, W || 600)); }}>
            <Thumb shape={defaultShape(t, 40, 28)} />
            <span>{SHAPE_LABELS[t]}</span>
          </button>
        ))}
      </div>
      <div className="form">
        {s.type === 'triangle' && <>
          {len(s.apex * L, (v) => props.onChange({ ...s, apex: L > 0 ? Math.max(0, Math.min(1, v / L)) : 0.5 }), 'Apex from left edge', 'Base along the bottom. 0 or the full length = right triangle.')}
          <div className="row gap field-wide">
            <Button small onClick={() => props.onChange({ ...s, apex: 0 })}>Right angle left</Button>
            <Button small onClick={() => props.onChange({ ...s, apex: 0.5 })}>Isosceles</Button>
            <Button small onClick={() => props.onChange({ ...s, apex: 1 })}>Right angle right</Button>
          </div>
        </>}
        {s.type === 'trapezoid' && <>
          {len(s.top, (v) => props.onChange({ ...s, top: v }), 'Top edge length', 'Bottom edge = part length.')}
          {len(s.offset, (v) => props.onChange({ ...s, offset: v }), 'Top edge starts at')}
          <div className="row gap field-wide">
            <Button small onClick={() => props.onChange({ ...s, offset: Math.round(((L - s.top) / 2) * 10) / 10 })}>Centre the top edge</Button>
          </div>
        </>}
        {s.type === 'parallelogram' && len(s.offset, (v) => props.onChange({ ...s, offset: v }), 'Slant offset', 'Horizontal shift of the top edge.')}
        {s.type === 'polygon' && (
          <Field label="Number of sides"><NumInput value={s.sides} onChange={(v) => props.onChange({ ...s, sides: Math.round(v) })} /></Field>
        )}
        {s.type === 'arch' && <>
          {len(s.rise, (v) => props.onChange({ ...s, rise: v }), 'Arch height (rise)', 'Half the length = semicircular top.')}
          <div className="row gap field-wide"><Button small onClick={() => props.onChange({ ...s, rise: Math.min(L / 2, W) })}>Semicircle</Button></div>
        </>}
        {s.type === 'lshape' && <>
          {len(s.cutLength, (v) => props.onChange({ ...s, cutLength: v }), 'Notch length', 'The notch is cut from the top-right corner.')}
          {len(s.cutWidth, (v) => props.onChange({ ...s, cutWidth: v }), 'Notch width')}
        </>}
        {(s.type === 'circle' || s.type === 'ellipse') && (
          <p className="muted field-wide">{s.type === 'circle' ? 'Diameter = length; set the width to the same value.' : 'The ellipse fills the length × width box.'}</p>
        )}
        {s.type === 'custom' && (
          <Field label={`Outline points (x, y in ${u.len}, one per line)`} wide hint="Y is measured downwards from the top edge. The outline is fitted to the length × width.">
            <textarea className="mono" rows={6}
              value={pointsText ?? s.points.map((p) => `${u.toInput(p[0])}, ${u.toInput(p[1])}`).join('\n')}
              onChange={(e) => {
                setPointsText(e.target.value);
                const pts = e.target.value.split(/\r?\n/).map((l) => l.trim()).filter(Boolean).map((l) => l.split(/[,;\s]+/).map((x) => u.parse(x)));
                if (pts.length >= 3 && pts.every((p) => p.length >= 2 && Number.isFinite(p[0]) && Number.isFinite(p[1])))
                  props.onChange({ type: 'custom', points: pts.map((p) => [p[0], p[1]] as [number, number]) });
              }} />
          </Field>
        )}
        <div className="row gap field-wide">
          <input ref={file} type="file" accept=".dxf" style={{ display: 'none' }} onChange={(e) => { const f = e.target.files && e.target.files[0]; if (f) importDxf(f); e.target.value = ''; }} />
          <Button small onClick={() => file.current && file.current.click()}>Import outline from DXF…</Button>
          {s.type === 'custom' && L > 0 && W > 0 && (
            <Button small onClick={() => {
              const xs = s.points.map((p) => p[0]), ys = s.points.map((p) => p[1]);
              props.onSize(Math.round((Math.max(...xs) - Math.min(...xs)) * 10) / 10, Math.round((Math.max(...ys) - Math.min(...ys)) * 10) / 10);
            }}>Set size from points</Button>
          )}
        </div>
        {probs.length > 0 && <div className="alert warn field-wide">{probs.map((p, i) => <div key={i}>{p}</div>)}</div>}
        {!isRectShape(s) && L > 0 && W > 0 && probs.length === 0 && (
          <p className="muted field-wide">
            {describeShape(s, L, W)} · area {u.fmtArea(shapeArea(s, L, W))} ({Math.round((shapeArea(s, L, W) / (L * W)) * 100)}% of its {u.fmtLen(W)} × {u.fmtLen(L)} box).
            {' '}Saw and glass cut it from a rectangular blank; choose CNC on the Optimize page to nest true outlines.
          </p>
        )}
      </div>
    </div>
  );
}

/** Scaled drawing of a part's outline (2D) or a mitred bar (1D) with dimension labels. */
export function ShapePreview(props: { kind: '1d' | '2d'; length: number; width: number | null | undefined; shape: ShapeSpec | null | undefined; profileHeight?: number | null; label?: string; color?: string; u: Units }) {
  const { u } = props;
  const L = props.length || 1;
  const s = props.shape || { type: 'rect' };
  const H1 = props.kind === '1d' ? (props.profileHeight && props.profileHeight > 0 ? props.profileHeight : Math.max(L * 0.06, 1)) : 0;
  const W = props.kind === '2d' ? props.width || 1 : H1;
  const maxW = 320, maxH = 170;
  const k = Math.min(maxW / L, maxH / W);
  const w = Math.max(4, L * k), h = Math.max(props.kind === '2d' ? 4 : 22, W * k);
  const ky = h / W;
  let pts: Array<[number, number]>;
  if (props.kind === '1d') {
    const g = !isRectShape(s) && props.profileHeight
      ? miterGeometry({ id: '', name: '', materialId: '', kind: '1d', length: L, quantity: 1, shape: s }, props.profileHeight, false)
      : null;
    const kx = w / (g ? g.extent : L);
    pts = g
      ? [[g.topStart * kx, 0], [g.topEnd * kx, 0], [g.botEnd * kx, h], [g.botStart * kx, h]]
      : [[0, 0], [w, 0], [w, h], [0, h]];
  } else pts = shapePolygon(s, L, W).map((p) => [p[0] * k, p[1] * ky] as [number, number]);
  const fill = props.color || (props.kind === '2d' ? '#bfdbfe' : '#cbd5e1');
  const ok = pts.length >= 3 && polygonArea(pts) > 0;
  return (
    <svg className="size-preview" viewBox={`0 0 ${w + 90} ${h + 60}`} width="100%" style={{ maxHeight: 240 }} role="img"
      aria-label={`${props.label || ''} ${describeShape(s, L, props.width)} ${props.kind === '2d' ? `${u.fmtLen(props.width)} by ${u.fmtLen(props.length)}` : u.fmtLen(props.length)} ${u.len}`}>
      <g transform="translate(70,30)">
        {!isRectShape(s) && <rect x={0} y={0} width={w} height={h} fill="none" stroke="#94a3b8" strokeDasharray="4 3" />}
        {ok && <polygon points={pts.map((p) => p.join(',')).join(' ')} fill={fill} stroke="#1e3a8a" strokeWidth={2} strokeLinejoin="round" />}
        {props.label && h > 24 && <text x={w / 2} y={h / 2 + 5} textAnchor="middle" fontSize={14} fontWeight={700} fill="#0f172a">{props.label}</text>}
        <line x1={0} y1={-14} x2={w} y2={-14} stroke="#0f172a" markerStart="url(#a1)" markerEnd="url(#a2)" />
        <text x={w / 2} y={-19} textAnchor="middle" fontSize={13} fontWeight={600}>{u.fmtLen(props.length, true)}</text>
        {props.kind === '2d' && <>
          <line x1={-14} y1={0} x2={-14} y2={h} stroke="#0f172a" markerStart="url(#a1)" markerEnd="url(#a2)" />
          <text x={-20} y={h / 2} textAnchor="end" dominantBaseline="central" fontSize={13} fontWeight={600}>{u.fmtLen(props.width)}</text>
          <text x={-20} y={h / 2 + 15} textAnchor="end" dominantBaseline="central" fontSize={11} fill="#475569">{u.len}</text>
        </>}
      </g>
      <defs>
        <marker id="a1" markerWidth="8" markerHeight="8" refX="0" refY="4" orient="auto"><path d="M8,0 L0,4 L8,8" fill="none" stroke="#0f172a" /></marker>
        <marker id="a2" markerWidth="8" markerHeight="8" refX="8" refY="4" orient="auto"><path d="M0,0 L8,4 L0,8" fill="none" stroke="#0f172a" /></marker>
      </defs>
    </svg>
  );
}
