import React, { useEffect, useMemo, useState } from 'react';
import { api, errMsg } from '../api';
import { useApp } from '../context';
import type { MaterialRec, PartRec, ProjectRec, RemnantRec, SolutionRec, StockRec } from '../../shared/model';
import { DEFAULT_SETTINGS, InputIssue, Objective, SolverSettings } from '../../core/types';
import { validateProblem } from '../../core/validateInput';
import { Badge, Button, Card, Empty, Field, NumInput, Stat, Toggle } from '../components/ui';
import { IAlert, IBox, ICheck, IEdit, ILayers, IParts, IPlay, IPlus, IResults, ISettings } from '../components/icons';
import { DiagramViewer, makeColorOf } from '../components/Diagram';
import { defaultShape } from '../components/ShapeEditor';
import { describeShape, isRectShape, SHAPE_LABELS, ShapeType, SHAPES_2D } from '../../core/shapes';
import { group } from '../units';

const GOALS: { id: Objective; label: string; hint: string }[] = [
  { id: 'min-waste', label: 'Maximum material utilization', hint: 'Fewest stock pieces, least waste' },
  { id: 'min-operations', label: 'Minimum cutting operations', hint: 'Fewest cuts and pattern changes' },
  { id: 'balanced', label: 'Balanced (recommended)', hint: 'Material cost vs. cutting time' },
];

export function OptimizePage(props: { project: ProjectRec | null }) {
  const app = useApp();
  const u = app.units;
  const project = props.project;
  const [parts, setParts] = useState<PartRec[]>([]);
  const [mats, setMats] = useState<MaterialRec[]>([]);
  const [stock, setStock] = useState<StockRec[]>([]);
  const [rems, setRems] = useState<RemnantRec[]>([]);
  const [sols, setSols] = useState<SolutionRec[]>([]);
  const [settings, setSettings] = useState<SolverSettings>(DEFAULT_SETTINGS);
  const [dirty, setDirty] = useState(false);
  const [issues, setIssues] = useState<InputIssue[]>([]);
  const [goal, setGoal] = useState<Objective>(() => (localStorage.getItem('smartcut.goal') as Objective) || 'balanced');
  const [quick, setQuick] = useState<{ materialId: string; width: number | null; length: number | null; quantity: number | null }>({ materialId: '', width: null, length: null, quantity: 1 });
  const [quickShape, setQuickShape] = useState<ShapeType>('rect');
  const [patIdx, setPatIdx] = useState(0);
  const [advanced, setAdvanced] = useState(false);

  const load = async () => {
    if (!project) return;
    try {
      const [p, m, s, r, so] = await Promise.all([api.listParts(project.id), api.listMaterials(), api.listStock(), api.listRemnants({ status: 'available' }), api.listSolutions(project.id)]);
      setParts(p); setMats(m); setStock(s); setRems(r); setSols(so);
      setSettings(project.settings);
      setDirty(false);
      if (!quick.materialId && m.length) setQuick((q) => ({ ...q, materialId: (p[0] && p[0].materialId) || m[0].id }));
      const prob = await api.buildProblem(project.id);
      setIssues(validateProblem({ ...prob, settings: project.settings }));
    } catch (e) { app.toast(errMsg(e), 'err'); }
  };
  useEffect(() => { load(); }, [project && project.id, project && project.revision, app.dataVersion]);
  useEffect(() => { localStorage.setItem('smartcut.goal', goal); }, [goal]);

  // Live validation of unsaved settings
  useEffect(() => {
    if (!project || !dirty) return;
    api.buildProblem(project.id).then((prob) => setIssues(validateProblem({ ...prob, settings }))).catch(() => undefined);
  }, [settings, dirty]);

  const matById = useMemo(() => new Map(mats.map((m) => [m.id, m] as [string, MaterialRec])), [mats]);
  const usedMatIds = Array.from(new Set(parts.map((p) => p.materialId)));
  const colorOf = useMemo(() => makeColorOf(parts.map((p) => p.id)), [parts]);
  const current = sols.filter((s) => s.current && s.approval !== 'superseded');
  const focus = current.find((s) => s.objective === goal) || current[0] || null;
  const firstPlan = focus ? focus.plans[0] : null;
  const allPatterns = focus ? focus.plans.flatMap((pl) => pl.patterns.map((pt) => ({ plan: pl, pt }))) : [];
  const shown = allPatterns[Math.min(patIdx, Math.max(0, allPatterns.length - 1))];

  if (!project)
    return <Empty title="No project selected." icon={<IPlay size={40} />}><Button kind="primary" onClick={() => app.setTab('projects')}>Choose or create a project</Button></Empty>;

  const set = (patch: Partial<SolverSettings>) => { setSettings((s) => ({ ...s, ...patch })); setDirty(true); };
  const saveSettings = async () => {
    try { await api.saveProjectSettings(project.id, settings); setDirty(false); app.bumpData(); app.toast('Cutting settings saved (project revision increased).'); } catch (e) { app.toast(errMsg(e), 'err'); }
  };
  const errors = issues.filter((i) => i.severity === 'error');
  const warnings = issues.filter((i) => i.severity === 'warning');
  const glass = settings.cuttingMethod === 'glass';

  const runOpt = async () => {
    if (dirty) {
      try { await api.saveProjectSettings(project.id, settings); setDirty(false); } catch (e) { app.toast(errMsg(e), 'err'); return; }
    }
    await app.optimize(project.id);
  };

  const quickMat = matById.get(quick.materialId);

  return (
    <div className="optimize-grid">
      <div className="col">
        <Card title="1. Material (stock)" icon={<IBox />} actions={<Button small kind="ghost" onClick={() => app.setTab('materials')} icon={<IEdit size={14} />}>Edit</Button>}>
          {usedMatIds.length === 0 ? <p className="muted">Stock of the materials used by your parts appears here.</p> : usedMatIds.map((mid) => {
            const m = matById.get(mid);
            const st = stock.filter((s) => s.materialId === mid);
            const rm = rems.filter((r) => r.materialId === mid);
            return (
              <div key={mid} className="stock-block">
                <div className="row between"><strong>{m ? m.name : '?'}</strong><Badge kind={m && m.kind === '2d' ? 'info' : 'warn'}>{m && m.kind === '2d' ? 'Sheet (2D)' : 'Bar (1D)'}</Badge></div>
                {st.length === 0 && <div className="alert bad">No stock registered for this material.</div>}
                {st.map((s) => (
                  <div key={s.id} className="row between small"><span>{u.fmtSize(s.kind, s.length, s.width)} {u.len}</span><span>× {s.quantity.toLocaleString()}</span></div>
                ))}
                {rm.length > 0 && <div className="row between small muted"><span><ILayers size={13} /> Remnants available</span><span>{rm.reduce((a, r) => a + r.quantity, 0)} pcs</span></div>}
              </div>
            );
          })}
        </Card>
        <Card title="2. Parts to cut" icon={<IParts />} actions={<Button small kind="ghost" onClick={() => app.setTab('parts')} icon={<IEdit size={14} />}>Edit</Button>} bodyClass="scroll-y">
          {parts.length === 0 ? <p className="muted">No parts yet. Use the quick entry or the Parts tab.</p> : (
            <ul className="part-list">
              {parts.map((p) => (
                <li key={p.id}>
                  <span className="swatch lg" style={{ background: colorOf(p.id) }} />
                  <div><strong>{p.code}</strong> <span className="muted">{p.name !== p.code ? p.name : ''}</span><div className="small">{u.fmtSize(p.kind, p.length, p.width)} {u.len}{!isRectShape(p.shape) && <span className="muted"> · {describeShape(p.shape, p.length, p.width)}</span>}</div></div>
                  <span className="qty">Qty: {p.quantity.toLocaleString()}</span>
                </li>
              ))}
            </ul>
          )}
        </Card>
      </div>

      <div className="col">
        <Card title="3. Quick part entry" icon={<IPlus />}>
          <div className="quick">
            <Field label="Material">
              <select value={quick.materialId} onChange={(e) => setQuick({ ...quick, materialId: e.target.value })}>
                {mats.map((m) => <option key={m.id} value={m.id}>{m.name}</option>)}
              </select>
            </Field>
            {quickMat && quickMat.kind === '2d' && <Field label="Width (W)"><NumInput value={quick.width} onChange={(v) => setQuick({ ...quick, width: v })} onEmpty={() => setQuick({ ...quick, width: null })} format={u.toInput} parse={u.parse} unit={u.len} /></Field>}
            <Field label="Length (L)"><NumInput value={quick.length} onChange={(v) => setQuick({ ...quick, length: v })} onEmpty={() => setQuick({ ...quick, length: null })} format={u.toInput} parse={u.parse} unit={u.len} /></Field>
            <Field label="Quantity"><NumInput value={quick.quantity} onChange={(v) => setQuick({ ...quick, quantity: v })} onEmpty={() => setQuick({ ...quick, quantity: null })} unit="pcs" /></Field>
            {quickMat && quickMat.kind === '2d' && (
              <Field label="Shape">
                <select value={quickShape} onChange={(e) => setQuickShape(e.target.value as ShapeType)}>
                  {SHAPES_2D.filter((t) => t !== 'custom').map((t) => <option key={t} value={t}>{SHAPE_LABELS[t]}</option>)}
                </select>
              </Field>
            )}
            <Button kind="primary" icon={<IPlus />} className="quick-add" onClick={async () => {
              try {
                const codes = new Set(parts.map((p) => p.code));
                let n = parts.length + 1;
                while (codes.has(`P${n}`)) n++;
                await api.savePart(project.id, { code: `P${n}`, name: `P${n}`, materialId: quick.materialId, length: quick.length ?? NaN, width: quick.width, quantity: quick.quantity ?? NaN,
                  shape: quickMat && quickMat.kind === '2d' && quickShape !== 'rect' && quick.length && quick.width ? defaultShape(quickShape, quick.length, quick.width) : null });
                app.toast(`Part P${n} added.`);
                app.bumpData();
              } catch (e) { app.toast(errMsg(e), 'err'); }
            }}>Add part</Button>
          </div>
          <p className="muted small">Any outline: rectangles, triangles, trapezoids, circles, arches, L-shapes, polygons or a DXF outline (Parts tab), and mitred bar ends. Saw and glass cut shapes from rectangular blanks; CNC nests true outlines.</p>
        </Card>

        <Card title={shown ? `Cutting layout – ${focus!.label}` : 'Cutting layout'} icon={<ILayers />}
          actions={allPatterns.length > 0 && (
            <div className="pager">
              <button className="icon-btn" aria-label="Previous pattern" disabled={patIdx <= 0} onClick={() => setPatIdx(patIdx - 1)}>‹</button>
              <span>{Math.min(patIdx, allPatterns.length - 1) + 1} / {allPatterns.length}</span>
              <button className="icon-btn" aria-label="Next pattern" disabled={patIdx >= allPatterns.length - 1} onClick={() => setPatIdx(patIdx + 1)}>›</button>
            </div>
          )}>
          {shown ? (
            <>
              <div className="muted small">Pattern used on {shown.pt.repeat} × {shown.plan.kind === '2d' ? 'sheet' : 'bar'} · {u.fmtSize(shown.plan.kind, shown.pt.stockLength, shown.pt.stockWidth)} {u.len}</div>
              <DiagramViewer kind={shown.plan.kind} pattern={shown.pt} trim={focus!.settings.trim} colorOf={colorOf}
                labelOf={(id) => (parts.find((p) => p.id === id) || { code: '?' }).code} fmt={(mm) => u.fmtLen(mm)} unit={u.len}
                partOf={(id) => focus!.inputSnapshot.parts.find((p) => p.id === id)}
                profileHeight={(focus!.inputSnapshot.materials.find((m) => m.id === shown.plan.materialId) || { profileHeight: null }).profileHeight}
                showLabels={app.settings.showPartLabels} height={300} />
            </>
          ) : <Empty title="No current plan." icon={<ILayers size={32} />}><p>Press <strong>Optimize cutting</strong> to generate alternatives.</p></Empty>}
        </Card>
      </div>

      <div className="col">
        <button className="optimize-btn" onClick={runOpt} disabled={!!app.run || errors.length > 0 || parts.length === 0}>
          <IPlay size={26} /> {app.run ? 'Optimizing…' : 'Optimize cutting'}
        </button>
        {(errors.length > 0 || warnings.length > 0) && (
          <div className={`alert ${errors.length ? 'bad' : 'warn'}`} role="alert">
            <strong><IAlert size={15} /> {errors.length ? `${errors.length} problem${errors.length > 1 ? 's' : ''} to fix before optimizing` : 'Check before optimizing'}</strong>
            <ul>{errors.concat(warnings).slice(0, 8).map((i, k) => <li key={k}>{i.message}</li>)}</ul>
          </div>
        )}
        <Card title="Optimization goal" icon={<ICheck />}>
          <div className="radios" role="radiogroup" aria-label="Optimization goal">
            {GOALS.map((g) => (
              <label key={g.id} className={`radio ${goal === g.id ? 'on' : ''}`}>
                <input type="radio" name="goal" checked={goal === g.id} onChange={() => setGoal(g.id)} />
                <span><strong>{g.label}</strong><span className="small muted">{g.hint}</span></span>
              </label>
            ))}
          </div>
          <p className="muted small">All three alternatives are always computed; the goal picks which one is shown first.</p>
        </Card>
        <Card title="Cutting options" icon={<ISettings />} actions={dirty ? <Button small kind="primary" onClick={saveSettings}>Save</Button> : <span className="muted small">saved</span>}>
          <div className="opts">
            <Field label="Cutting method">
              <select value={settings.cuttingMethod} onChange={(e) => set({ cuttingMethod: e.target.value as SolverSettings['cuttingMethod'] })}>
                <option value="saw">Saw (kerf)</option>
                <option value="glass">Glass (score & break)</option>
                <option value="shear">Shear / knife</option>
                <option value="cnc">CNC contour (router, laser, waterjet)</option>
              </select>
            </Field>
            {glass
              ? <Field label="Scoring allowance"><NumInput value={settings.scoringAllowance} onChange={(v) => set({ scoringAllowance: v })} unit="mm" /></Field>
              : <Field label={settings.cuttingMethod === 'cnc' ? 'Tool width / spacing' : 'Kerf (blade width)'} hint={settings.cuttingMethod === 'cnc' ? 'Minimum gap between part outlines' : undefined}><NumInput value={settings.kerf} onChange={(v) => set({ kerf: v })} unit="mm" /></Field>}
            <Field label="Edge trim (per side)"><NumInput value={settings.trim} onChange={(v) => set({ trim: v })} unit="mm" /></Field>
            <Field label="Minimum reusable remnant"><NumInput value={settings.minRemnant} onChange={(v) => set({ minRemnant: v })} unit="mm" /></Field>
            <Field label="Allow part rotation (90°)"><Toggle checked={settings.allowRotation} onChange={(v) => set({ allowRotation: v })} label="Allow rotation" /></Field>
            {settings.cuttingMethod !== 'cnc' && <Field label="Guillotine cuts only" hint={glass ? 'Always on for glass' : 'Edge-to-edge cuts (panel saw)'}><Toggle checked={glass || settings.guillotine} disabled={glass} onChange={(v) => set({ guillotine: v })} label="Guillotine cuts only" /></Field>}
            <Field label="Time limit"><NumInput value={settings.timeLimitMs / 1000} onChange={(v) => set({ timeLimitMs: Math.max(1, Math.min(600, v)) * 1000 })} unit="s" /></Field>
            <Field label="Use remnants first"><Toggle checked={settings.preferRemnants} onChange={(v) => set({ preferRemnants: v })} label="Use remnants first" /></Field>
          </div>
          <button className="link small" onClick={() => setAdvanced(!advanced)}>{advanced ? 'Hide' : 'Show'} advanced settings</button>
          {advanced && (
            <div className="opts">
              <Field label="Setup weight" hint="One pattern change counts as this many cuts"><NumInput value={settings.setupWeight} onChange={(v) => set({ setupWeight: v })} /></Field>
              <Field label="Cost per cut" hint="Empty = unknown"><NumInput value={settings.costPerCut} onChange={(v) => set({ costPerCut: v })} onEmpty={() => set({ costPerCut: null })} /></Field>
              <Field label="Balanced: material weight"><NumInput value={settings.balancedMaterialWeight} onChange={(v) => set({ balancedMaterialWeight: v })} /></Field>
              <Field label="Balanced: operations weight"><NumInput value={settings.balancedOperationsWeight} onChange={(v) => set({ balancedOperationsWeight: v })} /></Field>
              <Field label="Random seed" hint="Same seed + input = same result"><NumInput value={settings.seed ?? 12345} onChange={(v) => set({ seed: Math.round(v) })} /></Field>
            </div>
          )}
        </Card>
        <Card title="Result" icon={<IResults />}>
          {focus ? (
            <>
              <div className="big-util">{Number.isFinite(focus.metrics.utilization) ? `${focus.metrics.utilization.toFixed(1)}%` : '—'}<span>Material utilization</span></div>
              {focus.status === 'incomplete' && <div className="alert bad">Incomplete: {focus.plans.flatMap((p) => p.shortages).map((s) => `${s.name} −${s.missing}`).join(', ')}</div>}
              <Stat label="Stock pieces used" value={focus.metrics.stockPiecesUsed.toLocaleString()} />
              <Stat label="Total parts" value={`${focus.metrics.partsProduced.toLocaleString()} / ${focus.metrics.partsRequired.toLocaleString()}`} />
              <Stat label="Waste" value={firstPlan && Number.isFinite(focus.metrics.scrap) ? `${firstPlan.kind === '2d' ? u.fmtArea(focus.metrics.scrap + focus.metrics.processLoss) : u.fmtLen1D(focus.metrics.scrap + focus.metrics.processLoss)} (${group(focus.metrics.wastePercent, 1)} %)` : 'see per material'} />
              <Button kind="primary" className="block" onClick={() => { app.setFocusSolutionId(focus.id); app.setTab('results'); }}>Open results</Button>
            </>
          ) : <p className="muted">{sols.length ? 'The project changed since the last run. Optimize again.' : 'No results yet.'}</p>}
        </Card>
      </div>
    </div>
  );
}
