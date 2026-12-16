import React, { useEffect, useMemo, useState } from 'react';
import { api, errMsg } from '../api';
import { useApp } from '../context';
import type { MaterialRec, StockRec } from '../../shared/model';
import { Badge, Button, Card, Empty, Field, Modal, NumInput, Toggle } from '../components/ui';
import { IBox, IEdit, IPlus, ISearch, ITrash } from '../components/icons';
import { SizePreview } from '../components/SizePreview';

type MatForm = { id?: string; name: string; kind: '1d' | '2d'; thickness: number | null; hasGrain: boolean; note: string; profileHeight: number | null };
type StockForm = { id?: string; materialId: string; label: string; length: number; width: number | null; quantity: number; unitPrice: number | null; currency: string; note: string };

export function MaterialsPage() {
  const app = useApp();
  const u = app.units;
  const [mats, setMats] = useState<MaterialRec[]>([]);
  const [stock, setStock] = useState<StockRec[]>([]);
  const [search, setSearch] = useState('');
  const [sel, setSel] = useState<string | null>(null);
  const [mf, setMf] = useState<MatForm | null>(null);
  const [sf, setSf] = useState<StockForm | null>(null);

  const load = async () => {
    try {
      const [m, s] = await Promise.all([api.listMaterials(), api.listStock()]);
      setMats(m);
      setStock(s);
    } catch (e) { app.toast(errMsg(e), 'err'); }
  };
  useEffect(() => { load(); }, [app.dataVersion]);

  const matById = useMemo(() => new Map(mats.map((m) => [m.id, m] as [string, MaterialRec])), [mats]);
  const rows = useMemo(() => {
    const q = search.trim().toLowerCase();
    const out: { mat: MaterialRec; st: StockRec | null }[] = [];
    for (const m of mats) {
      const sts = stock.filter((s) => s.materialId === m.id);
      if (q && !m.name.toLowerCase().includes(q) && !sts.some((s) => (s.label || '').toLowerCase().includes(q) || (s.note || '').toLowerCase().includes(q))) continue;
      if (!sts.length) out.push({ mat: m, st: null });
      for (const s of sts) out.push({ mat: m, st: s });
    }
    return out;
  }, [mats, stock, search]);

  const selected = rows.find((r) => (r.st ? r.st.id : r.mat.id) === sel) || null;

  const saveMat = async () => {
    if (!mf) return;
    try {
      const m = await api.saveMaterial({ id: mf.id, name: mf.name, kind: mf.kind, thickness: mf.thickness, hasGrain: mf.hasGrain, note: mf.note || null, profileHeight: mf.kind === '1d' ? mf.profileHeight : null });
      setMf(null);
      await load();
      app.toast(`Material "${m.name}" saved.`);
      if (!mf.id && !stock.some((s) => s.materialId === m.id))
        setSf({ materialId: m.id, label: '', length: m.kind === '1d' ? 6000 : 2440, width: m.kind === '2d' ? 1220 : null, quantity: 1, unitPrice: null, currency: 'USD', note: '' });
    } catch (e) { app.toast(errMsg(e), 'err'); }
  };
  const saveStock = async () => {
    if (!sf) return;
    try {
      const s = await api.saveStock({ id: sf.id, materialId: sf.materialId, label: sf.label || null, length: sf.length, width: sf.width, quantity: sf.quantity,
        unitPrice: sf.unitPrice, currency: sf.unitPrice != null ? sf.currency || 'USD' : null, note: sf.note || null });
      setSf(null);
      setSel(s.id);
      await load();
      app.bumpData();
      app.toast('Stock saved.');
    } catch (e) { app.toast(errMsg(e), 'err'); }
  };

  const sfMat = sf ? matById.get(sf.materialId) : undefined;

  return (
    <div className="page-grid materials-grid">
      <Card title="Materials (Stock)" icon={<IBox />} className="span-2"
        actions={
          <div className="row gap">
            <div className="search"><ISearch size={16} /><input placeholder="Search material…" value={search} onChange={(e) => setSearch(e.target.value)} aria-label="Search material" /></div>
            <Button icon={<IPlus />} onClick={() => setMf({ name: '', kind: '2d', thickness: null, hasGrain: false, note: '', profileHeight: null })}>Add material</Button>
            <Button kind="primary" icon={<IPlus />} disabled={!mats.length}
              onClick={() => setSf({ materialId: (selected && selected.mat.id) || mats[0].id, label: '', length: 0, width: null, quantity: 1, unitPrice: null, currency: 'USD', note: '' })}>Add stock</Button>
          </div>
        }>
        {rows.length === 0 ? (
          <Empty title={search ? 'Nothing matches.' : 'No materials yet.'} icon={<IBox size={36} />}>
            {!search && <p>Add a material (for example "Glass 6 mm", sheet, or "Aluminium profile", bar), then its stock sizes and quantities.</p>}
          </Empty>
        ) : (
          <div className="table-wrap">
            <table className="table">
              <thead>
                <tr><th>Material</th><th>Type</th><th>Stock item</th><th className="num">Size ({u.len})</th><th className="num">Quantity</th><th className="num">Unit price</th><th>Note</th><th /></tr>
              </thead>
              <tbody>
                {rows.map(({ mat, st }) => {
                  const id = st ? st.id : mat.id;
                  return (
                    <tr key={id} className={sel === id ? 'selected' : ''} onClick={() => setSel(id)}>
                      <td><strong>{mat.name}</strong>{mat.thickness ? <span className="muted"> · {mat.thickness} mm</span> : null}{mat.hasGrain && <Badge kind="muted">grain</Badge>}</td>
                      <td><Badge kind={mat.kind === '2d' ? 'info' : 'warn'}>{mat.kind === '2d' ? 'Sheet (2D)' : 'Bar (1D)'}</Badge></td>
                      <td>{st ? st.label || '—' : <span className="muted">no stock yet</span>}</td>
                      <td className="num">{st ? u.fmtSize(st.kind, st.length, st.width) : ''}</td>
                      <td className="num">{st ? `${st.quantity.toLocaleString()} ${mat.kind === '2d' ? 'sheets' : 'pcs'}` : ''}</td>
                      <td className="num">{st ? (st.unitPrice != null ? `${st.unitPrice} ${st.currency || ''}` : <span className="muted">unknown</span>) : ''}</td>
                      <td>{st ? st.note || '' : mat.note || ''}</td>
                      <td className="actions">
                        {st && <button className="icon-btn" aria-label="Edit stock" title="Edit stock" onClick={(e) => { e.stopPropagation(); setSf({ id: st.id, materialId: st.materialId, label: st.label || '', length: st.length, width: st.width, quantity: st.quantity, unitPrice: st.unitPrice, currency: st.currency || 'USD', note: st.note || '' }); }}><IEdit size={16} /></button>}
                        <button className="icon-btn" aria-label="Edit material" title="Edit material" onClick={(e) => { e.stopPropagation(); setMf({ id: mat.id, name: mat.name, kind: mat.kind, thickness: mat.thickness, hasGrain: mat.hasGrain, note: mat.note || '', profileHeight: mat.profileHeight }); }}><IBox size={16} /></button>
                        <button className="icon-btn danger" aria-label="Delete" title={st ? 'Delete stock item' : 'Delete material'} onClick={async (e) => {
                          e.stopPropagation();
                          const what = st ? `stock item ${st.label || u.fmtSize(st.kind, st.length, st.width)}` : `material "${mat.name}"`;
                          if (!(await app.confirm(`Delete ${what}?`, { danger: true, ok: 'Delete' }))) return;
                          try { if (st) await api.deleteStock(st.id); else await api.deleteMaterial(mat.id); await load(); app.bumpData(); } catch (er) { app.toast(errMsg(er), 'err'); }
                        }}><ITrash size={16} /></button>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
      </Card>

      <Card title="Material details" icon={<IBox />}>
        {selected ? (
          <dl className="details">
            <dt>Material</dt><dd>{selected.mat.name}</dd>
            <dt>Type</dt><dd>{selected.mat.kind === '2d' ? 'Sheet (2D)' : 'Bar / profile (1D)'}</dd>
            <dt>Thickness</dt><dd>{selected.mat.thickness ? `${selected.mat.thickness} mm` : '—'}</dd>
            {selected.mat.kind === '1d' && <><dt>Profile height</dt><dd>{selected.mat.profileHeight ? `${selected.mat.profileHeight} mm (for mitre cuts)` : '— (needed for mitred parts)'}</dd></>}
            <dt>Grain direction</dt><dd>{selected.mat.hasGrain ? 'Yes – parts marked "follow grain" are not rotated' : 'No'}</dd>
            {selected.st && <>
              <dt>{selected.mat.kind === '2d' ? 'Width' : 'Length'}</dt><dd>{u.fmtLen(selected.mat.kind === '2d' ? selected.st.width : selected.st.length, true)}</dd>
              {selected.mat.kind === '2d' && <><dt>Length</dt><dd>{u.fmtLen(selected.st.length, true)}</dd></>}
              <dt>Quantity</dt><dd>{selected.st.quantity.toLocaleString()}</dd>
              <dt>Unit price</dt><dd>{selected.st.unitPrice != null ? `${selected.st.unitPrice} ${selected.st.currency || ''}` : 'Unknown (excluded from cost)'}</dd>
              <dt>Note</dt><dd>{selected.st.note || '—'}</dd>
            </>}
          </dl>
        ) : <p className="muted">Select a row to see details.</p>}
      </Card>
      <Card title="Size preview" icon={<IBox />}>
        {selected && selected.st ? <SizePreview kind={selected.st.kind} length={selected.st.length} width={selected.st.width} label={selected.mat.name} />
          : <p className="muted">Select a stock item.</p>}
      </Card>

      {mf && (
        <Modal title={mf.id ? 'Edit material' : 'Add material'} onClose={() => setMf(null)}
          footer={<><Button onClick={() => setMf(null)}>Cancel</Button><Button kind="primary" onClick={saveMat} disabled={!mf.name.trim()}>Save</Button></>}>
          <div className="form">
            <Field label="Material name"><input autoFocus value={mf.name} onChange={(e) => setMf({ ...mf, name: e.target.value })} placeholder="e.g. Glass 6 mm" /></Field>
            <Field label="Type" hint="Sheets are cut in two dimensions; bars and profiles in one.">
              <select value={mf.kind} onChange={(e) => setMf({ ...mf, kind: e.target.value as '1d' | '2d' })}>
                <option value="2d">Sheet (2D) – glass, panels, plates</option>
                <option value="1d">Bar (1D) – profiles, pipes, beams</option>
              </select>
            </Field>
            <Field label="Thickness (mm, optional)" hint="Materials of different thickness are never mixed."><NumInput value={mf.thickness} onChange={(v) => setMf({ ...mf, thickness: v })} onEmpty={() => setMf({ ...mf, thickness: null })} unit="mm" /></Field>
            {mf.kind === '1d' && <Field label="Profile height (mm)" hint="Height of the bar in the plane of mitre cuts. Needed for parts with angled ends."><NumInput value={mf.profileHeight} onChange={(v) => setMf({ ...mf, profileHeight: v })} onEmpty={() => setMf({ ...mf, profileHeight: null })} unit="mm" /></Field>}
            <Field label="Has grain direction"><Toggle checked={mf.hasGrain} onChange={(v) => setMf({ ...mf, hasGrain: v })} label="Has grain direction" /></Field>
            <Field label="Note" wide><input value={mf.note} onChange={(e) => setMf({ ...mf, note: e.target.value })} /></Field>
          </div>
        </Modal>
      )}
      {sf && (
        <Modal title={sf.id ? 'Edit stock' : 'Add stock'} onClose={() => setSf(null)}
          footer={<><Button onClick={() => setSf(null)}>Cancel</Button><Button kind="primary" onClick={saveStock}>Save</Button></>}>
          <div className="form">
            <Field label="Material">
              <select value={sf.materialId} onChange={(e) => setSf({ ...sf, materialId: e.target.value })} disabled={!!sf.id}>
                {mats.map((m) => <option key={m.id} value={m.id}>{m.name} ({m.kind.toUpperCase()})</option>)}
              </select>
            </Field>
            <Field label="Label (optional)"><input value={sf.label} onChange={(e) => setSf({ ...sf, label: e.target.value })} placeholder="e.g. Jumbo sheet" /></Field>
            {sfMat && sfMat.kind === '2d' && (
              <Field label="Width (W)"><NumInput value={sf.width} onChange={(v) => setSf({ ...sf, width: v })} format={u.toInput} parse={u.parse} unit={u.len} /></Field>
            )}
            <Field label={sfMat && sfMat.kind === '2d' ? 'Length (L)' : 'Bar length'}><NumInput value={sf.length || null} onChange={(v) => setSf({ ...sf, length: v })} format={u.toInput} parse={u.parse} unit={u.len} /></Field>
            <Field label="Quantity available"><NumInput value={sf.quantity} onChange={(v) => setSf({ ...sf, quantity: v })} unit={sfMat && sfMat.kind === '2d' ? 'sheets' : 'pcs'} /></Field>
            <Field label="Unit price (optional)" hint="Leave empty if unknown; unknown prices are never counted as zero.">
              <span className="row gap"><NumInput value={sf.unitPrice} onChange={(v) => setSf({ ...sf, unitPrice: v })} onEmpty={() => setSf({ ...sf, unitPrice: null })} />
                <input className="currency" value={sf.currency} maxLength={3} onChange={(e) => setSf({ ...sf, currency: e.target.value.toUpperCase() })} aria-label="Currency" /></span>
            </Field>
            <Field label="Note" wide><input value={sf.note} onChange={(e) => setSf({ ...sf, note: e.target.value })} /></Field>
          </div>
        </Modal>
      )}
    </div>
  );
}
