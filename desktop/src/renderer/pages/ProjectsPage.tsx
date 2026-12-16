import React, { useEffect, useState } from 'react';
import { api, errMsg } from '../api';
import { useApp } from '../context';
import type { DashboardStats, ProjectSummary } from '../../shared/model';
import { Badge, Button, Card, Empty, Field, Modal, Stat, Toggle } from '../components/ui';
import { IArchive, IBox, ICopy, IDownload, IEdit, IFolder, ILayers, IPlay, IPlus, ISearch, ITrash, IUpload } from '../components/icons';

const STATUS_KIND: Record<string, 'ok' | 'warn' | 'bad' | 'info' | 'muted'> = {
  draft: 'info', approved: 'ok', in_production: 'warn', completed: 'ok', archived: 'muted',
};

export function ProjectsPage() {
  const app = useApp();
  const [stats, setStats] = useState<DashboardStats | null>(null);
  const [list, setList] = useState<ProjectSummary[]>([]);
  const [search, setSearch] = useState('');
  const [status, setStatus] = useState('');
  const [edit, setEdit] = useState<null | { id?: string; name: string; customer: string; note: string }>(null);
  const [importOpen, setImportOpen] = useState(false);
  const [mergeStock, setMergeStock] = useState(false);

  const load = async () => {
    try {
      const [s, l] = await Promise.all([
        api.dashboard(),
        api.listProjects({ search: search || undefined, status: status || undefined, includeArchived: status === 'archived' }),
      ]);
      setStats(s);
      setList(l);
    } catch (e) { app.toast(errMsg(e), 'err'); }
  };
  useEffect(() => { load(); }, [search, status, app.dataVersion]);

  const save = async () => {
    if (!edit) return;
    try {
      if (edit.id) await api.updateProject(edit.id, { name: edit.name, customer: edit.customer || null, note: edit.note || null });
      else {
        const p = await api.createProject({ name: edit.name, customer: edit.customer || null, note: edit.note || null });
        app.setProjectId(p.id);
        app.toast(`Project ${p.code} created. Add parts next.`);
        app.setTab('parts');
      }
      setEdit(null);
      app.bumpData();
    } catch (e) { app.toast(errMsg(e), 'err'); }
  };

  const act = async (fn: () => Promise<unknown>, ok?: string) => {
    try { await fn(); if (ok) app.toast(ok); app.bumpData(); } catch (e) { app.toast(errMsg(e), 'err'); }
  };

  return (
    <div className="page-grid projects-grid">
      <div className="stats-row">
        <Stat icon={<IFolder />} label="Active projects" value={stats ? `${stats.activeProjects} / ${stats.projects}` : '…'} />
        <Stat icon={<IBox />} label="Materials" value={stats ? stats.materials : '…'} />
        <Stat icon={<IBox />} label="Stock pieces in inventory" value={stats ? stats.stockPieces.toLocaleString() : '…'} />
        <Stat icon={<ILayers />} label="Reusable remnants" value={stats ? stats.remnantsAvailable.toLocaleString() : '…'} />
      </div>

      <Card title="Projects" icon={<IFolder />} className="span-2"
        actions={
          <div className="row gap">
            <div className="search"><ISearch size={16} /><input placeholder="Search name, code, customer…" value={search} onChange={(e) => setSearch(e.target.value)} aria-label="Search projects" /></div>
            <select value={status} onChange={(e) => setStatus(e.target.value)} aria-label="Filter by status">
              <option value="">Open projects</option>
              <option value="draft">Draft</option>
              <option value="approved">Approved</option>
              <option value="completed">Completed</option>
              <option value="archived">Archived</option>
            </select>
            <Button icon={<IUpload />} onClick={() => setImportOpen(true)}>Import</Button>
            <Button kind="primary" icon={<IPlus />} onClick={() => setEdit({ name: '', customer: '', note: '' })}>New project</Button>
          </div>
        }>
        {list.length === 0 ? (
          <Empty title={search || status ? 'No projects match the filter.' : 'No projects yet.'} icon={<IFolder size={36} />}>
            {!search && !status && (
              <>
                <p>A project holds the parts to cut, its cutting settings and the optimized plans.</p>
                <p>Set up your <a href="#" onClick={(e) => { e.preventDefault(); app.setTab('materials'); }}>materials and stock</a> first, then create a project.</p>
              </>
            )}
          </Empty>
        ) : (
          <div className="table-wrap">
            <table className="table">
              <thead>
                <tr><th>Code</th><th>Name</th><th>Customer</th><th className="num">Parts</th><th className="num">Pieces</th><th>Status</th><th>Rev.</th><th>Updated</th><th /></tr>
              </thead>
              <tbody>
                {list.map((p) => (
                  <tr key={p.id} className={p.id === app.projectId ? 'selected' : ''} onDoubleClick={() => { app.setProjectId(p.id); app.setTab('parts'); }}>
                    <td><strong>{p.code}</strong></td>
                    <td>{p.name}</td>
                    <td>{p.customer || '—'}</td>
                    <td className="num">{p.partCount}</td>
                    <td className="num">{p.pieceCount.toLocaleString()}</td>
                    <td><Badge kind={STATUS_KIND[p.status]}>{p.status.replace('_', ' ')}</Badge></td>
                    <td>{p.revision}</td>
                    <td>{new Date(p.updatedAt).toLocaleDateString()}</td>
                    <td className="actions">
                      <Button small kind={p.id === app.projectId ? 'primary' : 'default'} onClick={() => { app.setProjectId(p.id); app.setTab('optimize'); }} icon={<IPlay size={14} />}>Open</Button>
                      <button className="icon-btn" title="Edit details" aria-label="Edit details" onClick={() => setEdit({ id: p.id, name: p.name, customer: p.customer || '', note: p.note || '' })}><IEdit size={16} /></button>
                      <button className="icon-btn" title="Duplicate" aria-label="Duplicate" onClick={() => act(() => api.duplicateProject(p.id), 'Project duplicated.')}><ICopy size={16} /></button>
                      <button className="icon-btn" title="Export for another device" aria-label="Export" onClick={() => act(async () => { const f = await api.exportProject(p.id); if (f) app.toast(`Exported to ${f}`); })}><IDownload size={16} /></button>
                      {p.status === 'archived' ? (
                        <button className="icon-btn" title="Reopen" aria-label="Reopen" onClick={() => act(() => api.setProjectStatus(p.id, 'draft'), 'Project reopened.')}><IUpload size={16} /></button>
                      ) : (
                        <button className="icon-btn" title="Archive" aria-label="Archive" onClick={() => act(() => api.setProjectStatus(p.id, 'archived'), 'Project archived.')}><IArchive size={16} /></button>
                      )}
                      <button className="icon-btn danger" title="Delete" aria-label="Delete" onClick={async () => {
                        if (await app.confirm(`Delete project ${p.code} "${p.name}" with all its parts and plans?`, { danger: true, ok: 'Delete' }))
                          act(async () => { await api.deleteProject(p.id); if (app.projectId === p.id) app.setProjectId(null); }, 'Project deleted.');
                      }}><ITrash size={16} /></button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Card>

      <Card title="Recent results" icon={<IPlay />}>
        {stats && stats.lastSolutions.length ? (
          <ul className="recent">
            {stats.lastSolutions.map((s, i) => (
              <li key={i}>
                <button className="link" onClick={() => { app.setProjectId(s.projectId); app.setTab('results'); }}>
                  <strong>{s.projectName}</strong> · {s.label}
                </button>
                <span className="util">{Number.isFinite(s.utilization) ? `${s.utilization.toFixed(1)} %` : 'mixed'}</span>
              </li>
            ))}
          </ul>
        ) : <p className="muted">Optimized plans will appear here.</p>}
        <div className="offline-note">
          <strong>Offline:</strong> everything runs and is stored on this computer. No account, cloud or license server is used.
        </div>
      </Card>

      {edit && (
        <Modal title={edit.id ? 'Edit project' : 'New project'} onClose={() => setEdit(null)}
          footer={<><Button onClick={() => setEdit(null)}>Cancel</Button><Button kind="primary" onClick={save} disabled={!edit.name.trim()}>Save</Button></>}>
          <div className="form">
            <Field label="Project name"><input autoFocus value={edit.name} onChange={(e) => setEdit({ ...edit, name: e.target.value })} onKeyDown={(e) => e.key === 'Enter' && save()} /></Field>
            <Field label="Customer (optional)"><input value={edit.customer} onChange={(e) => setEdit({ ...edit, customer: e.target.value })} /></Field>
            <Field label="Note (optional)" wide><textarea rows={3} value={edit.note} onChange={(e) => setEdit({ ...edit, note: e.target.value })} /></Field>
          </div>
        </Modal>
      )}
      {importOpen && (
        <Modal title="Import project" onClose={() => setImportOpen(false)}
          footer={<><Button onClick={() => setImportOpen(false)}>Cancel</Button>
            <Button kind="primary" icon={<IUpload />} onClick={async () => {
              try {
                const p = await api.importProject(mergeStock);
                if (p) { app.toast(`Imported ${p.code} – ${p.name}.`); app.setProjectId(p.id); app.bumpData(); setImportOpen(false); }
              } catch (e) { app.toast(errMsg(e), 'err'); }
            }}>Choose file…</Button></>}>
          <p>Import a <code>.smartcut.json</code> project exported from SmartCut on another computer or phone.</p>
          <div className="row gap"><Toggle checked={mergeStock} onChange={setMergeStock} label="Add the file's stock to my inventory" /><span>Also add the file's stock records to this computer's inventory</span></div>
          <p className="muted">Materials are matched by name and type. Imported plans arrive as candidates and must be approved again here.</p>
        </Modal>
      )}
    </div>
  );
}
