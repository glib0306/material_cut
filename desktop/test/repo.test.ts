/* Repository tests: AT-04 approval rule, AT-08 inventory exactly-once, AT-09 interrupted write, FR-18 transfer, FR-14 invalidation. */
import * as fs from 'fs';
import * as os from 'os';
import * as path from 'path';
import schemaSql from '../../shared/schema.sql';
import { Db } from '../src/main/db';
import { Repo, UserError } from '../src/main/repo';
import { optimize } from '../src/core';

function assert(cond: unknown, msg: string): asserts cond {
  if (!cond) throw new Error(msg);
}
async function throwsUser(fn: () => unknown, re: RegExp, msg: string) {
  try {
    await fn();
  } catch (e) {
    assert(e instanceof UserError, `${msg}: expected UserError, got ${(e as Error).message}`);
    assert(re.test((e as Error).message), `${msg}: message "${(e as Error).message}" does not match ${re}`);
    return;
  }
  throw new Error(`${msg}: expected an error`);
}

function tmpFile() {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'smartcut-test-'));
  return path.join(dir, 'smartcut.db');
}

async function seeded(file: string) {
  const { db } = await Db.open(file, schemaSql);
  const repo = new Repo(db);
  const alu = repo.saveMaterial({ name: 'Aluminium profile', kind: '1d' });
  const bar = repo.saveStock({ materialId: alu.id, length: 6000, quantity: 10, unitPrice: 30, currency: 'USD', label: 'Profile 6 m' });
  const prj = repo.createProject({ name: 'Window frames' });
  repo.addParts(prj.id, [
    { code: 'A', name: 'Rail A', materialId: alu.id, length: 2000, quantity: 2 },
    { code: 'B', name: 'Rail B', materialId: alu.id, length: 1000, quantity: 1 },
  ]);
  return { db, repo, alu, bar, prj };
}

export const repoTests: { name: string; fn: () => Promise<void> | void }[] = [
  {
    name: 'AT-08 Inventory: confirmed job updates stock and remnants exactly once',
    fn: async () => {
      const { repo, bar, prj } = await seeded(tmpFile());
      const problem = repo.buildProblem(prj.id);
      const r = await optimize({ ...problem, settings: { ...problem.settings, timeLimitMs: 300 } });
      const sols = repo.saveAlternatives(prj.id, problem, r);
      const best = sols[0];
      await throwsUser(() => repo.confirmProduction(best.id), /Approve/, 'confirm before approval');
      repo.approveSolution(best.id);
      const res = repo.confirmProduction(best.id, { note: 'shift 1' });
      assert(res.solution.approval === 'produced', 'solution should be produced');
      const stock = repo.listStock().find((s) => s.id === bar.id)!;
      assert(stock.quantity === 9, `stock should be 9, got ${stock.quantity}`);
      const rems = repo.listRemnants({ status: 'available' });
      assert(rems.length === 1 && rems[0].length === 991 && rems[0].quantity === 1, `expected one 991 mm remnant, got ${JSON.stringify(rems)}`);
      await throwsUser(() => repo.confirmProduction(best.id), /already confirmed/, 'second confirmation');
      const stock2 = repo.listStock().find((s) => s.id === bar.id)!;
      assert(stock2.quantity === 9, 'repeat confirmation must not deduct again');
      assert(repo.listRemnants().length === 1, 'repeat confirmation must not add remnants again');
      const moves = repo.db.all<{ n: number }>('SELECT COUNT(*) AS n FROM stock_movements')[0].n;
      assert(moves === 2, `expected 2 stock movements, got ${moves}`);
    },
  },
  {
    name: 'AT-08b Remnants are offered to the next job and consumed on confirmation',
    fn: async () => {
      const { repo, alu, prj } = await seeded(tmpFile());
      const p1 = repo.buildProblem(prj.id);
      const s1 = repo.saveAlternatives(prj.id, p1, await optimize({ ...p1, settings: { ...p1.settings, timeLimitMs: 300 } }))[0];
      repo.approveSolution(s1.id);
      repo.confirmProduction(s1.id);
      const prj2 = repo.createProject({ name: 'Second job' });
      repo.savePart(prj2.id, { code: 'S', name: 'Short', materialId: alu.id, length: 900, quantity: 1 });
      const p2 = repo.buildProblem(prj2.id);
      assert(p2.stock.some((s) => s.isRemnant), 'remnant should be offered as stock');
      const s2 = repo.saveAlternatives(prj2.id, p2, await optimize({ ...p2, settings: { ...p2.settings, timeLimitMs: 300 } }))[0];
      assert(s2.plans[0].patterns[0].stockId.startsWith('rem:'), 'remnant should be used first');
      repo.approveSolution(s2.id);
      repo.confirmProduction(s2.id);
      const used = repo.listRemnants().find((r) => r.length === 991)!;
      assert(used.status === 'used' && used.quantity === 0, 'remnant should be marked used');
    },
  },
  {
    name: 'AT-04 Incomplete plan cannot be approved; FR-14 change invalidates approval',
    fn: async () => {
      const { repo, alu, prj } = await seeded(tmpFile());
      const prj2 = repo.createProject({ name: 'Too big' });
      repo.savePart(prj2.id, { code: 'X', name: 'X', materialId: alu.id, length: 5000, quantity: 20 });
      const p = repo.buildProblem(prj2.id);
      const sol = repo.saveAlternatives(prj2.id, p, await optimize({ ...p, settings: { ...p.settings, timeLimitMs: 300 } }))[0];
      assert(sol.status === 'incomplete', 'plan should be incomplete');
      await throwsUser(() => repo.approveSolution(sol.id), /incomplete/, 'approve incomplete');

      const p1 = repo.buildProblem(prj.id);
      const s1 = repo.saveAlternatives(prj.id, p1, await optimize({ ...p1, settings: { ...p1.settings, timeLimitMs: 300 } }))[0];
      repo.approveSolution(s1.id);
      repo.savePart(prj.id, { code: 'C', name: 'C', materialId: alu.id, length: 500, quantity: 1 });
      const after = repo.getSolution(s1.id);
      assert(after.approval === 'candidate' && after.current === false, 'approval should be invalidated by the change');
      await throwsUser(() => repo.approveSolution(s1.id), /changed/, 'approve stale plan');
    },
  },
  {
    name: 'Approval is refused when inventory no longer covers the plan',
    fn: async () => {
      const { repo, bar, prj } = await seeded(tmpFile());
      const p = repo.buildProblem(prj.id);
      const s = repo.saveAlternatives(prj.id, p, await optimize({ ...p, settings: { ...p.settings, timeLimitMs: 300 } }))[0];
      repo.saveStock({ ...repo.listStock().find((x) => x.id === bar.id)!, quantity: 0 });
      await throwsUser(() => repo.approveSolution(s.id), /inventory/, 'approve without stock');
    },
  },
  {
    name: 'AT-09 Interrupted database write leaves saved projects usable',
    fn: async () => {
      const file = tmpFile();
      const { db, repo, prj } = await seeded(file);
      // Simulate a crash after the temp file was written but before the rename.
      repo.updateProject(prj.id, { name: 'Renamed before crash' });
      try { db.persist(false, true); } catch { /* simulated crash */ }
      fs.writeFileSync(file + '.tmp', 'garbage from an interrupted write');
      const { db: db2, recoveredFrom } = await Db.open(file, schemaSql);
      const repo2 = new Repo(db2);
      const p = repo2.getProject(prj.id);
      assert(p.name === 'Renamed before crash', 'last committed state should be intact');
      assert(recoveredFrom === null, 'main file was intact; no recovery needed');
      assert(!fs.existsSync(file + '.tmp'), 'stale temp file should be removed');
      // Now corrupt the main file: the backup must be used.
      db2.persist(true);
      fs.writeFileSync(file, Buffer.from('SQLite format 3\0 but truncated'));
      const { db: db3, recoveredFrom: rec3 } = await Db.open(file, schemaSql);
      assert(rec3 && rec3.endsWith('.bak'), `should recover from backup, got ${rec3}`);
      assert(new Repo(db3).listParts(prj.id).length === 2, 'parts must survive');
    },
  },
  {
    name: 'AT-09b Cancelled solve does not change saved data',
    fn: async () => {
      const file = tmpFile();
      const { repo, prj } = await seeded(file);
      const before = fs.readFileSync(file);
      const p = repo.buildProblem(prj.id);
      const r = await optimize({ ...p, settings: { ...p.settings, timeLimitMs: 10000 } }, { isCancelled: () => true });
      assert(r.cancelled, 'should be cancelled');
      assert(Buffer.compare(before, fs.readFileSync(file)) === 0, 'database file must be unchanged');
    },
  },
  {
    name: 'FR-18 Project export/import round trip with material mapping',
    fn: async () => {
      const a = await seeded(tmpFile());
      const p = a.repo.buildProblem(a.prj.id);
      a.repo.saveAlternatives(a.prj.id, p, await optimize({ ...p, settings: { ...p.settings, timeLimitMs: 300 } }));
      const doc = JSON.parse(JSON.stringify(a.repo.exportProject(a.prj.id, 'test')));
      const b = await seeded(tmpFile()); // has its own "Aluminium profile" material with a different id
      const imported = b.repo.importProject(doc, { mergeStock: false });
      assert(imported.code.startsWith('PRJ-0001-IMPORTED'), `code clash should be renamed, got ${imported.code}`);
      const parts = b.repo.listParts(imported.id);
      assert(parts.length === 2 && parts.every((x) => x.materialId === b.alu.id), 'materials should map by name');
      const sols = b.repo.listSolutions(imported.id);
      assert(sols.length >= 1 && sols.every((s) => s.approval === 'candidate'), 'solutions import as candidates');
      assert(sols[0].plans[0].patterns[0].placements.every((pl) => parts.some((x) => x.id === pl.partId)), 'placement part ids remapped');
      await throwsUser(() => b.repo.importProject({ format: 'other' }, { mergeStock: false }), /not a SmartCut project/, 'bad file');
    },
  },
  {
    name: 'Bulk part entry is all-or-nothing with row messages',
    fn: async () => {
      const { repo, alu, prj } = await seeded(tmpFile());
      await throwsUser(
        () => repo.addParts(prj.id, [
          { code: 'Z1', name: 'ok', materialId: alu.id, length: 100, quantity: 1 },
          { code: 'Z2', name: 'bad', materialId: alu.id, length: -5, quantity: 1 },
          { code: 'Z3', name: 'frac', materialId: alu.id, length: 100, quantity: 2.5 },
        ]),
        /Row 2.*\n.*Row 3/,
        'bulk with errors'
      );
      assert(repo.listParts(prj.id).length === 2, 'no rows should be saved when any row fails');
    },
  },
];

import ExcelJS from 'exceljs';
import { buildReportModel, toDocx, toXlsx, toHtml } from '../src/main/report';

repoTests.push({
  name: 'AT-06 Reports: XLSX and DOCX open and reconcile with the approved plan',
  fn: async () => {
    const { repo, prj } = await seeded(tmpFile());
    const p = repo.buildProblem(prj.id);
    const sol = repo.saveAlternatives(prj.id, p, await optimize({ ...p, settings: { ...p.settings, timeLimitMs: 300 } }))[0];
    repo.approveSolution(sol.id);
    const s2 = repo.getSolution(sol.id);
    // 1x1 white PNG as a diagram stand-in
    const png = 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8/5+hHgAHggJ/PchI7wAAAABJRU5ErkJggg==';
    const model = buildReportModel(repo.getProject(prj.id), s2, [{ planIndex: 0, patternIndex: 0, png, width: 10, height: 5 }], 'ACME');
    const xbuf = await toXlsx(model);
    const wb = new ExcelJS.Workbook();
    await wb.xlsx.load(xbuf);
    const names = wb.worksheets.map((w) => w.name);
    for (const n of ['Summary', 'Parts required vs produced', 'Cutting patterns and repetition', 'Stock consumption', 'Remnants (off-cuts)', 'Diagrams'])
      assert(names.includes(n), `sheet ${n} missing: ${names.join(', ')}`);
    const parts = wb.getWorksheet('Parts required vs produced')!;
    let req = 0, prod = 0;
    parts.eachRow((r, i) => { if (i > 3) { req += Number(r.getCell(5).value); prod += Number(r.getCell(6).value); } });
    assert(req === 3 && prod === 3, `required/produced totals ${req}/${prod}`);
    const sum = wb.getWorksheet('Summary')!;
    let text = '';
    sum.eachRow((r) => { text += r.values!.toString() + '\n'; });
    assert(text.includes('PRJ-0001') && text.includes('millimetres') && text.includes('kerf 3 mm') && text.includes('APPROVED'), 'summary must carry project id, units, assumptions, approval');
    const dbuf = await toDocx(model);
    const JSZip = require('jszip');
    const zip = await JSZip.loadAsync(dbuf);
    const xml: string = await zip.file('word/document.xml').async('string');
    assert(xml.includes('PRJ-0001') && xml.includes('Cutting patterns and repetitions') && xml.includes('Rail A'), 'docx content');
    assert(Object.keys(zip.files).some((f) => f.startsWith('word/media/')), 'docx diagram image embedded');
    assert(toHtml(model).includes('data:image/png;base64,'), 'html has diagram');
  },
});

repoTests.push({
  name: 'Shapes: schema v1 database migrates to v2; shapes and profile height round-trip through save, solve and export/import',
  fn: async () => {
    // A v1 database: the old tables without the new columns.
    const file = tmpFile();
    const v1 = schemaSql
      .replace(/\s*profile_height REAL,[^\n]*/, '')
      .replace(/\s*shape_json   TEXT,[^\n]*/, '');
    assert(!/profile_height REAL|shape_json +TEXT/.test(v1), 'test setup: v1 schema still has the new columns');
    {
      const { db } = await Db.open(file, v1);
      db.run("UPDATE meta SET value = '1' WHERE key = 'schema_version'");
      db.persist(true);
      db.close();
    }
    const { db } = await Db.open(file, schemaSql);
    const ver = db.get<{ value: string }>("SELECT value FROM meta WHERE key = 'schema_version'");
    assert(ver && ver.value === '2', `schema_version should be 2, got ${ver && ver.value}`);
    const repo = new Repo(db);
    const tube = repo.saveMaterial({ name: 'Tube 40', kind: '1d', profileHeight: 40 });
    assert(tube.profileHeight === 40, 'profile height saved');
    const ply = repo.saveMaterial({ name: 'Ply', kind: '2d' });
    repo.saveStock({ materialId: tube.id, length: 6000, quantity: 3 });
    repo.saveStock({ materialId: ply.id, length: 2440, width: 1220, quantity: 3 });
    const prj = repo.createProject({ name: 'Shapes' });
    await throwsUser(
      () => repo.savePart(prj.id, { code: 'BAD', materialId: ply.id, length: 100, width: 100, quantity: 1, shape: { type: 'lshape', cutLength: 200, cutWidth: 10 } }),
      /notch/, 'invalid shape is refused');
    repo.addParts(prj.id, [
      { code: 'F', name: 'Frame', materialId: tube.id, length: 900, quantity: 4, shape: { type: 'miter', left: 45, right: 45 } },
      { code: 'C', name: 'Disc', materialId: ply.id, length: 500, width: 500, quantity: 2, shape: { type: 'circle' } },
      { code: 'R', name: 'Panel', materialId: ply.id, length: 600, width: 400, quantity: 1, shape: { type: 'rect' } },
    ]);
    const parts = repo.listParts(prj.id);
    assert(parts.find((p) => p.code === 'C')!.shape!.type === 'circle', 'circle stored');
    assert(parts.find((p) => p.code === 'R')!.shape === null, 'rectangle stored as null');
    const problem = repo.buildProblem(prj.id);
    assert(problem.materials.find((m) => m.id === tube.id)!.profileHeight === 40, 'profile height reaches the solver');
    const r = await optimize({ ...problem, settings: { ...problem.settings, timeLimitMs: 400 } });
    assert(r.alternatives.length > 0, `no plan: ${r.notes.join(' ')} ${r.issues.map((i) => i.message).join(' ')}`);
    repo.saveAlternatives(prj.id, problem, r);
    const doc = repo.exportProject(prj.id, 'test');
    const copy = repo.importProject(JSON.parse(JSON.stringify(doc)), { mergeStock: false });
    const back = repo.listParts(copy.id);
    assert(back.find((p) => p.code === 'F')!.shape!.type === 'miter', 'mitre survives export/import');
    assert(back.find((p) => p.code === 'C')!.shape!.type === 'circle', 'circle survives export/import');
  },
});
