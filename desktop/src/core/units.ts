/** Canonical unit handling: millimetres stored with a fixed precision of 0.1 mm. */

export const PRECISION_DECIMALS = 1;
export const SCALE = 10; // 1 internal integer unit = 0.1 mm
/** Numerical tolerance used by the validator when comparing lengths (mm) and areas (mm^2). */
export const EPS_LEN = 1e-6;
export const EPS_AREA = 1e-3;

export function roundMm(v: number): number {
  return Math.round(v * SCALE) / SCALE;
}

export function toInt(v: number): number {
  return Math.round(v * SCALE);
}

export function fromInt(v: number): number {
  return v / SCALE;
}

export type LengthUnit = 'mm' | 'cm' | 'm' | 'in';
export type AreaUnit = 'mm2' | 'm2' | 'ft2';

export const LENGTH_FACTORS: Record<LengthUnit, number> = { mm: 1, cm: 10, m: 1000, in: 25.4 };
export const AREA_FACTORS: Record<AreaUnit, number> = { mm2: 1, m2: 1e6, ft2: 92903.04 };

/** Convert a value entered in `unit` to canonical mm, rounded to 0.1 mm. */
export function lengthToMm(v: number, unit: LengthUnit): number {
  return roundMm(v * LENGTH_FACTORS[unit]);
}

export function mmToLength(mm: number, unit: LengthUnit): number {
  return mm / LENGTH_FACTORS[unit];
}

export function mm2ToArea(mm2: number, unit: AreaUnit): number {
  return mm2 / AREA_FACTORS[unit];
}

export function formatNumber(v: number, decimals: number): string {
  const s = v.toFixed(decimals);
  const [i, d] = s.split('.');
  const withSep = i.replace(/\B(?=(\d{3})+(?!\d))/g, ',');
  return d !== undefined ? withSep + '.' + d : withSep;
}

/** Small deterministic PRNG (mulberry32) so searches are reproducible from a seed. */
export function makeRng(seed: number): () => number {
  let a = seed >>> 0;
  return function () {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}
