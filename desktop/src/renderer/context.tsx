import React, { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react';
import { api, errMsg } from './api';
import type { AppSettings, LicenseStatus, SolutionRec } from '../shared/model';
import type { InputIssue, OptimizeResult, ProgressInfo } from '../core/types';
import { makeUnits, Units } from './units';
import { runSolver, SolverHandle } from './solverClient';
import { Button, Modal } from './components/ui';

export type Tab = 'projects' | 'optimize' | 'materials' | 'parts' | 'results' | 'remnants' | 'settings';

export interface RunState {
  projectId: string;
  progress: ProgressInfo | null;
  startedAt: number;
  handle: SolverHandle;
}

export interface LastRun {
  projectId: string;
  notes: string[];
  issues: InputIssue[];
  candidates: number;
  elapsedMs: number;
  cancelled: boolean;
  timedOut: boolean;
  solutionIds: string[];
}

interface Toast { id: number; text: string; kind: 'ok' | 'err' | 'info' }

interface Ctx {
  settings: AppSettings;
  saveSettings(s: AppSettings): Promise<void>;
  units: Units;
  tab: Tab;
  setTab(t: Tab): void;
  projectId: string | null;
  setProjectId(id: string | null): void;
  focusSolutionId: string | null;
  setFocusSolutionId(id: string | null): void;
  license: LicenseStatus | null;
  refreshLicense(): Promise<void>;
  toast(text: string, kind?: Toast['kind']): void;
  confirm(message: string, opts?: { title?: string; ok?: string; danger?: boolean; detail?: string }): Promise<boolean>;
  run: RunState | null;
  lastRun: LastRun | null;
  optimize(projectId: string): Promise<void>;
  dataVersion: number;
  bumpData(): void;
}

const AppCtx = createContext<Ctx>(null as unknown as Ctx);
export const useApp = () => useContext(AppCtx);

export function AppProvider(props: { initialSettings: AppSettings; children: React.ReactNode }) {
  const [settings, setSettings] = useState(props.initialSettings);
  const [tab, setTab] = useState<Tab>('projects');
  const [projectId, setProjectIdState] = useState<string | null>(() => localStorage.getItem('smartcut.project'));
  const [focusSolutionId, setFocusSolutionId] = useState<string | null>(null);
  const [license, setLicense] = useState<LicenseStatus | null>(null);
  const [toasts, setToasts] = useState<Toast[]>([]);
  const [dialog, setDialog] = useState<null | { message: string; title?: string; ok?: string; danger?: boolean; detail?: string; resolve: (v: boolean) => void }>(null);
  const [run, setRun] = useState<RunState | null>(null);
  const [lastRun, setLastRun] = useState<LastRun | null>(null);
  const [dataVersion, setDataVersion] = useState(0);
  const toastId = useRef(0);

  const units = useMemo(() => makeUnits(settings), [settings]);

  const toast = useCallback((text: string, kind: Toast['kind'] = 'ok') => {
    const id = ++toastId.current;
    setToasts((t) => [...t, { id, text, kind }]);
    setTimeout(() => setToasts((t) => t.filter((x) => x.id !== id)), kind === 'err' ? 9000 : 4000);
  }, []);

  const refreshLicense = useCallback(async () => {
    try { setLicense(await api.licenseStatus()); } catch (e) { toast(errMsg(e), 'err'); }
  }, [toast]);
  useEffect(() => { refreshLicense(); }, [refreshLicense]);

  const setProjectId = useCallback((id: string | null) => {
    setProjectIdState(id);
    if (id) localStorage.setItem('smartcut.project', id);
    else localStorage.removeItem('smartcut.project');
  }, []);

  // Forget a stale project selection (e.g. after restore or delete).
  useEffect(() => {
    if (!projectId) return;
    api.getProject(projectId).catch(() => setProjectId(null));
  }, [projectId, dataVersion, setProjectId]);

  const confirm = useCallback((message: string, opts: { title?: string; ok?: string; danger?: boolean; detail?: string } = {}) =>
    new Promise<boolean>((resolve) => setDialog({ message, ...opts, resolve })), []);

  const saveSettings = useCallback(async (s: AppSettings) => {
    const saved = await api.saveAppSettings(s);
    setSettings(saved);
  }, []);

  const optimize = useCallback(async (pid: string) => {
    if (run) { toast('An optimization is already running.', 'info'); return; }
    let problem;
    try {
      problem = await api.buildProblem(pid);
    } catch (e) {
      toast(errMsg(e), 'err');
      return;
    }
    const handle = runSolver(problem, (p) => setRun((r) => (r ? { ...r, progress: p } : r)));
    setRun({ projectId: pid, progress: null, startedAt: Date.now(), handle });
    let result: OptimizeResult;
    try {
      result = await handle.promise;
    } catch (e) {
      setRun(null);
      toast(`Optimization failed: ${errMsg(e)}`, 'err');
      return;
    }
    setRun(null);
    let sols: SolutionRec[] = [];
    if (result.alternatives.length) {
      try {
        sols = await api.saveAlternatives(pid, problem, result);
      } catch (e) {
        toast(`Could not save results: ${errMsg(e)}`, 'err');
      }
    }
    setLastRun({
      projectId: pid, notes: result.notes, issues: result.issues, candidates: result.candidatesEvaluated, elapsedMs: result.elapsedMs,
      cancelled: result.cancelled, timedOut: result.timedOut, solutionIds: sols.map((s) => s.id),
    });
    setDataVersion((v) => v + 1);
    if (result.issues.some((i) => i.severity === 'error')) {
      toast('Fix the input errors shown on the Optimize page.', 'err');
      setTab('optimize');
    } else if (sols.length) {
      setFocusSolutionId(sols[0].id);
      toast(`${sols.length} alternative${sols.length > 1 ? 's' : ''} ready${result.cancelled ? ' (cancelled early)' : ''}.`);
      setTab('results');
    } else {
      toast(result.notes[0] || 'No plan was produced.', 'err');
    }
  }, [run, toast]);

  const value: Ctx = {
    settings, saveSettings, units, tab, setTab, projectId, setProjectId, focusSolutionId, setFocusSolutionId,
    license, refreshLicense, toast, confirm, run, lastRun, optimize, dataVersion, bumpData: () => setDataVersion((v) => v + 1),
  };

  return (
    <AppCtx.Provider value={value}>
      {props.children}
      <div className="toasts" role="status" aria-live="polite">
        {toasts.map((t) => (
          <div key={t.id} className={`toast toast-${t.kind}`} style={{ whiteSpace: 'pre-line' }}>{t.text}</div>
        ))}
      </div>
      {dialog && (
        <Modal
          title={dialog.title || 'Please confirm'}
          onClose={() => { dialog.resolve(false); setDialog(null); }}
          footer={
            <>
              <Button onClick={() => { dialog.resolve(false); setDialog(null); }}>Cancel</Button>
              <Button kind={dialog.danger ? 'danger' : 'primary'} autoFocus onClick={() => { dialog.resolve(true); setDialog(null); }}>
                {dialog.ok || 'OK'}
              </Button>
            </>
          }
        >
          <p>{dialog.message}</p>
          {dialog.detail && <p className="muted">{dialog.detail}</p>}
        </Modal>
      )}
    </AppCtx.Provider>
  );
}
