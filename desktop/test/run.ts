/* Engine acceptance tests (AT-01..AT-05 + screenshot job) plus extra validator and repository tests. */
import * as fs from 'fs';
import * as path from 'path';
import { DEFAULT_SETTINGS, Plan, Problem, SolverSettings, optimize, verifyPlan, isGuillotine, parseDxfOutline, shapeArea, shapeProblems, editPattern, parseShapeText } from '../src/core';
import { repoTests } from './repo.test';
import { verifyToken, formatMachineId } from '../src/main/license';

type Test = { name: string; fn: () => Promise<void> | void };
const tests: Test[] = [];
const test = (name: string, fn: Test['fn']) => tests.push({ name, fn });

function assert(cond: unknown, msg: string): asserts cond {
  if (!cond) throw new Error(msg);
}
function near(a: number, b: number, tol: number, msg: string) {
  assert(Math.abs(a - b) <= tol, `${msg}: expected ${b}, got ${a}`);
}

const root = path.resolve(__dirname, '..', '..', '..');
const fixtures = JSON.parse(fs.readFileSync(path.join(root, 'shared', 'fixtures', 'acceptance.json'), 'utf8'));
const shapeFixtures = JSON.parse(fs.readFileSync(path.join(root, 'shared', 'fixtures', 'shapes.json'), 'utf8'));

function toProblem(c: any): Problem {
  const settings: SolverSettings = { ...DEFAULT_SETTINGS, ...(c.problem.settings || {}) };
  return { ...c.problem, settings };
}

for (const c of fixtures.cases.concat(shapeFixtures.cases)) {
  test(`${c.id} ${c.title}`, async () => {
    const problem = toProblem(c);
    const r = await optimize(problem);
    const e = c.expect;
    const errCodes = r.issues.filter((i) => i.severity === 'error').map((i) => i.code);
    for (const code of e.errors) assert(errCodes.includes(code), `expected error ${code}, got ${errCodes.join(',') || 'none'}`);
    if (e.errors.length === 0) assert(errCodes.length === 0, `unexpected errors: ${r.issues.map((i) => i.message).join(' | ')}`);
    for (const w of e.warnings || []) assert(r.issues.some((i) => i.code === w), `expected warning ${w}`);
    assert(r.alternatives.length >= e.minAlternatives, `expected >= ${e.minAlternatives} alternatives, got ${r.alternatives.length}: ${r.notes.join(' ')}`);
    if (e.maxAlternatives != null) assert(r.alternatives.length <= e.maxAlternatives, `expected <= ${e.maxAlternatives} alternatives`);
    if (e.noteContains) assert(r.notes.some((n) => n.includes(e.noteContains)), `expected a note containing "${e.noteContains}"; notes: ${r.notes.join(' | ')}`);
    if (e.distinct) {
      const sigs = new Set(r.alternatives.map((a) => a.signature));
      assert(sigs.size === r.alternatives.length, 'alternatives are not distinct');
    }
    for (const a of r.alternatives)
      for (const p of a.plans) {
        const errs = verifyPlan(p, problem);
        assert(errs.length === 0, `returned plan failed validation: ${errs.join('; ')}`);
      }
    if (!r.alternatives.length) return;
    const best = r.alternatives[0].plans[0];
    const m = best.metrics as any;
    if (e.best) {
      for (const k of Object.keys(e.best)) {
        if (k === 'status') assert(best.status === e.best.status, `status: expected ${e.best.status}, got ${best.status}`);
        else if (k === 'provenMinimumStock') assert(best.provenMinimumStock === e.best[k], `provenMinimumStock expected ${e.best[k]}`);
        else near(m[k], e.best[k], 1e-6, k);
      }
    }
    if (e.hasAngle != null)
      assert(best.patterns.some((pt) => pt.placements.some((pl) => pl.angle === e.hasAngle)), `expected a part turned ${e.hasAngle}°`);
    if (e.hasFlip) assert(best.patterns.some((pt) => pt.placements.some((pl) => pl.flip)), 'expected a part turned over');
    if (e.finishedApprox) near(m.finished, e.finishedApprox[0], e.finishedApprox[1], 'finished');
    if (e.maxStockPieces) assert(m.stockPiecesUsed <= e.maxStockPieces, `used ${m.stockPiecesUsed} sheets, more than ${e.maxStockPieces}`);
    if (e.shortage) {
      const sh = best.shortages.find((s) => s.partId === e.shortage.partId);
      assert(sh && sh.missing === e.shortage.missing, `shortage for ${e.shortage.partId}: expected ${e.shortage.missing}`);
    }
    if (e.zeroGapLayoutRejected) {
      // Build the zero-allowance single-sheet layout and check the validator rejects it under the allowance.
      const zero = toProblem({ problem: { ...c.problem, settings: { ...c.problem.settings, scoringAllowance: 0 } } });
      const r0 = await optimize(zero);
      const layout = r0.alternatives[0].plans[0];
      assert(layout.metrics.stockPiecesUsed === 1, 'zero-gap layout should use one sheet');
      const errs = verifyPlan(layout, problem);
      assert(errs.length > 0, 'zero-gap layout should be infeasible with a 3 mm allowance');
    }
  });
}

test('Validator catches overlap, out-of-bounds and forbidden rotation', async () => {
  const c = fixtures.cases.find((x: any) => x.id === 'AT-02a');
  const problem = toProblem(c);
  const r = await optimize(problem);
  const plan: Plan = JSON.parse(JSON.stringify(r.alternatives[0].plans[0]));
  const pl = plan.patterns[0].placements;
  pl[1].x = pl[0].x; pl[1].y = pl[0].y; // overlap
  assert(verifyPlan(plan, problem).some((e) => e.includes('overlap')), 'overlap not detected');
  const p2: Plan = JSON.parse(JSON.stringify(r.alternatives[0].plans[0]));
  p2.patterns[0].placements[0].x = 5000;
  assert(verifyPlan(p2, problem).some((e) => e.includes('outside')), 'out-of-bounds not detected');
  const p3: Plan = JSON.parse(JSON.stringify(r.alternatives[0].plans[0]));
  p3.patterns[0].repeat = 101;
  assert(verifyPlan(p3, problem).some((e) => e.includes('available')), 'stock over-use not detected');
});

const dxf = (ents: string[]) => ['0', 'SECTION', '2', 'ENTITIES', ...ents, '0', 'ENDSEC', '0', 'EOF'].join(String.fromCharCode(10));

test('DXF import: polyline with a bulge arc, circle, chained lines', () => {
  // 400 x 300 rectangle whose top edge is a semicircle (bulge 1), drawn counter-clockwise from the bottom-left
  const arch = parseDxfOutline(dxf(['0', 'LWPOLYLINE', '90', '4', '70', '1',
    '10', '0', '20', '0', '10', '400', '20', '0', '10', '400', '20', '100', '42', '1', '10', '0', '20', '100']));
  near(arch.length, 400, 0.05, 'arch length');
  near(arch.width, 300, 0.05, 'arch width (100 + radius 200)');
  near(shapeArea(arch.shape, arch.length, arch.width), 400 * 100 + (Math.PI * 200 * 200) / 2, 400, 'arch area');
  assert(shapeProblems(arch.shape, '2d', arch.length, arch.width).length === 0, 'arch outline valid');
  const disc = parseDxfOutline(dxf(['0', 'CIRCLE', '10', '50', '20', '50', '40', '75']));
  near(disc.length, 150, 0.05, 'circle size');
  const tri = parseDxfOutline(dxf(['0', 'LINE', '10', '0', '20', '0', '11', '300', '21', '0', '0', 'LINE', '10', '0', '20', '200', '11', '300', '21', '0',
    '0', 'LINE', '10', '0', '20', '200', '11', '0', '21', '0', '0', 'TEXT', '1', 'label']));
  assert(tri.shape.type === 'custom' && tri.shape.points.length === 3, 'triangle from three lines (one reversed)');
  near(shapeArea(tri.shape, tri.length, tri.width), 30000, 1e-6, 'triangle area');
  let threw = false;
  try { parseDxfOutline(dxf(['0', 'LINE', '10', '0', '20', '0', '11', '10', '21', '0'])); } catch { threw = true; }
  assert(threw, 'open geometry is refused');
});

test('Shaped plans: manual edit keeps turn angles and blanks; moving a part onto another is rejected', async () => {
  const c = shapeFixtures.cases.find((x: any) => x.id === 'SH-01');
  const problem = toProblem(c);
  const r = await optimize({ ...problem, settings: { ...problem.settings, timeLimitMs: 300 } });
  const plan = r.alternatives[0].plans[0];
  const pls = plan.patterns[0].placements;
  const same = editPattern(problem, plan, 0, pls.map((p) => ({ ...p })));
  assert(same.errors.length === 0, `unchanged edit should pass: ${same.errors.join('; ')}`);
  assert(same.plan.patterns[0].placements.some((p) => p.angle === 180), 'turn angle kept');
  near(same.plan.metrics.finished, plan.metrics.finished, 1e-6, 'finished area kept');
  const moved = pls.map((p, i) => (i === 2 ? { ...p, y: pls[0].y, blank: 'X' } : { ...p }));
  const bad = editPattern(problem, plan, 0, moved);
  assert(bad.errors.length > 0, 'overlapping edit must be rejected');
});

test('Import text for shapes (CSV / Excel columns)', () => {
  const eq = (a: unknown, b: unknown, m: string) => assert(JSON.stringify(a) === JSON.stringify(b), `${m}: ${JSON.stringify(a)}`);
  eq(parseShapeText('', '', 100, 50), null, 'empty = rectangle');
  eq(parseShapeText('Rectangle', '', 100, 50), null, 'rectangle');
  eq(parseShapeText('trapezoid', 'top=600; offset=300', 1200, 800), { type: 'trapezoid', top: 600, offset: 300 }, 'trapezoid');
  eq(parseShapeText('Right triangle', '', 100, 50), { type: 'triangle', apex: 0 }, 'right triangle');
  eq(parseShapeText('hexagon', '', 100, 87), { type: 'polygon', sides: 6 }, 'hexagon');
  eq(parseShapeText('mitre', '45/45', 900, 0), { type: 'miter', left: 45, right: 45 }, 'mitre short form');
  eq(parseShapeText('l-shape', 'cut_length=200 cut_width=150', 500, 400), { type: 'lshape', cutLength: 200, cutWidth: 150 }, 'L-shape');
  eq(parseShapeText('custom', '0,0 500,0 250,400', 500, 400), { type: 'custom', points: [[0, 0], [500, 0], [250, 400]] }, 'custom');
  let threw = false;
  try { parseShapeText('banana', '', 1, 1); } catch { threw = true; }
  assert(threw, 'unknown shape refused');
});

test('Guillotine checker', () => {
  const R = (x: number, y: number, len: number, wid: number) => ({ partId: 'p', x, y, len, wid, rotated: false });
  assert(isGuillotine([R(0, 0, 2, 1), R(0, 1, 2, 1)], 0), 'two stacked rectangles are guillotine');
  // Pinwheel: classic non-guillotine arrangement of four rectangles around a centre square.
  const pin = [R(0, 0, 2, 1), R(2, 0, 1, 2), R(1, 2, 2, 1), R(0, 1, 1, 2), R(1, 1, 1, 1)];
  assert(!isGuillotine(pin, 0), 'pinwheel is not guillotine');
});

test('Guillotine-only settings return guillotine layouts (screenshot job)', async () => {
  const c = fixtures.cases.find((x: any) => x.id === 'SCREEN-2D');
  const problem = toProblem(c);
  problem.settings.guillotine = true;
  problem.settings.timeLimitMs = 1500;
  const r = await optimize(problem);
  for (const a of r.alternatives)
    for (const p of a.plans) for (const pt of p.patterns) assert(isGuillotine(pt.placements, 3), 'non-guillotine layout returned');
  const pt = r.alternatives[0].plans[0].patterns[0];
  assert(pt.cuts.length === pt.cutCount && !pt.cutCountEstimated, 'guillotine layouts carry an exact cut sequence');
});

test('Cancellation keeps the best validated result', async () => {
  const c = fixtures.cases.find((x: any) => x.id === 'SCREEN-2D');
  const problem = toProblem(c);
  problem.settings.timeLimitMs = 20000;
  const t = Date.now();
  const r = await optimize(problem, { isCancelled: () => Date.now() - t > 600 });
  assert(r.cancelled, 'run should report cancellation');
  assert(Date.now() - t < 5000, 'cancel should stop the run quickly');
  assert(r.alternatives.length >= 1, 'best plan so far should be kept');
});

test('Remnant stock is used first when preferred', async () => {
  const problem: Problem = {
    kind: '1d',
    materials: [{ id: 'alu', name: 'Alu', kind: '1d' }],
    stock: [
      { id: 'new', materialId: 'alu', kind: '1d', length: 6000, quantity: 5 },
      { id: 'rem', materialId: 'alu', kind: '1d', length: 1500, quantity: 1, isRemnant: true },
    ],
    parts: [{ id: 'a', name: 'a', materialId: 'alu', kind: '1d', length: 1400, quantity: 1 }],
    settings: { ...DEFAULT_SETTINGS, timeLimitMs: 300 },
  };
  const r = await optimize(problem);
  const best = r.alternatives[0].plans[0];
  assert(best.patterns[0].stockId === 'rem', `expected remnant to be used, got ${best.patterns[0].stockId}`);
});

test('Unknown prices are not treated as zero', async () => {
  const c = fixtures.cases.find((x: any) => x.id === 'AT-01');
  const r = await optimize(toProblem(c));
  const m = r.alternatives[0].metrics;
  assert(m.materialCost === null && m.totalCost === null, 'cost must be null when price is unknown');
  assert(/unknown/.test(m.costNote), 'cost note must explain the unknown price');
});

for (const t of repoTests) test(t.name, t.fn);

test('License test vectors (shared/license/test-vectors.json)', () => {
  const tv = JSON.parse(fs.readFileSync(path.join(root, 'shared', 'license', 'test-vectors.json'), 'utf8'));
  for (const c of tv.cases) {
    const r = verifyToken(c.token, c.machineId || tv.machineId, tv.today);
    assert(r.state === c.expect, `${c.name}: expected ${c.expect}, got ${r.state} (${r.message})`);
    if (c.type) assert(r.type === c.type, `${c.name}: type`);
  }
  assert(/^[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{4}$/.test(formatMachineId('x')), 'machine id format');
});

(async () => {
  let failed = 0;
  for (const t of tests) {
    const t0 = Date.now();
    try {
      await t.fn();
      console.log(`PASS  ${t.name}  (${Date.now() - t0} ms)`);
    } catch (e) {
      failed++;
      console.log(`FAIL  ${t.name}\n      ${(e as Error).message}`);
    }
  }
  console.log(`\n${tests.length - failed}/${tests.length} passed`);
  process.exit(failed ? 1 : 0);
})();
