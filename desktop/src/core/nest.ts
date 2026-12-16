/**
 * True-shape nesting for CNC contour cutting (router, laser, waterjet, plasma).
 *
 * Parts are placed one by one at the first free spot in "left" or "top" order, among candidate corners next to
 * parts already placed, then slid towards the sheet origin as far as the outline allows, so slanted and curved
 * parts interlock. Every part may turn 180° (grain direction kept); 90°/270° only when rotation is allowed.
 * Collision = the outlines come closer than the cut gap (Euclidean distance), see shapes.tooClose.
 * Coordinates are mm on the 0.1 mm grid.
 */
import { Pattern, Placement, Plan, Remnant } from './types';
import { buildPlan } from './layout';
import { Ctx2D, disjointCover, Rect, subtractAll } from './solver2d';
import { Angle, bounds, mkShape, partArea, pointInPolygon, Pt, Shape2, shapeOf, shapePolygon, tooClose, turn } from './shapes';
import { canRotate, cutGap } from './validateInput';
import { roundMm } from './units';
import { toContourPattern } from './shaped2d';

interface Orient {
  angle: Angle;
  pts: Pt[]; // local, turned, inside [0,w]×[0,h]
  w: number;
  h: number;
  core: Rect | null; // axis box known to lie inside the outline (fast overlap test)
}

interface Placed {
  i: number;
  angle: Angle;
  x: number;
  y: number;
  sh: Shape2;
  core: Rect | null;
}

type Mode = 'left' | 'top';
type Order = 'area' | 'long' | 'perim' | 'height' | 'width';

export interface NestVariant {
  order: Order;
  mode: Mode;
  noise: number;
  /** Allow 90°/270° turns (when the part may rotate). Without them parts keep their direction or turn 180°. */
  turns: boolean;
}

const STEPS = [256, 128, 64, 32, 16, 8, 4, 2, 1, 0.5, 0.2, 0.1];

/** A rectangle well inside the outline, used to reject overlapping candidates without polygon tests. */
function coreBox(pts: Pt[], w: number, h: number): Rect | null {
  for (const f of [0.8, 0.6, 0.45, 0.3, 0.18]) {
    const cw = w * f, ch = h * f;
    for (const [cx, cy] of [[0.5, 0.5], [0.5, 0.65], [0.5, 0.35], [0.35, 0.5], [0.65, 0.5]]) {
      const r: Rect = { x: w * cx - cw / 2, y: h * cy - ch / 2, w: cw, h: ch };
      const corners: Pt[] = [[r.x, r.y], [r.x + r.w, r.y], [r.x + r.w, r.y + r.h], [r.x, r.y + r.h]];
      if (!corners.every((c) => pointInPolygon(c, pts))) continue;
      // no outline vertex inside the box and no outline edge through it
      if (pts.some((p) => p[0] > r.x && p[0] < r.x + r.w && p[1] > r.y && p[1] < r.y + r.h)) continue;
      if (!edgesClear(corners, pts)) continue;
      return r;
    }
  }
  return null;
}

function edgesClear(box: Pt[], pts: Pt[]): boolean {
  const cross = (a: Pt, b: Pt, c: Pt, d: Pt) => {
    const o = (p: Pt, q: Pt, r: Pt) => (q[0] - p[0]) * (r[1] - p[1]) - (q[1] - p[1]) * (r[0] - p[0]);
    const d1 = o(c, d, a), d2 = o(c, d, b), d3 = o(a, b, c), d4 = o(a, b, d);
    return ((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) && ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0));
  };
  for (let i = 0; i < 4; i++)
    for (let j = 0; j < pts.length; j++) if (cross(box[i], box[(i + 1) % 4], pts[j], pts[(j + 1) % pts.length])) return false;
  return true;
}

export class NestSolver {
  private orients: Orient[][];
  private areas: number[];
  private gap: number;

  constructor(private ctx: Ctx2D) {
    const s = ctx.settings;
    this.gap = cutGap(s);
    this.areas = ctx.parts.map((p) => partArea(p));
    this.orients = ctx.parts.map((p) => {
      const L = p.length, W = p.width || 0;
      const base = shapePolygon(shapeOf(p), L, W);
      const angles: Angle[] = canRotate(p, ctx.material, s) ? [0, 90, 180, 270] : [0, 180];
      const out: Orient[] = [];
      const seen = new Set<string>();
      for (const a of angles) {
        const pts = turn(base, L, W, a); // same arithmetic as the verifier's placedPolygon
        const key = pts.map((q) => `${q[0].toFixed(3)},${q[1].toFixed(3)}`).sort().join(';');
        if (seen.has(key)) continue; // symmetric shapes: skip identical turns
        seen.add(key);
        const b = bounds(pts);
        out.push({ angle: a, pts, w: b.w, h: b.h, core: coreBox(pts, b.w, b.h) });
      }
      return out;
    });
  }

  private order(o: Order, noise: number): number[] {
    const key = (i: number) => {
      const p = this.ctx.parts[i], L = p.length, W = p.width || 0;
      let v: number;
      switch (o) {
        case 'area': v = this.areas[i]; break;
        case 'long': v = Math.max(L, W) * 1e6 + Math.min(L, W); break;
        case 'perim': v = L + W; break;
        case 'height': v = Math.min(L, W) * 1e6 + this.areas[i] / 1e6; break;
        case 'width': default: v = L * W; break;
      }
      return v * (1 + (noise ? (this.ctx.rng() - 0.5) * noise : 0));
    };
    const keys = this.ctx.parts.map((_, i) => key(i));
    return this.ctx.parts.map((_, i) => i).sort((a, b) => keys[b] - keys[a] || a - b);
  }

  private fits(o: Orient, x: number, y: number, placed: Placed[], X1: number, Y1: number, X0: number, Y0: number): boolean {
    if (x < X0 - 1e-9 || y < Y0 - 1e-9 || x + o.w > X1 + 1e-9 || y + o.h > Y1 + 1e-9) return false;
    const g = this.gap;
    let sh: Shape2 | null = null;
    for (const p of placed) {
      if (x + o.w + g <= p.sh.x0 || p.sh.x1 + g <= x || y + o.h + g <= p.sh.y0 || p.sh.y1 + g <= y) continue;
      if (o.core && p.core) {
        const a = o.core, b = p.core;
        if (x + a.x < b.x + b.w && b.x < x + a.x + a.w && y + a.y < b.y + b.h && b.y < y + a.y + a.h) return false;
      }
      if (!sh) sh = mkShape(o.pts.map((q) => [q[0] + x, q[1] + y] as Pt));
      if (tooClose(sh, p.sh, g)) return false;
    }
    return true;
  }

  /** Best spot for part i on the sheet, or null. */
  private spot(i: number, placed: Placed[], mode: Mode, turns: boolean, X0: number, Y0: number, X1: number, Y1: number) {
    let best: { o: Orient; x: number; y: number; s1: number; s2: number } | null = null;
    const g = this.gap;
    for (const o of this.orients[i]) {
      if (!turns && (o.angle === 90 || o.angle === 270)) continue;
      if (o.w > X1 - X0 + 1e-9 || o.h > Y1 - Y0 + 1e-9) continue;
      const xs = [X0, roundMm(Math.floor((X1 - o.w) * 10 + 1e-6) / 10)], ys = [Y0, roundMm(Math.floor((Y1 - o.h) * 10 + 1e-6) / 10)];
      for (const p of placed) {
        xs.push(roundMm(p.sh.x1 + g), roundMm(p.sh.x0 - g - o.w), p.x);
        ys.push(roundMm(p.sh.y1 + g), roundMm(p.sh.y0 - g - o.h), p.y);
      }
      const ux = Array.from(new Set(xs.filter((v) => v >= X0 - 1e-9 && v + o.w <= X1 + 1e-9))).sort((a, b) => a - b);
      const uy = Array.from(new Set(ys.filter((v) => v >= Y0 - 1e-9 && v + o.h <= Y1 + 1e-9))).sort((a, b) => a - b);
      let found: [number, number] | null = null;
      const outer = mode === 'left' ? ux : uy, inner = mode === 'left' ? uy : ux;
      for (const a of outer) {
        for (const b of inner) {
          const x = mode === 'left' ? a : b, y = mode === 'left' ? b : a;
          if (this.fits(o, x, y, placed, X1, Y1, X0, Y0)) { found = [x, y]; break; }
        }
        if (found) break;
      }
      if (!found) continue;
      let [x, y] = found;
      // slide towards the origin: first along the packing direction, then across, until nothing moves
      for (let round = 0; round < 6; round++) {
        let moved = false;
        for (const axis of mode === 'left' ? [0, 1] : [1, 0]) {
          for (const st of STEPS) {
            for (let k = 0; k < 40; k++) {
              const nx = axis === 0 ? roundMm(x - st) : x, ny = axis === 1 ? roundMm(y - st) : y;
              if (!this.fits(o, nx, ny, placed, X1, Y1, X0, Y0)) break;
              x = nx; y = ny; moved = true;
            }
          }
        }
        if (!moved) break;
      }
      const s1 = mode === 'left' ? x + o.w : y + o.h, s2 = mode === 'left' ? y + o.h : x + o.w;
      if (!best || s1 < best.s1 - 1e-9 || (Math.abs(s1 - best.s1) < 1e-9 && s2 < best.s2)) best = { o, x, y, s1, s2 };
    }
    return best;
  }

  private fillSheet(t: number, D: number[], v: NestVariant, order: number[]): Placed[] {
    const s = this.ctx.settings, st = this.ctx.stock[t];
    const X0 = s.trim, Y0 = s.trim, X1 = st.length - s.trim, Y1 = (st.width || 0) - s.trim;
    const placed: Placed[] = [];
    const left = D.slice();
    for (const i of order) {
      while (left[i] > 0) {
        if (placed.length > 0 && Date.now() > this.ctx.deadline + 2 * this.ctx.settings.timeLimitMs) return placed; // runaway guard
        const b = this.spot(i, placed, v.mode, v.turns, X0, Y0, X1, Y1) || (v.turns ? null : this.spot(i, placed, v.mode, true, X0, Y0, X1, Y1));
        if (!b) break;
        const pts = b.o.pts.map((q) => [q[0] + b.x, q[1] + b.y] as Pt);
        const core = b.o.core ? { x: b.o.core.x + b.x, y: b.o.core.y + b.y, w: b.o.core.w, h: b.o.core.h } : null;
        placed.push({ i, angle: b.o.angle, x: b.x, y: b.y, sh: mkShape(pts), core });
        left[i]--;
      }
    }
    return placed;
  }

  private toPattern(t: number, placed: Placed[]): Pattern {
    const s = this.ctx.settings, st = this.ctx.stock[t], g = this.gap;
    const placements: Placement[] = placed
      .slice()
      .sort((a, b) => a.y - b.y || a.x - b.x)
      .map((p) => {
        const o = this.orients[p.i].find((q) => q.angle === p.angle)!;
        return { partId: this.ctx.parts[p.i].id, x: p.x, y: p.y, len: roundMm(o.w), wid: roundMm(o.h), rotated: p.angle === 90 || p.angle === 270, angle: p.angle };
      });
    // Reusable off-cuts: free rectangles once each part's box plus one cut width is removed.
    let free: Rect[] = [{ x: s.trim, y: s.trim, w: st.length - 2 * s.trim, h: (st.width || 0) - 2 * s.trim }];
    for (const p of placements) free = subtractAll(free, { x: p.x - g, y: p.y - g, w: p.len + 2 * g, h: p.wid + 2 * g });
    const remnants: Remnant[] = [];
    for (const r of disjointCover(free)) {
      const x = roundMm(Math.max(r.x, s.trim)), y = roundMm(Math.max(r.y, s.trim));
      const len = roundMm(Math.floor((Math.min(r.x + r.w, st.length - s.trim) - x) * 10 + 1e-6) / 10);
      const wid = roundMm(Math.floor((Math.min(r.y + r.h, (st.width || 0) - s.trim) - y) * 10 + 1e-6) / 10);
      if (len > 0 && wid > 0 && Math.min(len, wid) >= s.minRemnant) remnants.push({ x, y, len, wid, reusable: true });
    }
    remnants.sort((a, b) => b.len * b.wid - a.len * a.wid);
    const pat: Pattern = {
      stockId: st.id, stockLength: st.length, stockWidth: st.width || 0, repeat: 1,
      placements, remnants, cuts: [], cutCount: 0, cutCountEstimated: false, scrapByDifference: true,
    };
    return toContourPattern(pat, s.trim);
  }

  run(v: NestVariant, force = false): Plan | null {
    const D = this.ctx.parts.map((p) => p.quantity);
    const avail = this.ctx.stock.map((x) => x.quantity);
    const sheets: { t: number; placed: Placed[] }[] = [];
    const fixed = this.order(v.order, v.noise);
    while (D.some((d) => d > 0)) {
      if (!force && Date.now() > this.ctx.deadline && sheets.length > 0) return null;
      let best: { t: number; placed: Placed[]; score: number } | null = null;
      for (let t = 0; t < this.ctx.stock.length; t++) {
        if (avail[t] <= 0) continue;
        const placed = this.fillSheet(t, D, v, v.noise ? this.order(v.order, v.noise) : fixed);
        if (!placed.length) continue;
        const st = this.ctx.stock[t];
        let sc = placed.reduce((a, p) => a + this.areas[p.i], 0) / (st.length * (st.width || 0));
        if (st.isRemnant && this.ctx.settings.preferRemnants) sc += 1;
        if (!best || sc > best.score + 1e-12) best = { t, placed, score: sc };
      }
      if (!best) break;
      for (const p of best.placed) D[p.i]--;
      avail[best.t]--;
      sheets.push({ t: best.t, placed: best.placed });
    }
    const pats = sheets.map((sh) => this.toPattern(sh.t, sh.placed));
    const name = `True-shape nesting (${v.order}, ${v.mode}${v.turns ? ', 90° turns' : ''}${v.noise ? ', randomised' : ''})`;
    return buildPlan('2d', this.ctx.materialId, name, pats, this.ctx.parts, this.ctx.stock, this.ctx.settings, null);
  }

  *candidates(): Generator<Plan> {
    const base: NestVariant[] = [];
    const canTurn = this.orients.some((os) => os.some((o) => o.angle === 90 || o.angle === 270));
    for (const turns of canTurn ? [false, true] : [false])
      for (const order of ['area', 'long', 'height', 'perim'] as Order[])
        for (const mode of ['top', 'left'] as Mode[]) base.push({ order, mode, noise: 0, turns });
    let first = true;
    for (const v of base) {
      if (!first && Date.now() > this.ctx.deadline) return;
      const p = this.run(v, first);
      first = false;
      if (p) yield p;
    }
    let iter = 0;
    while (Date.now() < this.ctx.deadline && iter++ < 2000) {
      const v = { ...base[Math.floor(this.ctx.rng() * base.length)], noise: 0.35 };
      const p = this.run(v);
      if (p) yield p;
    }
  }
}
