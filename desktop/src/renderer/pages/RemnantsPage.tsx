import React, { useEffect, useMemo, useState } from 'react';
import { api, errMsg } from '../api';
import { useApp } from '../context';
import type { MaterialRec, RemnantRec, RemnantStatus } from '../../shared/model';
import { Badge, Button, Card, Empty, Field, Modal, NumInput } from '../components/ui';
import { ILayers, IPlus, ITrash } from '../components/icons';

export function RemnantsPage() {
  const app = useApp();
  const u = app.units;
  const [rems, setRems] = useState<RemnantRec[]>([]);
  const [mats, setMats] = useState<MaterialRec[]>([]);
  const [matF, setMatF] = useState('');
  const [statusF, setStatusF] = useState<RemnantStatus | ''>('available');
  const [form, setForm] = useState<null | { materialId: string; length: number | null; width: number | null; quantity: number; note: string }>(null);

  const load = async () => {
    try {
      const [r, m] = await Promise.all([api.listRemnants({ materialId: matF || undefined, status: statusF || undefined }), api.listMaterials()]);
      setRems(r); setMats(m);
    } catch (e) { app.toast(errMsg(e), 'err'); }
  };
  useEffect(() => { load(); }, [matF, statusF, app.dataVersion]);
  const matById = useMemo(() => new Map(mats.map((m) => [m.id, m] as [string, MaterialRec])), [mats]);
  const fm = form ? matById.get(form.materialId) : undefined;

  const totals = useMemo(() => {
    const t = new Map<string, { n: number; size: number; kind: string }>();
    for (const r of rems) {
      if (r.status !== 'available') continue;
      const e = t.get(r.materialId) || { n: 0, size: 0, kind: r.kind };
      e.n += r.quantity;
      e.size += r.quantity * (r.kind === '2d' ? r.length * (r.width || 0) : r.length);
      t.set(r.materialId, e);
    }
    return t;
  }, [rems]);

  return (
    <div className="page-grid">
      <Card title="Remnant inventory" icon={<ILayers />} className="span-2"
        actions={
          <div className="row gap">
            <select value={matF} onChange={(e) => setMatF(e.target.value)} aria-label="Filter by material">
              <option value="">All materials</option>
              {mats.map((m) => <option key={m.id} value={m.id}>{m.name}</option>)}
            </select>
            <select value={statusF} onChange={(e) => setStatusF(e.target.value as RemnantStatus | '')} aria-label="Filter by status">
              <option value="available">Available</option>
              <option value="used">Used</option>
              <option value="scrapped">Scrapped</option>
              <option value="">All</option>
            </select>
            <Button kind="primary" icon={<IPlus />} disabled={!mats.length} onClick={() => setForm({ materialId: mats[0].id, length: null, width: null, quantity: 1, note: '' })}>Add remnant</Button>
          </div>
        }>
        <p className="muted small">Reusable off-cuts are added automatically when production of an approved plan is confirmed. Available remnants are offered to the optimizer before new stock (setting "Use remnants first").</p>
        {totals.size > 0 && (
          <div className="row gap wrap mb">
            {Array.from(totals.entries()).map(([mid, t]) => (
              <Badge key={mid} kind="ok">{matById.get(mid)?.name}: {t.n} pcs · {t.kind === '2d' ? u.fmtArea(t.size) : u.fmtLen1D(t.size)}</Badge>
            ))}
          </div>
        )}
        {rems.length === 0 ? <Empty title="No remnants." icon={<ILayers size={36} />} /> : (
          <div className="table-wrap">
            <table className="table">
              <thead><tr><th>ID</th><th>Material</th><th className="num">Size ({u.len})</th><th className="num">Qty</th><th>Status</th><th>Source</th><th>Added</th><th>Note</th><th /></tr></thead>
              <tbody>{rems.map((r) => (
                <tr key={r.id}>
                  <td className="mono small">{r.id.slice(0, 8)}</td>
                  <td>{matById.get(r.materialId)?.name || '?'}</td>
                  <td className="num">{u.fmtSize(r.kind, r.length, r.width)}</td>
                  <td className="num">{r.quantity}</td>
                  <td><Badge kind={r.status === 'available' ? 'ok' : r.status === 'used' ? 'muted' : 'bad'}>{r.status}</Badge></td>
                  <td className="small">{r.sourceSolutionId ? 'production' : 'manual'}</td>
                  <td className="small">{new Date(r.createdAt).toLocaleDateString()}</td>
                  <td>{r.note || ''}</td>
                  <td className="actions">
                    {r.status === 'available' && <Button small onClick={async () => { try { await api.setRemnantStatus(r.id, 'scrapped'); load(); } catch (e) { app.toast(errMsg(e), 'err'); } }}>Scrap</Button>}
                    {r.status !== 'available' && r.quantity > 0 && <Button small onClick={async () => { try { await api.setRemnantStatus(r.id, 'available'); load(); } catch (e) { app.toast(errMsg(e), 'err'); } }}>Make available</Button>}
                    <button className="icon-btn danger" aria-label="Delete remnant" onClick={async () => {
                      if (await app.confirm('Delete this remnant record?', { danger: true, ok: 'Delete' })) { try { await api.deleteRemnant(r.id); load(); } catch (e) { app.toast(errMsg(e), 'err'); } }
                    }}><ITrash size={16} /></button>
                  </td>
                </tr>
              ))}</tbody>
            </table>
          </div>
        )}
      </Card>
      {form && (
        <Modal title="Add remnant" onClose={() => setForm(null)}
          footer={<><Button onClick={() => setForm(null)}>Cancel</Button><Button kind="primary" onClick={async () => {
            try { await api.saveRemnant({ materialId: form.materialId, length: form.length ?? NaN, width: form.width, quantity: form.quantity, note: form.note || null }); setForm(null); load(); app.toast('Remnant added.'); } catch (e) { app.toast(errMsg(e), 'err'); }
          }}>Save</Button></>}>
          <div className="form">
            <Field label="Material"><select value={form.materialId} onChange={(e) => setForm({ ...form, materialId: e.target.value })}>{mats.map((m) => <option key={m.id} value={m.id}>{m.name}</option>)}</select></Field>
            {fm && fm.kind === '2d' && <Field label="Width (W)"><NumInput value={form.width} onChange={(v) => setForm({ ...form, width: v })} format={u.toInput} parse={u.parse} unit={u.len} /></Field>}
            <Field label="Length (L)"><NumInput value={form.length} onChange={(v) => setForm({ ...form, length: v })} format={u.toInput} parse={u.parse} unit={u.len} /></Field>
            <Field label="Quantity"><NumInput value={form.quantity} onChange={(v) => setForm({ ...form, quantity: v })} unit="pcs" /></Field>
            <Field label="Note" wide><input value={form.note} onChange={(e) => setForm({ ...form, note: e.target.value })} /></Field>
          </div>
        </Modal>
      )}
    </div>
  );
}
