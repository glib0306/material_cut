/** Manual layout adjustment (FR-15): rebuild an edited pattern and revalidate the whole plan. */
import { Pattern, Placement, Plan, Problem } from './types';
import { buildPlan, layoutBar } from './layout';
import { Solver2D } from './solver2d';
import { verifyPlan } from './verify';
import { hasShapes } from './validateInput';
import { layoutMiterBar } from './miter1d';
import { isRectShape, shapeOf, shapingCuts } from './shapes';
import { toContourPattern } from './shaped2d';

export function editPattern(problem: Problem, plan: Plan, patternIndex: number, placements: Placement[]): { plan: Plan; errors: string[] } {
  const s = problem.settings;
  const parts = problem.parts.filter((p) => p.materialId === plan.materialId);
  const stock = problem.stock.filter((x) => x.materialId === plan.materialId);
  const old = plan.patterns[patternIndex];
  const t = stock.findIndex((x) => x.id === old.stockId);
  if (t < 0) return { plan, errors: ['The stock of this pattern is no longer in the input.'] };
  let pat: Pattern;
  const material = problem.materials.find((m) => m.id === plan.materialId);
  const h = material && material.profileHeight ? material.profileHeight : 0;
  const shaped = hasShapes(parts);
  if (plan.kind === '1d' && shaped) {
    // Mitred bars: the order and the turn-over of each part are kept; positions follow the kerf rule.
    const ordered = placements.slice().sort((a, b) => a.x - b.x);
    const items = ordered.map((p) => ({ part: parts.find((x) => x.id === p.partId)!, flip: !!p.flip }));
    if (items.some((it) => !it.part)) return { plan, errors: ['A part of this pattern is no longer in the input.'] };
    const laid = layoutMiterBar(stock[t], items, s, h);
    if (!laid) return { plan, errors: ['The parts no longer fit on this bar.'] };
    pat = laid;
  } else if (plan.kind === '1d') {
    // 1D edits change the order of parts on the bar; positions follow the cut convention.
    const ordered = placements.slice().sort((a, b) => a.x - b.x);
    pat = layoutBar(stock[t], ordered.map((p) => p.partId), ordered.map((p) => p.len), s);
  } else {
    const solver = new Solver2D({ materialId: plan.materialId, material: problem.materials.find((m) => m.id === plan.materialId), parts, stock, settings: s, rng: Math.random, deadline: 0 });
    pat = solver.rebuildPattern(t, placements);
    if (s.cuttingMethod === 'cnc') pat = toContourPattern({ ...pat, scrapByDifference: shaped || undefined }, s.trim);
    else if (shaped) {
      // shaping cuts: one set per blank; a pair shares its slanted cut
      const seen = new Set<string>();
      let extra = 0;
      for (const pl of placements) {
        const part = parts.find((x) => x.id === pl.partId);
        if (!part || isRectShape(part.shape)) continue;
        extra += shapingCuts(shapeOf(part), part.length, part.width || 0);
        if (pl.blank) { if (seen.has(pl.blank)) extra--; seen.add(pl.blank); }
      }
      pat = { ...pat, cutCount: pat.cutCount + extra, scrapByDifference: true };
    }
  }
  pat.repeat = old.repeat;
  const patterns = plan.patterns.map((p, i) => (i === patternIndex ? pat : p));
  const next = buildPlan(plan.kind, plan.materialId, 'Manual edit', patterns, parts, stock, s, shaped ? null : plan.stockLowerBound, h);
  return { plan: next, errors: verifyPlan(next, problem) };
}
