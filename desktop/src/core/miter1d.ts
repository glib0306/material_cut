/**
 * 1D cutting with mitred ends (frames, profiles, handrails).
 *
 * A mitred part is a trapezoid or parallelogram in the bar's height plane: the top and bottom edges have
 * different start and end points (see shapes.miterGeometry). Parts are packed along the bar so that every
 * cut's kerf misses the neighbouring part. When the facing ends of two neighbours are parallel the two parts
 * share one cut, which is why turning a part over ("flip", allowed when the part may rotate) saves material:
 * 45°/45° frame pieces alternate long-top / long-bottom and nest with a single cut between them.
 */
import { Cut, Material, Pattern, PartDemand, Placement, Plan, Remnant, SolverSettings, StockItem } from './types';
import { buildPlan } from './layout';
import { canRotate, cutGap } from './validateInput';
import { isRectShape, kerfAlong, MiterGeo, miterGeometry } from './shapes';
import { roundMm } from './units';

export interface MiterItem {
  part: PartDemand;
  flip: boolean;
}

interface BarEnd {
  topEnd: number; // absolute positions of the last part's right end
  botEnd: number;
  rightAngle: number;
  dR: number;
}

const EPS = 1e-6;

function ceil1(v: number) {
  return Math.ceil(v * 10 - 1e-6) / 10;
}

/** Separation along the bar needed on each edge between a part ending at `prev` and the next part. */
export function miterSeparation(kerf: number, prevRightAngle: number, nextLeftAngle: number): number {
  return Math.max(kerfAlong(kerf, prevRightAngle), kerfAlong(kerf, nextLeftAngle));
}

/** Position (extent start) of the next part, on the 0.1 mm grid. */
function nextX(prev: BarEnd | null, g: MiterGeo, kerf: number, trim: number): number {
  if (!prev) return trim;
  const sep = miterSeparation(kerf, prev.rightAngle, g.leftAngle);
  return ceil1(Math.max(prev.topEnd + sep - g.topStart, prev.botEnd + sep - g.botStart, trim));
}

/** True when the facing ends are parallel, so one cut separates the two parts. */
function sharedCut(prev: BarEnd, g: MiterGeo): boolean {
  return Math.abs(-prev.dR - g.dL) < EPS;
}

/**
 * Lay out one bar from an ordered list of parts. Returns null when they do not fit.
 * Cut records: x1 = position on the top edge, x2 = on the bottom edge, y1 = 0, y2 = 1 (straight cut: x1 = x2).
 */
export function layoutMiterBar(stock: StockItem, items: MiterItem[], s: SolverSettings, h: number): Pattern | null {
  const k = cutGap(s);
  const end = stock.length - s.trim;
  const placements: Placement[] = [];
  const cuts: Cut[] = [];
  let seq = 1;
  const cut = (top: number, bot: number) => cuts.push({ seq: seq++, x1: top, y1: 0, x2: bot, y2: 1 });
  if (s.trim > 0) cut(s.trim, s.trim);
  let prev: BarEnd | null = null;
  for (let n = 0; n < items.length; n++) {
    const it = items[n];
    const g = miterGeometry(it.part, h, it.flip);
    const X = nextX(prev, g, k, s.trim);
    if (X + g.extent > end + EPS) return null;
    if (!prev) {
      if (Math.abs(g.dL) > EPS) cut(X + g.topStart, X + g.botStart);
    } else if (!sharedCut(prev, g)) cut(X + g.topStart, X + g.botStart);
    placements.push({ partId: it.part.id, x: roundMm(X), y: 0, len: g.extent, wid: 0, rotated: false, flip: it.flip || undefined });
    const last = n === items.length - 1;
    const flushEnd = Math.abs(g.dR) < EPS && X + g.extent >= end - EPS;
    if (!(last && flushEnd)) cut(X + g.topEnd, X + g.botEnd);
    prev = { topEnd: X + g.topEnd, botEnd: X + g.botEnd, rightAngle: g.rightAngle, dR: g.dR };
  }
  const remnants: Remnant[] = [];
  let start = s.trim;
  if (prev) {
    const far = Math.max(prev.topEnd, prev.botEnd);
    start = far >= end - EPS ? end : ceil1(far + kerfAlong(k, prev.rightAngle));
  }
  if (start < end - EPS) {
    const len = roundMm(end - start);
    if (len > 0) remnants.push({ x: roundMm(start), y: 0, len, wid: 0, reusable: len >= s.minRemnant });
  }
  return {
    stockId: stock.id, stockLength: stock.length, stockWidth: 0, repeat: 1,
    placements, remnants, cuts, cutCount: cuts.length, cutCountEstimated: false, scrapByDifference: true,
  };
}

export interface CtxMiter {
  materialId: string;
  material: Material | undefined;
  parts: PartDemand[];
  stock: StockItem[];
  settings: SolverSettings;
  rng: () => number;
  deadline: number;
}

interface Bar {
  t: number;
  items: MiterItem[];
  end: BarEnd | null;
  far: number;
}

export class MiterSolver1D {
  private h: number;
  private k: number;
  private geo: MiterGeo[][]; // per part: [no flip, flip]
  private flipOk: boolean[];

  constructor(private ctx: CtxMiter) {
    this.h = (ctx.material && ctx.material.profileHeight) || 0;
    this.k = cutGap(ctx.settings);
    this.geo = ctx.parts.map((p) => [miterGeometry(p, this.h, false), miterGeometry(p, this.h, true)]);
    this.flipOk = ctx.parts.map((p) => !isRectShape(p.shape) && canRotate(p, ctx.material, ctx.settings));
  }

  private usableEnd(t: number) {
    return this.ctx.stock[t].length - this.ctx.settings.trim;
  }

  /** Try adding part i to the bar; returns the best flip and the new far end, or null. */
  private tryAdd(bar: Bar, i: number): { flip: boolean; far: number; end: BarEnd } | null {
    let best: { flip: boolean; far: number; end: BarEnd } | null = null;
    const end = this.usableEnd(bar.t);
    for (const flip of this.flipOk[i] ? [false, true] : [false]) {
      const g = this.geo[i][flip ? 1 : 0];
      const X = nextX(bar.end, g, this.k, this.ctx.settings.trim);
      if (X + g.extent > end + EPS) continue;
      const e: BarEnd = { topEnd: X + g.topEnd, botEnd: X + g.botEnd, rightAngle: g.rightAngle, dR: g.dR };
      // prefer the flip that ends earliest, then the one whose free end is square or easy to share
      const far = Math.max(e.topEnd, e.botEnd) + Math.abs(e.topEnd - e.botEnd) * 0.01;
      if (!best || far < best.far - EPS) best = { flip, far, end: e };
    }
    return best;
  }

  private openBar(i: number, avail: number[], smallest: boolean): Bar | null {
    let t = -1;
    const fits = (j: number) => {
      const bar: Bar = { t: j, items: [], end: null, far: 0 };
      return this.tryAdd(bar, i) != null;
    };
    const prefer = this.ctx.settings.preferRemnants;
    for (let j = 0; j < this.ctx.stock.length; j++)
      if (prefer && this.ctx.stock[j].isRemnant && avail[j] > 0 && fits(j) && (t < 0 || this.ctx.stock[j].length < this.ctx.stock[t].length)) t = j;
    if (t < 0)
      for (let j = 0; j < this.ctx.stock.length; j++) {
        if (avail[j] <= 0 || !fits(j)) continue;
        if (t < 0 || (smallest ? this.ctx.stock[j].length < this.ctx.stock[t].length : this.ctx.stock[j].length > this.ctx.stock[t].length)) t = j;
      }
    if (t < 0) return null;
    avail[t]--;
    return { t, items: [], end: null, far: 0 };
  }

  run(order: 'extent' | 'grouped', bestFit: boolean, noise: number, smallest = false): Plan {
    const units: number[] = [];
    this.ctx.parts.forEach((p, i) => { for (let q = 0; q < p.quantity; q++) units.push(i); });
    const ext = (i: number) => Math.min(this.geo[i][0].extent, this.geo[i][1].extent);
    const key = units.map((i) => (order === 'grouped' ? ext(i) * 1e3 + i : ext(i)) * (1 + (noise ? (this.ctx.rng() - 0.5) * noise : 0)));
    const seq = units.map((_, n) => n).sort((a, b) => key[b] - key[a] || a - b).map((n) => units[n]);
    const avail = this.ctx.stock.map((x) => x.quantity);
    const bars: Bar[] = [];
    for (const i of seq) {
      let chosen = -1;
      let pick: { flip: boolean; far: number; end: BarEnd } | null = null;
      let bestLeft = Infinity;
      for (let b = 0; b < bars.length; b++) {
        const r = this.tryAdd(bars[b], i);
        if (!r) continue;
        const left = this.usableEnd(bars[b].t) - r.far;
        if (!bestFit) { chosen = b; pick = r; break; }
        if (left < bestLeft) { bestLeft = left; chosen = b; pick = r; }
      }
      if (chosen < 0) {
        const bar = this.openBar(i, avail, smallest);
        if (!bar) continue; // reported as shortage
        bars.push(bar);
        chosen = bars.length - 1;
        pick = this.tryAdd(bar, i);
      }
      const bar = bars[chosen];
      bar.items.push({ part: this.ctx.parts[i], flip: pick!.flip });
      bar.end = pick!.end;
      bar.far = pick!.far;
    }
    const s = this.ctx.settings;
    const pats: Pattern[] = [];
    for (const b of bars) {
      // move the bar to the shortest available stock that still holds it
      let pat = layoutMiterBar(this.ctx.stock[b.t], b.items, s, this.h)!;
      for (let j = 0; j < this.ctx.stock.length; j++) {
        if (j === b.t || avail[j] <= 0 || this.ctx.stock[j].length >= this.ctx.stock[b.t].length) continue;
        const alt = layoutMiterBar(this.ctx.stock[j], b.items, s, this.h);
        if (alt && alt.stockLength < pat.stockLength) { avail[b.t]++; avail[j]--; b.t = j; pat = alt; }
      }
      pats.push(pat);
    }
    const name = `Mitre ${bestFit ? 'best' : 'first'} fit (${order}${smallest ? ', small stock' : ''}${noise ? ', randomised' : ''})`;
    return buildPlan('1d', this.ctx.materialId, name, pats, this.ctx.parts, this.ctx.stock, s, null, this.h);
  }

  *candidates(): Generator<Plan> {
    yield this.run('extent', false, 0);
    yield this.run('extent', true, 0);
    yield this.run('grouped', true, 0);
    yield this.run('extent', true, 0, true);
    let iter = 0;
    while (Date.now() < this.ctx.deadline && iter++ < 600) yield this.run(iter % 2 ? 'extent' : 'grouped', iter % 3 !== 0, 0.2);
  }
}
