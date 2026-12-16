import React, { useEffect, useMemo, useState } from 'react';
import { api, errMsg } from '../api';
import { useApp } from '../context';
import type { ProjectRec, SolutionRec } from '../../shared/model';
import type { Pattern, Placement, Plan, Problem } from '../../core/types';
import { editPattern } from '../../core/editing';
import { aggregateMetrics } from '../../core/optimize';
import { invalidPlacements } from '../../core/verify';
import { placedNet } from '../../core/layout';
import { isRectShape, normAngle } from '../../core/shapes';
import { Badge, Button, Card, Empty, Field, Modal, NumInput, Stat, Toggle } from '../components/ui';
import {
  IAlert, ICheck, IDownload, IEdit, IFactory, IGrid, IInfo, ILeft, IPrint, IResults, IRight, IRotate, IX,
} from '../components/icons';
import { DiagramViewer, makeColorOf, PatternSvg, patternToPng } from '../components/Diagram';
import { group } from '../units';

type TableTab = 'parts' | 'patterns' | 'stock' | 'remnants' | 'compare';

export function ResultsPage(props: { project: ProjectRec | null }) {
  const app = useApp();
  const u = app.units;
  const project = props.project;
  const [sols, setSols] = useState<SolutionRec[]>([]);
  const [selId, setSelId] = useState<string | null>(app.focusSolutionId);
  const [idx, setIdx] = useState(0);
  const [showCuts, setShowCuts] = useState(false);
  const [tableTab, setTableTab] = useState<TableTab>('parts');
  const [allOpen, setAllOpen] = useState(false);
  const [preview, setPreview] = useState<string | null>(null);
  const [busy, setBusy] = useState<string | null>(null);
  const [prod, setProd] = useState<null | { damaged: Record<string, number>; rejected: Record<string, number>; note: string }>(null);
  // manual edit state
  const [edit, setEdit] = useState<null | { plans: Plan[]; errors: string[]; selected: number | null; dirty: boolean }>(null);

  const load = async () => {
    if (!project) return;
    try {
      const list = await api.listSolutions(project.id);
      setSols(list);
      setSelId((cur) => (cur && list.some((s) => s.id === cur) ? cur : app.focusSolutionId && list.some((s) => s.id === app.focusSolutionId) ? app.focusSolutionId : list[0] ? list[0].id : null));
    } catch (e) { app.toast(errMsg(e), 'err'); }
  };
  useEffect(() => { load(); }, [project && project.id, app.dataVersion]);
  useEffect(() => { if (app.focusSolutionId) setSelId(app.focusSolutionId); }, [app.focusSolutionId]);
  useEffect(() => { setIdx(0); setEdit(null); }, [selId]);

  const sol = sols.find((s) => s.id === selId) || null;
  const problem: Problem | null = sol ? sol.inputSnapshot : null;
  const plans = edit ? edit.plans : sol ? sol.plans : [];
  const flat = useMemo(() => plans.flatMap((pl, pi) => pl.patterns.map((pt, ti) => ({ plan: pl, pi, pt, ti }))), [plans]);
  const cur = flat[Math.min(idx, Math.max(0, flat.length - 1))];
  const partIds = problem ? problem.parts.map((p) => p.id) : [];
  const colorOf = useMemo(() => makeColorOf(partIds), [partIds.join('|')]);
  const partById = useMemo(() => new Map((problem ? problem.parts : []).map((p) => [p.id, p] as [string, Problem['parts'][0]])), [problem]);
  const stockById = useMemo(() => new Map((problem ? problem.stock : []).map((s) => [s.id, s] as [string, Problem['stock'][0]])), [problem]);
  const matName = (id: string) => (problem && problem.materials.find((m) => m.id === id)?.name) || id;
  const mh = (mid: string) => { const m = problem && problem.materials.find((x) => x.id === mid); return m ? m.profileHeight : null; };
  const codeOf = (id: string) => { const p = partById.get(id); return p ? p.name.split(' ')[0] : '?'; };
  const stockLabel = (id: string) => { const s = stockById.get(id); return s ? (s.label || u.fmtSize(s.kind, s.length, s.width)) : id; };
  const lastRun = app.lastRun && project && app.lastRun.projectId === project.id ? app.lastRun : null;

  if (!project) return <Empty title="No project selected." icon={<IResults size={40} />}><Button kind="primary" onClick={() => app.setTab('projects')}>Choose a project</Button></Empty>;
  if (!sols.length || !sol || !problem)
    return (
      <Empty title="No results for this project yet." icon={<IResults size={40} />}>
        {lastRun && lastRun.notes.length > 0 && <div className="alert warn">{lastRun.notes.map((n, i) => <div key={i}>{n}</div>)}</div>}
        <Button kind="success" onClick={() => app.setTab('optimize')}>Go to Optimize</Button>
      </Empty>
    );

  const M = edit ? aggregateMetrics(edit.plans) : sol.metrics;
  const kindOf = cur ? cur.plan.kind : '1d';
  const sizeArea = (kind: string, v: number) => (kind === '2d' ? u.fmtArea(v) : u.fmtLen1D(v));
  const licensed = app.license && app.license.state === 'valid';

  const diagrams = async () => {
    const out = [];
    const width = flat.length > 30 ? 1300 : 1800;
    for (const f of flat) {
      const r = await patternToPng({ kind: f.plan.kind, pattern: f.pt, trim: sol.settings.trim, colorOf, labelOf: codeOf, partOf: (id) => partById.get(id), profileHeight: mh(f.plan.materialId), fmt: (mm) => group(mm, 1), unit: 'mm', showLabels: true, showCuts }, width);
      out.push({ planIndex: f.pi, patternIndex: f.ti, png: r.png, width: r.width, height: r.height });
    }
    return out;
  };
  const doExport = async (format: 'xlsx' | 'docx' | 'pdf') => {
    setBusy(`Exporting ${format.toUpperCase()}…`);
    try {
      const f = await api.exportReport(sol.id, format, await diagrams());
      if (f) app.toast(`Saved ${f}`);
    } catch (e) { app.toast(errMsg(e), 'err'); } finally { setBusy(null); }
  };

  // ----- manual edit -----
  const startEdit = () => setEdit({ plans: JSON.parse(JSON.stringify(sol.plans)), errors: [], selected: null, dirty: false });
  const applyEdit = (mutate: (pls: Placement[]) => Placement[], newSelected?: number) => {
    if (!edit || !cur) return;
    const pl = edit.plans[cur.pi];
    const placements = mutate(pl.patterns[cur.ti].placements.map((p) => ({ ...p })));
    const r = editPattern(problem, pl, cur.ti, placements);
    const next = edit.plans.slice();
    next[cur.pi] = r.plan;
    // grouping may reorder patterns; keep showing the edited one
    const newTi = r.plan.patterns.findIndex((p) => p.placements.length === placements.length && p.placements.every((q, k) => q.partId === placements[k].partId && q.x === placements[k].x && q.y === placements[k].y));
    setEdit({ plans: next, errors: r.errors, selected: newSelected !== undefined ? newSelected : edit.selected, dirty: true });
    if (newTi >= 0) {
      let base = 0;
      for (let i = 0; i < cur.pi; i++) base += next[i].patterns.length;
      setIdx(base + newTi);
    }
  };
  const invalidSet = edit && cur ? invalidPlacements(cur.pt, cur.plan.kind, cur.plan.materialId, problem) : new Set<number>();

  const patternUtil = (plan: Plan, pt: Pattern) => {
    const mat = problem.materials.find((m) => m.id === plan.materialId);
    const used = pt.placements.reduce((a, p) => a + placedNet(plan.kind, p, partById.get(p.partId), mat && mat.profileHeight), 0);
    const tot = plan.kind === '2d' ? pt.stockLength * pt.stockWidth : pt.stockLength;
    return { used, tot, util: (used / tot) * 100 };
  };

  return (
    <div className="results-grid">
      <aside className="col results-side">
        <div className="side-title">Optimization results</div>
        {sols.map((s, i) => (
          <button key={s.id} className={`alt ${s.id === selId ? 'on' : ''}`} onClick={() => setSelId(s.id)}>
            <span className="alt-radio">{s.id === selId ? <ICheck size={14} /> : null}</span>
            <span className="alt-text">
              <strong>Option {String.fromCharCode(65 + i)}</strong>
              <span className="small">{s.label}</span>
              <span className="alt-badges">
                {s.approval === 'approved' && <Badge kind="ok">approved</Badge>}
                {s.approval === 'produced' && <Badge kind="ok">produced</Badge>}
                {s.status === 'incomplete' && <Badge kind="bad">incomplete</Badge>}
                {!s.current && <Badge kind="warn">outdated</Badge>}
                {s.manualEdit && <Badge kind="muted">manual</Badge>}
              </span>
            </span>
            <span className={`alt-util ${Number.isFinite(s.metrics.utilization) ? '' : 'multi'}`}>{Number.isFinite(s.metrics.utilization) ? `${s.metrics.utilization.toFixed(1)}%` : s.plans.map((p) => `${p.metrics.utilization.toFixed(0)}%`).join(' / ')}</span>
          </button>
        ))}
        <div className="util-tile">
          {Number.isFinite(M.utilization) && <div className="util-big">{M.utilization.toFixed(1)}%</div>}
          <div>Material utilization</div>
          {!Number.isFinite(M.utilization) && plans.map((p) => (
            <div key={p.materialId} className="util-row"><span>{matName(p.materialId)}</span><strong>{p.metrics.utilization.toFixed(1)}%</strong></div>
          ))}
          <div className="util-row"><span>Stock pieces used</span><strong>{M.stockPiecesUsed.toLocaleString()}</strong></div>
          <div className="util-row"><span>Waste</span><strong>{Number.isFinite(M.scrap) ? `${sizeArea(kindOf, M.scrap + M.processLoss)} (${group(M.wastePercent, 1)}%)` : 'per material'}</strong></div>
        </div>
        {(lastRun && lastRun.solutionIds.includes(sol.id) ? lastRun.notes : sol.notes).length > 0 && (
          <div className="notes">
            <strong><IInfo size={14} /> Notes</strong>
            <ul>{(lastRun && lastRun.solutionIds.includes(sol.id) ? lastRun.notes : sol.notes).map((n, i) => <li key={i}>{n}</li>)}</ul>
            {lastRun && lastRun.solutionIds.includes(sol.id) && <div className="small muted">{lastRun.candidates.toLocaleString()} candidate plans checked in {(lastRun.elapsedMs / 1000).toFixed(1)} s{lastRun.cancelled ? ' (cancelled)' : ''}.</div>}
          </div>
        )}
      </aside>

      <div className="col results-main">
        {!sol.current && <div className="alert warn"><IAlert size={15} /> The project changed after this plan was generated (revision {sol.inputRevision}, now {project.revision}). It cannot be approved; optimize again.</div>}
        {sol.status === 'incomplete' && <div className="alert bad"><IAlert size={15} /> Incomplete plan – shortages: {sol.plans.flatMap((p) => p.shortages).map((s) => `${s.name}: ${s.missing} missing`).join('; ')}. Add stock or reduce quantities.</div>}
        <Card title={`Cutting layout – ${sol.label}${edit ? ' (editing)' : ''}`} icon={<IGrid />}
          actions={
            <div className="row gap">
              <label className="row gap small"><Toggle checked={showCuts} onChange={setShowCuts} label="Show cut sequence" /> Cut sequence</label>
              <div className="pager">
                <button className="icon-btn" aria-label="Previous pattern" disabled={idx <= 0} onClick={() => setIdx(idx - 1)}><ILeft /></button>
                <span>Pattern {Math.min(idx, flat.length - 1) + 1} / {flat.length}</span>
                <button className="icon-btn" aria-label="Next pattern" disabled={idx >= flat.length - 1} onClick={() => setIdx(idx + 1)}><IRight /></button>
              </div>
            </div>
          }>
          {cur && (
            <>
              <div className="row between small">
                <span><strong>{matName(cur.plan.materialId)}</strong> · {stockLabel(cur.pt.stockId)} · cut this pattern on <strong>{cur.pt.repeat}</strong> {cur.plan.kind === '2d' ? 'sheet' : 'bar'}{cur.pt.repeat > 1 ? 's' : ''}</span>
                {showCuts && cur.pt.cuts.length === 0 && cur.plan.kind === '2d' && <span className="muted">No physical cut sequence for non-guillotine layouts (cut count is estimated).</span>}
              </div>
              <DiagramViewer kind={cur.plan.kind} pattern={cur.pt} trim={sol.settings.trim} colorOf={colorOf} labelOf={codeOf} partOf={(id) => partById.get(id)} profileHeight={mh(cur.plan.materialId)}
                fmt={(mm) => u.fmtLen(mm)} unit={u.len} showLabels={app.settings.showPartLabels} showCuts={showCuts && !edit} height={420}
                editable={!!edit} selected={edit ? edit.selected : null} invalid={edit ? invalidSet : undefined}
                onSelect={(i) => edit && setEdit({ ...edit, selected: i })}
                onMove={(i, x, y) => applyEdit((pls) => {
                  // a pair cut from one blank moves together
                  const dx = x - pls[i].x, dy = y - pls[i].y, b = pls[i].blank;
                  return pls.map((q, k) => (k === i || (b && q.blank === b) ? { ...q, x: q.x + dx, y: q.y + dy } : q));
                })} />
              {edit && (
                <div className="edit-bar">
                  {cur.plan.kind === '2d' ? (
                    <>
                      <span className="small">Drag parts to move them (1 mm steps). Red outline = overlap, too close or outside.</span>
                      <Button small icon={<IRotate size={14} />} disabled={edit.selected == null} onClick={() => applyEdit((pls) => {
                        const p = pls[edit.selected!];
                        const a = (normAngle(p.angle, p.rotated) + 90) % 360;
                        pls[edit.selected!] = { ...p, len: p.wid, wid: p.len, rotated: a === 90 || a === 270, angle: a, blank: undefined };
                        return pls;
                      })}>Rotate 90°</Button>
                      {edit.selected != null && cur.pt.placements[edit.selected] && !isRectShape((partById.get(cur.pt.placements[edit.selected].partId) || {}).shape) && (
                        <Button small disabled={edit.selected == null} onClick={() => applyEdit((pls) => {
                          const p = pls[edit.selected!];
                          pls[edit.selected!] = { ...p, angle: (normAngle(p.angle, p.rotated) + 180) % 360, blank: undefined };
                          return pls;
                        })}>Turn 180°</Button>
                      )}
                    </>
                  ) : (
                    <>
                      <span className="small">Select a part, then move it along the bar. Positions follow the cut convention.</span>
                      {edit.selected != null && cur.pt.placements[edit.selected] && !isRectShape((partById.get(cur.pt.placements[edit.selected].partId) || {}).shape) && (
                        <Button small onClick={() => applyEdit((pls) => {
                          const p = pls[edit.selected!];
                          pls[edit.selected!] = { ...p, flip: !p.flip || undefined };
                          return pls;
                        })}>Turn over</Button>
                      )}
                      <Button small disabled={edit.selected == null} onClick={() => applyEdit((pls) => {
                        const s = pls.slice().sort((a, b) => a.x - b.x);
                        const i = s.indexOf(pls[edit.selected!]);
                        if (i > 0) { const t = s[i - 1].x; s[i - 1].x = s[i].x; s[i].x = t; }
                        return s;
                      }, Math.max(0, edit.selected! - 1))}>◀ Move left</Button>
                      <Button small disabled={edit.selected == null} onClick={() => applyEdit((pls) => {
                        const s = pls.slice().sort((a, b) => a.x - b.x);
                        const i = s.indexOf(pls[edit.selected!]);
                        if (i < s.length - 1) { const t = s[i + 1].x; s[i + 1].x = s[i].x; s[i].x = t; }
                        return s;
                      }, Math.min(cur.pt.placements.length - 1, edit.selected! + 1))}>Move right ▶</Button>
                    </>
                  )}
                  <div className="spacer" />
                  {edit.errors.length > 0
                    ? <Badge kind="bad">{edit.errors.length} problem{edit.errors.length > 1 ? 's' : ''}</Badge>
                    : edit.dirty ? <Badge kind="ok">valid</Badge> : null}
                  <Button small icon={<IX size={14} />} onClick={() => setEdit(null)}>Discard</Button>
                  <Button small kind="primary" icon={<ICheck size={14} />} disabled={!edit.dirty || edit.errors.length > 0} onClick={async () => {
                    try {
                      const s = await api.saveManualSolution(project.id, sol.id, edit.plans, aggregateMetrics(edit.plans));
                      setEdit(null);
                      app.setFocusSolutionId(s.id);
                      setSelId(s.id);
                      app.bumpData();
                      app.toast('Edited layout saved as a new, revalidated alternative.');
                    } catch (e) { app.toast(errMsg(e), 'err'); }
                  }}>Save as new alternative</Button>
                </div>
              )}
              {edit && edit.errors.length > 0 && <div className="alert bad small"><ul>{edit.errors.slice(0, 5).map((e, i) => <li key={i}>{e}</li>)}</ul></div>}
            </>
          )}
        </Card>

        <Card className="tables-card"
          title={
            <div className="subtabs" role="tablist">
              {([['parts', 'Required vs produced'], ['patterns', 'Patterns'], ['stock', 'Stock consumption'], ['remnants', 'Remnants'], ['compare', 'Compare alternatives']] as [TableTab, string][]).map(([k, l]) => (
                <button key={k} role="tab" aria-selected={tableTab === k} className={tableTab === k ? 'on' : ''} onClick={() => setTableTab(k)}>{l}</button>
              ))}
            </div>
          }>
          <div className="table-wrap" style={{ maxHeight: 260 }}>
            {tableTab === 'parts' && (() => {
              const produced = new Map<string, number>();
              for (const p of plans) for (const pt of p.patterns) for (const pl of pt.placements) produced.set(pl.partId, (produced.get(pl.partId) || 0) + pt.repeat);
              return (
                <table className="table compact">
                  <thead><tr><th>Part</th><th>Material</th><th className="num">Size ({u.len})</th><th className="num">Required</th><th className="num">Produced</th><th className="num">Missing</th></tr></thead>
                  <tbody>{problem.parts.map((p) => {
                    const n = produced.get(p.id) || 0;
                    return <tr key={p.id} className={n < p.quantity ? 'row-bad' : ''}><td><span className="swatch" style={{ background: colorOf(p.id) }} /> {p.name}</td><td>{matName(p.materialId)}</td><td className="num">{u.fmtSize(p.kind, p.length, p.width)}</td><td className="num">{p.quantity}</td><td className="num">{n}</td><td className="num">{Math.max(0, p.quantity - n) || ''}</td></tr>;
                  })}</tbody>
                </table>
              );
            })()}
            {tableTab === 'patterns' && (
              <table className="table compact">
                <thead><tr><th>#</th><th>Stock</th><th className="num">Repeat ×</th><th>Parts on one piece</th><th className="num">Cuts / piece</th><th className="num">Utilization</th></tr></thead>
                <tbody>{flat.map((f, i) => {
                  const cnt = new Map<string, number>();
                  for (const pl of f.pt.placements) cnt.set(pl.partId, (cnt.get(pl.partId) || 0) + 1);
                  return <tr key={i} className={i === idx ? 'selected' : ''} onClick={() => setIdx(i)}>
                    <td>P{i + 1}</td><td>{matName(f.plan.materialId)} · {stockLabel(f.pt.stockId)}</td><td className="num">{f.pt.repeat}</td>
                    <td>{Array.from(cnt.entries()).map(([id, n]) => `${codeOf(id)} ×${n}`).join(', ')}</td>
                    <td className="num">{f.pt.cutCountEstimated ? '≈' : ''}{f.pt.cutCount}</td><td className="num">{patternUtil(f.plan, f.pt).util.toFixed(1)} %</td>
                  </tr>;
                })}</tbody>
              </table>
            )}
            {tableTab === 'stock' && (() => {
              const use = new Map<string, number>();
              for (const p of plans) for (const pt of p.patterns) use.set(pt.stockId, (use.get(pt.stockId) || 0) + pt.repeat);
              return (
                <table className="table compact">
                  <thead><tr><th>Stock</th><th className="num">Size ({u.len})</th><th className="num">Available</th><th className="num">Used</th><th className="num">Left</th><th className="num">Unit price</th></tr></thead>
                  <tbody>{Array.from(use.entries()).map(([id, n]) => { const s = stockById.get(id); return (
                    <tr key={id}><td>{s && s.isRemnant ? <Badge kind="ok">remnant</Badge> : null} {stockLabel(id)}</td><td className="num">{s ? u.fmtSize(s.kind, s.length, s.width) : ''}</td><td className="num">{s ? s.quantity : ''}</td><td className="num">{n}</td><td className="num">{s ? s.quantity - n : ''}</td><td className="num">{s && s.unitPrice != null ? `${s.unitPrice} ${s.currency || ''}` : 'unknown'}</td></tr>
                  ); })}</tbody>
                </table>
              );
            })()}
            {tableTab === 'remnants' && (() => {
              const agg = new Map<string, { kind: string; mat: string; len: number; wid: number; n: number; reusable: boolean }>();
              for (const p of plans) for (const pt of p.patterns) for (const r of pt.remnants) {
                const k = `${p.materialId}|${r.len}|${r.wid}|${r.reusable}`;
                const e = agg.get(k) || { kind: p.kind, mat: matName(p.materialId), len: r.len, wid: r.wid, n: 0, reusable: r.reusable };
                e.n += pt.repeat; agg.set(k, e);
              }
              const rows = Array.from(agg.values()).sort((a, b) => Number(b.reusable) - Number(a.reusable) || b.len * (b.wid || 1) - a.len * (a.wid || 1));
              return (
                <table className="table compact">
                  <thead><tr><th>Material</th><th className="num">Size ({u.len})</th><th className="num">Qty</th><th>Class</th></tr></thead>
                  <tbody>{rows.map((r, i) => <tr key={i}><td>{r.mat}</td><td className="num">{u.fmtSize(r.kind as any, r.len, r.wid)}</td><td className="num">{r.n}</td><td>{r.reusable ? <Badge kind="ok">reusable → inventory</Badge> : <Badge kind="muted">scrap</Badge>}</td></tr>)}</tbody>
                </table>
              );
            })()}
            {tableTab === 'compare' && (
              <table className="table compact">
                <thead><tr><th>Metric</th>{sols.map((s, i) => <th key={s.id} className="num">Option {String.fromCharCode(65 + i)}</th>)}</tr></thead>
                <tbody>
                  {([
                    ['Goal', (s: SolutionRec) => s.label],
                    ['Status', (s: SolutionRec) => s.status],
                    ['Stock pieces', (s: SolutionRec) => s.metrics.stockPiecesUsed.toLocaleString()],
                    ['Utilization', (s: SolutionRec) => Number.isFinite(s.metrics.utilization) ? `${s.metrics.utilization.toFixed(2)} %` : 'mixed'],
                    ['Waste', (s: SolutionRec) => Number.isFinite(s.metrics.wastePercent) ? `${s.metrics.wastePercent.toFixed(2)} %` : 'mixed'],
                    ['Reusable remnants', (s: SolutionRec) => Number.isFinite(s.metrics.reusableRemnant) ? sizeArea(s.plans[0].kind, s.metrics.reusableRemnant) : 'mixed'],
                    ['Cuts', (s: SolutionRec) => `${s.metrics.cutCountEstimated ? '≈' : ''}${s.metrics.cutCount.toLocaleString()}`],
                    ['Distinct patterns', (s: SolutionRec) => String(s.metrics.distinctPatterns)],
                    ['Estimated cost', (s: SolutionRec) => s.metrics.totalCost != null ? `${s.metrics.totalCost.toFixed(2)} ${s.metrics.currency || ''}` : 'unknown'],
                    ['Optimality', (s: SolutionRec) => s.plans.every((p) => p.provenMinimumStock) ? 'min. stock proven' : 'heuristic'],
                  ] as [string, (s: SolutionRec) => string][]).map(([label, f]) => (
                    <tr key={label}><th>{label}</th>{sols.map((s) => <td key={s.id} className={`num ${s.id === selId ? 'hl' : ''}`}>{f(s)}</td>)}</tr>
                  ))}
                </tbody>
              </table>
            )}
          </div>
        </Card>
      </div>

      <div className="col results-right">
        {cur && (() => {
          const pu = patternUtil(cur.plan, cur.pt);
          const cnt = new Map<string, number>();
          for (const pl of cur.pt.placements) cnt.set(pl.partId, (cnt.get(pl.partId) || 0) + 1);
          return (
            <>
              <Card title={cur.plan.kind === '2d' ? 'Sheet details' : 'Bar details'}>
                <Stat label="Stock size" value={`${u.fmtSize(cur.plan.kind, cur.pt.stockLength, cur.pt.stockWidth)} ${u.len}`} />
                <Stat label="Parts on piece" value={`${cur.pt.placements.length} pcs`} />
                <Stat label="Used" value={sizeArea(cur.plan.kind, pu.used)} />
                <Stat label="Reusable remnant" value={sizeArea(cur.plan.kind, cur.pt.remnants.filter((r) => r.reusable).reduce((a, r) => a + (cur.plan.kind === '2d' ? r.len * r.wid : r.len), 0))} />
                <Stat label="Cuts" value={`${cur.pt.cutCountEstimated ? '≈' : ''}${cur.pt.cutCount}`} />
                <Stat label="Utilization" value={`${pu.util.toFixed(1)} %`} strong />
              </Card>
              <Card title="Cutting list (this pattern)">
                <table className="table compact">
                  <thead><tr><th>Part</th><th className="num">Size</th><th className="num">On piece</th></tr></thead>
                  <tbody>{Array.from(cnt.entries()).map(([id, n]) => { const p = partById.get(id); return (
                    <tr key={id}><td><span className="swatch" style={{ background: colorOf(id) }} /> {codeOf(id)}</td><td className="num">{p ? u.fmtSize(p.kind, p.length, p.width) : ''}</td><td className="num">{n}</td></tr>
                  ); })}</tbody>
                </table>
              </Card>
            </>
          );
        })()}
        <Card title="Overall summary">
          <Stat label="Stock pieces required" value={M.stockPiecesUsed.toLocaleString()} />
          <Stat label="Total parts" value={`${M.partsProduced.toLocaleString()} / ${M.partsRequired.toLocaleString()}`} />
          <Stat label="Used" value={Number.isFinite(M.finished) ? sizeArea(kindOf, M.finished) : 'per material'} />
          <Stat label="Waste (scrap + kerf/trim)" value={Number.isFinite(M.scrap) ? sizeArea(kindOf, M.scrap + M.processLoss) : 'per material'} />
          <Stat label="Cuts / patterns" value={`${M.cutCountEstimated ? '≈' : ''}${M.cutCount.toLocaleString()} / ${M.distinctPatterns}`} />
          <Stat label="Estimated cost" value={M.totalCost != null ? `${M.totalCost.toFixed(2)} ${M.currency || ''}` : 'unknown'} />
          <Stat label="Overall utilization" value={Number.isFinite(M.utilization) ? `${M.utilization.toFixed(1)} %` : 'mixed'} strong />
          {M.costNote && <p className="small muted">{M.costNote}</p>}
          {plans.some((p) => p.provenMinimumStock) && <p className="small ok-text"><ICheck size={13} /> Minimum stock count proven for {plans.filter((p) => p.provenMinimumStock).map((p) => matName(p.materialId)).join(', ')}.</p>}
        </Card>
      </div>

      <footer className="results-foot">
        <Button icon={<ILeft />} onClick={() => app.setTab('optimize')}>Back to input</Button>
        <Button icon={<IGrid />} onClick={() => setAllOpen(true)}>All layouts</Button>
        {!edit && sol.approval !== 'produced' && <Button icon={<IEdit />} onClick={startEdit}>Edit layout</Button>}
        <div className="spacer" />
        {!licensed && <span className="small muted-light">Export & print need a license</span>}
        <Button disabled={!!busy} onClick={async () => { setBusy('Preparing preview…'); try { setPreview(await api.reportHtml(sol.id, await diagrams())); } catch (e) { app.toast(errMsg(e), 'err'); } finally { setBusy(null); } }}>Print preview</Button>
        <Button icon={<IDownload />} disabled={!!busy || !licensed} onClick={() => doExport('pdf')}>PDF</Button>
        <Button icon={<IDownload />} disabled={!!busy || !licensed} onClick={() => doExport('xlsx')}>Excel</Button>
        <Button icon={<IDownload />} disabled={!!busy || !licensed} onClick={() => doExport('docx')}>Word</Button>
        <Button icon={<IPrint />} disabled={!!busy || !licensed} onClick={async () => { setBusy('Printing…'); try { await api.printReport(sol.id, await diagrams()); } catch (e) { app.toast(errMsg(e), 'err'); } finally { setBusy(null); } }}>Print</Button>
        {sol.approval === 'approved' ? (
          <>
            <Button onClick={async () => { try { await api.unapproveSolution(sol.id); app.bumpData(); } catch (e) { app.toast(errMsg(e), 'err'); } }}>Withdraw approval</Button>
            <Button kind="success" icon={<IFactory />} onClick={() => setProd({ damaged: {}, rejected: {}, note: '' })}>Confirm production</Button>
          </>
        ) : sol.approval === 'produced' ? (
          <Badge kind="ok">Produced {sol.producedAt ? new Date(sol.producedAt).toLocaleDateString() : ''}</Badge>
        ) : (
          <Button kind="primary" icon={<ICheck />} disabled={!!edit || sol.status !== 'complete' || !sol.current} onClick={async () => {
            try { await api.approveSolution(sol.id); app.toast('Plan approved. Confirm production after cutting to update the inventory.'); app.bumpData(); } catch (e) { app.toast(errMsg(e), 'err'); }
          }}>Approve plan</Button>
        )}
      </footer>
      {busy && <div className="busy-overlay"><span className="spin" /> {busy}</div>}

      {allOpen && (
        <Modal title={`All layouts – ${sol.label}`} onClose={() => setAllOpen(false)} wide>
          <div className="layout-grid">
            {flat.map((f, i) => (
              <button key={i} className="layout-thumb" onClick={() => { setIdx(i); setAllOpen(false); }}>
                <PatternSvg kind={f.plan.kind} pattern={f.pt} trim={sol.settings.trim} colorOf={colorOf} labelOf={codeOf} partOf={(id) => partById.get(id)} profileHeight={mh(f.plan.materialId)} fmt={(mm) => u.fmtLen(mm)} unit={u.len} showLabels width="100%" height={f.plan.kind === '2d' ? 170 : 70} />
                <span>P{i + 1} · ×{f.pt.repeat} · {patternUtil(f.plan, f.pt).util.toFixed(1)} %</span>
              </button>
            ))}
          </div>
        </Modal>
      )}
      {preview && (
        <Modal title="Print preview" onClose={() => setPreview(null)} wide
          footer={<><Button onClick={() => setPreview(null)}>Close</Button>
            <Button kind="primary" icon={<IPrint />} disabled={!licensed} onClick={async () => { try { await api.printReport(sol.id, await diagrams()); } catch (e) { app.toast(errMsg(e), 'err'); } }}>Print…</Button></>}>
          <iframe className="preview-frame" title="Report preview" sandbox="" srcDoc={preview} />
        </Modal>
      )}
      {prod && (
        <Modal title="Confirm production" onClose={() => setProd(null)} wide
          footer={<><Button onClick={() => setProd(null)}>Cancel</Button><Button kind="success" icon={<IFactory />} onClick={async () => {
            try {
              const r = await api.confirmProduction(sol.id, { damagedStock: prod.damaged, rejectedParts: prod.rejected, note: prod.note || undefined });
              setProd(null);
              app.bumpData();
              app.toast(`Production confirmed. Stock deducted; ${r.newRemnants} reusable remnant piece(s) added to inventory.`);
            } catch (e) { app.toast(errMsg(e), 'err'); }
          }}>Confirm – update inventory</Button></>}>
          <p>This deducts the stock used by the plan ({M.stockPiecesUsed} pieces) and adds its reusable remnants to inventory, in one step. It can only be done once.</p>
          <h4>Damaged stock (optional, deducted in addition)</h4>
          <div className="form">
            {Array.from(new Set(sol.plans.flatMap((p) => p.patterns.map((pt) => pt.stockId)))).map((id) => (
              <Field key={id} label={stockLabel(id)}><NumInput value={prod.damaged[id] || 0} onChange={(v) => setProd({ ...prod, damaged: { ...prod.damaged, [id]: Math.max(0, Math.round(v)) } })} unit="pcs" /></Field>
            ))}
          </div>
          <h4>Rejected parts (optional, recorded for variance tracking)</h4>
          <div className="form">
            {problem.parts.map((p) => (
              <Field key={p.id} label={p.name}><NumInput value={prod.rejected[p.id] || 0} onChange={(v) => setProd({ ...prod, rejected: { ...prod.rejected, [p.id]: Math.max(0, Math.round(v)) } })} unit="pcs" /></Field>
            ))}
          </div>
          <Field label="Note" wide><input value={prod.note} onChange={(e) => setProd({ ...prod, note: e.target.value })} /></Field>
        </Modal>
      )}
    </div>
  );
}
