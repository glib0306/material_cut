/**
 * Local SQLite storage (sql.js / WebAssembly, no native build needed).
 *
 * Durability (NFR-03, AT-09):
 *  - every write transaction is committed in memory, then the whole database is written to
 *    `<file>.tmp`, flushed with fsync and atomically renamed over `<file>`;
 *  - a copy of the last good file is kept as `<file>.bak` (refreshed every few writes);
 *  - on open, the main file is tried first, then `.tmp`, then `.bak`; each candidate must pass
 *    `PRAGMA integrity_check` and carry a schema version, so an interrupted write never corrupts a project.
 */
import * as fs from 'fs';
import * as path from 'path';
import initSqlJs, { Database, SqlJsStatic, SqlValue } from 'sql.js';

export const SCHEMA_VERSION = 2;

let SQL: SqlJsStatic | null = null;

export async function loadSqlJs(wasmPath?: string): Promise<SqlJsStatic> {
  if (SQL) return SQL;
  const wasmFile = wasmPath || require.resolve('sql.js/dist/sql-wasm.wasm');
  const wasmBinary = fs.readFileSync(wasmFile);
  const ab = wasmBinary.buffer.slice(wasmBinary.byteOffset, wasmBinary.byteOffset + wasmBinary.byteLength) as ArrayBuffer;
  SQL = await initSqlJs({ wasmBinary: ab });
  return SQL;
}

export type Row = Record<string, SqlValue>;

export class Db {
  private writesSinceBackup = 0;
  private inTx = false;

  private constructor(public db: Database, public file: string | null, private schemaSql: string) {}

  static async open(file: string | null, schemaSql: string, wasmPath?: string): Promise<{ db: Db; recoveredFrom: string | null }> {
    const SQL = await loadSqlJs(wasmPath);
    let recoveredFrom: string | null = null;
    let database: Database | null = null;
    if (file) {
      fs.mkdirSync(path.dirname(file), { recursive: true });
      for (const cand of [file, file + '.tmp', file + '.bak']) {
        if (!fs.existsSync(cand)) continue;
        const d = tryLoad(SQL, cand);
        if (d) {
          database = d;
          if (cand !== file) recoveredFrom = cand;
          break;
        }
      }
      if (!database && fs.existsSync(file)) {
        // Unreadable and no good fallback: keep the damaged file for inspection, start fresh.
        fs.renameSync(file, file + '.damaged-' + Date.now());
        recoveredFrom = 'new database (previous file was unreadable and was kept as .damaged)';
      }
    }
    if (!database) database = new SQL.Database();
    const db = new Db(database, file, schemaSql);
    db.migrate();
    if (recoveredFrom && file) db.persist(true);
    else if (file && !fs.existsSync(file)) db.persist(true);
    try { if (file && fs.existsSync(file + '.tmp')) fs.unlinkSync(file + '.tmp'); } catch { /* ignore */ }
    return { db, recoveredFrom };
  }

  private migrate() {
    this.db.exec('PRAGMA foreign_keys = ON;');
    this.db.exec(this.schemaSql);
    const v = this.get<{ value: string }>('SELECT value FROM meta WHERE key = ?', ['schema_version']);
    if (!v) this.run('INSERT INTO meta(key, value) VALUES (?, ?)', ['schema_version', String(SCHEMA_VERSION)]);
    else if (Number(v.value) > SCHEMA_VERSION)
      throw new Error(`This database was created by a newer SmartCut (schema ${v.value}). Update the application.`);
    // v1 -> v2: part shapes and the profile height for mitres (new columns, NULL = old behaviour).
    this.addColumn('materials', 'profile_height', 'REAL');
    this.addColumn('parts', 'shape_json', 'TEXT');
    if (v && Number(v.value) < SCHEMA_VERSION) this.run('UPDATE meta SET value = ? WHERE key = ?', [String(SCHEMA_VERSION), 'schema_version']);
  }

  private addColumn(table: string, column: string, type: string) {
    const cols = this.all<{ name: string }>(`PRAGMA table_info(${table})`).map((c) => c.name);
    if (!cols.includes(column)) this.db.exec(`ALTER TABLE ${table} ADD COLUMN ${column} ${type}`);
  }

  all<T = Row>(sql: string, params: SqlValue[] = []): T[] {
    const st = this.db.prepare(sql);
    try {
      st.bind(params);
      const out: T[] = [];
      while (st.step()) out.push(st.getAsObject() as unknown as T);
      return out;
    } finally {
      st.free();
    }
  }

  get<T = Row>(sql: string, params: SqlValue[] = []): T | undefined {
    return this.all<T>(sql, params)[0];
  }

  run(sql: string, params: SqlValue[] = []): void {
    const st = this.db.prepare(sql);
    try {
      st.run(params);
    } finally {
      st.free();
    }
  }

  changes(): number {
    return this.db.getRowsModified();
  }

  /** Runs fn in one SQL transaction; persists to disk only after COMMIT. Rolls back on any error. */
  tx<T>(fn: () => T): T {
    if (this.inTx) return fn();
    this.inTx = true;
    this.db.exec('BEGIN IMMEDIATE');
    try {
      const r = fn();
      this.db.exec('COMMIT');
      this.inTx = false;
      this.persist();
      return r;
    } catch (e) {
      try { this.db.exec('ROLLBACK'); } catch { /* ignore */ }
      this.inTx = false;
      throw e;
    }
  }

  /** Atomic write: tmp file + fsync + rename. Test hook `failAfterTmp` simulates a crash mid-write. */
  persist(forceBackup = false, failAfterTmp = false) {
    if (!this.file) return;
    const data = this.db.export();
    this.db.exec('PRAGMA foreign_keys = ON;'); // export() resets connection pragmas
    const tmp = this.file + '.tmp';
    const fd = fs.openSync(tmp, 'w');
    try {
      fs.writeSync(fd, data);
      fs.fsyncSync(fd);
    } finally {
      fs.closeSync(fd);
    }
    if (failAfterTmp) throw new Error('simulated crash after writing temp file');
    fs.renameSync(tmp, this.file);
    this.writesSinceBackup++;
    if (forceBackup || this.writesSinceBackup >= 20) {
      this.writesSinceBackup = 0;
      fs.copyFileSync(this.file, this.file + '.bak');
    }
  }

  exportBytes(): Uint8Array {
    const data = this.db.export();
    this.db.exec('PRAGMA foreign_keys = ON;');
    return data;
  }

  close() {
    this.db.close();
  }
}

function tryLoad(SQL: SqlJsStatic, file: string): Database | null {
  try {
    const bytes = fs.readFileSync(file);
    if (bytes.length < 100 || bytes.slice(0, 15).toString('latin1') !== 'SQLite format 3') return null;
    const d = new SQL.Database(bytes);
    const ok = d.exec('PRAGMA integrity_check');
    if (!ok.length || ok[0].values[0][0] !== 'ok') { d.close(); return null; }
    const v = d.exec("SELECT value FROM meta WHERE key = 'schema_version'");
    if (!v.length) { d.close(); return null; }
    return d;
  } catch {
    return null;
  }
}

/** Checks that a file is a SmartCut database (for restore). Returns its schema version or throws. */
export async function inspectBackup(file: string, wasmPath?: string): Promise<number> {
  const SQL = await loadSqlJs(wasmPath);
  const d = tryLoad(SQL, file);
  if (!d) throw new Error('The selected file is not a valid SmartCut backup (not SQLite, damaged, or missing schema version).');
  try {
    const v = d.exec("SELECT value FROM meta WHERE key = 'schema_version'");
    const n = Number(v[0].values[0][0]);
    if (n > SCHEMA_VERSION) throw new Error(`The backup was made by a newer SmartCut (schema ${n}).`);
    return n;
  } finally {
    d.close();
  }
}
