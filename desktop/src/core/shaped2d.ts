/**
 * Shaped parts with straight-cut methods (saw, glass, shear) and the CNC contour count.
 *
 * A saw or a glass cutter only makes straight cuts, so a shaped part is first cut out as its rectangular blank
 * (its bounding box), then trimmed to shape. Two identical triangles or trapezoids are cut head-to-tail from one
 * blank (the second turned 180°), sharing the slanted cut. The rectangle packer (Solver2D) lays out the blanks;
 * this module turns blanks back into real parts with their turn angle.
 */
import { Pattern, PartDemand, Placement, Plan } from './types';
import { buildPlan } from './layout';
import { Ctx2D, Solver2D } from './solver2d';
import { Angle, isRectShape, pairPlan, PairPlan, shapeOf, shapingCuts } from './shapes';
import { cutGap, hasShapes } from './validateInput';
import { roundMm } from './units';

interface Synth {
  part: PartDemand;
  pair: PairPlan | null;
}

function ceil1(v: number) {
  return Math.ceil(v * 10 - 1e-7) / 10;
}

/** Blank (and optionally pair) stand-ins for the shaped parts; rectangles stay as they are. */
function synthParts(parts: PartDemand[], gap: number, pairing: boolean): { list: PartDemand[]; map: Map<string, Synth>; paired: boolean } {
  const list: PartDemand[] = [];
  const map = new Map<string, Synth>();
  let paired = false;
  for (const p of parts) {
    if (isRectShape(p.shape)) { list.push(p); continue; }
    const pp = pairing && p.quantity >= 2 ? pairPlan(shapeOf(p), p.length, p.width || 0, gap) : null;
    const pairs = pp ? Math.floor(p.quantity / 2) : 0;
    if (pp && pairs > 0) {
      paired = true;
      const len = ceil1(pp.length);
      const fixed: PairPlan = { ...pp, length: len, b: pp.b.x > 0 ? { ...pp.b, x: roundMm(len - p.length) } : pp.b, a: pp.a.x > 0 ? { ...pp.a, x: roundMm(len - p.length) } : pp.a };
      const id = `pair:${p.id}`;
      list.push({ ...p, id, shape: null, length: len, quantity: pairs });
      map.set(id, { part: p, pair: fixed });
    }
    const single = p.quantity - 2 * pairs;
    if (single > 0) {
      const id = `blank:${p.id}`;
      list.push({ ...p, id, shape: null, quantity: single });
      map.set(id, { part: p, pair: null });
    }
  }
  return { list, map, paired };
}

function addAngle(a: number, b: number): Angle {
  return (((a + b) % 360) + 360) % 360 as Angle;
}

/** Replace blank stand-ins by the real parts (with angle and blank id) and add the shaping cuts. */
function expandPattern(pt: Pattern, map: Map<string, Synth>): Pattern {
  if (!pt.placements.some((pl) => map.has(pl.partId))) return pt;
  const placements: Placement[] = [];
  let extraCuts = 0, n = 0;
  for (const pl of pt.placements) {
    const sy = map.get(pl.partId);
    if (!sy) { placements.push(pl); continue; }
    const p = sy.part, L = p.length, W = p.width || 0;
    const blank = `B${++n}`;
    const shaping = shapingCuts(shapeOf(p), L, W);
    if (!sy.pair) {
      placements.push({ ...pl, partId: p.id, angle: pl.rotated ? 90 : 0, blank });
      extraCuts += shaping;
      continue;
    }
    for (const m of [sy.pair.a, sy.pair.b]) {
      placements.push(
        pl.rotated
          ? { partId: p.id, x: pl.x, y: roundMm(pl.y + m.x), len: W, wid: L, rotated: true, angle: addAngle(m.angle, 90), blank }
          : { partId: p.id, x: roundMm(pl.x + m.x), y: pl.y, len: L, wid: W, rotated: false, angle: m.angle, blank }
      );
    }
    extraCuts += 2 * shaping - 1; // the slanted cut between the two pieces is shared
  }
  return { ...pt, placements, cutCount: pt.cutCount + extraCuts, scrapByDifference: true };
}

/** CNC: every part is one contour cut (plus the edge trim); there is no straight-cut sequence. */
export function toContourPattern(pt: Pattern, trim: number): Pattern {
  return { ...pt, cuts: [], cutCount: pt.placements.length + (trim > 0 ? 4 : 0), cutCountEstimated: false };
}

export class ShapedSolver2D {
  constructor(private ctx: Ctx2D) {}

  /** Re-express a plan of stand-ins in terms of the real parts. */
  private expand(plan: Plan, map: Map<string, Synth>, label: string): Plan {
    const s = this.ctx.settings;
    if (map.size === 0 && s.cuttingMethod !== 'cnc') return plan;
    let pats = plan.patterns.map((p) => expandPattern(p, map));
    if (s.cuttingMethod === 'cnc') pats = pats.map((p) => toContourPattern(p, s.trim));
    const shaped = hasShapes(this.ctx.parts);
    return buildPlan('2d', this.ctx.materialId, plan.algorithm + label, pats, this.ctx.parts, this.ctx.stock, s, shaped ? null : plan.stockLowerBound);
  }

  *candidates(): Generator<Plan> {
    const gap = cutGap(this.ctx.settings);
    const plain = synthParts(this.ctx.parts, gap, false);
    const gens: Array<{ g: Generator<Plan>; map: Map<string, Synth>; label: string }> = [];
    const shaped = hasShapes(this.ctx.parts);
    if (shaped) {
      const pairs = synthParts(this.ctx.parts, gap, true);
      if (pairs.paired) gens.push({ g: new Solver2D({ ...this.ctx, parts: pairs.list }).candidates(), map: pairs.map, label: ' · shapes paired' });
    }
    gens.push({ g: new Solver2D({ ...this.ctx, parts: plain.list }).candidates(), map: plain.map, label: shaped ? ' · shapes from blanks' : '' });
    const live = gens.slice();
    while (live.length) {
      for (let k = 0; k < live.length; k++) {
        const it = live[k].g.next();
        if (it.done) { live.splice(k--, 1); continue; }
        yield this.expand(it.value, live[k].map, live[k].label);
      }
    }
  }
}
