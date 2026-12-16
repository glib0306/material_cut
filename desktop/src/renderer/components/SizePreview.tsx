import React from 'react';
import { useApp } from '../context';

/** Scaled outline of a sheet, bar or part with dimension labels. */
export function SizePreview(props: { kind: '1d' | '2d'; length: number; width: number | null | undefined; label?: string; color?: string }) {
  const u = useApp().units;
  const L = props.length || 1;
  const W = props.kind === '2d' ? props.width || 1 : Math.max(L * 0.06, 1);
  const maxW = 320, maxH = 170;
  const k = Math.min(maxW / L, maxH / W);
  const w = Math.max(4, L * k), h = Math.max(props.kind === '2d' ? 4 : 22, W * k);
  const fill = props.color || (props.kind === '2d' ? '#bfdbfe' : '#cbd5e1');
  return (
    <svg className="size-preview" viewBox={`0 0 ${w + 90} ${h + 60}`} width="100%" style={{ maxHeight: 240 }} role="img"
      aria-label={`${props.label || ''} ${props.kind === '2d' ? `${u.fmtLen(props.width)} by ${u.fmtLen(props.length)}` : u.fmtLen(props.length)} ${u.len}`}>
      <g transform="translate(70,30)">
        <rect x={0} y={0} width={w} height={h} fill={fill} stroke="#1e3a8a" strokeWidth={2} rx={2} />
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
