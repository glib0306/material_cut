/** Offline license check (see shared/license/LICENSE_FORMAT.md). No network, no license server. */
import * as crypto from 'crypto';
import { execFileSync } from 'child_process';
import * as os from 'os';
import publicKeyPem from '../../../shared/license/smartcut_public.pem';
import { LicenseStatus } from '../shared/model';

/** Features that need a valid license. Everything else works without one. */
export const FEATURES_REQUIRING_LICENSE = ['export', 'print'] as const;
export type LicensedFeature = typeof FEATURES_REQUIRING_LICENSE[number];

export function formatMachineId(seed: string): string {
  const h = crypto.createHash('sha256').update(seed, 'utf8').digest('hex').slice(0, 16).toUpperCase();
  return `${h.slice(0, 4)}-${h.slice(4, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}`;
}

let cachedId: string | null = null;
export function machineId(): string {
  if (cachedId) return cachedId;
  let guid = '';
  try {
    const out = execFileSync('reg', ['query', 'HKLM\\SOFTWARE\\Microsoft\\Cryptography', '/v', 'MachineGuid'], {
      encoding: 'utf8', windowsHide: true, timeout: 5000,
    });
    const m = /MachineGuid\s+REG_SZ\s+([0-9a-fA-F-]+)/.exec(out);
    if (m) guid = m[1].toLowerCase();
  } catch { /* not Windows or no access: fall back below */ }
  if (!guid) {
    const macs = Object.values(os.networkInterfaces()).flat().filter((n) => n && !n.internal && n.mac !== '00:00:00:00:00:00').map((n) => n!.mac).sort();
    guid = `fallback|${os.hostname()}|${macs[0] || ''}`;
  }
  cachedId = formatMachineId(`smartcut|windows|${guid}`);
  return cachedId;
}

function b64urlDecode(s: string): Buffer {
  const t = s.replace(/-/g, '+').replace(/_/g, '/');
  return Buffer.from(t + '==='.slice((t.length + 3) % 4), 'base64');
}

export function verifyToken(tokenRaw: string, mid: string, today: string, pem: string = publicKeyPem): LicenseStatus {
  const base: LicenseStatus = { machineId: mid, state: 'malformed', type: null, licensedTo: null, validUntil: null, message: '' };
  const token = (tokenRaw || '').trim();
  const parts = token.split('.');
  if (parts.length !== 3 || parts[0] !== 'SC1') return { ...base, message: 'This is not a SmartCut license code.' };
  let payload: any;
  try {
    payload = JSON.parse(b64urlDecode(parts[1]).toString('utf8'));
  } catch {
    return { ...base, message: 'The license code is damaged (payload unreadable).' };
  }
  if (!payload || payload.v !== 1 || typeof payload.mid !== 'string' || typeof payload.until !== 'string')
    return { ...base, message: 'The license code is damaged (unknown version).' };
  let ok = false;
  try {
    ok = crypto.verify('sha256', Buffer.from(`${parts[0]}.${parts[1]}`, 'ascii'), crypto.createPublicKey(pem), b64urlDecode(parts[2]));
  } catch {
    ok = false;
  }
  const info = { type: String(payload.type || ''), licensedTo: String(payload.to || ''), validUntil: payload.until === 'lifetime' ? 'Lifetime' : payload.until };
  if (!ok) return { ...base, state: 'bad-signature', message: 'The license signature is not valid. The code was changed or not issued by SmartCut.' };
  if (payload.mid.toUpperCase() !== mid.toUpperCase())
    return { ...base, ...info, state: 'wrong-machine', message: `This license is for machine ${payload.mid}, not this computer (${mid}).` };
  if (payload.until !== 'lifetime' && !(payload.until >= today))
    return { ...base, ...info, state: 'expired', message: `This license expired on ${payload.until}.` };
  return { ...base, ...info, state: 'valid', message: 'License activated.' };
}

export function todayLocal(): string {
  const d = new Date();
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}
