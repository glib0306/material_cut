/**
 * 1D cutting stock (bars, profiles, pipes).
 * Algorithms: First Fit Decreasing, Best Fit Decreasing, and a sequential pattern heuristic that
 * builds each pattern with a bounded-knapsack dynamic programme and repeats it as often as demand allows.
 * All arithmetic uses integer units of 0.1 mm.
 */
import { Pattern, PartDemand, Plan, SolverSettings, StockItem } from './types';
import { buildPlan, layoutBar } from './layout';
import { cutGap } from './validateInput';
import { fromInt, toInt } from './units';

export interface Ctx1D {
  materialId: string;
  parts: PartDemand[];
  stock: StockItem[]; // only this material, any quantity
  settings: SolverSettings;
  rng: () => number;
  deadline: number;
}

interface Bar {
  t: number; // stock type index
  load: number; // sum(p + gap) over items
  items: number[]; // part type indexes
}

function gcd(a: number, b: number): number {
  a = Math.abs(a); b = Math.abs(b);
  while (b) { const t = a % b; a = b; b = t; }
  return a;
}

export class Solver1D {
  private P: number[]; // part lengths (int)
  private D: number[]; // demand
  private U: number[]; // usable stock length (int)
  private A: number[]; // availability
  private g: number;
  private remnantFirst: boolean[];

  constructor(private ctx: Ctx1D) {
    const s = ctx.settings;
    this.g = toInt(cutGap(s));
    this.P = ctx.parts.map((p) => toInt(p.length));
    this.D = ctx.parts.map((p) => p.quantity);
    this.U = ctx.stock.map((st) => toInt(st.length - 2 * s.trim));
    this.A = ctx.stock.map((st) => st.quantity);
    this.remnantFirst = ctx.stock.map((st) => !!st.isRemnant && s.preferRemnants);
  }

  lowerBound(): number | null {
    if (this.ctx.stock.length !== 1) return null;
    const cap = this.U[0] + this.g;
    let tot = 0;
    for (let i = 0; i < this.P.length; i++) tot += this.D[i] * (this.P[i] + this.g);
    return Math.ceil(tot / cap - 1e-9);
  }

  /** First/Best Fit Decreasing over individual pieces. `noise` > 0 perturbs the order. */
  fitDecreasing(best: boolean, openSmallest: boolean, noise: number): Plan {
    const items: number[] = [];
    for (let i = 0; i < this.P.length; i++) for (let k = 0; k < this.D[i]; k++) items.push(i);
    const key = items.map((i) => this.P[i] * (1 + (noise ? (this.ctx.rng() - 0.5) * noise : 0)));
    const order = items.map((_, k) => k).sort((a, b) => key[b] - key[a]);
    const avail = this.A.slice();
    const bars: Bar[] = [];
    for (const k of order) {
      const i = items[k];
      const p = this.P[i];
      let chosen = -1, bestRem = Infinity;
      for (let b = 0; b < bars.length; b++) {
        const rem = this.U[bars[b].t] - bars[b].load - p;
        if (rem >= 0) {
          if (!best) { chosen = b; break; }
          if (rem < bestRem) { bestRem = rem; chosen = b; }
        }
      }
      if (chosen < 0) {
        const t = this.chooseNewStock(p, avail, openSmallest);
        if (t < 0) continue; // unplaced -> reported as shortage
        avail[t]--;
        bars.push({ t, load: 0, items: [] });
        chosen = bars.length - 1;
      }
      const bar = bars[chosen];
      bar.items.push(i);
      bar.load += p + this.g;
    }
    this.downsize(bars);
    return this.toPlan(
      bars.map((b) => ({ t: b.t, items: b.items, repeat: 1 })),
      `${best ? 'Best' : 'First'} Fit Decreasing${openSmallest ? ' (small stock)' : ''}${noise ? ' randomised' : ''}`
    );
  }

  private chooseNewStock(p: number, avail: number[], smallest: boolean): number {
    let t = -1;
    // Remnant inventory first when preferred: the smallest remnant that holds the piece.
    for (let j = 0; j < this.U.length; j++)
      if (this.remnantFirst[j] && avail[j] > 0 && this.U[j] >= p && (t < 0 || this.U[j] < this.U[t])) t = j;
    if (t >= 0) return t;
    for (let j = 0; j < this.U.length; j++) {
      if (avail[j] <= 0 || this.U[j] < p) continue;
      if (t < 0 || (smallest ? this.U[j] < this.U[t] : this.U[j] > this.U[t])) t = j;
    }
    return t;
  }

  /** After packing, move each bar to the smallest stock size that still holds its content. */
  private downsize(bars: Bar[]) {
    if (this.U.length < 2) return;
    const avail = this.A.slice();
    for (const b of bars) avail[b.t]--;
    const order = bars.map((_, i) => i).sort((a, b) => bars[b].load - bars[a].load);
    for (const k of order) {
      const b = bars[k];
      const need = b.load - this.g;
      avail[b.t]++;
      let t = b.t;
      for (let j = 0; j < this.U.length; j++)
        if (avail[j] > 0 && this.U[j] >= need && this.U[j] < this.U[t]) t = j;
      b.t = t;
      avail[t]--;
    }
  }

  /**
   * Sequential heuristic: repeatedly pick the best single-bar pattern (bounded knapsack maximising
   * used length, values optionally perturbed) and apply it as many times as demand and stock allow.
   */
  sequentialPatterns(valueExp: number, noise: number): Plan | null {
    const D = this.D.slice();
    const avail = this.A.slice();
    const out: { t: number; items: number[]; repeat: number }[] = [];
    const vals = this.P.map((p) => Math.pow(p, valueExp) * (1 + (noise ? (this.ctx.rng() - 0.5) * noise : 0)));
    while (D.some((d) => d > 0)) {
      if (Date.now() > this.ctx.deadline && out.length > 0) return null; // out of time, discard partial
      let best: { t: number; counts: number[]; score: number } | null = null;
      for (let t = 0; t < this.U.length; t++) {
        if (avail[t] <= 0) continue;
        const counts = this.knapsack(this.U[t] + this.g, D, vals);
        if (!counts) continue;
        let used = 0;
        for (let i = 0; i < counts.length; i++) used += counts[i] * this.P[i];
        let score = used / this.U[t];
        if (this.remnantFirst[t]) score += 1; // consume remnants first
        if (!best || score > best.score + 1e-12) best = { t, counts, score };
      }
      if (!best) break; // nothing left fits any available stock -> shortages
      let r = avail[best.t];
      for (let i = 0; i < D.length; i++) if (best.counts[i] > 0) r = Math.min(r, Math.floor(D[i] / best.counts[i]));
      r = Math.max(1, r);
      const items: number[] = [];
      for (let i = 0; i < D.length; i++) {
        for (let k = 0; k < best.counts[i]; k++) items.push(i);
        D[i] -= best.counts[i] * r;
      }
      avail[best.t] -= r;
      out.push({ t: best.t, items, repeat: r });
    }
    return this.toPlan(out, `Pattern DP${valueExp !== 1 ? ' (large first)' : ''}${noise ? ' randomised' : ''}`);
  }

  /** Bounded knapsack over integer capacity; returns counts per part type or null if nothing fits. */
  private knapsack(capacity: number, D: number[], vals: number[]): number[] | null {
    const W = this.P.map((p) => p + this.g);
    const active: number[] = [];
    for (let i = 0; i < W.length; i++) if (D[i] > 0 && W[i] <= capacity) active.push(i);
    if (!active.length) return null;
    // Capacity can be floored to a multiple of the gcd of all weights.
    const G = active.reduce((a, i) => gcd(a, W[i]), W[active[0]]);
    const C = Math.floor(capacity / G);
    // Binary splitting of bounded counts into 0/1 items.
    const itType: number[] = [], itMul: number[] = [];
    for (const i of active) {
      let n = Math.min(D[i], Math.floor(capacity / W[i]));
      let m = 1;
      while (n > 0) {
        const take = Math.min(m, n);
        itType.push(i); itMul.push(take);
        n -= take; m *= 2;
      }
    }
    const K = itType.length;
    const best = new Float64Array(C + 1);
    const keep: Uint8Array[] = new Array(K);
    for (let k = 0; k < K; k++) {
      const w = (W[itType[k]] / G) * itMul[k];
      const v = vals[itType[k]] * itMul[k];
      const kp = new Uint8Array(C + 1);
      for (let c = C; c >= w; c--) {
        const cand = best[c - w] + v;
        if (cand > best[c] + 1e-9) { best[c] = cand; kp[c] = 1; }
      }
      keep[k] = kp;
    }
    let c = C;
    const counts = new Array(this.P.length).fill(0);
    for (let k = K - 1; k >= 0; k--) {
      if (keep[k][c]) {
        counts[itType[k]] += itMul[k];
        c -= (W[itType[k]] / G) * itMul[k];
      }
    }
    return counts.some((x) => x > 0) ? counts : null;
  }

  private toPlan(bars: { t: number; items: number[]; repeat: number }[], algorithm: string): Plan {
    const s = this.ctx.settings;
    const pats: Pattern[] = bars.map((b) => {
      const items = b.items.slice().sort((x, y) => this.P[y] - this.P[x] || x - y);
      const pat = layoutBar(
        this.ctx.stock[b.t],
        items.map((i) => this.ctx.parts[i].id),
        items.map((i) => fromInt(this.P[i])),
        s
      );
      pat.repeat = b.repeat;
      return pat;
    });
    return buildPlan('1d', this.ctx.materialId, algorithm, pats, this.ctx.parts, this.ctx.stock, s, this.lowerBound());
  }

  /** Generate candidate plans until the deadline. Deterministic variants first, then randomised ones. */
  *candidates(): Generator<Plan> {
    yield this.fitDecreasing(false, false, 0);
    yield this.fitDecreasing(true, false, 0);
    yield this.fitDecreasing(true, true, 0);
    const a = this.sequentialPatterns(1, 0);
    if (a) yield a;
    const b = this.sequentialPatterns(1.08, 0);
    if (b) yield b;
    let iter = 0;
    while (Date.now() < this.ctx.deadline && iter < 400) {
      iter++;
      if (iter % 3 === 0) yield this.fitDecreasing(iter % 2 === 0, false, 0.15);
      else {
        const p = this.sequentialPatterns(1 + this.ctx.rng() * 0.1, 0.06);
        if (p) yield p;
      }
    }
  }
}
