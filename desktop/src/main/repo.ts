/**
 * Repository and application services over the local SQLite database.
 * All SQL is parameterised (NFR-04). Multi-row changes run in one transaction (FR-17, AT-08).
 */
import { randomBytes } from 'crypto';
import { Db, Row } from './db';
import {
  DEFAULT_SETTINGS, Kind, OptimizeResult, Plan, Problem, SolverSettings, SOLVER_VERSION, StockItem, Material, PartDemand,
} from '../core/types';
import { verifyPlan } from '../core/verify';
import { isRectShape, shapeProblems, ShapeSpec } from '../core/shapes';
import {
  AppSettings, DashboardStats, MaterialRec, PartRec, ProductionEventRec, ProductionInput, ProjectRec, ProjectSummary,
  RemnantRec, RemnantStatus, SolutionRec, StockRec,
} from '../shared/model';

export class UserError extends Error {
  constructor(message: string) {
    super(message);
    this.name = 'UserError';
  }
}

export function newId(): string {
  const b = randomBytes(16);
  b[6] = (b[6] & 0x0f) | 0x40;
  b[8] = (b[8] & 0x3f) | 0x80;
  const h = b.toString('hex');
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`;
}

const now = () => new Date().toISOString();
const num = (v: unknown): number | null => (v == null ? null : Number(v));
const str = (v: unknown): string | null => (v == null ? null : String(v));

export const DEFAULT_APP_SETTINGS: AppSettings = {
  language: 'en',
  theme: 'blue',
  lengthUnit: 'mm',
  areaUnit: 'm2',
  decimals: 1,
  showPartLabels: true,
  defaultSolver: { ...DEFAULT_SETTINGS },
  companyName: '',
};

const REMNANT_PREFIX = 'rem:';

function parseShape(v: unknown): ShapeSpec | null {
  if (v == null || v === '') return null;
  try {
    const s = JSON.parse(String(v));
    return s && typeof s.type === 'string' && !isRectShape(s) ? (s as ShapeSpec) : null;
  } catch {
    return null;
  }
}
function shapeJson(s: ShapeSpec | null | undefined): string | null {
  return s && !isRectShape(s) ? JSON.stringify(s) : null;
}

function mapMaterial(r: Row): MaterialRec {
  return { id: String(r.id), name: String(r.name), kind: r.kind as Kind, thickness: num(r.thickness), hasGrain: !!r.has_grain, note: str(r.note), profileHeight: num(r.profile_height) };
}
function mapStock(r: Row): StockRec {
  return {
    id: String(r.id), materialId: String(r.material_id), kind: r.kind as Kind, label: str(r.label),
    length: Number(r.length), width: num(r.width), quantity: Number(r.quantity), unitPrice: num(r.unit_price),
    currency: str(r.currency), note: str(r.note),
  };
}
function mapRemnant(r: Row): RemnantRec {
  return {
    id: String(r.id), materialId: String(r.material_id), kind: r.kind as Kind, length: Number(r.length), width: num(r.width),
    quantity: Number(r.quantity), status: r.status as RemnantStatus, sourceStockId: str(r.source_stock_id),
    sourceSolutionId: str(r.source_solution_id), note: str(r.note), createdAt: String(r.created_at),
  };
}
function mapProject(r: Row): ProjectRec {
  return {
    id: String(r.id), code: String(r.code), name: String(r.name), customer: str(r.customer), status: r.status as any,
    revision: Number(r.revision), settings: { ...DEFAULT_SETTINGS, ...JSON.parse(String(r.settings_json)) },
    note: str(r.note), createdAt: String(r.created_at), updatedAt: String(r.updated_at),
  };
}
function mapPart(r: Row): PartRec {
  return {
    id: String(r.id), projectId: String(r.project_id), code: String(r.code), name: String(r.name), materialId: String(r.material_id),
    kind: r.kind as Kind, length: Number(r.length), width: num(r.width), quantity: Number(r.quantity),
    rotation: r.rotation === 'fixed' ? 'fixed' : 'allowed', followGrain: !!r.follow_grain, note: str(r.note), sort: Number(r.sort),
    shape: parseShape(r.shape_json),
  };
}
function mapSolution(r: Row): SolutionRec {
  return {
    id: String(r.id), projectId: String(r.project_id), inputRevision: Number(r.input_revision), objective: r.objective as any,
    label: String(r.label), status: r.status as any, approval: r.approval as any, metrics: JSON.parse(String(r.metrics_json)),
    plans: JSON.parse(String(r.plans_json)), inputSnapshot: JSON.parse(String(r.input_snapshot_json)),
    settings: JSON.parse(String(r.settings_json)), solverVersion: String(r.solver_version),
    notes: r.notes_json ? JSON.parse(String(r.notes_json)) : [], manualEdit: !!r.manual_edit, createdAt: String(r.created_at),
    approvedAt: str(r.approved_at), producedAt: str(r.produced_at),
  };
}

function checkDims(kind: Kind, length: number, width: number | null | undefined, what: string) {
  if (!(typeof length === 'number' && isFinite(length) && length > 0)) throw new UserError(`${what}: length must be a positive number.`);
  if (kind === '2d' && !(typeof width === 'number' && isFinite(width) && width > 0))
    throw new UserError(`${what}: width must be a positive number.`);
}
function checkQty(q: number, min: number, what: string) {
  if (!(Number.isInteger(q) && q >= min)) throw new UserError(`${what}: quantity must be a whole number of ${min} or more.`);
}

export class Repo {
  constructor(public db: Db) {}

  // ---------- app settings & license ----------
  getAppSettings(): AppSettings {
    const r = this.db.get<{ value: string }>('SELECT value FROM meta WHERE key = ?', ['app_settings']);
    const saved = r ? JSON.parse(r.value) : {};
    return { ...DEFAULT_APP_SETTINGS, ...saved, defaultSolver: { ...DEFAULT_SETTINGS, ...(saved.defaultSolver || {}) } };
  }
  saveAppSettings(s: AppSettings): AppSettings {
    this.db.tx(() => this.setMeta('app_settings', JSON.stringify(s)));
    return this.getAppSettings();
  }
  getMeta(key: string): string | null {
    const r = this.db.get<{ value: string }>('SELECT value FROM meta WHERE key = ?', [key]);
    return r ? r.value : null;
  }
  setMeta(key: string, value: string | null) {
    this.db.tx(() => {
      if (value == null) this.db.run('DELETE FROM meta WHERE key = ?', [key]);
      else this.db.run('INSERT INTO meta(key, value) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value', [key, value]);
    });
  }

  // ---------- materials ----------
  listMaterials(): MaterialRec[] {
    return this.db.all('SELECT * FROM materials ORDER BY name COLLATE NOCASE').map(mapMaterial);
  }
  saveMaterial(m: Partial<MaterialRec> & { name: string; kind: Kind }): MaterialRec {
    if (!m.name || !m.name.trim()) throw new UserError('Material name is required.');
    if (m.kind !== '1d' && m.kind !== '2d') throw new UserError('Material type must be Bar (1D) or Sheet (2D).');
    if (m.thickness != null && !(m.thickness > 0)) throw new UserError('Thickness must be positive or empty.');
    if (m.profileHeight != null && !(m.profileHeight > 0)) throw new UserError('Profile height must be positive or empty.');
    const ph = m.kind === '1d' && m.profileHeight != null ? m.profileHeight : null;
    const id = m.id || newId();
    this.db.tx(() => {
      const ex = this.db.get<Row>('SELECT * FROM materials WHERE id = ?', [id]);
      if (ex) {
        if (ex.kind !== m.kind) {
          const used = this.db.get<{ n: number }>(
            'SELECT (SELECT COUNT(*) FROM stock WHERE material_id = ?) + (SELECT COUNT(*) FROM parts WHERE material_id = ?) AS n', [id, id]);
          if (used && used.n > 0) throw new UserError('Cannot change the type of a material that already has stock or parts.');
        }
        this.db.run('UPDATE materials SET name=?, kind=?, thickness=?, has_grain=?, note=?, profile_height=?, updated_at=? WHERE id=?',
          [m.name.trim(), m.kind, m.thickness ?? null, m.hasGrain ? 1 : 0, m.note ?? null, ph, now(), id]);
      } else {
        this.db.run('INSERT INTO materials(id, name, kind, thickness, has_grain, note, profile_height, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?)',
          [id, m.name.trim(), m.kind, m.thickness ?? null, m.hasGrain ? 1 : 0, m.note ?? null, ph, now(), now()]);
      }
    });
    return mapMaterial(this.db.get<Row>('SELECT * FROM materials WHERE id = ?', [id])!);
  }
  deleteMaterial(id: string) {
    const used = this.db.get<{ n: number }>(
      'SELECT (SELECT COUNT(*) FROM stock WHERE material_id = ?) + (SELECT COUNT(*) FROM parts WHERE material_id = ?) + (SELECT COUNT(*) FROM remnants WHERE material_id = ?) AS n',
      [id, id, id]);
    if (used && used.n > 0) throw new UserError('This material is still used by stock, remnants or parts. Remove those first.');
    this.db.tx(() => this.db.run('DELETE FROM materials WHERE id = ?', [id]));
  }

  // ---------- stock ----------
  listStock(materialId?: string): StockRec[] {
    return (materialId
      ? this.db.all('SELECT * FROM stock WHERE material_id = ? ORDER BY length DESC', [materialId])
      : this.db.all('SELECT s.* FROM stock s JOIN materials m ON m.id = s.material_id ORDER BY m.name COLLATE NOCASE, s.length DESC')
    ).map(mapStock);
  }
  saveStock(s: Partial<StockRec> & { materialId: string; length: number; quantity: number }): StockRec {
    const mat = this.db.get<Row>('SELECT * FROM materials WHERE id = ?', [s.materialId]);
    if (!mat) throw new UserError('Choose a material for this stock item.');
    const kind = mat.kind as Kind;
    checkDims(kind, s.length, s.width, 'Stock');
    checkQty(s.quantity, 0, 'Stock');
    if (s.unitPrice != null && !(s.unitPrice >= 0)) throw new UserError('Unit price must be zero or positive, or empty when unknown.');
    const id = s.id || newId();
    this.db.tx(() => {
      const ex = this.db.get('SELECT id FROM stock WHERE id = ?', [id]);
      const vals = [s.materialId, kind, s.label ?? null, s.length, kind === '2d' ? s.width ?? null : null, s.quantity,
        s.unitPrice ?? null, s.unitPrice != null ? s.currency || 'USD' : s.currency ?? null, s.note ?? null, now()];
      if (ex) this.db.run('UPDATE stock SET material_id=?, kind=?, label=?, length=?, width=?, quantity=?, unit_price=?, currency=?, note=?, updated_at=? WHERE id=?', [...vals, id]);
      else this.db.run('INSERT INTO stock(material_id, kind, label, length, width, quantity, unit_price, currency, note, updated_at, id) VALUES (?,?,?,?,?,?,?,?,?,?,?)', [...vals, id]);
    });
    return mapStock(this.db.get<Row>('SELECT * FROM stock WHERE id = ?', [id])!);
  }
  deleteStock(id: string) {
    this.db.tx(() => this.db.run('DELETE FROM stock WHERE id = ?', [id]));
  }

  // ---------- remnants ----------
  listRemnants(filter: { materialId?: string; status?: RemnantStatus } = {}): RemnantRec[] {
    const where: string[] = [];
    const p: string[] = [];
    if (filter.materialId) { where.push('material_id = ?'); p.push(filter.materialId); }
    if (filter.status) { where.push('status = ?'); p.push(filter.status); }
    return this.db
      .all(`SELECT * FROM remnants ${where.length ? 'WHERE ' + where.join(' AND ') : ''} ORDER BY created_at DESC`, p)
      .map(mapRemnant);
  }
  saveRemnant(r: Partial<RemnantRec> & { materialId: string; length: number; quantity: number }): RemnantRec {
    const mat = this.db.get<Row>('SELECT * FROM materials WHERE id = ?', [r.materialId]);
    if (!mat) throw new UserError('Choose a material for this remnant.');
    const kind = mat.kind as Kind;
    checkDims(kind, r.length, r.width, 'Remnant');
    checkQty(r.quantity, 0, 'Remnant');
    const id = r.id || newId();
    this.db.tx(() => {
      const ex = this.db.get('SELECT id FROM remnants WHERE id = ?', [id]);
      if (ex)
        this.db.run('UPDATE remnants SET material_id=?, kind=?, length=?, width=?, quantity=?, status=?, note=?, updated_at=? WHERE id=?',
          [r.materialId, kind, r.length, kind === '2d' ? r.width ?? null : null, r.quantity, r.status || 'available', r.note ?? null, now(), id]);
      else
        this.db.run('INSERT INTO remnants(id, material_id, kind, length, width, quantity, status, source_stock_id, source_solution_id, note, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)',
          [id, r.materialId, kind, r.length, kind === '2d' ? r.width ?? null : null, r.quantity, r.status || 'available', null, null, r.note ?? null, now(), now()]);
    });
    return mapRemnant(this.db.get<Row>('SELECT * FROM remnants WHERE id = ?', [id])!);
  }
  setRemnantStatus(id: string, status: RemnantStatus) {
    this.db.tx(() => this.db.run('UPDATE remnants SET status = ?, updated_at = ? WHERE id = ?', [status, now(), id]));
  }
  deleteRemnant(id: string) {
    this.db.tx(() => this.db.run('DELETE FROM remnants WHERE id = ?', [id]));
  }

  // ---------- projects ----------
  listProjects(q: { search?: string; status?: string; includeArchived?: boolean } = {}): ProjectSummary[] {
    const where: string[] = [];
    const p: string[] = [];
    if (q.search) { where.push('(p.name LIKE ? OR p.code LIKE ? OR IFNULL(p.customer, \'\') LIKE ?)'); const s = `%${q.search}%`; p.push(s, s, s); }
    if (q.status) { where.push('p.status = ?'); p.push(q.status); }
    else if (!q.includeArchived) where.push("p.status <> 'archived'");
    const rows = this.db.all(
      `SELECT p.*,
        (SELECT COUNT(*) FROM parts x WHERE x.project_id = p.id) AS part_count,
        (SELECT IFNULL(SUM(quantity), 0) FROM parts x WHERE x.project_id = p.id) AS piece_count,
        (SELECT COUNT(*) FROM solutions s WHERE s.project_id = p.id AND s.approval <> 'superseded') AS solution_count,
        (SELECT id FROM solutions s WHERE s.project_id = p.id AND s.approval IN ('approved','produced') ORDER BY s.approved_at DESC LIMIT 1) AS approved_id
       FROM projects p ${where.length ? 'WHERE ' + where.join(' AND ') : ''} ORDER BY p.updated_at DESC`, p);
    return rows.map((r) => ({
      ...mapProject(r), partCount: Number(r.part_count), pieceCount: Number(r.piece_count),
      solutionCount: Number(r.solution_count), approvedSolutionId: str(r.approved_id),
    }));
  }
  getProject(id: string): ProjectRec {
    const r = this.db.get<Row>('SELECT * FROM projects WHERE id = ?', [id]);
    if (!r) throw new UserError('Project not found.');
    return mapProject(r);
  }
  private nextCode(): string {
    const rows = this.db.all<{ code: string }>("SELECT code FROM projects WHERE code LIKE 'PRJ-%'");
    let max = 0;
    for (const r of rows) {
      const n = parseInt(r.code.slice(4), 10);
      if (n > max) max = n;
    }
    return `PRJ-${String(max + 1).padStart(4, '0')}`;
  }
  createProject(p: { name: string; customer?: string | null; note?: string | null; settings?: SolverSettings }): ProjectRec {
    if (!p.name || !p.name.trim()) throw new UserError('Project name is required.');
    const id = newId();
    const settings = p.settings || this.getAppSettings().defaultSolver;
    this.db.tx(() =>
      this.db.run('INSERT INTO projects(id, code, name, customer, status, revision, settings_json, note, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?)',
        [id, this.nextCode(), p.name.trim(), p.customer ?? null, 'draft', 1, JSON.stringify(settings), p.note ?? null, now(), now()]));
    return this.getProject(id);
  }
  updateProject(id: string, p: { name?: string; customer?: string | null; note?: string | null }): ProjectRec {
    const cur = this.getProject(id);
    const name = p.name != null ? p.name.trim() : cur.name;
    if (!name) throw new UserError('Project name is required.');
    this.db.tx(() =>
      this.db.run('UPDATE projects SET name=?, customer=?, note=?, updated_at=? WHERE id=?',
        [name, p.customer !== undefined ? p.customer : cur.customer, p.note !== undefined ? p.note : cur.note, now(), id]));
    return this.getProject(id);
  }
  /** Solver settings are part of the input: changing them bumps the revision and invalidates approval. */
  saveProjectSettings(id: string, s: SolverSettings): ProjectRec {
    this.db.tx(() => {
      this.db.run('UPDATE projects SET settings_json=?, updated_at=? WHERE id=?', [JSON.stringify(s), now(), id]);
      this.bumpRevision(id);
    });
    return this.getProject(id);
  }
  private bumpRevision(projectId: string) {
    this.db.run('UPDATE projects SET revision = revision + 1, updated_at = ? WHERE id = ?', [now(), projectId]);
    // An approved-but-not-produced plan no longer matches the input: back to draft until re-approved.
    const changed = this.db.all("SELECT id FROM solutions WHERE project_id = ? AND approval = 'approved'", [projectId]);
    if (changed.length) {
      this.db.run("UPDATE solutions SET approval = 'candidate', approved_at = NULL WHERE project_id = ? AND approval = 'approved'", [projectId]);
      this.db.run("UPDATE projects SET status = 'draft' WHERE id = ? AND status = 'approved'", [projectId]);
      this.logEvent(null, projectId, 'approval-invalidated', null, { reason: 'Project input changed' });
    }
  }
  duplicateProject(id: string): ProjectRec {
    const src = this.getProject(id);
    const parts = this.listParts(id);
    const nid = newId();
    this.db.tx(() => {
      this.db.run('INSERT INTO projects(id, code, name, customer, status, revision, settings_json, note, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?)',
        [nid, this.nextCode(), `${src.name} (copy)`, src.customer, 'draft', 1, JSON.stringify(src.settings), src.note, now(), now()]);
      for (const p of parts) this.insertPart(nid, p);
    });
    return this.getProject(nid);
  }
  setProjectStatus(id: string, status: 'archived' | 'draft') {
    const cur = this.getProject(id);
    if (status === 'draft' && cur.status !== 'archived') return cur;
    // Reopening restores the status implied by its solutions.
    let next: string = status;
    if (status === 'draft') {
      const prod = this.db.get("SELECT id FROM solutions WHERE project_id = ? AND approval = 'produced'", [id]);
      const appr = this.db.get("SELECT id FROM solutions WHERE project_id = ? AND approval = 'approved'", [id]);
      next = prod ? 'completed' : appr ? 'approved' : 'draft';
    }
    this.db.tx(() => this.db.run('UPDATE projects SET status=?, updated_at=? WHERE id=?', [next, now(), id]));
    return this.getProject(id);
  }
  deleteProject(id: string) {
    const prod = this.db.get("SELECT id FROM solutions WHERE project_id = ? AND approval = 'produced'", [id]);
    if (prod) throw new UserError('This project has confirmed production records. Archive it instead of deleting.');
    this.db.tx(() => this.db.run('DELETE FROM projects WHERE id = ?', [id]));
  }

  // ---------- parts ----------
  listParts(projectId: string): PartRec[] {
    return this.db.all('SELECT * FROM parts WHERE project_id = ? ORDER BY sort, code', [projectId]).map(mapPart);
  }
  private insertPart(projectId: string, p: Omit<PartRec, 'id' | 'projectId'> & { id?: string }) {
    const id = newId();
    this.db.run('INSERT INTO parts(id, project_id, code, name, material_id, kind, length, width, quantity, rotation, follow_grain, note, sort, shape_json) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)',
      [id, projectId, p.code, p.name, p.materialId, p.kind, p.length, p.kind === '2d' ? p.width : null, p.quantity, p.rotation, p.followGrain ? 1 : 0, p.note ?? null, p.sort, shapeJson(p.shape)]);
    return id;
  }
  private checkPart(projectId: string, p: Partial<PartRec>): { kind: Kind } {
    const mat = this.db.get<Row>('SELECT * FROM materials WHERE id = ?', [p.materialId || '']);
    if (!mat) throw new UserError(`Part ${p.code || ''}: choose a material.`);
    const kind = mat.kind as Kind;
    if (!p.code || !String(p.code).trim()) throw new UserError('Part ID is required.');
    checkDims(kind, p.length as number, p.width, `Part ${p.code}`);
    checkQty(p.quantity as number, 1, `Part ${p.code}`);
    const dup = this.db.get<Row>('SELECT id FROM parts WHERE project_id = ? AND code = ? AND id <> ?', [projectId, String(p.code).trim(), p.id || '']);
    if (dup) throw new UserError(`Part ID "${p.code}" already exists in this project.`);
    if (p.shape && !isRectShape(p.shape)) {
      const probs = shapeProblems(p.shape, kind, p.length as number, (p.width as number) || 0);
      if (probs.length) throw new UserError(`Part ${p.code}: ${probs[0]}.`);
    }
    return { kind };
  }
  savePart(projectId: string, p: Partial<PartRec>): PartRec {
    this.getProject(projectId);
    const { kind } = this.checkPart(projectId, p);
    let id = p.id || '';
    this.db.tx(() => {
      const rec = {
        code: String(p.code).trim(), name: (p.name || p.code || '').toString().trim(), materialId: p.materialId!, kind,
        length: p.length!, width: kind === '2d' ? p.width! : null, quantity: p.quantity!, rotation: p.rotation === 'fixed' ? 'fixed' : 'allowed',
        followGrain: !!p.followGrain, note: p.note ?? null, sort: p.sort ?? Date.now() % 1e9, shape: p.shape ?? null,
      } as const;
      if (id && this.db.get('SELECT id FROM parts WHERE id = ?', [id]))
        this.db.run('UPDATE parts SET code=?, name=?, material_id=?, kind=?, length=?, width=?, quantity=?, rotation=?, follow_grain=?, note=?, shape_json=? WHERE id=?',
          [rec.code, rec.name, rec.materialId, kind, rec.length, rec.width, rec.quantity, rec.rotation, rec.followGrain ? 1 : 0, rec.note, shapeJson(rec.shape), id]);
      else id = this.insertPart(projectId, rec);
      this.bumpRevision(projectId);
    });
    return mapPart(this.db.get<Row>('SELECT * FROM parts WHERE id = ?', [id])!);
  }
  /** Bulk entry / import: all rows are validated first; nothing is saved if any row fails. */
  addParts(projectId: string, rows: Partial<PartRec>[]): number {
    this.getProject(projectId);
    const seen = new Set<string>();
    const errors: string[] = [];
    const ok: { row: Partial<PartRec>; kind: Kind }[] = [];
    rows.forEach((r, i) => {
      try {
        const c = String(r.code || '').trim();
        if (seen.has(c)) throw new UserError(`Part ID "${c}" appears twice in the import.`);
        seen.add(c);
        ok.push({ row: r, kind: this.checkPart(projectId, r).kind });
      } catch (e) {
        errors.push(`Row ${i + 1}: ${(e as Error).message}`);
      }
    });
    if (errors.length) throw new UserError(errors.slice(0, 15).join('\n') + (errors.length > 15 ? `\n…and ${errors.length - 15} more` : ''));
    this.db.tx(() => {
      let sort = Date.now() % 1e9;
      for (const { row, kind } of ok)
        this.insertPart(projectId, {
          code: String(row.code).trim(), name: String(row.name || row.code).trim(), materialId: row.materialId!, kind,
          length: row.length!, width: kind === '2d' ? row.width! : null, quantity: row.quantity!, rotation: row.rotation === 'fixed' ? 'fixed' : 'allowed',
          followGrain: !!row.followGrain, note: row.note ?? null, sort: sort++, shape: row.shape ?? null,
        });
      this.bumpRevision(projectId);
    });
    return ok.length;
  }
  deleteParts(projectId: string, ids: string[]) {
    this.db.tx(() => {
      for (const id of ids) this.db.run('DELETE FROM parts WHERE id = ? AND project_id = ?', [id, projectId]);
      this.bumpRevision(projectId);
    });
  }

  // ---------- optimization input ----------
  /** Builds the solver input: project parts and settings, all stock of the used materials, and available remnants. */
  buildProblem(projectId: string): Problem {
    const project = this.getProject(projectId);
    const parts = this.listParts(projectId);
    const matIds = Array.from(new Set(parts.map((p) => p.materialId)));
    const materials: Material[] = this.listMaterials()
      .filter((m) => matIds.includes(m.id))
      .map((m) => ({ id: m.id, name: m.name, kind: m.kind, thickness: m.thickness, hasGrain: m.hasGrain, profileHeight: m.profileHeight }));
    const stock: StockItem[] = [];
    for (const mid of matIds) {
      for (const s of this.listStock(mid))
        stock.push({ id: s.id, materialId: s.materialId, kind: s.kind, length: s.length, width: s.width, quantity: s.quantity,
          unitPrice: s.unitPrice, currency: s.currency, label: s.label || undefined });
      for (const r of this.listRemnants({ materialId: mid, status: 'available' }))
        if (r.quantity > 0)
          stock.push({ id: REMNANT_PREFIX + r.id, materialId: r.materialId, kind: r.kind, length: r.length, width: r.width,
            quantity: r.quantity, unitPrice: null, currency: null, isRemnant: true,
            label: `Remnant ${r.kind === '2d' ? `${r.width}×${r.length}` : r.length}` });
    }
    // Remnants have no purchase price: they are costed at 0 only if the user sets a price; unknown stays unknown.
    const partDemands: PartDemand[] = parts.map((p) => ({
      id: p.id, name: p.code === p.name ? p.code : `${p.code} ${p.name}`, materialId: p.materialId, kind: p.kind,
      length: p.length, width: p.width, quantity: p.quantity, rotation: p.rotation, followGrain: p.followGrain,
      shape: isRectShape(p.shape) ? null : p.shape,
    }));
    const kind: Kind = partDemands.length && partDemands.every((p) => p.kind === '1d') ? '1d' : '2d';
    return { kind, materials, stock, parts: partDemands, settings: project.settings };
  }

  // ---------- solutions ----------
  /** Stores the alternatives of one run. Earlier unapproved candidates are marked superseded. */
  saveAlternatives(projectId: string, problem: Problem, result: OptimizeResult): SolutionRec[] {
    const project = this.getProject(projectId);
    const ids: string[] = [];
    this.db.tx(() => {
      this.db.run("UPDATE solutions SET approval = 'superseded' WHERE project_id = ? AND approval = 'candidate'", [projectId]);
      for (const alt of result.alternatives)
        ids.push(this.insertSolution(projectId, project.revision, alt.objective, alt.label, alt.status, alt.metrics, alt.plans,
          problem, project.settings, result.solverVersion, result.notes, false));
      this.db.run('UPDATE projects SET updated_at = ? WHERE id = ?', [now(), projectId]);
    });
    return ids.map((id) => this.getSolution(id));
  }
  private insertSolution(projectId: string, revision: number, objective: string, label: string, status: string, metrics: any,
    plans: Plan[], snapshot: Problem, settings: SolverSettings, solverVersion: string, notes: string[], manual: boolean): string {
    const id = newId();
    this.db.run(`INSERT INTO solutions(id, project_id, input_revision, objective, label, status, approval, metrics_json, plans_json,
        input_snapshot_json, settings_json, solver_version, notes_json, manual_edit, created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)`,
      [id, projectId, revision, objective, label, status, 'candidate', JSON.stringify(metrics), JSON.stringify(plans),
        JSON.stringify(snapshot), JSON.stringify(settings), solverVersion, JSON.stringify(notes), manual ? 1 : 0, now()]);
    let seq = 0;
    for (const plan of plans)
      for (const pt of plan.patterns) {
        const pid = newId();
        const area = (x: { len: number; wid: number }) => (plan.kind === '1d' ? x.len : x.len * x.wid);
        const stockSize = plan.kind === '1d' ? pt.stockLength : pt.stockLength * pt.stockWidth;
        const used = pt.placements.reduce((a, x) => a + area(x), 0);
        this.db.run('INSERT INTO patterns(id, solution_id, material_id, seq, stock_id, repeat_count, cut_count, utilization) VALUES (?,?,?,?,?,?,?,?)',
          [pid, id, plan.materialId, ++seq, pt.stockId, pt.repeat, pt.cutCount, stockSize > 0 ? (used / stockSize) * 100 : 0]);
        pt.placements.forEach((pl, k) =>
          this.db.run('INSERT INTO placements(pattern_id, seq, part_id, x, y, len, wid, rotated) VALUES (?,?,?,?,?,?,?,?)',
            [pid, k + 1, pl.partId, pl.x, pl.y, pl.len, pl.wid, pl.rotated ? 1 : 0]));
      }
    return id;
  }
  /** FR-15: a manually adjusted layout is stored as a new alternative only after full revalidation. */
  saveManualSolution(projectId: string, baseSolutionId: string, plans: Plan[], metrics: any): SolutionRec {
    const base = this.getSolution(baseSolutionId);
    const project = this.getProject(projectId);
    const problem = base.inputSnapshot;
    for (const pl of plans) {
      const errs = verifyPlan(pl, problem);
      if (errs.length) throw new UserError('The edited layout is not valid:\n' + errs.slice(0, 10).join('\n'));
    }
    let id = '';
    this.db.tx(() => {
      id = this.insertSolution(projectId, base.inputRevision, 'manual', `${base.label} (manual edit)`,
        plans.some((p) => p.status === 'incomplete') ? 'incomplete' : 'complete', metrics, plans, problem, base.settings,
        base.solverVersion + ' + manual edit', [`Manually adjusted from "${base.label}" and revalidated.`], true);
      if (project.revision !== base.inputRevision) { /* stays non-current; approval will be refused */ }
    });
    return this.getSolution(id);
  }
  listSolutions(projectId: string, includeSuperseded = false): SolutionRec[] {
    const project = this.getProject(projectId);
    const rows = this.db.all(
      `SELECT * FROM solutions WHERE project_id = ? ${includeSuperseded ? '' : "AND approval <> 'superseded'"} ORDER BY rowid ASC`,
      [projectId]);
    return rows.map(mapSolution).map((s) => ({ ...s, current: s.inputRevision === project.revision }));
  }
  getSolution(id: string): SolutionRec {
    const r = this.db.get<Row>('SELECT * FROM solutions WHERE id = ?', [id]);
    if (!r) throw new UserError('Solution not found.');
    const s = mapSolution(r);
    const p = this.db.get<Row>('SELECT revision FROM projects WHERE id = ?', [s.projectId]);
    return { ...s, current: !!p && Number(p.revision) === s.inputRevision };
  }

  /** Revalidate a stored plan against current inventory (stock and remnant quantities may have changed). */
  revalidate(sol: SolutionRec): string[] {
    const problem = this.buildProblem(sol.projectId);
    const errs: string[] = [];
    for (const plan of sol.plans) {
      const ctx = { ...problem, settings: sol.settings };
      errs.push(...verifyPlan(plan, ctx));
    }
    return errs;
  }

  approveSolution(id: string): SolutionRec {
    const sol = this.getSolution(id);
    if (sol.approval === 'produced') throw new UserError('This plan has already been produced.');
    if (sol.status !== 'complete') throw new UserError('An incomplete plan (with shortages) cannot be approved as complete. Add stock or reduce demand, then optimize again.');
    if (!sol.current) throw new UserError('The project changed after this plan was generated. Optimize again before approving.');
    const errs = this.revalidate(sol);
    if (errs.length) throw new UserError('The plan no longer matches the current inventory:\n' + errs.slice(0, 8).join('\n'));
    this.db.tx(() => {
      this.db.run("UPDATE solutions SET approval = 'candidate', approved_at = NULL WHERE project_id = ? AND approval = 'approved'", [sol.projectId]);
      this.db.run("UPDATE solutions SET approval = 'approved', approved_at = ? WHERE id = ?", [now(), id]);
      this.db.run("UPDATE projects SET status = 'approved', updated_at = ? WHERE id = ?", [now(), sol.projectId]);
      this.logEvent(id, sol.projectId, 'approve', null, { label: sol.label });
    });
    return this.getSolution(id);
  }
  unapproveSolution(id: string): SolutionRec {
    const sol = this.getSolution(id);
    if (sol.approval !== 'approved') return sol;
    this.db.tx(() => {
      this.db.run("UPDATE solutions SET approval = 'candidate', approved_at = NULL WHERE id = ?", [id]);
      this.db.run("UPDATE projects SET status = 'draft', updated_at = ? WHERE id = ?", [now(), sol.projectId]);
      this.logEvent(id, sol.projectId, 'unapprove', null, null);
    });
    return this.getSolution(id);
  }

  /**
   * Confirm production (FR-17, FR-19, AT-08). In ONE transaction:
   * check approval state, revalidate against current inventory, deduct stock and used remnants,
   * add new reusable remnants, record events and movements, mark the solution produced.
   * A repeated confirmation fails the state check, so stock is never deducted twice.
   */
  confirmProduction(id: string, input: ProductionInput = {}): { solution: SolutionRec; eventId: string; newRemnants: number } {
    let eventId = '';
    let newRemnants = 0;
    this.db.tx(() => {
      const r = this.db.get<Row>('SELECT * FROM solutions WHERE id = ?', [id]);
      if (!r) throw new UserError('Solution not found.');
      const sol = mapSolution(r);
      if (sol.approval === 'produced') throw new UserError('Production for this plan was already confirmed. Stock was not changed again.');
      if (sol.approval !== 'approved') throw new UserError('Approve the plan before confirming production.');
      const proj = this.getProject(sol.projectId);
      if (proj.revision !== sol.inputRevision) throw new UserError('The project changed after approval. Optimize and approve again.');
      const errs = this.revalidate(sol);
      if (errs.length) throw new UserError('Inventory changed since approval:\n' + errs.slice(0, 8).join('\n'));

      eventId = newId();
      const pieces = sol.plans.reduce((a, p) => a + p.metrics.stockPiecesUsed, 0);
      this.db.run('INSERT INTO production_events(id, solution_id, project_id, action, quantity, detail_json, created_at) VALUES (?,?,?,?,?,?,?)',
        [eventId, id, sol.projectId, 'confirm-production', pieces, JSON.stringify({ label: sol.label, note: input.note || null }), now()]);
      const move = (type: 'stock' | 'remnant', itemId: string, delta: number, reason: string) =>
        this.db.run('INSERT INTO stock_movements(id, event_id, item_type, item_id, delta, reason, created_at) VALUES (?,?,?,?,?,?,?)',
          [newId(), eventId, type, itemId, delta, reason, now()]);

      const deductStock = (stockId: string, n: number, reason: string) => {
        if (stockId.startsWith(REMNANT_PREFIX)) {
          const rid = stockId.slice(REMNANT_PREFIX.length);
          const rem = this.db.get<Row>('SELECT * FROM remnants WHERE id = ?', [rid]);
          if (!rem || Number(rem.quantity) < n || rem.status !== 'available') throw new UserError('A remnant used by the plan is no longer available.');
          const left = Number(rem.quantity) - n;
          this.db.run('UPDATE remnants SET quantity = ?, status = ?, updated_at = ? WHERE id = ?', [left, left === 0 ? 'used' : 'available', now(), rid]);
          move('remnant', rid, -n, reason);
        } else {
          const st = this.db.get<Row>('SELECT * FROM stock WHERE id = ?', [stockId]);
          if (!st || Number(st.quantity) < n) throw new UserError(`Not enough stock left for ${st ? st.label || stockId : stockId}.`);
          this.db.run('UPDATE stock SET quantity = quantity - ?, updated_at = ? WHERE id = ?', [n, now(), stockId]);
          move('stock', stockId, -n, reason);
        }
      };

      for (const plan of sol.plans)
        for (const pt of plan.patterns) {
          deductStock(pt.stockId, pt.repeat, 'cut per approved plan');
          for (const rem of pt.remnants) {
            if (!rem.reusable) continue;
            const rid = newId();
            const kind = plan.kind;
            this.db.run(`INSERT INTO remnants(id, material_id, kind, length, width, quantity, status, source_stock_id, source_solution_id, note, created_at, updated_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?)`,
              [rid, plan.materialId, kind, rem.len, kind === '2d' ? rem.wid : null, pt.repeat, 'available', pt.stockId, id, null, now(), now()]);
            move('remnant', rid, pt.repeat, 'remnant from production');
            newRemnants += pt.repeat;
          }
        }
      for (const [stockId, n] of Object.entries(input.damagedStock || {})) {
        if (!(Number.isInteger(n) && n > 0)) continue;
        deductStock(stockId, n, 'damaged during production');
        this.logEvent(id, sol.projectId, 'damaged-stock', n, { stockId }, eventId);
      }
      for (const [partId, n] of Object.entries(input.rejectedParts || {})) {
        if (!(Number.isInteger(n) && n > 0)) continue;
        this.logEvent(id, sol.projectId, 'rejected-parts', n, { partId }, eventId);
      }
      this.db.run("UPDATE solutions SET approval = 'produced', produced_at = ? WHERE id = ?", [now(), id]);
      this.db.run("UPDATE projects SET status = 'completed', updated_at = ? WHERE id = ?", [now(), sol.projectId]);
    });
    return { solution: this.getSolution(id), eventId, newRemnants };
  }

  private logEvent(solutionId: string | null, projectId: string | null, action: string, quantity: number | null, detail: any, parent?: string) {
    this.db.run('INSERT INTO production_events(id, solution_id, project_id, action, quantity, detail_json, created_at) VALUES (?,?,?,?,?,?,?)',
      [newId(), solutionId, projectId, action, quantity, JSON.stringify(parent ? { ...detail, parentEvent: parent } : detail), now()]);
  }
  listEvents(projectId?: string): ProductionEventRec[] {
    const rows = projectId
      ? this.db.all('SELECT * FROM production_events WHERE project_id = ? ORDER BY created_at DESC', [projectId])
      : this.db.all('SELECT * FROM production_events ORDER BY created_at DESC LIMIT 500');
    return rows.map((r) => ({
      id: String(r.id), solutionId: str(r.solution_id), projectId: str(r.project_id), action: String(r.action),
      quantity: num(r.quantity), detail: r.detail_json ? JSON.parse(String(r.detail_json)) : null, createdAt: String(r.created_at),
    }));
  }

  dashboard(): DashboardStats {
    const one = (sql: string) => Number((this.db.get<{ n: number }>(sql) || { n: 0 }).n || 0);
    const last = this.db.all(`SELECT s.project_id, p.name, s.label, s.metrics_json, s.created_at FROM solutions s JOIN projects p ON p.id = s.project_id
      WHERE s.approval <> 'superseded' ORDER BY s.created_at DESC LIMIT 6`);
    return {
      projects: one('SELECT COUNT(*) AS n FROM projects'),
      activeProjects: one("SELECT COUNT(*) AS n FROM projects WHERE status IN ('draft','approved','in_production')"),
      materials: one('SELECT COUNT(*) AS n FROM materials'),
      stockPieces: one('SELECT IFNULL(SUM(quantity),0) AS n FROM stock'),
      remnantsAvailable: one("SELECT IFNULL(SUM(quantity),0) AS n FROM remnants WHERE status = 'available'"),
      lastSolutions: last.map((r) => ({
        projectId: String(r.project_id), projectName: String(r.name), label: String(r.label),
        utilization: JSON.parse(String(r.metrics_json)).utilization, createdAt: String(r.created_at),
      })),
    };
  }

  // ---------- transfer between devices (PROJECT_FORMAT.md) ----------
  exportProject(id: string, appName: string): any {
    const project = this.getProject(id);
    const parts = this.listParts(id);
    const matIds = Array.from(new Set(parts.map((p) => p.materialId)));
    return {
      format: 'smartcut-project',
      version: 1,
      exportedAt: now(),
      app: appName,
      project: {
        id: project.id, code: project.code, name: project.name, customer: project.customer, status: project.status,
        revision: project.revision, settings: project.settings, note: project.note, createdAt: project.createdAt, updatedAt: project.updatedAt,
      },
      materials: this.listMaterials().filter((m) => matIds.includes(m.id)),
      stock: this.listStock().filter((s) => matIds.includes(s.materialId)),
      parts: parts.map(({ projectId, sort, ...p }) => p),
      solutions: this.listSolutions(id).map((s) => ({
        id: s.id, inputRevision: s.inputRevision, objective: s.objective, label: s.label, status: s.status, approval: s.approval,
        metrics: s.metrics, plans: s.plans, inputSnapshot: s.inputSnapshot, settings: s.settings, solverVersion: s.solverVersion,
        notes: s.notes, createdAt: s.createdAt,
      })),
    };
  }

  importProject(doc: any, opts: { mergeStock: boolean }): ProjectRec {
    if (!doc || doc.format !== 'smartcut-project' || doc.version !== 1)
      throw new UserError('This file is not a SmartCut project (format smartcut-project v1).');
    const P = doc.project;
    if (!P || typeof P.name !== 'string' || !Array.isArray(doc.parts) || !Array.isArray(doc.materials))
      throw new UserError('The project file is incomplete.');
    let newProjectId = '';
    this.db.tx(() => {
      const matMap = new Map<string, string>();
      for (const m of doc.materials) {
        if (!m || (m.kind !== '1d' && m.kind !== '2d') || typeof m.name !== 'string') throw new UserError('Invalid material in file.');
        const byId = this.db.get<Row>('SELECT * FROM materials WHERE id = ?', [String(m.id)]);
        if (byId && byId.kind === m.kind) { matMap.set(m.id, String(byId.id)); continue; }
        const byName = this.db.get<Row>('SELECT * FROM materials WHERE name = ? AND kind = ?', [m.name, m.kind]);
        if (byName) { matMap.set(m.id, String(byName.id)); continue; }
        const nid = byId ? newId() : String(m.id);
        this.db.run('INSERT INTO materials(id, name, kind, thickness, has_grain, note, profile_height, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?)',
          [nid, m.name, m.kind, typeof m.thickness === 'number' ? m.thickness : null, m.hasGrain ? 1 : 0, typeof m.note === 'string' ? m.note : null,
            m.kind === '1d' && typeof m.profileHeight === 'number' && m.profileHeight > 0 ? m.profileHeight : null, now(), now()]);
        matMap.set(m.id, nid);
      }
      if (opts.mergeStock && Array.isArray(doc.stock))
        for (const s of doc.stock) {
          const mid = matMap.get(s.materialId);
          if (!mid) continue;
          const st = this.db.get<Row>('SELECT * FROM materials WHERE id = ?', [mid])!;
          checkDims(st.kind as Kind, Number(s.length), s.width == null ? null : Number(s.width), 'Imported stock');
          checkQty(Number(s.quantity), 0, 'Imported stock');
          this.db.run('INSERT INTO stock(id, material_id, kind, label, length, width, quantity, unit_price, currency, note, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?)',
            [newId(), mid, st.kind as string, typeof s.label === 'string' ? s.label : null, Number(s.length), st.kind === '2d' ? Number(s.width) : null,
              Number(s.quantity), typeof s.unitPrice === 'number' ? s.unitPrice : null, typeof s.currency === 'string' ? s.currency : null, null, now()]);
        }
      let code = String(P.code || this.nextCode());
      if (this.db.get('SELECT id FROM projects WHERE code = ?', [code])) {
        let n = 1;
        while (this.db.get('SELECT id FROM projects WHERE code = ?', [`${code}-IMPORTED-${n}`])) n++;
        code = `${code}-IMPORTED-${n}`;
      }
      const pid = this.db.get('SELECT id FROM projects WHERE id = ?', [String(P.id)]) ? newId() : String(P.id || newId());
      newProjectId = pid;
      const settings = { ...DEFAULT_SETTINGS, ...(P.settings || {}) };
      const revision = Number.isInteger(P.revision) && P.revision > 0 ? P.revision : 1;
      this.db.run('INSERT INTO projects(id, code, name, customer, status, revision, settings_json, note, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?)',
        [pid, code, P.name, typeof P.customer === 'string' ? P.customer : null, 'draft', revision, JSON.stringify(settings),
          typeof P.note === 'string' ? P.note : null, typeof P.createdAt === 'string' ? P.createdAt : now(), now()]);
      const partMap = new Map<string, string>();
      let sort = 0;
      for (const p of doc.parts) {
        const mid = matMap.get(p.materialId);
        if (!mid) throw new UserError(`Part ${p.code}: its material is missing from the file.`);
        const m = this.db.get<Row>('SELECT * FROM materials WHERE id = ?', [mid])!;
        const rec: Partial<PartRec> = {
          code: String(p.code), name: String(p.name || p.code), materialId: mid, length: Number(p.length),
          width: p.width == null ? null : Number(p.width), quantity: Number(p.quantity), rotation: p.rotation === 'fixed' ? 'fixed' : 'allowed',
          followGrain: !!p.followGrain, note: typeof p.note === 'string' ? p.note : null,
          shape: p.shape && typeof p.shape === 'object' && typeof p.shape.type === 'string' ? p.shape : null,
        };
        this.checkPart(pid, rec);
        const id = this.insertPart(pid, { ...(rec as any), kind: m.kind, sort: sort++ });
        partMap.set(String(p.id), id);
      }
      // Solutions are kept as history (candidate), with part and material ids remapped. Approval never transfers.
      for (const s of Array.isArray(doc.solutions) ? doc.solutions : []) {
        try {
          const remap = (o: any) => JSON.parse(JSON.stringify(o), (k, v) =>
            k === 'partId' && typeof v === 'string' && partMap.has(v) ? partMap.get(v) :
            k === 'materialId' && typeof v === 'string' && matMap.has(v) ? matMap.get(v) : v);
          const plans = remap(s.plans);
          const snapshot = remap(s.inputSnapshot);
          if (snapshot && Array.isArray(snapshot.parts)) snapshot.parts.forEach((x: any) => { if (partMap.has(x.id)) x.id = partMap.get(x.id); });
          this.insertSolution(pid, Number(s.inputRevision) || revision, String(s.objective), String(s.label), s.status === 'complete' ? 'complete' : 'incomplete',
            s.metrics, plans, snapshot, { ...DEFAULT_SETTINGS, ...(s.settings || {}) }, String(s.solverVersion || 'imported'),
            (Array.isArray(s.notes) ? s.notes : []).concat(['Imported from another device; approve again before production.']), false);
        } catch { /* a malformed historic solution is skipped, the project itself still imports */ }
      }
    });
    return this.getProject(newProjectId);
  }
}
