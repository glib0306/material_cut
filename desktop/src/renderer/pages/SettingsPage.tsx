import React, { useEffect, useRef, useState } from 'react';
import jsQR from 'jsqr';
import { api, errMsg } from '../api';
import { useApp } from '../context';
import type { AppSettings, ProductionEventRec } from '../../shared/model';
import type { AppInfo } from '../../shared/api';
import { Badge, Button, Card, Field, Modal, NumInput, Toggle } from '../components/ui';
import { ICamera, ICopy, IDatabase, IInfo, IQr, ISettings, IShield, IUpload, Logo } from '../components/icons';

export function SettingsPage() {
  const app = useApp();
  const [s, setS] = useState<AppSettings>(app.settings);
  const [info, setInfo] = useState<AppInfo | null>(null);
  const [token, setToken] = useState('');
  const [scan, setScan] = useState(false);
  const [events, setEvents] = useState<ProductionEventRec[]>([]);
  const fileRef = useRef<HTMLInputElement>(null);
  const dirty = JSON.stringify(s) !== JSON.stringify(app.settings);
  const lic = app.license;

  useEffect(() => { api.appInfo().then(setInfo).catch(() => undefined); api.listEvents().then(setEvents).catch(() => undefined); }, [app.dataVersion]);
  useEffect(() => setS(app.settings), [app.settings]);

  const activate = async (t: string) => {
    try {
      const r = await api.activateLicense(t);
      await app.refreshLicense();
      if (r.state === 'valid') { app.toast(`License activated: ${r.type}, ${r.licensedTo}.`); setToken(''); }
      else app.toast(r.message, 'err');
    } catch (e) { app.toast(errMsg(e), 'err'); }
  };

  const decodeImageFile = async (file: File) => {
    const url = URL.createObjectURL(file);
    try {
      const img = new Image();
      await new Promise<void>((res, rej) => { img.onload = () => res(); img.onerror = () => rej(new Error('Not an image')); img.src = url; });
      const scale = Math.min(1, 1600 / Math.max(img.width, img.height));
      const c = document.createElement('canvas');
      c.width = Math.round(img.width * scale); c.height = Math.round(img.height * scale);
      const ctx = c.getContext('2d')!;
      ctx.drawImage(img, 0, 0, c.width, c.height);
      const d = ctx.getImageData(0, 0, c.width, c.height);
      const code = jsQR(d.data, d.width, d.height, { inversionAttempts: 'attemptBoth' });
      if (!code) { app.toast('No QR code found in the image. Try a sharper, straight-on picture.', 'err'); return; }
      await activate(code.data);
    } catch (e) { app.toast(errMsg(e), 'err'); } finally { URL.revokeObjectURL(url); }
  };

  return (
    <div className="settings-grid">
      <Card title="General" icon={<ISettings />}>
        <div className="form one">
          <Field label="Language"><select value={s.language} onChange={() => undefined}><option value="en">English</option></select></Field>
          <Field label="Theme"><select value={s.theme} onChange={() => undefined}><option value="blue">Modern (blue)</option></select></Field>
          <Field label="Company name on reports"><input value={s.companyName} onChange={(e) => setS({ ...s, companyName: e.target.value })} /></Field>
          <Field label="Show part labels in layout"><Toggle checked={s.showPartLabels} onChange={(v) => setS({ ...s, showPartLabels: v })} label="Show part labels" /></Field>
          <p className="small muted">Every change is saved to the local database immediately.</p>
        </div>
      </Card>
      <Card title="Default cutting parameters" icon={<ISettings />}>
        <div className="form one">
          <Field label="Kerf (blade width)"><NumInput value={s.defaultSolver.kerf} onChange={(v) => setS({ ...s, defaultSolver: { ...s.defaultSolver, kerf: v } })} unit="mm" /></Field>
          <Field label="Edge trim (per side)"><NumInput value={s.defaultSolver.trim} onChange={(v) => setS({ ...s, defaultSolver: { ...s.defaultSolver, trim: v } })} unit="mm" /></Field>
          <Field label="Minimum remnant"><NumInput value={s.defaultSolver.minRemnant} onChange={(v) => setS({ ...s, defaultSolver: { ...s.defaultSolver, minRemnant: v } })} unit="mm" /></Field>
          <Field label="Allow part rotation (90°)"><Toggle checked={s.defaultSolver.allowRotation} onChange={(v) => setS({ ...s, defaultSolver: { ...s.defaultSolver, allowRotation: v } })} label="Allow rotation" /></Field>
          <Field label="Time limit"><NumInput value={s.defaultSolver.timeLimitMs / 1000} onChange={(v) => setS({ ...s, defaultSolver: { ...s.defaultSolver, timeLimitMs: Math.max(1, v) * 1000 } })} unit="s" /></Field>
          <p className="small muted">Used for new projects. Each project keeps its own settings (Optimize tab).</p>
        </div>
      </Card>
      <Card title="Units" icon={<ISettings />}>
        <div className="form one">
          <Field label="Length unit"><select value={s.lengthUnit} onChange={(e) => setS({ ...s, lengthUnit: e.target.value as AppSettings['lengthUnit'] })}>
            <option value="mm">Millimetre (mm)</option><option value="cm">Centimetre (cm)</option><option value="m">Metre (m)</option><option value="in">Inch (in)</option></select></Field>
          <Field label="Area unit"><select value={s.areaUnit} onChange={(e) => setS({ ...s, areaUnit: e.target.value as AppSettings['areaUnit'] })}>
            <option value="m2">Square metre (m²)</option><option value="mm2">Square millimetre (mm²)</option><option value="ft2">Square foot (ft²)</option></select></Field>
          <Field label="Display precision (mm)"><select value={s.decimals} onChange={(e) => setS({ ...s, decimals: Number(e.target.value) })}>
            <option value={0}>0 (e.g. 12)</option><option value={1}>0.0 (e.g. 12.0)</option></select></Field>
          <p className="small muted">Values are stored in millimetres with 0.1 mm precision; reports always use mm.</p>
        </div>
      </Card>
      {dirty && (
        <div className="save-strip">
          <span>Unsaved settings</span>
          <Button onClick={() => setS(app.settings)}>Discard</Button>
          <Button kind="primary" onClick={async () => { try { await app.saveSettings(s); app.toast('Settings saved.'); } catch (e) { app.toast(errMsg(e), 'err'); } }}>Save settings</Button>
        </div>
      )}

      <Card title="License activation (QR code)" icon={<IQr />} className="span-3">
        <div className="license">
          <div className="lic-machine">
            <div className="small muted">Machine ID (for license)</div>
            <div className="machine-id">
              <span className="mono">{lic ? lic.machineId : '…'}</span>
              <button className="icon-btn" aria-label="Copy machine ID" onClick={async () => { if (lic) { await api.copyText(lic.machineId); app.toast('Machine ID copied.'); } }}><ICopy /></button>
            </div>
            <p className="small"><IInfo size={14} /> Send this Machine ID to your SmartCut supplier. They generate a license QR code with the offline License Generator; scan it here.</p>
          </div>
          <div className="lic-actions">
            <button className="scan-btn" onClick={() => setScan(true)}><IQr size={44} /><span>Scan license QR code</span></button>
            <div className="row gap">
              <Button small icon={<IUpload size={14} />} onClick={() => fileRef.current && fileRef.current.click()}>QR image file…</Button>
              <input ref={fileRef} type="file" accept="image/*" hidden onChange={(e) => { const f = e.target.files && e.target.files[0]; if (f) decodeImageFile(f); e.target.value = ''; }} />
            </div>
            <div className="row gap">
              <input className="mono grow" placeholder="…or paste the license code (SC1.…)" value={token} onChange={(e) => setToken(e.target.value)} aria-label="License code" />
              <Button small kind="primary" disabled={!token.trim()} onClick={() => activate(token)}>Activate</Button>
            </div>
          </div>
          <div className={`lic-status ${lic && lic.state === 'valid' ? 'ok' : 'none'}`}>
            <IShield size={40} />
            <div>
              <div className="small">License status</div>
              <div className="lic-state">{lic ? (lic.state === 'valid' ? 'Activated' : lic.state === 'none' ? 'Not activated' : 'Not valid') : '…'}</div>
              {lic && lic.state !== 'none' && (
                <dl className="details tight">
                  <dt>License type</dt><dd>{lic.type || '—'}</dd>
                  <dt>Licensed to</dt><dd>{lic.licensedTo || '—'}</dd>
                  <dt>Valid until</dt><dd>{lic.validUntil || '—'}</dd>
                </dl>
              )}
              {lic && lic.state !== 'valid' && <div className="small">{lic.message}</div>}
              {lic && lic.state !== 'none' && <button className="link small" onClick={async () => { if (await app.confirm('Remove the license from this computer?')) { await api.deactivateLicense(); app.refreshLicense(); } }}>Remove license</button>}
            </div>
          </div>
        </div>
      </Card>

      <Card title="Data management" icon={<IDatabase />}>
        <div className="row gap wrap">
          <Button kind="primary" icon={<IDatabase />} onClick={async () => { try { const p = await api.backup(); if (p) app.toast(`Backup saved: ${p}`); } catch (e) { app.toast(errMsg(e), 'err'); } }}>Backup data</Button>
          <Button icon={<IUpload />} onClick={async () => { try { if (await api.restore()) { app.toast('Backup restored.'); app.bumpData(); } } catch (e) { app.toast(errMsg(e), 'err'); } }}>Restore data</Button>
        </div>
        <p className="small muted">Backups contain all projects, materials, stock, remnants, plans and the production log. Restoring keeps a safety copy of the current data.</p>
        {info && <p className="small muted break">Data file: {info.dbPath}</p>}
        {info && info.recoveredFrom && <div className="alert warn small">At start-up the database was recovered from {info.recoveredFrom}.</div>}
      </Card>
      <Card title="About" icon={<IInfo />}>
        <div className="about">
          <Logo size={52} />
          <div>
            <strong>SmartCut®</strong>
            <div>Material Cutting Optimizer (Offline)</div>
            <div className="small muted">Version {info ? info.version : '…'} · {info ? info.solverVersion : ''}</div>
          </div>
        </div>
        <p className="small muted">Runs without internet: no cloud login, telemetry or license server. Network requests are blocked by the application.</p>
      </Card>
      <Card title="Production log" icon={<IDatabase />}>
        <div className="table-wrap" style={{ maxHeight: 220 }}>
          <table className="table compact">
            <thead><tr><th>When</th><th>Action</th><th className="num">Qty</th></tr></thead>
            <tbody>{events.slice(0, 100).map((e) => (
              <tr key={e.id}><td className="small">{new Date(e.createdAt).toLocaleString()}</td><td>{e.action}{e.detail && e.detail.label ? ` – ${e.detail.label}` : ''}</td><td className="num">{e.quantity ?? ''}</td></tr>
            ))}</tbody>
          </table>
          {events.length === 0 && <p className="muted small">No production events yet.</p>}
        </div>
      </Card>

      {scan && <QrScanner onClose={() => setScan(false)} onCode={(t) => { setScan(false); activate(t); }} />}
    </div>
  );
}

function QrScanner(props: { onClose: () => void; onCode: (text: string) => void }) {
  const videoRef = useRef<HTMLVideoElement>(null);
  const [err, setErr] = useState<string | null>(null);
  useEffect(() => {
    let stream: MediaStream | null = null;
    let raf = 0;
    let stopped = false;
    const canvas = document.createElement('canvas');
    (async () => {
      try {
        stream = await navigator.mediaDevices.getUserMedia({ video: { width: { ideal: 1280 }, height: { ideal: 720 } }, audio: false });
        const v = videoRef.current!;
        v.srcObject = stream;
        await v.play();
        const tick = () => {
          if (stopped) return;
          if (v.readyState >= 2 && v.videoWidth) {
            canvas.width = v.videoWidth; canvas.height = v.videoHeight;
            const ctx = canvas.getContext('2d', { willReadFrequently: true } as any) as CanvasRenderingContext2D;
            ctx.drawImage(v, 0, 0);
            const d = ctx.getImageData(0, 0, canvas.width, canvas.height);
            const code = jsQR(d.data, d.width, d.height, { inversionAttempts: 'dontInvert' });
            if (code && code.data.startsWith('SC1.')) { props.onCode(code.data); return; }
          }
          raf = requestAnimationFrame(tick);
        };
        tick();
      } catch (e) {
        setErr('No camera available or access was denied. Use "QR image file…" or paste the license code instead.');
      }
    })();
    return () => { stopped = true; cancelAnimationFrame(raf); if (stream) stream.getTracks().forEach((t) => t.stop()); };
  }, []);
  return (
    <Modal title="Scan license QR code" onClose={props.onClose}>
      {err ? <div className="alert warn">{err}</div> : (
        <div className="scanner"><video ref={videoRef} muted playsInline /><div className="scan-frame" /></div>
      )}
      <p className="small muted"><ICamera size={14} /> Hold the QR code steady in front of the camera. It is decoded on this computer only.</p>
    </Modal>
  );
}
