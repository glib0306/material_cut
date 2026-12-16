import React, { useEffect, useState } from 'react';
import { useApp, Tab } from './context';
import { api, errMsg } from './api';
import { IBox, IFolder, ILayers, IParts, IPlay, IResults, ISettings, Logo } from './components/icons';
import { Button, Progress } from './components/ui';
import { ProjectsPage } from './pages/ProjectsPage';
import { OptimizePage } from './pages/OptimizePage';
import { MaterialsPage } from './pages/MaterialsPage';
import { PartsPage } from './pages/PartsPage';
import { ResultsPage } from './pages/ResultsPage';
import { RemnantsPage } from './pages/RemnantsPage';
import { SettingsPage } from './pages/SettingsPage';
import type { ProjectRec } from '../shared/model';

const TABS: { id: Tab; label: string; icon: React.ReactNode; key: string }[] = [
  { id: 'projects', label: 'Projects', icon: <IFolder />, key: '1' },
  { id: 'optimize', label: 'Optimize', icon: <IPlay />, key: '2' },
  { id: 'materials', label: 'Materials', icon: <IBox />, key: '3' },
  { id: 'parts', label: 'Parts', icon: <IParts />, key: '4' },
  { id: 'results', label: 'Results', icon: <IResults />, key: '5' },
  { id: 'remnants', label: 'Remnants', icon: <ILayers />, key: '6' },
  { id: 'settings', label: 'Settings', icon: <ISettings />, key: '7' },
];

export function App() {
  const app = useApp();
  const { tab, setTab, projectId, run, dataVersion } = app;
  const [project, setProject] = useState<ProjectRec | null>(null);

  useEffect(() => {
    if (!projectId) { setProject(null); return; }
    api.getProject(projectId).then(setProject).catch(() => setProject(null));
  }, [projectId, dataVersion]);

  // Keyboard navigation: Ctrl+1..7 switches tabs.
  useEffect(() => {
    const h = (e: KeyboardEvent) => {
      if (!e.ctrlKey || e.altKey) return;
      const t = TABS.find((x) => x.key === e.key);
      if (t) { e.preventDefault(); setTab(t.id); }
    };
    window.addEventListener('keydown', h);
    return () => window.removeEventListener('keydown', h);
  }, [setTab]);

  // Menu commands from the main process
  useEffect(() => window.smartcutMenu.on(async (cmd) => {
    try {
      if (cmd === 'backup') { const p = await api.backup(); if (p) app.toast(`Backup saved: ${p}`); }
      if (cmd === 'restore') { if (await api.restore()) { app.toast('Data restored.'); app.bumpData(); } }
    } catch (e) { app.toast(errMsg(e), 'err'); }
  }), [app]);

  return (
    <div className="shell">
      <header className="topbar">
        <div className="brand">
          <Logo size={42} />
          <div>
            <div className="brand-name">SmartCut<sup>®</sup></div>
            <div className="brand-sub">Material Cutting Optimizer (Offline)</div>
          </div>
        </div>
        <nav className="tabs" role="tablist" aria-label="Main sections">
          {TABS.map((t) => (
            <button key={t.id} role="tab" aria-selected={tab === t.id} className={`tab ${tab === t.id ? 'active' : ''}`}
              onClick={() => setTab(t.id)} title={`${t.label} (Ctrl+${t.key})`}>
              {t.icon}
              <span>{t.label}</span>
            </button>
          ))}
        </nav>
        <div className="topbar-right">
          {project ? (
            <button className="project-chip" onClick={() => setTab('projects')} title="Change project">
              <span className="chip-code">{project.code}</span>
              <span className="chip-name">{project.name}</span>
              <span className={`chip-status st-${project.status}`}>{project.status.replace('_', ' ')}</span>
            </button>
          ) : (
            <Button kind="ghost" onClick={() => setTab('projects')}>Choose a project</Button>
          )}
        </div>
      </header>
      {run && (
        <div className="runbar">
          <span className="spin" aria-hidden="true" />
          <span>{run.progress ? run.progress.phase : 'Starting optimizer…'}</span>
          <Progress value={run.progress ? run.progress.fraction : 0} />
          <span className="muted-light">
            {run.progress ? `${run.progress.candidates} plans tried` : ''}
            {run.progress && run.progress.bestUtilization != null ? ` · best ${run.progress.bestUtilization.toFixed(1)} %` : ''}
          </span>
          <Button kind="danger" small onClick={() => run.handle.cancel()}>Cancel (keep best)</Button>
        </div>
      )}
      <main className="page" role="tabpanel">
        {tab === 'projects' && <ProjectsPage />}
        {tab === 'optimize' && <OptimizePage project={project} />}
        {tab === 'materials' && <MaterialsPage />}
        {tab === 'parts' && <PartsPage project={project} />}
        {tab === 'results' && <ResultsPage project={project} />}
        {tab === 'remnants' && <RemnantsPage />}
        {tab === 'settings' && <SettingsPage />}
      </main>
    </div>
  );
}
