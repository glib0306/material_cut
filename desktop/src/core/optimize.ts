/**
 * Optimization orchestrator (FR-06..FR-10).
 * - validates input, solves each material separately within the time limit,
 * - keeps only plans that pass the independent validator,
 * - picks up to three distinct alternatives (min stock/waste, min operations, balanced),
 * - supports cancellation and progress reporting and keeps the best validated plans found so far.
 */
import {
  Objective, OptimizeResult, Plan, PlanMetrics, Problem, ProgressInfo, Solution, SOLVER_VERSION,
} from './types';
import { hasShapes, validateProblem } from './validateInput';
import { ShapedSolver2D } from './shaped2d';
import { NestSolver } from './nest';
import { MiterSolver1D } from './miter1d';
import { verifyPlan } from './verify';
import { Solver1D } from './solver1d';
import { makeRng } from './units';

export interface OptimizeOptions {
  onProgress?: (p: ProgressInfo) => void;
  isCancelled?: () => boolean;
  /** Called with intermediate results so a caller can keep the best result if it must stop abruptly. */
  onIntermediate?: (r: OptimizeResult) => void;
}

export const OBJECTIVES: Objective[] = ['min-waste', 'min-operations', 'balanced'];

export const OBJECTIVE_INFO: Record<Objective, { label: string; description: string }> = {
  'min-waste': {
    label: 'Minimum stock & waste',
    description: 'Uses the fewest stock pieces, then the least scrap and process loss.',
  },
  'min-operations': {
    label: 'Minimum cutting operations',
    description: 'Fewest cuts plus pattern changes (setup weight), so the job is quickest to cut.',
  },
  balanced: {
    label: 'Balanced cost / time',
    description: 'Weighted balance of material (cost when all prices are known, otherwise stock used) and cutting operations.',
  },
};

const tick = () => new Promise<void>((r) => setTimeout(r, 0));

function missing(p: Plan) {
  return p.shortages.reduce((a, x) => a + x.missing, 0);
}

function cmpArr(a: number[], b: number[]) {
  for (let i = 0; i < a.length; i++) {
    const d = a[i] - b[i];
    if (Math.abs(d) > 1e-9) return d;
  }
  return 0;
}

/** Returns a sort key function for one material's pool. Lower is better. */
export function rankKey(objective: Objective, pool: Plan[], wm: number, wo: number): (p: Plan) => number[] {
  if (objective === 'min-waste')
    return (p) => [
      missing(p), p.metrics.consumed, p.metrics.scrap + p.metrics.processLoss,
      p.metrics.totalCost == null ? 0 : p.metrics.totalCost, -p.metrics.reusableRemnant, p.metrics.operations,
    ];
  if (objective === 'min-operations')
    return (p) => [missing(p), p.metrics.operations, p.metrics.consumed];
  const useCost = pool.length > 0 && pool.every((p) => p.metrics.materialCost != null);
  const mat = (p: Plan) => (useCost ? p.metrics.totalCost || 0 : p.metrics.consumed);
  const minMiss = Math.min(...pool.map(missing));
  const base = pool.filter((p) => missing(p) === minMiss);
  const minMat = Math.max(1e-9, Math.min(...base.map(mat)));
  const minOps = Math.max(1e-9, Math.min(...base.map((p) => p.metrics.operations)));
  const sum = wm + wo || 1;
  return (p) => [missing(p), ((wm / sum) * mat(p)) / minMat + ((wo / sum) * p.metrics.operations) / minOps, p.metrics.consumed];
}

export function aggregateMetrics(plans: Plan[]): PlanMetrics {
  const kinds = new Set(plans.map((p) => p.kind));
  const mixed = kinds.size > 1;
  const sum = (f: (m: PlanMetrics) => number) => plans.reduce((a, p) => a + f(p.metrics), 0);
  const consumed = mixed ? NaN : sum((m) => m.consumed);
  const finished = mixed ? NaN : sum((m) => m.finished);
  const scrap = mixed ? NaN : sum((m) => m.scrap);
  const loss = mixed ? NaN : sum((m) => m.processLoss);
  const costs = plans.map((p) => p.metrics.materialCost);
  const currencies = new Set(plans.map((p) => p.metrics.currency).filter((c) => c != null));
  const matCost = costs.every((c) => c != null) && currencies.size <= 1 ? costs.reduce((a: number, c) => a + (c as number), 0) : null;
  const cutCosts = plans.map((p) => p.metrics.cutCost);
  const cutCost = cutCosts.every((c) => c != null) ? cutCosts.reduce((a: number, c) => a + (c as number), 0) : null;
  return {
    stockPiecesUsed: sum((m) => m.stockPiecesUsed),
    consumed, finished,
    reusableRemnant: mixed ? NaN : sum((m) => m.reusableRemnant),
    scrap, processLoss: loss,
    utilization: mixed || !(consumed > 0) ? NaN : (finished / consumed) * 100,
    wastePercent: mixed || !(consumed > 0) ? NaN : ((scrap + loss) / consumed) * 100,
    cutCount: sum((m) => m.cutCount),
    cutCountEstimated: plans.some((p) => p.metrics.cutCountEstimated),
    distinctPatterns: sum((m) => m.distinctPatterns),
    operations: sum((m) => m.operations),
    partsRequired: sum((m) => m.partsRequired),
    partsProduced: sum((m) => m.partsProduced),
    materialCost: matCost,
    cutCost,
    totalCost: matCost == null ? null : matCost + (cutCost || 0),
    currency: currencies.size === 1 ? Array.from(currencies)[0] : null,
    costNote: Array.from(new Set(plans.map((p) => p.metrics.costNote).filter(Boolean))).join(' '),
  };
}

function makeSolution(objective: Objective, plans: Plan[]): Solution {
  const info = OBJECTIVE_INFO[objective];
  return {
    objective,
    label: info.label,
    description: info.description,
    plans,
    status: plans.some((p) => p.status === 'incomplete') ? 'incomplete' : 'complete',
    metrics: aggregateMetrics(plans),
    signature: plans.map((p) => p.signature).join('##'),
  };
}

/** Choose up to three distinct alternatives from per-material pools. */
export function chooseAlternatives(
  pools: Map<string, Plan[]>,
  wm: number,
  wo: number
): { alternatives: Solution[]; notes: string[] } {
  const mats = Array.from(pools.keys());
  const chosen: Solution[] = [];
  const notes: string[] = [];
  const used = new Set<string>();
  for (const obj of OBJECTIVES) {
    const ranked = new Map<string, Plan[]>();
    for (const m of mats) {
      const pool = pools.get(m)!;
      const key = rankKey(obj, pool, wm, wo);
      const keyed = pool.map((p) => ({ p, k: key(p) }));
      keyed.sort((a, b) => cmpArr(a.k, b.k));
      ranked.set(m, keyed.map((x) => x.p));
    }
    const pick = (alt: Map<string, number>) => mats.map((m) => ranked.get(m)![alt.get(m) || 0]);
    let found: Plan[] | null = null;
    const first = pick(new Map());
    const firstSig = first.map((p) => p.signature).join('##');
    if (!used.has(firstSig)) found = first;
    else {
      const same = chosen.find((c) => c.signature === firstSig);
      notes.push(
        `The best plan for "${OBJECTIVE_INFO[obj].label}" is the same as "${same ? same.label : 'another option'}"; ` +
          'the next-best distinct plan for this goal is shown instead.'
      );
    }
    const maxRank = Math.max(...mats.map((m) => ranked.get(m)!.length));
    for (let r = 1; !found && r < maxRank; r++) {
      for (const m of mats) {
        if (r >= ranked.get(m)!.length) continue;
        const combo = pick(new Map([[m, r]]));
        if (!used.has(combo.map((p) => p.signature).join('##'))) { found = combo; break; }
      }
    }
    if (!found) {
      notes.push(
        `No distinct plan was found for "${OBJECTIVE_INFO[obj].label}": the best plan for this goal is the same as an alternative already shown.`
      );
      continue;
    }
    const sol = makeSolution(obj, found);
    used.add(sol.signature);
    chosen.push(sol);
  }
  if (chosen.length < 3)
    notes.push(
      `Only ${chosen.length} distinct feasible plan${chosen.length === 1 ? '' : 's'} found within the search limit. ` +
        'This happens when the demand allows few different layouts; no plans were invented to fill the gap.'
    );
  return { alternatives: chosen, notes };
}

export async function optimize(problem: Problem, opts: OptimizeOptions = {}): Promise<OptimizeResult> {
  const t0 = Date.now();
  const s = problem.settings;
  const issues = validateProblem(problem);
  const result = (alts: Solution[], notes: string[], n: number, cancelled: boolean, timedOut: boolean): OptimizeResult => ({
    alternatives: alts, issues, notes, candidatesEvaluated: n, elapsedMs: Date.now() - t0, cancelled, timedOut,
    solverVersion: SOLVER_VERSION,
  });
  if (issues.some((i) => i.severity === 'error'))
    return result([], ['Fix the input errors before optimizing.'], 0, false, false);

  const rng = makeRng(s.seed == null ? 12345 : s.seed);
  const matIds = Array.from(new Set(problem.parts.map((p) => p.materialId)));
  const totalParts = problem.parts.reduce((a, p) => a + p.quantity, 0);
  const pools = new Map<string, Plan[]>();
  const notes: string[] = [];
  let evaluated = 0, invalid = 0;
  let cancelled = false, timedOut = false;
  let lastYield = Date.now();
  let start = t0;
  const end = t0 + s.timeLimitMs;

  for (let mi = 0; mi < matIds.length; mi++) {
    const mid = matIds[mi];
    const parts = problem.parts.filter((p) => p.materialId === mid);
    const stock = problem.stock.filter((x) => x.materialId === mid && x.quantity > 0);
    const material = problem.materials.find((m) => m.id === mid);
    const share = parts.reduce((a, p) => a + p.quantity, 0) / totalParts;
    const remainingMats = matIds.length - mi;
    const deadline = mi === matIds.length - 1 ? end : Math.min(end, start + Math.max((end - start) * share, (end - start) / remainingMats));
    const kind = parts[0].kind;
    const shaped = hasShapes(parts);
    const ctx = { materialId: mid, material, parts, stock, settings: s, rng, deadline };
    let gen: Generator<Plan>;
    if (kind === '1d') gen = shaped ? new MiterSolver1D(ctx).candidates() : new Solver1D(ctx).candidates();
    else if (s.cuttingMethod === 'cnc' && shaped) gen = interleave([new NestSolver(ctx).candidates(), new ShapedSolver2D(ctx).candidates()]);
    else gen = new ShapedSolver2D(ctx).candidates();
    const pool = new Map<string, Plan>();
    const vctx = { materials: problem.materials, stock: problem.stock, parts: problem.parts, settings: s };
    for (;;) {
      if (opts.isCancelled && opts.isCancelled()) { cancelled = true; break; }
      const nx = gen.next();
      if (nx.done) break;
      evaluated++;
      const plan = nx.value;
      if (!pool.has(plan.signature)) {
        const errs = verifyPlan(plan, vctx);
        if (errs.length) invalid++;
        else pool.set(plan.signature, plan);
      }
      if (pool.size > 400) prunePool(pool, s.balancedMaterialWeight, s.balancedOperationsWeight);
      if (Date.now() - lastYield > 40) {
        let bestU: number | null = null;
        pool.forEach((p) => { if (p.status === 'complete' && (bestU == null || p.metrics.utilization > bestU)) bestU = p.metrics.utilization; });
        if (opts.onProgress)
          opts.onProgress({
            phase: `Optimizing ${material ? material.name : mid} (${mi + 1}/${matIds.length})`,
            fraction: Math.min(1, (Date.now() - t0) / s.timeLimitMs),
            candidates: evaluated,
            bestUtilization: bestU,
          });
        await tick();
        lastYield = Date.now();
      }
    }
    if (Date.now() >= deadline - 5) timedOut = true;
    pools.set(mid, Array.from(pool.values()));
    if (pool.size === 0) {
      notes.push(`No valid plan could be produced for ${material ? material.name : mid}${cancelled ? ' before the run was cancelled' : ''}.`);
    }
    start = Date.now();
    if (cancelled) break;
  }
  if (invalid > 0) notes.push(`${invalid} candidate plan(s) failed independent validation and were discarded.`);
  const full = Array.from(pools.values()).every((p) => p.length > 0) && pools.size === matIds.length;
  if (!full) {
    if (cancelled) notes.push('Run cancelled before every material had a plan. Run again to get a complete result.');
    return result([], notes, evaluated, cancelled, timedOut);
  }
  const { alternatives, notes: n2 } = chooseAlternatives(pools, s.balancedMaterialWeight, s.balancedOperationsWeight);
  if (cancelled) notes.push('Run cancelled: showing the best validated plans found so far.');
  pools.forEach((pl, mid) => {
    const m = problem.materials.find((x) => x.id === mid);
    const best = pl.find((p) => p.provenMinimumStock);
    if (best) notes.push(`${m ? m.name : mid}: the minimum number of stock pieces is proven (lower bound reached).`);
  });
  return result(alternatives, n2.concat(notes), evaluated, cancelled, timedOut);
}

/** Take candidates from several generators in turn. */
function* interleave(gens: Generator<Plan>[]): Generator<Plan> {
  const live = gens.slice();
  while (live.length)
    for (let k = 0; k < live.length; k++) {
      const it = live[k].next();
      if (it.done) live.splice(k--, 1);
      else yield it.value;
    }
}

function prunePool(pool: Map<string, Plan>, wm: number, wo: number) {
  const all = Array.from(pool.values());
  const keep = new Set<string>();
  for (const obj of OBJECTIVES) {
    const key = rankKey(obj, all, wm, wo);
    all
      .map((p) => ({ p, k: key(p) }))
      .sort((a, b) => cmpArr(a.k, b.k))
      .slice(0, 60)
      .forEach((x) => keep.add(x.p.signature));
  }
  Array.from(pool.keys()).forEach((k) => { if (!keep.has(k)) pool.delete(k); });
}
