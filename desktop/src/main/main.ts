/** SmartCut desktop – Electron main process. Works fully offline; no telemetry, no network access. */
import { app, BrowserWindow, clipboard, dialog, ipcMain, Menu, protocol, session, shell } from 'electron';
import * as fs from 'fs';
import * as path from 'path';
import schemaSql from '../../../shared/schema.sql';
import { Db, inspectBackup } from './db';
import { Repo, UserError } from './repo';
import { machineId, todayLocal, verifyToken, FEATURES_REQUIRING_LICENSE, LicensedFeature } from './license';
import { buildReportModel, Diagram, toDocx, toHtml, toXlsx } from './report';
import { readPartsFile } from './partsImport';
import { API_METHODS, AppInfo, IpcResult, SmartCutApi } from '../shared/api';
import { LicenseStatus } from '../shared/model';
import { SOLVER_VERSION } from '../core/types';

const DEV = process.env.SMARTCUT_DEV === '1';
const SMOKE_DIR = process.env.SMARTCUT_SMOKE_DIR || '';
if (SMOKE_DIR) app.setPath('userData', path.join(SMOKE_DIR, 'userdata'));
const RENDERER_DIR = path.join(__dirname, 'renderer');

protocol.registerSchemesAsPrivileged([
  { scheme: 'app', privileges: { standard: true, secure: true, supportFetchAPI: true, corsEnabled: false } },
]);

let win: BrowserWindow | null = null;
let repo: Repo;
let db: Db;
let dbPath = '';
let recoveredFrom: string | null = null;

function wasmPath() {
  // Inside the packaged app sql.js lives in resources/app/node_modules.
  return require.resolve('sql.js/dist/sql-wasm.wasm');
}

async function openDatabase() {
  dbPath = path.join(app.getPath('userData'), 'data', 'smartcut.db');
  const r = await Db.open(dbPath, schemaSql, wasmPath());
  db = r.db;
  recoveredFrom = r.recoveredFrom;
  repo = new Repo(db);
}

function licenseStatus(): LicenseStatus {
  const mid = machineId();
  const token = repo.getMeta('license_token');
  if (!token)
    return { machineId: mid, state: 'none', type: null, licensedTo: null, validUntil: null, message: 'Not activated. Export and printing need a license.' };
  return verifyToken(token, mid, todayLocal());
}

function requireLicense(feature: LicensedFeature) {
  if (!(FEATURES_REQUIRING_LICENSE as readonly string[]).includes(feature)) return;
  const st = licenseStatus();
  if (st.state !== 'valid') throw new UserError(`${feature === 'print' ? 'Printing' : 'Export'} needs an activated license. Open Settings → License. (${st.message})`);
}

function safeName(s: string) {
  return s.replace(/[<>:"/\\|?*\x00-\x1f]/g, '_').slice(0, 80);
}

async function reportFor(solutionId: string, diagrams: Diagram[]) {
  const sol = repo.getSolution(solutionId);
  const project = repo.getProject(sol.projectId);
  const settings = repo.getAppSettings();
  const model = buildReportModel(project, sol, diagrams, settings.companyName);
  return { sol, project, model };
}

/** Renders report HTML in a hidden, script-less window for printing / PDF. */
async function withReportWindow<T>(html: string, fn: (w: BrowserWindow) => Promise<T>): Promise<T> {
  const tmpDir = path.join(app.getPath('temp'), 'smartcut-print');
  fs.mkdirSync(tmpDir, { recursive: true });
  const file = path.join(tmpDir, `report-${Date.now()}.html`);
  fs.writeFileSync(file, html, 'utf8');
  const w = new BrowserWindow({ show: false, webPreferences: { javascript: false, sandbox: true, contextIsolation: true } });
  try {
    await w.loadFile(file);
    return await fn(w);
  } finally {
    w.destroy();
    try { fs.unlinkSync(file); } catch { /* ignore */ }
  }
}

const handlers: SmartCutApi = {
  async appInfo(): Promise<AppInfo> {
    return { version: app.getVersion(), dbPath, recoveredFrom, solverVersion: SOLVER_VERSION };
  },
  async getAppSettings() { return repo.getAppSettings(); },
  async saveAppSettings(s) { return repo.saveAppSettings(s); },
  async dashboard() { return repo.dashboard(); },

  async listMaterials() { return repo.listMaterials(); },
  async saveMaterial(m) { return repo.saveMaterial(m); },
  async deleteMaterial(id) { repo.deleteMaterial(id); },
  async listStock(mid) { return repo.listStock(mid); },
  async saveStock(s) { return repo.saveStock(s); },
  async deleteStock(id) { repo.deleteStock(id); },
  async listRemnants(f) { return repo.listRemnants(f || {}); },
  async saveRemnant(r) { return repo.saveRemnant(r); },
  async setRemnantStatus(id, s) { repo.setRemnantStatus(id, s); },
  async deleteRemnant(id) { repo.deleteRemnant(id); },

  async listProjects(q) { return repo.listProjects(q || {}); },
  async getProject(id) { return repo.getProject(id); },
  async createProject(p) { return repo.createProject(p); },
  async updateProject(id, p) { return repo.updateProject(id, p); },
  async saveProjectSettings(id, s) { return repo.saveProjectSettings(id, s); },
  async duplicateProject(id) { return repo.duplicateProject(id); },
  async setProjectStatus(id, s) { return repo.setProjectStatus(id, s); },
  async deleteProject(id) { repo.deleteProject(id); },

  async listParts(pid) { return repo.listParts(pid); },
  async savePart(pid, p) { return repo.savePart(pid, p); },
  async addParts(pid, rows) { return repo.addParts(pid, rows); },
  async deleteParts(pid, ids) { repo.deleteParts(pid, ids); },
  async pickPartsFile() {
    const r = await dialog.showOpenDialog(win!, {
      title: 'Import parts', properties: ['openFile'],
      filters: [{ name: 'Part lists', extensions: ['csv', 'xlsx', 'txt'] }],
    });
    if (r.canceled || !r.filePaths[0]) return null;
    const { rows, warnings } = await readPartsFile(r.filePaths[0]);
    return { file: r.filePaths[0], rows, warnings };
  },

  async buildProblem(pid) { return repo.buildProblem(pid); },
  async saveAlternatives(pid, problem, result) { return repo.saveAlternatives(pid, problem, result); },
  async listSolutions(pid, all) { return repo.listSolutions(pid, !!all); },
  async getSolution(id) { return repo.getSolution(id); },
  async approveSolution(id) { return repo.approveSolution(id); },
  async unapproveSolution(id) { return repo.unapproveSolution(id); },
  async confirmProduction(id, input) { return repo.confirmProduction(id, input); },
  async saveManualSolution(pid, base, plans, metrics) { return repo.saveManualSolution(pid, base, plans, metrics); },
  async listEvents(pid) { return repo.listEvents(pid); },

  async reportHtml(id, diagrams) {
    const { model } = await reportFor(id, diagrams);
    return toHtml(model);
  },
  async exportReport(id, format, diagrams) {
    requireLicense('export');
    const { project, sol, model } = await reportFor(id, diagrams);
    const ext = format;
    const r = await dialog.showSaveDialog(win!, {
      title: `Export cutting plan (${format.toUpperCase()})`,
      defaultPath: safeName(`${project.code} ${sol.label} rev${sol.inputRevision}`) + '.' + ext,
      filters: [{ name: format.toUpperCase(), extensions: [ext] }],
    });
    if (r.canceled || !r.filePath) return null;
    let data: Buffer;
    if (format === 'xlsx') data = await toXlsx(model);
    else if (format === 'docx') data = await toDocx(model);
    else data = await withReportWindow(toHtml(model), (w) => w.webContents.printToPDF({ landscape: true, printBackground: true, pageSize: 'A4' }));
    const tmp = r.filePath + '.part';
    fs.writeFileSync(tmp, data);
    fs.renameSync(tmp, r.filePath);
    return r.filePath;
  },
  async printReport(id, diagrams) {
    requireLicense('print');
    const { model } = await reportFor(id, diagrams);
    return withReportWindow(toHtml(model), (w) =>
      new Promise<boolean>((resolve, reject) =>
        w.webContents.print({ silent: false, printBackground: true, landscape: true }, (ok, reason) =>
          ok || reason === 'cancelled' ? resolve(ok) : reject(new UserError(`Printing failed: ${reason}`)))));
  },

  async backup() {
    const stamp = new Date().toISOString().slice(0, 16).replace(/[:T]/g, '-');
    const r = await dialog.showSaveDialog(win!, {
      title: 'Back up SmartCut data', defaultPath: `smartcut-backup-${stamp}.smartcut-backup`,
      filters: [{ name: 'SmartCut backup', extensions: ['smartcut-backup'] }],
    });
    if (r.canceled || !r.filePath) return null;
    const tmp = r.filePath + '.part';
    fs.writeFileSync(tmp, Buffer.from(db.exportBytes()));
    fs.renameSync(tmp, r.filePath);
    await inspectBackup(r.filePath, wasmPath()); // verify what was written
    return r.filePath;
  },
  async restore() {
    const r = await dialog.showOpenDialog(win!, {
      title: 'Restore SmartCut data', properties: ['openFile'],
      filters: [{ name: 'SmartCut backup', extensions: ['smartcut-backup', 'db'] }],
    });
    if (r.canceled || !r.filePaths[0]) return false;
    await inspectBackup(r.filePaths[0], wasmPath());
    const ok = await dialog.showMessageBox(win!, {
      type: 'warning', buttons: ['Restore', 'Cancel'], defaultId: 1, cancelId: 1,
      title: 'Restore backup', message: 'Replace ALL current data with this backup?',
      detail: 'The current data is kept as a safety copy in the data folder.',
    });
    if (ok.response !== 0) return false;
    db.persist(true);
    fs.copyFileSync(dbPath, dbPath + `.before-restore-${Date.now()}`);
    db.close();
    const tmp = dbPath + '.tmp';
    fs.copyFileSync(r.filePaths[0], tmp);
    fs.renameSync(tmp, dbPath);
    await openDatabase();
    return true;
  },
  async exportProject(id) {
    const p = repo.getProject(id);
    const r = await dialog.showSaveDialog(win!, {
      title: 'Export project for another device', defaultPath: safeName(`${p.code} ${p.name}`) + '.smartcut.json',
      filters: [{ name: 'SmartCut project', extensions: ['json'] }],
    });
    if (r.canceled || !r.filePath) return null;
    fs.writeFileSync(r.filePath, JSON.stringify(repo.exportProject(id, `SmartCut Desktop ${app.getVersion()}`), null, 1), 'utf8');
    return r.filePath;
  },
  async importProject(mergeStock) {
    const r = await dialog.showOpenDialog(win!, {
      title: 'Import project', properties: ['openFile'], filters: [{ name: 'SmartCut project', extensions: ['json'] }],
    });
    if (r.canceled || !r.filePaths[0]) return null;
    const st = fs.statSync(r.filePaths[0]);
    if (st.size > 100 * 1024 * 1024) throw new UserError('The project file is larger than 100 MB.');
    let doc: unknown;
    try { doc = JSON.parse(fs.readFileSync(r.filePaths[0], 'utf8')); } catch { throw new UserError('The file is not valid JSON.'); }
    return repo.importProject(doc, { mergeStock });
  },

  async licenseStatus() { return licenseStatus(); },
  async activateLicense(token) {
    const st = verifyToken(token, machineId(), todayLocal());
    if (st.state === 'valid') repo.setMeta('license_token', token.trim());
    return st;
  },
  async deactivateLicense() {
    repo.setMeta('license_token', null);
    return licenseStatus();
  },
  async copyText(text) { clipboard.writeText(String(text).slice(0, 10000)); },
};

function registerIpc() {
  for (const name of API_METHODS) {
    ipcMain.handle(`api:${name}`, async (ev, ...args: unknown[]): Promise<IpcResult<unknown>> => {
      // Only our own window may call the API.
      if (!win || ev.sender.id !== win.webContents.id) return { ok: false, error: 'Unauthorised sender.' };
      try {
        const fn = (handlers as any)[name] as (...a: unknown[]) => Promise<unknown>;
        return { ok: true, value: await fn(...args) };
      } catch (e) {
        const err = e as Error;
        if (!(err instanceof UserError)) console.error(`[api:${name}]`, err);
        return { ok: false, error: err.message || String(err), userError: err instanceof UserError };
      }
    });
  }
}

function lockDownSession() {
  const ses = session.defaultSession;
  // NFR-01: no network. Block every http(s)/ws request; only app:, file:, data: and blob: are used.
  ses.webRequest.onBeforeRequest({ urls: ['http://*/*', 'https://*/*', 'ws://*/*', 'wss://*/*'] }, (_d, cb) => cb({ cancel: true }));
  ses.setPermissionRequestHandler((_wc, permission, cb) => cb(permission === 'media')); // camera for QR scanning only
  ses.setPermissionCheckHandler((_wc, permission) => permission === 'media');
  protocol.registerFileProtocol('app', (req, cb) => {
    const u = new URL(req.url);
    const rel = decodeURIComponent(u.pathname).replace(/^\/+/, '') || 'index.html';
    const full = path.normalize(path.join(RENDERER_DIR, rel));
    if (!full.startsWith(RENDERER_DIR)) return cb({ statusCode: 403 });
    cb({ path: full });
  });
}

function createWindow() {
  win = new BrowserWindow({
    width: 1480, height: 920, minWidth: 1100, minHeight: 700, show: false, backgroundColor: '#0b2a5b',
    title: 'SmartCut – Material Cutting Optimizer',
    icon: path.join(RENDERER_DIR, 'icon.png'),
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true, nodeIntegration: false, sandbox: true, webSecurity: true, spellcheck: false,
      devTools: DEV,
    },
  });
  win.webContents.on('will-navigate', (e, url) => { if (!url.startsWith('app://')) e.preventDefault(); });
  win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
  win.once('ready-to-show', () => win && win.show());
  if (SMOKE_DIR)
    win.webContents.once('did-finish-load', async () => {
      const logFile = path.join(SMOKE_DIR, 'smoke.log');
      const log = (s: string) => fs.appendFileSync(logFile, s + String.fromCharCode(10));
      try {
        const { runSmoke } = await import('./smoke');
        await runSmoke(win!, repo, SMOKE_DIR, log);
      } catch (e) {
        log('SMOKE FAILED: ' + ((e as Error).stack || e));
      }
      app.quit();
    });
  win.loadURL('app://bundle/index.html');
  win.on('closed', () => { win = null; });
}

function buildMenu() {
  const template: Electron.MenuItemConstructorOptions[] = [
    {
      label: 'File',
      submenu: [
        { label: 'Back up data…', click: () => win && win.webContents.send('menu', 'backup') },
        { label: 'Restore data…', click: () => win && win.webContents.send('menu', 'restore') },
        { type: 'separator' },
        { label: 'Open data folder', click: () => shell.openPath(path.dirname(dbPath)) },
        { type: 'separator' },
        { role: 'quit' },
      ],
    },
    { label: 'Edit', submenu: [{ role: 'undo' }, { role: 'redo' }, { type: 'separator' }, { role: 'cut' }, { role: 'copy' }, { role: 'paste' }, { role: 'selectAll' }] },
    { label: 'View', submenu: [{ role: 'resetZoom' }, { role: 'zoomIn' }, { role: 'zoomOut' }, { type: 'separator' }, { role: 'togglefullscreen' },
      ...(DEV ? [{ role: 'reload' } as const, { role: 'toggleDevTools' } as const] : [])] },
  ];
  Menu.setApplicationMenu(Menu.buildFromTemplate(template));
}

app.on('web-contents-created', (_e, wc) => {
  wc.on('will-attach-webview', (e) => e.preventDefault());
});

if (!app.requestSingleInstanceLock()) app.quit();
else {
  app.on('second-instance', () => { if (win) { if (win.isMinimized()) win.restore(); win.focus(); } });
  app.whenReady().then(async () => {
    try {
      await openDatabase();
    } catch (e) {
      dialog.showErrorBox('SmartCut cannot open its database', String((e as Error).message || e));
      app.quit();
      return;
    }
    lockDownSession();
    registerIpc();
    buildMenu();
    createWindow();
  });
  app.on('window-all-closed', () => app.quit());
}
