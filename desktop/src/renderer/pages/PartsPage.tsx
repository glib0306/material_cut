import React, { useEffect, useMemo, useState } from 'react';
import { api, errMsg } from '../api';
import { useApp } from '../context';
import type { MaterialRec, PartRec, ProjectRec } from '../../shared/model';
import type { ImportedPartRow } from '../../shared/api';
import { Badge, Button, Card, Empty, Field, Modal, NumInput, Toggle } from '../components/ui';
import { IEdit, IParts, IPlay, IPlus, ISearch, ITrash, IUpload, ICheck, IX } from '../components/icons';
import { ShapeEditor, ShapePreview } from '../components/ShapeEditor';
import { describeShape, isRectShape, shapePolygon, ShapeSpec } from '../../core/shapes';
import { makeColorOf } from '../components/Diagram';

type Form = { id?: string; code: string; name: string; materialId: string; length: number | null; width: number | null; quantity: number | null; rotation: 'allowed' | 'fixed'; followGrain: boolean; note: string; shape: ShapeSpec | null };

export function PartsPage(props: { project: ProjectRec | null }) {
  const app = useApp();
  const u = app.units;
  const project = props.project;
  const [parts, setParts] = useState<PartRec[]>([]);
  const [mats, setMats] = useState<MaterialRec[]>([]);
  const [checked, setChecked] = useState<Set<string>>(new Set());
  const [search, setSearch] = useState('');
  const [form, setForm] = useState<Form | null>(null);
  const [bulk, setBulk] = useState<null | { text: string; materialId: string }>(null);
  const [imp, setImp] = useState<null | { file: string; rows: ImportedPartRow[]; warnings: string[]; materialId: string }>(null);

  const load = async () => {
    if (!project) return;
    try {
      const [p, m] = await Promise.all([api.listParts(project.id), api.listMaterials()]);
      setParts(p);
      setMats(m);
    } catch (e) { app.toast(errMsg(e), 'err'); }
  };
  useEffect(() => { load(); setChecked(new Set()); }, [project && project.id, app.dataVersion]);

  const matById = useMemo(() => new Map(mats.map((m) => [m.id, m] as [string, MaterialRec])), [mats]);
  const colorOf = useMemo(() => makeColorOf(parts.map((p) => p.id)), [parts]);
  const visible = parts.filter((p) => !search || `${p.code} ${p.name} ${p.note || ''}`.toLowerCase().includes(search.toLowerCase()));

  if (!project)
    return <Empty title="No project selected." icon={<IParts size={40} />}><Button kind="primary" onClick={() => app.setTab('projects')}>Choose or create a project</Button></Empty>;
  if (!mats.length)
    return <Empty title="Add materials and stock first." icon={<IParts size={40} />}><Button kind="primary" onClick={() => app.setTab('materials')}>Open Materials</Button></Empty>;

  const formMat = form ? matById.get(form.materialId) : undefined;
  const nextCode = () => {
    let n = parts.length + 1;
    const codes = new Set(parts.map((p) => p.code));
    while (codes.has(`P${n}`)) n++;
    return `P${n}`;
  };
  const newForm = (): Form => {
    const last = parts[parts.length - 1];
    return { code: nextCode(), name: '', materialId: last ? last.materialId : mats[0].id, length: null, width: null, quantity: 1, rotation: 'allowed', followGrain: false, note: '', shape: null };
  };

  const save = async (andNew: boolean) => {
    if (!form) return;
    try {
      await api.savePart(project.id, {
        id: form.id, code: form.code, name: form.name || form.code, materialId: form.materialId, length: form.length ?? NaN,
        width: form.width, quantity: form.quantity ?? NaN, rotation: form.rotation, followGrain: form.followGrain, note: form.note || null,
        shape: form.shape && !isRectShape(form.shape) && formMat && (formMat.kind === '2d') === (form.shape.type !== 'miter') ? form.shape : null,
      });
      app.toast(`Part ${form.code} saved.`);
      await load();
      app.bumpData();
      if (andNew) setForm({ ...newForm(), materialId: form.materialId, code: (() => { let n = parts.length + 2; const c = new Set(parts.map((p) => p.code).concat(form.code)); while (c.has(`P${n}`)) n++; return `P${n}`; })() });
      else setForm(null);
    } catch (e) { app.toast(errMsg(e), 'err'); }
  };

  const parseBulk = (text: string, materialId: string) => {
    const m = matById.get(materialId);
    return text.split(/\r?\n/).map((l) => l.trim()).filter(Boolean).map((line) => {
      const c = line.split(/[,;\t]/).map((x) => x.trim());
      // code, name, length, width, quantity   (1D: code, name, length, quantity)
      const is2d = m && m.kind === '2d';
      return {
        code: c[0], name: c[1] || c[0], materialId,
        length: u.parse(c[2] || ''), width: is2d ? u.parse(c[3] || '') : null,
        quantity: Number(is2d ? c[4] : c[3] ?? c[4]),
      };
    });
  };

  return (
    <div className="page-grid parts-grid">
      <Card title="Parts to cut" icon={<IParts />} className="span-2"
        actions={
          <div className="row gap">
            <div className="search"><ISearch size={16} /><input placeholder="Search part…" value={search} onChange={(e) => setSearch(e.target.value)} aria-label="Search part" /></div>
            <Button icon={<IUpload />} onClick={async () => {
              try {
                const r = await api.pickPartsFile();
                if (r) setImp({ ...r, materialId: mats[0].id });
              } catch (e) { app.toast(errMsg(e), 'err'); }
            }}>Import (CSV / Excel)</Button>
            <Button onClick={() => setBulk({ text: '', materialId: mats[0].id })}>Paste list</Button>
            <Button kind="danger" icon={<ITrash />} disabled={!checked.size} onClick={async () => {
              if (!(await app.confirm(`Delete ${checked.size} selected part(s)?`, { danger: true, ok: 'Delete' }))) return;
              try { await api.deleteParts(project.id, Array.from(checked)); setChecked(new Set()); await load(); app.bumpData(); } catch (e) { app.toast(errMsg(e), 'err'); }
            }}>Delete</Button>
            <Button kind="primary" icon={<IPlus />} onClick={() => setForm(newForm())}>Add part</Button>
          </div>
        }>
        {parts.length === 0 ? (
          <Empty title="No parts yet." icon={<IParts size={36} />}>
            <p>Add each piece you need: ID, size and quantity. Use <em>Paste list</em> or <em>Import</em> for long lists.</p>
          </Empty>
        ) : (
          <div className="table-wrap">
            <table className="table">
              <thead>
                <tr>
                  <th className="chk"><input type="checkbox" aria-label="Select all" checked={checked.size === visible.length && visible.length > 0}
                    onChange={(e) => setChecked(e.target.checked ? new Set(visible.map((p) => p.id)) : new Set())} /></th>
                  <th>Part ID</th><th>Name</th><th>Material</th><th>Shape</th><th className="num">Size ({u.len})</th><th className="num">Qty</th><th>Rotation</th><th>Note</th><th />
                </tr>
              </thead>
              <tbody>
                {visible.map((p) => {
                  const m = matById.get(p.materialId);
                  return (
                    <tr key={p.id} className={checked.has(p.id) ? 'selected' : ''} onDoubleClick={() => setForm({ id: p.id, code: p.code, name: p.name, materialId: p.materialId, length: p.length, width: p.width, quantity: p.quantity, rotation: p.rotation, followGrain: p.followGrain, note: p.note || '', shape: p.shape })}>
                      <td className="chk"><input type="checkbox" aria-label={`Select ${p.code}`} checked={checked.has(p.id)} onChange={(e) => {
                        const n = new Set(checked);
                        if (e.target.checked) n.add(p.id); else n.delete(p.id);
                        setChecked(n);
                      }} /></td>
                      <td><span className="swatch" style={{ background: colorOf(p.id) }} /> <strong>{p.code}</strong></td>
                      <td>{p.name}</td>
                      <td>{m ? m.name : '?'}</td>
                      <td className="shape-cell">{!isRectShape(p.shape) && p.kind === '2d' && (
                        <svg width={26} height={18} viewBox={`${-p.length * 0.04} ${-(p.width || 1) * 0.04} ${p.length * 1.08} ${(p.width || 1) * 1.08}`} aria-hidden><polygon points={shapePolygon(p.shape!, p.length, p.width || 1).map((q) => q.join(',')).join(' ')} fill={colorOf(p.id)} stroke="#334155" vectorEffect="non-scaling-stroke" /></svg>
                      )} {describeShape(p.shape, p.length, p.width)}</td>
                      <td className="num">{u.fmtSize(p.kind, p.length, p.width)}</td>
                      <td className="num">{p.quantity.toLocaleString()}</td>
                      <td>{p.rotation === 'fixed' ? <Badge kind="muted">fixed</Badge> : p.followGrain && m && m.hasGrain ? <Badge kind="muted">grain</Badge> : <Badge kind="ok">90° ok</Badge>}</td>
                      <td>{p.note || ''}</td>
                      <td className="actions"><button className="icon-btn" aria-label={`Edit ${p.code}`} onClick={() => setForm({ id: p.id, code: p.code, name: p.name, materialId: p.materialId, length: p.length, width: p.width, quantity: p.quantity, rotation: p.rotation, followGrain: p.followGrain, note: p.note || '', shape: p.shape })}><IEdit size={16} /></button></td>
                    </tr>
                  );
                })}
              </tbody>
              <tfoot>
                <tr><td /><td colSpan={5}><strong>{parts.length} part types</strong></td><td className="num"><strong>{parts.reduce((a, p) => a + p.quantity, 0).toLocaleString()}</strong></td><td colSpan={3}>pieces · revision {project.revision}</td></tr>
              </tfoot>
            </table>
          </div>
        )}
        <div className="row gap end mt">
          <Button kind="success" icon={<IPlay />} disabled={!parts.length || !!app.run} onClick={() => app.setTab('optimize')}>Next: optimize</Button>
        </div>
      </Card>

      {form && (
        <Modal title={form.id ? `Edit part ${form.code}` : 'Add part'} onClose={() => setForm(null)} wide
          footer={<>
            <Button onClick={() => setForm(null)} icon={<IX />}>Cancel</Button>
            {!form.id && <Button onClick={() => save(true)}>Save & add another</Button>}
            <Button kind="primary" icon={<ICheck />} onClick={() => save(false)}>Save</Button>
          </>}>
          <div className="split">
            <div className="form">
              <Field label="Part ID"><input autoFocus value={form.code} onChange={(e) => setForm({ ...form, code: e.target.value })} /></Field>
              <Field label="Part name"><input value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} placeholder="e.g. Window B" /></Field>
              <Field label="Material">
                <select value={form.materialId} onChange={(e) => setForm({ ...form, materialId: e.target.value })}>
                  {mats.map((m) => <option key={m.id} value={m.id}>{m.name} ({m.kind === '2d' ? 'sheet' : 'bar'})</option>)}
                </select>
              </Field>
              {formMat && formMat.kind === '2d' && (
                <Field label="Width (W)"><NumInput value={form.width} onChange={(v) => setForm({ ...form, width: v })} onEmpty={() => setForm({ ...form, width: null })} format={u.toInput} parse={u.parse} unit={u.len} /></Field>
              )}
              <Field label="Length (L)"><NumInput value={form.length} onChange={(v) => setForm({ ...form, length: v })} onEmpty={() => setForm({ ...form, length: null })} format={u.toInput} parse={u.parse} unit={u.len} /></Field>
              <Field label="Quantity"><NumInput value={form.quantity} onChange={(v) => setForm({ ...form, quantity: v })} onEmpty={() => setForm({ ...form, quantity: null })} unit="pcs" /></Field>
              {formMat && formMat.kind === '2d' && <>
                <Field label="Allow 90° rotation" hint="Shaped parts may always turn 180°: that keeps the grain direction."><Toggle checked={form.rotation === 'allowed'} onChange={(v) => setForm({ ...form, rotation: v ? 'allowed' : 'fixed' })} label="Allow 90 degree rotation" /></Field>
                {formMat.hasGrain && <Field label="Follow material grain"><Toggle checked={form.followGrain} onChange={(v) => setForm({ ...form, followGrain: v })} label="Follow grain" /></Field>}
              </>}
              {formMat && formMat.kind === '1d' && form.shape && form.shape.type === 'miter' && (
                <Field label="May be turned over" hint="Lets neighbouring mitres share one cut. Turn off for mouldings with a face side."><Toggle checked={form.rotation === 'allowed'} onChange={(v) => setForm({ ...form, rotation: v ? 'allowed' : 'fixed' })} label="May be turned over" /></Field>
              )}
              <Field label="Note" wide><input value={form.note} onChange={(e) => setForm({ ...form, note: e.target.value })} /></Field>
            </div>
            <div className="preview-box">
              <h4>Part preview</h4>
              {form.length && (formMat?.kind === '1d' || form.width)
                ? <ShapePreview u={u} kind={formMat ? formMat.kind : '2d'} length={form.length} width={form.width} label={form.name || form.code} color={form.id ? colorOf(form.id) : '#93c5fd'}
                    shape={formMat && (formMat.kind === '2d') === (!form.shape || form.shape.type !== 'miter') ? form.shape : null} profileHeight={formMat ? formMat.profileHeight : null} />
                : <p className="muted">Enter the size to see a preview.</p>}
            </div>
          </div>
          {formMat && (
            <div className="shape-section">
              <h4>{formMat.kind === '2d' ? 'Shape' : 'End cuts'}</h4>
              <ShapeEditor kind={formMat.kind} u={u} length={form.length} width={form.width} profileHeight={formMat.profileHeight}
                shape={form.shape && (formMat.kind === '2d') === (form.shape.type !== 'miter') ? form.shape : null}
                onChange={(sh) => setForm((f) => (f ? { ...f, shape: sh } : f))}
                onSize={(l, w) => setForm((f) => (f ? { ...f, length: l, width: w } : f))}
                onMessage={(t, k) => app.toast(t, k)} />
            </div>
          )}
        </Modal>
      )}

      {bulk && (() => {
        const rows = parseBulk(bulk.text, bulk.materialId);
        const m = matById.get(bulk.materialId);
        return (
          <Modal title="Paste a part list" onClose={() => setBulk(null)} wide
            footer={<><Button onClick={() => setBulk(null)}>Cancel</Button><Button kind="primary" disabled={!rows.length} onClick={async () => {
              try { const n = await api.addParts(project.id, rows); app.toast(`${n} parts added.`); setBulk(null); await load(); app.bumpData(); } catch (e) { app.toast(errMsg(e), 'err'); }
            }}>Add {rows.length} parts</Button></>}>
            <Field label="Material for all rows">
              <select value={bulk.materialId} onChange={(e) => setBulk({ ...bulk, materialId: e.target.value })}>
                {mats.map((x) => <option key={x.id} value={x.id}>{x.name} ({x.kind.toUpperCase()})</option>)}
              </select>
            </Field>
            <p className="muted">One part per line: <code>{m && m.kind === '2d' ? 'ID, name, length, width, quantity' : 'ID, name, length, quantity'}</code> in {u.len}. Commas, semicolons or tabs (paste from Excel) work.</p>
            <textarea className="mono" rows={10} value={bulk.text} onChange={(e) => setBulk({ ...bulk, text: e.target.value })}
              placeholder={m && m.kind === '2d' ? 'A, Window A, 1500, 1200, 80\nB, Window B, 1200, 900, 100' : 'R1, Rail, 2000, 12\nR2, Post, 1150, 8'} />
            {rows.length > 0 && <p>{rows.length} rows read. All rows are checked before anything is saved.</p>}
          </Modal>
        );
      })()}

      {imp && (
        <Modal title={`Import parts – ${imp.file.split(/[\\/]/).pop()}`} onClose={() => setImp(null)} wide
          footer={<><Button onClick={() => setImp(null)}>Cancel</Button><Button kind="primary" onClick={async () => {
            try {
              const rows = imp.rows.map((r) => {
                const byName = r.material ? mats.find((x) => x.name.toLowerCase() === r.material!.toLowerCase()) : undefined;
                return { code: r.code, name: r.name, materialId: byName ? byName.id : imp.materialId, length: r.length, width: r.width, quantity: r.quantity, rotation: r.rotation, shape: r.shape ?? null };
              });
              const n = await api.addParts(project.id, rows);
              app.toast(`${n} parts imported.`);
              setImp(null); await load(); app.bumpData();
            } catch (e) { app.toast(errMsg(e), 'err'); }
          }}>Import {imp.rows.length} parts</Button></>}>
          <p className="muted">Columns are matched by header (ID, Name, Material, Length, Width, Quantity, Rotation, Shape, Shape parameters). Sizes in the file are read as millimetres.</p>
          <Field label="Material for rows without a known material column">
            <select value={imp.materialId} onChange={(e) => setImp({ ...imp, materialId: e.target.value })}>
              {mats.map((x) => <option key={x.id} value={x.id}>{x.name} ({x.kind.toUpperCase()})</option>)}
            </select>
          </Field>
          {imp.warnings.length > 0 && <div className="alert warn">{imp.warnings.slice(0, 8).map((w, i) => <div key={i}>{w}</div>)}</div>}
          <div className="table-wrap" style={{ maxHeight: 300 }}>
            <table className="table compact">
              <thead><tr><th>ID</th><th>Name</th><th>Material</th><th className="num">Length</th><th className="num">Width</th><th className="num">Qty</th><th>Shape</th></tr></thead>
              <tbody>{imp.rows.slice(0, 200).map((r, i) => (
                <tr key={i}><td>{r.code}</td><td>{r.name}</td><td>{r.material || <span className="muted">(default)</span>}</td><td className="num">{r.length}</td><td className="num">{r.width ?? ''}</td><td className="num">{r.quantity}</td><td>{describeShape(r.shape, r.length, r.width)}</td></tr>
              ))}</tbody>
            </table>
          </div>
        </Modal>
      )}
    </div>
  );
}
