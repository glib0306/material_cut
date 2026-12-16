import type { AppSettings } from '../shared/model';
import { AREA_FACTORS, LENGTH_FACTORS, roundMm } from '../core/units';

export interface Units {
  len: string;
  area: string;
  fmtLen(mm: number | null | undefined, withUnit?: boolean): string;
  fmtLen1D(mm: number): string;
  fmtArea(mm2: number, withUnit?: boolean): string;
  fmtSize(kind: '1d' | '2d', length: number, width?: number | null): string;
  toInput(mm: number | null | undefined): string;
  parse(text: string): number;
}

const AREA_LABEL: Record<string, string> = { m2: 'm²', mm2: 'mm²', ft2: 'ft²' };

export function group(v: number, decimals: number): string {
  if (!Number.isFinite(v)) return '—';
  const s = v.toFixed(decimals);
  const [i, d] = s.split('.');
  return i.replace(/\B(?=(\d{3})+(?!\d))/g, ',') + (d !== undefined && Number(d) !== 0 ? '.' + d : '');
}

export function makeUnits(s: AppSettings): Units {
  const f = LENGTH_FACTORS[s.lengthUnit];
  const af = AREA_FACTORS[s.areaUnit];
  const dec = s.lengthUnit === 'mm' ? s.decimals : s.lengthUnit === 'cm' ? s.decimals + 1 : s.lengthUnit === 'm' ? s.decimals + 3 : s.decimals + 2;
  const u: Units = {
    len: s.lengthUnit,
    area: AREA_LABEL[s.areaUnit],
    fmtLen: (mm, withUnit = false) => (mm == null || !Number.isFinite(mm) ? '—' : group(mm / f, dec) + (withUnit ? ' ' + s.lengthUnit : '')),
    fmtLen1D: (mm) => (s.lengthUnit === 'mm' ? group(mm / 1000, 2) + ' m' : group(mm / f, dec) + ' ' + s.lengthUnit),
    fmtArea: (mm2, withUnit = true) => group(mm2 / af, s.areaUnit === 'mm2' ? 0 : 2) + (withUnit ? ' ' + AREA_LABEL[s.areaUnit] : ''),
    fmtSize: (kind, length, width) => (kind === '2d' ? `${u.fmtLen(width)} × ${u.fmtLen(length)}` : u.fmtLen(length)),
    toInput: (mm) => (mm == null ? '' : String(Number((mm / f).toFixed(dec)))),
    parse: (text) => {
      const t = String(text).trim().replace(/,/g, '');
      if (t === '') return NaN;
      const n = Number(t);
      return Number.isFinite(n) ? roundMm(n * f) : NaN;
    },
  };
  return u;
}
