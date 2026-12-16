/**
 * Independent plan validator (NFR-03, FR-15). It re-checks geometry, demand, stock availability and
 * metric identities from the plan alone, without trusting solver internals. Every plan shown to the
 * user, and every manual edit, must pass this check.
 */
import { Material, PartDemand, Pattern, Placement, Plan, SolverSettings, StockItem } from './types';
import { canRotate, cutGap } from './validateInput';
import { placedNet } from './layout';
import { isRectShape, kerfAlong, miterGeometry, mkShape, normAngle, placedPolygon, Shape2, tooClose, turnedSize } from './shapes';

const EPS = 1e-6;

export interface VerifyContext {
  materials: Material[];
  stock: StockItem[];
  parts: PartDemand[];
  settings: SolverSettings;
}

export function verifyPlan(plan: Plan, ctx: VerifyContext): string[] {
  const errs: string[] = [];
  const s = ctx.settings;
  const gap = cutGap(s);
  const stockById = new Map(ctx.stock.map((x) => [x.id, x] as [string, StockItem]));
  const partById = new Map(ctx.parts.map((x) => [x.id, x] as [string, PartDemand]));
  const mat = ctx.materials.find((m) => m.id === plan.materialId);
  const guillotineRequired = plan.kind === '2d' && ((s.guillotine && s.cuttingMethod !== 'cnc') || s.cuttingMethod === 'glass');
  const h = mat && mat.profileHeight ? mat.profileHeight : 0;

  const usedStock = new Map<string, number>();
  const produced = new Map<string, number>();

  plan.patterns.forEach((pt, pi) => {
    const tag = `Pattern ${pi + 1}`;
    if (!(Number.isInteger(pt.repeat) && pt.repeat >= 1)) errs.push(`${tag}: repeat count must be a positive integer.`);
    const st = stockById.get(pt.stockId);
    if (!st) { errs.push(`${tag}: unknown stock ${pt.stockId}.`); return; }
    if (st.materialId !== plan.materialId) errs.push(`${tag}: stock material does not match the plan material.`);
    if (st.length !== pt.stockLength || (plan.kind === '2d' && (st.width || 0) !== pt.stockWidth))
      errs.push(`${tag}: stock dimensions differ from the stock record.`);
    usedStock.set(st.id, (usedStock.get(st.id) || 0) + pt.repeat);

    for (const pl of pt.placements) {
      const part = partById.get(pl.partId);
      if (!part) { errs.push(`${tag}: unknown part ${pl.partId}.`); continue; }
      if (part.materialId !== plan.materialId) errs.push(`${tag}: part ${part.name} has a different material.`);
      produced.set(part.id, (produced.get(part.id) || 0) + pt.repeat);
      const shaped = !isRectShape(part.shape);
      if (plan.kind === '1d') {
        if (shaped && !(h > 0)) errs.push(`${tag}: part ${part.name} has mitre ends but the material has no profile height.`);
        const want = shaped && h > 0 ? miterGeometry(part, h, !!pl.flip).extent : part.length;
        if (Math.abs(pl.len - want) > EPS) errs.push(`${tag}: part ${part.name} has the wrong length.`);
        if (pl.flip && !(shaped && canRotate(part, mat, s))) errs.push(`${tag}: part ${part.name} is turned over but may not be.`);
      } else {
        const w = part.width || 0;
        const angle = normAngle(pl.angle, pl.rotated);
        if (pl.angle != null && pl.angle !== angle) errs.push(`${tag}: part ${part.name} has an invalid turn angle ${pl.angle}°.`);
        const [tl, tw] = turnedSize(part.length, w, angle);
        if (Math.abs(pl.len - tl) > EPS || Math.abs(pl.wid - tw) > EPS || pl.rotated !== (angle === 90 || angle === 270))
          errs.push(`${tag}: part ${part.name} has the wrong size or orientation flag.`);
        if ((angle === 90 || angle === 270) && !canRotate(part, mat, s) && (shaped || Math.abs(part.length - w) > EPS))
          errs.push(`${tag}: part ${part.name} is rotated but rotation is not allowed.`);
      }
    }
    if (plan.kind === '1d') verify1D(pt, s.trim, gap, tag, errs, partById, h);
    else verify2D(pt, s.trim, gap, tag, errs, guillotineRequired, partById, s.cuttingMethod === 'cnc');
  });

  usedStock.forEach((n, id) => {
    const st = stockById.get(id)!;
    if (n > st.quantity) errs.push(`Stock ${st.label || id}: plan uses ${n} but only ${st.quantity} available.`);
  });

  let missing = 0;
  for (const p of ctx.parts.filter((x) => x.materialId === plan.materialId)) {
    const n = produced.get(p.id) || 0;
    if (n > p.quantity) errs.push(`Part ${p.name}: plan produces ${n} but only ${p.quantity} required.`);
    if (n < p.quantity) missing += p.quantity - n;
    const sh = plan.shortages.find((x) => x.partId === p.id);
    if (n < p.quantity && (!sh || sh.missing !== p.quantity - n)) errs.push(`Part ${p.name}: shortage not reported correctly.`);
  }
  if ((missing > 0) !== (plan.status === 'incomplete')) errs.push('Plan status does not match its shortages.');

  // Metric identity: consumed = finished + reusable + scrap + process loss
  const m = plan.metrics;
  const tol = plan.kind === '1d' ? 1e-3 : 1;
  if (Math.abs(m.consumed - (m.finished + m.reusableRemnant + m.scrap + m.processLoss)) > tol)
    errs.push('Metric identity failed: consumed ≠ finished + remnants + scrap + process loss.');
  if (m.processLoss < -tol) errs.push('Negative process loss: parts and remnants exceed the consumed stock.');
  let consumed = 0, finished = 0;
  for (const pt of plan.patterns) {
    consumed += pt.repeat * (plan.kind === '1d' ? pt.stockLength : pt.stockLength * pt.stockWidth);
    for (const pl of pt.placements) finished += pt.repeat * placedNet(plan.kind, pl, partById.get(pl.partId), h);
  }
  if (Math.abs(consumed - m.consumed) > tol || Math.abs(finished - m.finished) > tol)
    errs.push('Reported consumed/finished totals do not match the patterns.');
  if (plan.provenMinimumStock && (plan.stockLowerBound == null || m.stockPiecesUsed !== plan.stockLowerBound))
    errs.push('Plan is labelled optimal without reaching the lower bound.');
  return errs;
}

function verify1D(pt: Pattern, trim: number, gap: number, tag: string, errs: string[], parts: Map<string, PartDemand>, h: number) {
  const end = pt.stockLength - trim;
  const items = pt.placements.slice().sort((a, b) => a.x - b.x);
  // Geometry of each placed part's top and bottom edge (square ends: both equal to the extent).
  const geo = items.map((pl) => {
    const part = parts.get(pl.partId);
    if (part && !isRectShape(part.shape) && h > 0) return miterGeometry(part, h, !!pl.flip);
    return { topStart: 0, topEnd: pl.len, botStart: 0, botEnd: pl.len, leftAngle: 90, rightAngle: 90 };
  });
  for (let n = 0; n < items.length; n++) {
    const pl = items[n];
    if (pl.x < trim - EPS || pl.x + pl.len > end + EPS) errs.push(`${tag}: a part lies outside the usable bar length.`);
    if (n === 0) continue;
    const a = items[n - 1], ga = geo[n - 1], gb = geo[n];
    // Each cut's kerf lies on the waste side of its part and must miss the neighbour, on both edges.
    const sep = Math.max(kerfAlong(gap, ga.rightAngle), kerfAlong(gap, gb.leftAngle));
    if (pl.x + gb.topStart < a.x + ga.topEnd + sep - EPS || pl.x + gb.botStart < a.x + ga.botEnd + sep - EPS)
      errs.push(`${tag}: parts overlap or are closer than one cut width.`);
  }
  for (const r of pt.remnants) {
    if (r.x < trim - EPS || r.x + r.len > end + EPS) errs.push(`${tag}: remnant outside the bar.`);
    for (const pl of items)
      if (r.x < pl.x + pl.len - EPS && pl.x < r.x + r.len - EPS) errs.push(`${tag}: remnant overlaps a part.`);
  }
}

interface Blank { x: number; y: number; len: number; wid: number; members: Placement[] }

function verify2D(
  pt: Pattern, trim: number, gap: number, tag: string, errs: string[], guillotine: boolean,
  parts: Map<string, PartDemand>, contour: boolean
) {
  const L = pt.stockLength - trim, W = pt.stockWidth - trim;
  const P = pt.placements;
  for (const p of P)
    if (p.x < trim - EPS || p.y < trim - EPS || p.x + p.len > L + EPS || p.y + p.wid > W + EPS)
      errs.push(`${tag}: part ${p.partId} is outside the usable sheet.`);
  const outlines = new Map<Placement, Shape2>();
  const outline = (p: Placement) => {
    let sh = outlines.get(p);
    if (!sh) {
      const part = parts.get(p.partId);
      sh = part
        ? mkShape(placedPolygon(part, p.x, p.y, normAngle(p.angle, p.rotated)))
        : mkShape([[p.x, p.y], [p.x + p.len, p.y], [p.x + p.len, p.y + p.wid], [p.x, p.y + p.wid]]);
      outlines.set(p, sh);
    }
    return sh;
  };
  // Straight-cut methods: each part (or pair) is cut out as a rectangular blank, and blanks are separated by
  // straight cuts. CNC: only the true outlines must keep one cut width apart.
  const blanks: Blank[] = [];
  const byId = new Map<string, Blank>();
  for (const p of P) {
    const b = p.blank && !contour ? byId.get(p.blank) : undefined;
    if (b) {
      const x1 = Math.max(b.x + b.len, p.x + p.len), y1 = Math.max(b.y + b.wid, p.y + p.wid);
      b.x = Math.min(b.x, p.x); b.y = Math.min(b.y, p.y); b.len = x1 - b.x; b.wid = y1 - b.y;
      b.members.push(p);
    } else {
      const nb: Blank = { x: p.x, y: p.y, len: p.len, wid: p.wid, members: [p] };
      blanks.push(nb);
      if (p.blank && !contour) byId.set(p.blank, nb);
    }
  }
  const tooMany = () => errs.length > 50;
  if (contour) {
    for (let i = 0; i < P.length && !tooMany(); i++)
      for (let j = i + 1; j < P.length; j++)
        if (tooClose(outline(P[i]), outline(P[j]), gap)) {
          errs.push(`${tag}: parts ${P[i].partId} and ${P[j].partId} overlap or are closer than one cut width.`);
          if (tooMany()) return;
        }
  } else {
    for (const b of blanks) {
      if (b.members.length > 2) errs.push(`${tag}: a blank holds more than two parts.`);
      for (let i = 0; i < b.members.length; i++)
        for (let j = i + 1; j < b.members.length; j++)
          if (tooClose(outline(b.members[i]), outline(b.members[j]), gap))
            errs.push(`${tag}: parts ${b.members[i].partId} and ${b.members[j].partId} overlap or are closer than one cut width.`);
    }
    for (let i = 0; i < blanks.length; i++)
      for (let j = i + 1; j < blanks.length; j++) {
        const a = blanks[i], b = blanks[j];
        const sepX = a.x + a.len + gap <= b.x + EPS || b.x + b.len + gap <= a.x + EPS;
        const sepY = a.y + a.wid + gap <= b.y + EPS || b.y + b.wid + gap <= a.y + EPS;
        if (!sepX && !sepY) {
          errs.push(`${tag}: parts ${a.members[0].partId} and ${b.members[0].partId} overlap or are closer than one cut width.`);
          if (tooMany()) return;
        }
      }
  }
  for (const r of pt.remnants) {
    if (r.x < trim - EPS || r.y < trim - EPS || r.x + r.len > L + EPS || r.y + r.wid > W + EPS)
      errs.push(`${tag}: remnant outside the usable sheet.`);
    for (const p of blanks)
      if (r.x < p.x + p.len - EPS && p.x < r.x + r.len - EPS && r.y < p.y + p.wid - EPS && p.y < r.y + r.wid - EPS)
        errs.push(`${tag}: remnant overlaps part ${p.members[0].partId}.`);
  }
  if (guillotine && !isGuillotine(blanks.map((b) => ({ partId: '', x: b.x, y: b.y, len: b.len, wid: b.wid, rotated: false })), gap))
    errs.push(`${tag}: layout cannot be cut with edge-to-edge (guillotine) cuts.`);
}

/** True if the rectangles can be separated by recursive edge-to-edge cuts of width `gap`. */
export function isGuillotine(rects: Placement[], gap: number): boolean {
  if (rects.length <= 1) return true;
  for (const axis of [0, 1]) {
    const pos = (r: Placement) => (axis === 0 ? r.x : r.y);
    const size = (r: Placement) => (axis === 0 ? r.len : r.wid);
    const ends = Array.from(new Set(rects.map((r) => pos(r) + size(r)))).sort((a, b) => a - b);
    for (const e of ends) {
      const lo: Placement[] = [], hi: Placement[] = [];
      let ok = true;
      for (const r of rects) {
        if (pos(r) + size(r) <= e + EPS) lo.push(r);
        else if (pos(r) >= e + gap - EPS) hi.push(r);
        else { ok = false; break; }
      }
      if (ok && lo.length && hi.length) return isGuillotine(lo, gap) && isGuillotine(hi, gap);
    }
  }
  return false;
}

/**
 * Indexes of placements that are outside the usable stock, overlap or come too close to another part (for
 * highlighting during manual edits). Uses the same rules as verifyPlan: blanks for straight-cut methods,
 * true outlines for CNC, edge-wise kerf for mitred bars.
 */
export function invalidPlacements(pt: Pattern, kind: '1d' | '2d', materialId: string, ctx: VerifyContext): Set<number> {
  const out = new Set<number>();
  const s = ctx.settings, gap = cutGap(s), trim = s.trim;
  const parts = new Map(ctx.parts.map((x) => [x.id, x] as [string, PartDemand]));
  const mat = ctx.materials.find((m) => m.id === materialId);
  const h = mat && mat.profileHeight ? mat.profileHeight : 0;
  const P = pt.placements;
  if (kind === '1d') {
    const order = P.map((_, i) => i).sort((a, b) => P[a].x - P[b].x);
    const geo = (pl: Placement) => {
      const part = parts.get(pl.partId);
      return part && !isRectShape(part.shape) && h > 0
        ? miterGeometry(part, h, !!pl.flip)
        : { topStart: 0, topEnd: pl.len, botStart: 0, botEnd: pl.len, leftAngle: 90, rightAngle: 90 };
    };
    order.forEach((i, n) => {
      const pl = P[i];
      if (pl.x < trim - EPS || pl.x + pl.len > pt.stockLength - trim + EPS) out.add(i);
      if (n === 0) return;
      const j = order[n - 1], a = P[j], ga = geo(a), gb = geo(pl);
      const sep = Math.max(kerfAlong(gap, ga.rightAngle), kerfAlong(gap, gb.leftAngle));
      if (pl.x + gb.topStart < a.x + ga.topEnd + sep - EPS || pl.x + gb.botStart < a.x + ga.botEnd + sep - EPS) { out.add(i); out.add(j); }
    });
    return out;
  }
  const contour = s.cuttingMethod === 'cnc';
  const L = pt.stockLength - trim, W = pt.stockWidth - trim;
  const shapes = P.map((p) => {
    const part = parts.get(p.partId);
    return part ? mkShape(placedPolygon(part, p.x, p.y, normAngle(p.angle, p.rotated))) : null;
  });
  // blank rectangle of each placement (union with its partner)
  const box = P.map((p) => {
    let x0 = p.x, y0 = p.y, x1 = p.x + p.len, y1 = p.y + p.wid;
    if (p.blank && !contour)
      for (const q of P)
        if (q.blank === p.blank) { x0 = Math.min(x0, q.x); y0 = Math.min(y0, q.y); x1 = Math.max(x1, q.x + q.len); y1 = Math.max(y1, q.y + q.wid); }
    return { x0, y0, x1, y1 };
  });
  P.forEach((a, i) => {
    if (a.x < trim - EPS || a.y < trim - EPS || a.x + a.len > L + EPS || a.y + a.wid > W + EPS) out.add(i);
    for (let j = i + 1; j < P.length; j++) {
      const b = P[j];
      const sameBlank = !contour && !!a.blank && a.blank === b.blank;
      let bad: boolean;
      if (contour || sameBlank) bad = !!shapes[i] && !!shapes[j] && tooClose(shapes[i]!, shapes[j]!, gap);
      else {
        const A = box[i], B = box[j];
        const sx = A.x1 + gap <= B.x0 + EPS || B.x1 + gap <= A.x0 + EPS;
        const sy = A.y1 + gap <= B.y0 + EPS || B.y1 + gap <= A.y0 + EPS;
        bad = !sx && !sy;
      }
      if (bad) { out.add(i); out.add(j); }
    }
  });
  return out;
}
