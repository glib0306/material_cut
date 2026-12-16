/**
 * Builds concrete patterns (placements, cuts, remnants) and plan metrics from raw packing output.
 * Shared by the 1D and 2D solvers so both report metrics the same way.
 */
import {
  Cut, Pattern, Placement, Plan, PlanMetrics, Remnant, Shortage, SolverSettings, StockItem, PartDemand, Kind,
} from './types';
import { cutGap } from './validateInput';
import { roundMm } from './units';
import { isRectShape, miterGeometry, partArea } from './shapes';

/**
 * 1D layout of one bar. Convention (matches acceptance test AT-01):
 * - usable region is [trim, length - trim]; a trim > 0 adds one cut at the start;
 * - every part is followed by one cut (consuming the kerf) unless it ends exactly at the usable end;
 * - whatever is left after the last cut is the remnant (reusable when >= minRemnant, scrap otherwise).
 */
export function layoutBar(stock: StockItem, partIds: string[], lengths: number[], s: SolverSettings): Pattern {
  const gap = cutGap(s);
  const end = stock.length - s.trim;
  const placements: Placement[] = [];
  const cuts: Cut[] = [];
  let pos = s.trim;
  let seq = 1;
  if (s.trim > 0) cuts.push({ seq: seq++, x1: s.trim, y1: 0, x2: s.trim, y2: 0 });
  for (let i = 0; i < partIds.length; i++) {
    placements.push({ partId: partIds[i], x: roundMm(pos), y: 0, len: lengths[i], wid: 0, rotated: false });
    pos = roundMm(pos + lengths[i]);
    if (pos < end - 1e-9) {
      cuts.push({ seq: seq++, x1: pos, y1: 0, x2: pos, y2: 0 });
      pos = roundMm(Math.min(pos + gap, end));
    }
  }
  const remnants: Remnant[] = [];
  const rem = roundMm(end - pos);
  if (rem > 1e-9) remnants.push({ x: pos, y: 0, len: rem, wid: 0, reusable: rem >= s.minRemnant });
  return {
    stockId: stock.id,
    stockLength: stock.length,
    stockWidth: 0,
    repeat: 1,
    placements,
    remnants,
    cuts,
    cutCount: cuts.length,
    cutCountEstimated: false,
  };
}

export function patternSignature(p: Pattern): string {
  const pl = p.placements
    .map((x) => `${x.partId}@${x.x},${x.y}${x.rotated ? 'r' : ''}${x.angle ? 'a' + x.angle : ''}${x.flip ? 'f' : ''}${x.blank ? 'b' + x.blank : ''}`)
    .join(';');
  return `${p.stockId}|${pl}`;
}

/** Group identical patterns (same stock, same placements) and add up their repeat counts. */
export function groupPatterns(list: Pattern[]): Pattern[] {
  const map = new Map<string, Pattern>();
  const order: string[] = [];
  for (const p of list) {
    const sig = patternSignature(p);
    const ex = map.get(sig);
    if (ex) ex.repeat += p.repeat;
    else {
      map.set(sig, { ...p });
      order.push(sig);
    }
  }
  return order.map((k) => map.get(k)!);
}

/** Finished size of one placed part: its true length (mitred bar: average edge) or true area (shaped part). */
export function placedNet(kind: Kind, p: Placement, part: PartDemand | undefined, profileHeight?: number | null): number {
  if (part && !isRectShape(part.shape)) {
    if (kind === '2d') return partArea(part);
    if (profileHeight && profileHeight > 0) return miterGeometry(part, profileHeight, !!p.flip).netLength;
  }
  return kind === '1d' ? p.len : p.len * p.wid;
}
function remSize(kind: Kind, r: Remnant): number {
  return kind === '1d' ? r.len : r.len * r.wid;
}
function stockSize(kind: Kind, p: Pattern): number {
  return kind === '1d' ? p.stockLength : p.stockLength * p.stockWidth;
}

export function computeShortages(parts: PartDemand[], patterns: Pattern[]): Shortage[] {
  const produced = new Map<string, number>();
  for (const pt of patterns)
    for (const pl of pt.placements) produced.set(pl.partId, (produced.get(pl.partId) || 0) + pt.repeat);
  const out: Shortage[] = [];
  for (const p of parts) {
    const n = produced.get(p.id) || 0;
    if (n < p.quantity) out.push({ partId: p.id, name: p.name, required: p.quantity, produced: n, missing: p.quantity - n });
  }
  return out;
}

export function computeMetrics(
  kind: Kind,
  patterns: Pattern[],
  parts: PartDemand[],
  stock: StockItem[],
  s: SolverSettings,
  profileHeight?: number | null
): PlanMetrics {
  const partById = new Map(parts.map((x) => [x.id, x] as [string, PartDemand]));
  let consumed = 0, finished = 0, reusable = 0, scrap = 0, cuts = 0, pieces = 0, produced = 0;
  let estimated = false;
  const stockById = new Map(stock.map((x) => [x.id, x] as [string, StockItem]));
  let materialCost: number | null = 0;
  let currency: string | null = null;
  const unknown: string[] = [];
  let mixedCurrency = false;
  for (const p of patterns) {
    pieces += p.repeat;
    consumed += p.repeat * stockSize(kind, p);
    cuts += p.repeat * p.cutCount;
    if (p.cutCountEstimated) estimated = true;
    let fin = 0, reu = 0, scr = 0;
    for (const pl of p.placements) {
      fin += placedNet(kind, pl, partById.get(pl.partId), profileHeight);
      produced += p.repeat;
    }
    for (const r of p.remnants) {
      if (r.reusable) reu += remSize(kind, r);
      else scr += remSize(kind, r);
    }
    if (p.scrapByDifference) {
      // Offcuts around shaped parts are not rectangles: everything that is not a part, a reusable remnant or the
      // edge trim is scrap (kerf included).
      const usable = kind === '1d' ? p.stockLength - 2 * s.trim : (p.stockLength - 2 * s.trim) * (p.stockWidth - 2 * s.trim);
      scr = Math.max(0, usable - fin - reu);
    }
    finished += p.repeat * fin;
    reusable += p.repeat * reu;
    scrap += p.repeat * scr;
    const st = stockById.get(p.stockId);
    if (!st || st.unitPrice == null) {
      unknown.push(st ? st.label || st.id : p.stockId);
    } else if (materialCost != null) {
      materialCost += p.repeat * st.unitPrice;
      const c = st.currency || '';
      if (currency == null) currency = c;
      else if (currency !== c) mixedCurrency = true;
    }
  }
  const notes: string[] = [];
  if (unknown.length) {
    materialCost = null;
    notes.push(`Material cost not calculated: unit price unknown for ${Array.from(new Set(unknown)).join(', ')}.`);
  }
  if (mixedCurrency) {
    materialCost = null;
    notes.push('Material cost not calculated: stock prices use different currencies.');
  }
  const cutCost = s.costPerCut != null ? cuts * s.costPerCut : null;
  if (cutCost == null) notes.push('Cutting labour cost excluded (cost per cut not set).');
  if (estimated && cutCost != null) notes.push('Cut count is an estimate for non-guillotine layouts.');
  const totalCost = materialCost == null ? null : materialCost + (cutCost || 0);
  if (totalCost != null) notes.push('Cost = stock pieces consumed × unit price' + (cutCost != null ? ' + cuts × cost per cut.' : '.') + ' Unused stock is not costed.');
  const processLoss = consumed - finished - reusable - scrap;
  const required = parts.reduce((a, x) => a + x.quantity, 0);
  return {
    stockPiecesUsed: pieces,
    consumed,
    finished,
    reusableRemnant: reusable,
    scrap,
    processLoss: Math.abs(processLoss) < 1e-6 ? 0 : processLoss,
    utilization: consumed > 0 ? (finished / consumed) * 100 : 0,
    wastePercent: consumed > 0 ? ((scrap + processLoss) / consumed) * 100 : 0,
    cutCount: cuts,
    cutCountEstimated: estimated,
    distinctPatterns: patterns.length,
    operations: cuts + s.setupWeight * patterns.length,
    partsRequired: required,
    partsProduced: produced,
    materialCost,
    cutCost,
    totalCost,
    currency: currency || null,
    costNote: notes.join(' '),
  };
}

export function buildPlan(
  kind: Kind,
  materialId: string,
  algorithm: string,
  rawPatterns: Pattern[],
  parts: PartDemand[],
  stock: StockItem[],
  s: SolverSettings,
  stockLowerBound: number | null,
  profileHeight?: number | null
): Plan {
  const patterns = groupPatterns(rawPatterns);
  // Stable order: most repeated first, then by stock id.
  patterns.sort((a, b) => b.repeat - a.repeat || (a.stockId < b.stockId ? -1 : a.stockId > b.stockId ? 1 : 0));
  const shortages = computeShortages(parts, patterns);
  const metrics = computeMetrics(kind, patterns, parts, stock, s, profileHeight);
  const signature = patterns.map((p) => `${p.repeat}x${patternSignature(p)}`).sort().join('#');
  const proven =
    stockLowerBound != null && shortages.length === 0 && metrics.stockPiecesUsed === stockLowerBound;
  return {
    kind, materialId, algorithm, patterns, shortages,
    status: shortages.length ? 'incomplete' : 'complete',
    metrics, stockLowerBound, provenMinimumStock: proven, signature,
  };
}

/** Merge collinear, touching cut segments so the count approximates straight cutting passes. */
export function mergeSegments(segs: Cut[], gap: number): Cut[] {
  const vert = new Map<number, Array<[number, number]>>();
  const hor = new Map<number, Array<[number, number]>>();
  for (const c of segs) {
    if (c.x1 === c.x2) {
      const a = Math.min(c.y1, c.y2), b = Math.max(c.y1, c.y2);
      (vert.get(c.x1) || vert.set(c.x1, []).get(c.x1)!).push([a, b]);
    } else {
      const a = Math.min(c.x1, c.x2), b = Math.max(c.x1, c.x2);
      (hor.get(c.y1) || hor.set(c.y1, []).get(c.y1)!).push([a, b]);
    }
  }
  const out: Cut[] = [];
  const merge = (m: Map<number, Array<[number, number]>>, vertical: boolean) => {
    m.forEach((list, k) => {
      list.sort((p, q) => p[0] - q[0]);
      let cur = list[0].slice() as [number, number];
      const tol = gap + 1e-6; // segments separated by at most one kerf belong to one pass
      for (let i = 1; i < list.length; i++) {
        if (list[i][0] <= cur[1] + tol) cur[1] = Math.max(cur[1], list[i][1]);
        else {
          out.push(vertical ? { seq: 0, x1: k, y1: cur[0], x2: k, y2: cur[1] } : { seq: 0, x1: cur[0], y1: k, x2: cur[1], y2: k });
          cur = list[i].slice() as [number, number];
        }
      }
      out.push(vertical ? { seq: 0, x1: k, y1: cur[0], x2: k, y2: cur[1] } : { seq: 0, x1: cur[0], y1: k, x2: cur[1], y2: k });
    });
  };
  merge(vert, true);
  merge(hor, false);
  return out;
}
