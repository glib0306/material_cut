/**
 * 2D rectangular cutting (sheets, panels, glass).
 *
 * Kerf model: every part and the usable sheet are inflated by one cut width g. A part placed at
 * (x, y) with inflated size (l+g, w+g) owns the cut on its high X and high Y sides. This allows
 * parts flush with the sheet edge without a cut and keeps exactly one kerf between neighbours.
 *
 * Packers:
 *  - Guillotine: disjoint free rectangles split edge-to-edge; produces a valid cut sequence.
 *    Required for glass (score and snap) and when the user selects guillotine cutting.
 *  - MaxRects: maximal free rectangles; denser but not guaranteed guillotine; cut count estimated.
 *
 * All arithmetic is in integer units of 0.1 mm.
 */
import { Cut, Material, Pattern, PartDemand, Placement, Plan, Remnant, SolverSettings, StockItem } from './types';
import { buildPlan, mergeSegments } from './layout';
import { canRotate, cutGap } from './validateInput';
import { fromInt, toInt } from './units';

export interface Rect { x: number; y: number; w: number; h: number }
interface Placed { i: number; x: number; y: number; w: number; h: number; rot: boolean }
interface ICut { x1: number; y1: number; x2: number; y2: number }

type FitHeur = 'BAF' | 'BSSF' | 'BLSF' | 'BL';
type SplitRule = 'SLAS' | 'LLAS' | 'MINAS' | 'MAXAS' | 'SAS' | 'LAS';
type OrderKey = 'area' | 'long' | 'short' | 'perim' | 'len' | 'wid';

interface Packer {
  /** Best placement score for an item, or null if it doesn't fit. Lower is better. */
  find(w: number, h: number, canRot: boolean): { r: number; rot: boolean; s1: number; s2: number } | null;
  place(i: number, w: number, h: number, found: { r: number; rot: boolean }): void;
  placed: Placed[];
  freeRects(): Rect[]; // disjoint free rectangles (for remnant reporting)
  cuts: ICut[] | null; // null when no physical sequence is available
}

function score(fr: Rect, w: number, h: number, heur: FitHeur): [number, number] {
  const lw = fr.w - w, lh = fr.h - h;
  switch (heur) {
    case 'BAF': return [fr.w * fr.h - w * h, Math.min(lw, lh)];
    case 'BSSF': return [Math.min(lw, lh), Math.max(lw, lh)];
    case 'BLSF': return [Math.max(lw, lh), Math.min(lw, lh)];
    case 'BL': return [fr.y + h, fr.x];
  }
}

function better(a1: number, a2: number, b1: number, b2: number) {
  return a1 < b1 || (a1 === b1 && a2 < b2);
}

class GuillotinePacker implements Packer {
  free: Rect[];
  placed: Placed[] = [];
  cuts: ICut[] = [];
  constructor(L: number, W: number, private g: number, private heur: FitHeur, private split: SplitRule) {
    this.free = [{ x: 0, y: 0, w: L, h: W }];
  }
  find(w: number, h: number, canRot: boolean) {
    let best: { r: number; rot: boolean; s1: number; s2: number } | null = null;
    for (let r = 0; r < this.free.length; r++) {
      const fr = this.free[r];
      if (w <= fr.w && h <= fr.h) {
        const [s1, s2] = score(fr, w, h, this.heur);
        if (!best || better(s1, s2, best.s1, best.s2)) best = { r, rot: false, s1, s2 };
      }
      if (canRot && w !== h && h <= fr.w && w <= fr.h) {
        const [s1, s2] = score(fr, h, w, this.heur);
        if (!best || better(s1, s2, best.s1, best.s2)) best = { r, rot: true, s1, s2 };
      }
    }
    return best;
  }
  place(i: number, w0: number, h0: number, f: { r: number; rot: boolean }) {
    const w = f.rot ? h0 : w0, h = f.rot ? w0 : h0;
    const fr = this.free[f.r];
    this.free.splice(f.r, 1);
    this.placed.push({ i, x: fr.x, y: fr.y, w, h, rot: f.rot });
    const lw = fr.w - w, lh = fr.h - h;
    let horiz: boolean;
    switch (this.split) {
      case 'SLAS': horiz = lw <= lh; break;
      case 'LLAS': horiz = lw > lh; break;
      case 'SAS': horiz = fr.w <= fr.h; break;
      case 'LAS': horiz = fr.w > fr.h; break;
      case 'MINAS': horiz = Math.min(lw * h, fr.w * lh) < Math.min(lw * fr.h, w * lh); break;
      case 'MAXAS': default: horiz = Math.min(lw * h, fr.w * lh) >= Math.min(lw * fr.h, w * lh); break;
    }
    const g = this.g;
    let right: Rect, top: Rect;
    if (horiz) {
      // First cut across the whole free rectangle along Y = y + h, then split the strip at X = x + w.
      if (lh > 0) this.cuts.push({ x1: fr.x, y1: fr.y + h - g, x2: fr.x + fr.w - g, y2: fr.y + h - g });
      if (lw > 0) this.cuts.push({ x1: fr.x + w - g, y1: fr.y, x2: fr.x + w - g, y2: fr.y + h - g });
      right = { x: fr.x + w, y: fr.y, w: lw, h };
      top = { x: fr.x, y: fr.y + h, w: fr.w, h: lh };
    } else {
      if (lw > 0) this.cuts.push({ x1: fr.x + w - g, y1: fr.y, x2: fr.x + w - g, y2: fr.y + fr.h - g });
      if (lh > 0) this.cuts.push({ x1: fr.x, y1: fr.y + h - g, x2: fr.x + w - g, y2: fr.y + h - g });
      right = { x: fr.x + w, y: fr.y, w: lw, h: fr.h };
      top = { x: fr.x, y: fr.y + h, w, h: lh };
    }
    // A free piece must be wider than one kerf to hold anything real.
    if (right.w > g && right.h > g) this.free.push(right);
    if (top.w > g && top.h > g) this.free.push(top);
  }
  freeRects() { return this.free.slice(); }
}

class MaxRectsPacker implements Packer {
  free: Rect[];
  placed: Placed[] = [];
  cuts = null;
  constructor(L: number, W: number, private heur: FitHeur) {
    this.free = [{ x: 0, y: 0, w: L, h: W }];
  }
  find(w: number, h: number, canRot: boolean) {
    let best: { r: number; rot: boolean; s1: number; s2: number } | null = null;
    for (let r = 0; r < this.free.length; r++) {
      const fr = this.free[r];
      if (w <= fr.w && h <= fr.h) {
        const [s1, s2] = score(fr, w, h, this.heur);
        if (!best || better(s1, s2, best.s1, best.s2)) best = { r, rot: false, s1, s2 };
      }
      if (canRot && w !== h && h <= fr.w && w <= fr.h) {
        const [s1, s2] = score(fr, h, w, this.heur);
        if (!best || better(s1, s2, best.s1, best.s2)) best = { r, rot: true, s1, s2 };
      }
    }
    return best;
  }
  place(i: number, w0: number, h0: number, f: { r: number; rot: boolean }) {
    const w = f.rot ? h0 : w0, h = f.rot ? w0 : h0;
    const fr = this.free[f.r];
    const used: Rect = { x: fr.x, y: fr.y, w, h };
    this.placed.push({ i, x: used.x, y: used.y, w, h, rot: f.rot });
    this.free = subtractAll(this.free, used);
  }
  freeRects() {
    return disjointCover(this.free);
  }
}

/** Turn overlapping maximal rectangles into a disjoint cover, largest pieces first. */
export function disjointCover(free: Rect[]): Rect[] {
  let rest = free.slice();
  const out: Rect[] = [];
  let guard = 0;
  while (rest.length && guard++ < 10000) {
    let bi = 0;
    for (let k = 1; k < rest.length; k++) if (rest[k].w * rest[k].h > rest[bi].w * rest[bi].h) bi = k;
    const r = rest[bi];
    out.push(r);
    rest.splice(bi, 1);
    rest = subtractAll(rest, r);
  }
  return out;
}

function intersects(a: Rect, b: Rect) {
  return a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h;
}

/** Remove `used` from every rectangle in the list, keeping maximal pieces and pruning contained ones. */
export function subtractAll(list: Rect[], used: Rect): Rect[] {
  const out: Rect[] = [];
  for (const fr of list) {
    if (!intersects(fr, used)) { out.push(fr); continue; }
    if (used.x > fr.x) out.push({ x: fr.x, y: fr.y, w: used.x - fr.x, h: fr.h });
    if (used.x + used.w < fr.x + fr.w) out.push({ x: used.x + used.w, y: fr.y, w: fr.x + fr.w - used.x - used.w, h: fr.h });
    if (used.y > fr.y) out.push({ x: fr.x, y: fr.y, w: fr.w, h: used.y - fr.y });
    if (used.y + used.h < fr.y + fr.h) out.push({ x: fr.x, y: used.y + used.h, w: fr.w, h: fr.y + fr.h - used.y - used.h });
  }
  // prune rectangles contained in another
  const keep: Rect[] = [];
  for (let i = 0; i < out.length; i++) {
    const a = out[i];
    let contained = false;
    for (let j = 0; j < out.length && !contained; j++) {
      if (i === j) continue;
      const b = out[j];
      if (a.x >= b.x && a.y >= b.y && a.x + a.w <= b.x + b.w && a.y + a.h <= b.y + b.h) {
        // identical rectangles: keep the first only
        if (a.x === b.x && a.y === b.y && a.w === b.w && a.h === b.h) contained = j < i;
        else contained = true;
      }
    }
    if (!contained) keep.push(a);
  }
  return keep;
}

export interface Ctx2D {
  materialId: string;
  material: Material | undefined;
  parts: PartDemand[];
  stock: StockItem[];
  settings: SolverSettings;
  rng: () => number;
  deadline: number;
}

export interface Variant {
  packer: 'guillotine' | 'maxrects';
  heur: FitHeur;
  split?: SplitRule;
  order: OrderKey | 'global';
  noise: number;
  /** Sheet-by-sheet best fill: each new sheet is packed with every listed variant and the fullest kept. */
  bestOf?: Variant[];
}

export class Solver2D {
  private L: number[]; // inflated usable length per stock type
  private W: number[];
  private A: number[];
  private pl: number[]; // inflated part sizes
  private pw: number[];
  private rot: boolean[];
  private g: number;
  private tr: number;
  private guillotineOnly: boolean;
  private remnantFirst: boolean[];

  constructor(private ctx: Ctx2D) {
    const s = ctx.settings;
    this.g = toInt(cutGap(s));
    this.tr = toInt(s.trim);
    this.L = ctx.stock.map((st) => toInt(st.length) - 2 * this.tr + this.g);
    this.W = ctx.stock.map((st) => toInt(st.width || 0) - 2 * this.tr + this.g);
    this.A = ctx.stock.map((st) => st.quantity);
    this.pl = ctx.parts.map((p) => toInt(p.length) + this.g);
    this.pw = ctx.parts.map((p) => toInt(p.width || 0) + this.g);
    this.rot = ctx.parts.map((p) => canRotate(p, ctx.material, s));
    this.guillotineOnly = (s.guillotine && s.cuttingMethod !== 'cnc') || s.cuttingMethod === 'glass';
    this.remnantFirst = ctx.stock.map((st) => !!st.isRemnant && s.preferRemnants);
  }

  lowerBound(): number | null {
    if (this.ctx.stock.length !== 1) return null;
    let tot = 0;
    for (let i = 0; i < this.pl.length; i++) tot += this.ctx.parts[i].quantity * this.pl[i] * this.pw[i];
    return Math.ceil(tot / (this.L[0] * this.W[0]) - 1e-9);
  }

  private makePacker(t: number, v: Variant): Packer {
    return v.packer === 'guillotine'
      ? new GuillotinePacker(this.L[t], this.W[t], this.g, v.heur, v.split || 'SLAS')
      : new MaxRectsPacker(this.L[t], this.W[t], v.heur);
  }

  private orderTypes(key: OrderKey, noise: number): number[] {
    const k = (i: number) => {
      const a = this.pl[i], b = this.pw[i];
      let v: number;
      switch (key) {
        case 'area': v = a * b; break;
        case 'long': v = Math.max(a, b) * 1e6 + Math.min(a, b); break;
        case 'short': v = Math.min(a, b) * 1e6 + Math.max(a, b); break;
        case 'perim': v = a + b; break;
        case 'len': v = a * 1e6 + b; break;
        case 'wid': default: v = b * 1e6 + a; break;
      }
      return v * (1 + (noise ? (this.ctx.rng() - 0.5) * noise : 0));
    };
    const keys = this.pl.map((_, i) => k(i));
    return this.pl.map((_, i) => i).sort((x, y) => keys[y] - keys[x] || x - y);
  }

  /** Fill one sheet of stock type t from remaining demand D (mutates a copy). */
  private fillSheet(t: number, D: number[], v: Variant, typeOrder: number[]): Packer {
    const pk = this.makePacker(t, v);
    const left = D.slice();
    const failed = new Array(D.length).fill(false);
    if (v.order === 'global') {
      for (;;) {
        let bi = -1, bf: { r: number; rot: boolean; s1: number; s2: number } | null = null;
        for (const i of typeOrder) {
          if (left[i] <= 0 || failed[i]) continue;
          const f = pk.find(this.pl[i], this.pw[i], this.rot[i]);
          if (!f) { failed[i] = true; continue; }
          if (!bf || better(f.s1, f.s2, bf.s1, bf.s2)) { bf = f; bi = i; }
        }
        if (!bf) break;
        pk.place(bi, this.pl[bi], this.pw[bi], bf);
        left[bi]--;
      }
    } else {
      for (const i of typeOrder) {
        while (left[i] > 0 && !failed[i]) {
          const f = pk.find(this.pl[i], this.pw[i], this.rot[i]);
          if (!f) { failed[i] = true; break; }
          pk.place(i, this.pl[i], this.pw[i], f);
          left[i]--;
        }
      }
    }
    return pk;
  }

  /** Pack all demand with one variant. Returns null if the deadline passes (unless `force`). */
  run(v: Variant, force = false): Plan | null {
    const D = this.ctx.parts.map((p) => p.quantity);
    const avail = this.A.slice();
    const subs = v.bestOf && v.bestOf.length ? v.bestOf : [v];
    const fixedOrders = subs.map((sv) => this.orderTypes(sv.order === 'global' ? 'area' : sv.order, sv.noise));
    const sheets: { t: number; pk: Packer }[] = [];
    while (D.some((d) => d > 0)) {
      if (!force && Date.now() > this.ctx.deadline && sheets.length > 0) return null;
      let best: { t: number; pk: Packer; score: number } | null = null;
      for (let t = 0; t < this.L.length; t++) {
        if (avail[t] <= 0) continue;
        for (let k = 0; k < subs.length; k++) {
          const sv = subs[k];
          // With noise, the part order is re-drawn for every sheet to diversify the search.
          const order = sv.noise ? this.orderTypes(sv.order === 'global' ? 'area' : sv.order, sv.noise) : fixedOrders[k];
          const pk = this.fillSheet(t, D, sv, order);
          if (!pk.placed.length) continue;
          let area = 0;
          for (const p of pk.placed) area += p.w * p.h;
          let sc = area / (this.L[t] * this.W[t]);
          if (this.remnantFirst[t]) sc += 1;
          if (!best || sc > best.score + 1e-12) best = { t, pk, score: sc };
        }
      }
      if (!best) break; // nothing else fits the remaining stock -> shortages
      for (const p of best.pk.placed) D[p.i]--;
      avail[best.t]--;
      sheets.push({ t: best.t, pk: best.pk });
    }
    const pats = sheets.map((sh) => this.toPattern(sh.t, sh.pk));
    return buildPlan('2d', this.ctx.materialId, variantName(v), pats, this.ctx.parts, this.ctx.stock, this.ctx.settings, this.lowerBound());
  }

  /** Rebuild remnants and the cut estimate for a manually edited layout (FR-15). Geometry is checked by verifyPlan. */
  rebuildPattern(t: number, placements: Placement[]): Pattern {
    const pk = new MaxRectsPacker(this.L[t], this.W[t], 'BAF');
    for (const pl of placements) {
      const i = this.ctx.parts.findIndex((p) => p.id === pl.partId);
      if (i < 0) throw new Error(`Unknown part ${pl.partId}`);
      const r = { x: toInt(pl.x) - this.tr, y: toInt(pl.y) - this.tr, w: toInt(pl.len) + this.g, h: toInt(pl.wid) + this.g };
      pk.placed.push({ i, ...r, rot: pl.rotated });
      pk.free = subtractAll(pk.free, r);
    }
    const pat = this.toPattern(t, pk);
    // keep the user's placement order and exact coordinates
    pat.placements = placements.map((p) => ({ ...p }));
    return pat;
  }

  private toPattern(t: number, pk: Packer): Pattern {
    const s = this.ctx.settings;
    const st = this.ctx.stock[t];
    const g = this.g, tr = this.tr;
    const R = (v: number) => fromInt(v + tr);
    const placements: Placement[] = pk.placed
      .slice()
      .sort((a, b) => a.y - b.y || a.x - b.x)
      .map((p) => ({
        partId: this.ctx.parts[p.i].id,
        x: R(p.x), y: R(p.y),
        len: fromInt(p.w - g), wid: fromInt(p.h - g),
        rotated: p.rot,
      }));
    const remnants: Remnant[] = [];
    for (const fr of pk.freeRects()) {
      const len = fromInt(fr.w - g), wid = fromInt(fr.h - g);
      if (len <= 0 || wid <= 0) continue;
      remnants.push({ x: R(fr.x), y: R(fr.y), len, wid, reusable: Math.min(len, wid) >= s.minRemnant });
    }
    remnants.sort((a, b) => b.len * b.wid - a.len * a.wid);
    const trimCuts: Cut[] = [];
    if (tr > 0) {
      const L = st.length, W = st.width || 0, t0 = s.trim;
      trimCuts.push({ seq: 0, x1: 0, y1: t0, x2: L, y2: t0 });
      trimCuts.push({ seq: 0, x1: 0, y1: W - t0, x2: L, y2: W - t0 });
      trimCuts.push({ seq: 0, x1: t0, y1: t0, x2: t0, y2: W - t0 });
      trimCuts.push({ seq: 0, x1: L - t0, y1: t0, x2: L - t0, y2: W - t0 });
    }
    let cuts: Cut[] = [];
    let cutCount: number;
    let estimated = false;
    if (pk.cuts) {
      cuts = trimCuts.concat(pk.cuts.map((c) => ({ seq: 0, x1: R(c.x1), y1: R(c.y1), x2: R(c.x2), y2: R(c.y2) })));
      cuts.forEach((c, k) => (c.seq = k + 1));
      cutCount = cuts.length;
    } else {
      // Estimate: merge the part edges that need cutting into straight passes.
      const segs: Cut[] = [];
      const Lp = this.L[t], Wp = this.W[t];
      for (const p of pk.placed) {
        const x0 = p.x, y0 = p.y, x1 = p.x + p.w - g, y1 = p.y + p.h - g;
        if (p.x + p.w < Lp) segs.push({ seq: 0, x1: R(x1), y1: R(y0), x2: R(x1), y2: R(y1) });
        if (p.y + p.h < Wp) segs.push({ seq: 0, x1: R(x0), y1: R(y1), x2: R(x1), y2: R(y1) });
        if (p.x > 0) segs.push({ seq: 0, x1: R(x0 - g), y1: R(y0), x2: R(x0 - g), y2: R(y1) });
        if (p.y > 0) segs.push({ seq: 0, x1: R(x0), y1: R(y0 - g), x2: R(x1), y2: R(y0 - g) });
      }
      cutCount = trimCuts.length + mergeSegments(segs, fromInt(g)).length;
      estimated = true;
    }
    return {
      stockId: st.id,
      stockLength: st.length,
      stockWidth: st.width || 0,
      repeat: 1,
      placements,
      remnants,
      cuts,
      cutCount,
      cutCountEstimated: estimated,
    };
  }

  variants(): Variant[] {
    const orders: OrderKey[] = ['area', 'long', 'short', 'perim', 'len', 'wid'];
    const out: Variant[] = [];
    // Strong defaults first so a good plan exists early even under a short time limit.
    out.push({ packer: 'guillotine', heur: 'BSSF', split: 'SLAS', order: 'area', noise: 0 });
    out.push({ packer: 'guillotine', heur: 'BAF', split: 'MINAS', order: 'long', noise: 0 });
    if (!this.guillotineOnly) {
      out.push({ packer: 'maxrects', heur: 'BSSF', order: 'area', noise: 0 });
      out.push({ packer: 'maxrects', heur: 'BAF', order: 'global', noise: 0 });
      out.push({ packer: 'maxrects', heur: 'BL', order: 'long', noise: 0 });
    }
    out.push({ packer: 'guillotine', heur: 'BAF', split: 'SLAS', order: 'global', noise: 0 });
    const heurs: FitHeur[] = ['BAF', 'BSSF', 'BLSF'];
    const splits: SplitRule[] = ['SLAS', 'LLAS', 'MINAS', 'MAXAS', 'SAS', 'LAS'];
    for (const o of orders)
      for (const h of heurs)
        for (const sp of splits) out.push({ packer: 'guillotine', heur: h, split: sp, order: o, noise: 0 });
    for (const h of heurs) for (const sp of splits) out.push({ packer: 'guillotine', heur: h, split: sp, order: 'global', noise: 0 });
    if (!this.guillotineOnly)
      for (const h of ['BSSF', 'BLSF', 'BAF', 'BL'] as FitHeur[])
        for (const o of (orders as Array<OrderKey | 'global'>).concat(['global']))
          out.push({ packer: 'maxrects', heur: h, order: o, noise: 0 });
    // de-duplicate
    const seen = new Set<string>();
    return out.filter((v) => {
      const k = JSON.stringify(v);
      if (seen.has(k)) return false;
      seen.add(k);
      return true;
    });
  }

  *candidates(): Generator<Plan> {
    const base = this.variants();
    let first = true;
    for (const v of base) {
      if (!first && Date.now() > this.ctx.deadline) return;
      const p = this.run(v, first); // the first variant always completes, so a plan always exists
      first = false;
      if (p) yield p;
    }
    // Sheet-by-sheet best fill over a strong subset, then randomised versions of it.
    const strong = base.filter((v) => v.order !== 'global' && (v.packer === 'maxrects' || v.split === 'SLAS' || v.split === 'MINAS'));
    const pick = (n: number, noise: number) => {
      const out: Variant[] = [];
      for (let i = 0; i < n; i++) out.push({ ...strong[Math.floor(this.ctx.rng() * strong.length)], noise });
      return out;
    };
    const full = { ...strong[0], bestOf: strong.slice(0, 24) };
    if (Date.now() < this.ctx.deadline) { const p = this.run(full); if (p) yield { ...p, algorithm: 'Best fill per sheet' }; }
    let iter = 0;
    while (Date.now() < this.ctx.deadline && iter < 100000) {
      iter++;
      let v: Variant;
      if (iter % 2 === 0) v = { ...strong[0], bestOf: pick(6, 0.25) };
      else {
        v = { ...base[Math.floor(this.ctx.rng() * base.length)], noise: 0.3 };
        if (v.order === 'global') v.order = 'area';
      }
      const p = this.run(v);
      if (p) yield p;
    }
  }
}

function variantName(v: Variant): string {
  if (v.bestOf && v.bestOf.length) return `Best fill per sheet (${v.bestOf.length} strategies${v.bestOf.some((x) => x.noise) ? ', randomised' : ''})`;
  return v.packer === 'guillotine'
    ? `Guillotine ${v.heur}/${v.split} ${v.order}${v.noise ? ' randomised' : ''}`
    : `MaxRects ${v.heur} ${v.order}${v.noise ? ' randomised' : ''}`;
}
