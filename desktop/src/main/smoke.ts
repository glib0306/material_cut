/**
 * Developer smoke test: `SMARTCUT_SMOKE_DIR=<empty dir> electron .`
 * Uses a throw-away data folder, seeds the screenshot scenario, drives the real UI and saves screenshots.
 * Never active in normal use.
 */
import { BrowserWindow } from 'electron';
import * as fs from 'fs';
import * as path from 'path';
import { Repo } from './repo';

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

export async function runSmoke(win: BrowserWindow, repo: Repo, outDir: string, log: (s: string) => void) {
  const shot = async (name: string) => {
    const img = await win.webContents.capturePage();
    fs.writeFileSync(path.join(outDir, `${name}.png`), img.toPNG());
    log(`screenshot ${name}`);
  };
  const js = (code: string) => win.webContents.executeJavaScript(code, true);
  const clickTab = async (label: string) => {
    await js(`Array.from(document.querySelectorAll('.tab')).find(b => b.textContent.trim() === ${JSON.stringify(label)}).click()`);
    await sleep(700);
  };
  const errors: string[] = [];
  win.webContents.on('console-message', (_e, level, message) => { if (level >= 3) errors.push(message); });
  if (process.env.SMARTCUT_SMOKE_SCENARIO === 'shapes') {
    await shapesScenario(repo, js, shot, clickTab, log);
    log(errors.length ? `console errors: ${errors.join(' | ')}` : 'no console errors');
    return;
  }

  // Seed: the job from the screenshots plus a 1D profile job.
  const glass = repo.saveMaterial({ name: 'Glass 6mm', kind: '2d', thickness: 6, note: 'Window glass' });
  repo.saveStock({ materialId: glass.id, length: 6000, width: 3000, quantity: 100, label: 'Glass 3000×6000', unitPrice: 120, currency: 'USD' });
  const ply = repo.saveMaterial({ name: 'Plywood 18mm', kind: '2d', thickness: 18, hasGrain: true, note: 'Furniture' });
  repo.saveStock({ materialId: ply.id, length: 2440, width: 1220, quantity: 50, label: 'Plywood 1220×2440' });
  const alu = repo.saveMaterial({ name: 'Aluminum Profile', kind: '1d', note: 'Window frame' });
  repo.saveStock({ materialId: alu.id, length: 6000, quantity: 200, label: 'Profile 6 m', unitPrice: 18.5, currency: 'USD' });
  const prj = repo.createProject({ name: 'Office windows – Block A', customer: 'Demo customer' });
  repo.addParts(prj.id, [
    { code: 'A', name: 'Window A', materialId: glass.id, length: 1500, width: 1200, quantity: 80 },
    { code: 'B', name: 'Window B', materialId: glass.id, length: 1200, width: 900, quantity: 100 },
    { code: 'C', name: 'Window C', materialId: glass.id, length: 900, width: 600, quantity: 150 },
    { code: 'D', name: 'Window D', materialId: glass.id, length: 2000, width: 1500, quantity: 40 },
    { code: 'F1', name: 'Frame rail', materialId: alu.id, length: 2380, quantity: 60 },
    { code: 'F2', name: 'Frame post', materialId: alu.id, length: 1480, quantity: 90 },
    { code: 'F3', name: 'Mullion', materialId: alu.id, length: 870, quantity: 75 },
  ]);
  repo.saveProjectSettings(prj.id, { ...prj.settings, timeLimitMs: 4000, cuttingMethod: 'saw', kerf: 3 });

  await js(`localStorage.setItem('smartcut.project', ${JSON.stringify(prj.id)}); location.reload();`);
  await sleep(1800);
  await shot('01-projects');
  await clickTab('Materials');
  await js(`document.querySelectorAll('.table tbody tr')[1] && document.querySelectorAll('.table tbody tr')[1].click()`);
  await sleep(400);
  await shot('02-materials');
  await clickTab('Parts');
  await shot('03-parts');
  await clickTab('Optimize');
  await sleep(800);
  await shot('04-optimize-before');
  await js(`document.querySelector('.optimize-btn').click()`);
  await sleep(1500);
  await shot('05-running');
  for (let i = 0; i < 40; i++) {
    await sleep(500);
    const onResults = await js(`!!document.querySelector('.results-grid')`);
    if (onResults) break;
  }
  await sleep(1200);
  await shot('06-results');
  await js(`Array.from(document.querySelectorAll('.subtabs button')).find(b => b.textContent.includes('Compare')).click()`);
  await sleep(300);
  await js(`document.querySelector('.page').scrollTop = 9999`);
  await sleep(300);
  await shot('07-results-compare');
  // a 1D pattern: page forward until the 1D material appears
  for (let i = 0; i < 60; i++) {
    const is1d = await js(`(document.querySelector('.results-main .row.between strong')||{}).textContent === 'Aluminum Profile'`);
    if (is1d) break;
    await js(`document.querySelector('[aria-label="Next pattern"]').click()`);
    await sleep(60);
  }
  await js(`document.querySelector('.page').scrollTop = 0`);
  await js(`Array.from(document.querySelectorAll('.results-main .toggle'))[0].click()`); // cut sequence on
  await sleep(500);
  await shot('08-results-1d');
  await js(`Array.from(document.querySelectorAll('.results-foot .btn')).find(b => b.textContent.includes('Print preview')).click()`);
  for (let i = 0; i < 40; i++) { await sleep(500); if (await js(`!!document.querySelector('.preview-frame')`)) break; }
  await sleep(1500);
  await shot('09-print-preview');
  await js(`document.querySelector('.modal-head .icon-btn').click()`);
  await sleep(300);
  // approve
  await js(`Array.from(document.querySelectorAll('.results-foot .btn')).find(b => b.textContent.includes('Approve')).click()`);
  await sleep(800);
  await shot('10-approved');
  await clickTab('Settings');
  const qr = process.env.SMARTCUT_SMOKE_QR;
  if (qr && fs.existsSync(qr)) {
    const b64 = fs.readFileSync(qr).toString('base64');
    await js(`(async () => {
      const bin = atob(${JSON.stringify(b64)}); const a = new Uint8Array(bin.length);
      for (let i = 0; i < bin.length; i++) a[i] = bin.charCodeAt(i);
      const f = new File([a], 'license.png', { type: 'image/png' });
      const dt = new DataTransfer(); dt.items.add(f);
      const inp = document.querySelector('input[type=file]'); inp.files = dt.files;
      inp.dispatchEvent(new Event('change', { bubbles: true }));
    })()`);
    await sleep(2000);
    const st = await js(`(document.querySelector('.lic-state')||{}).textContent`);
    log(`license state after QR image: ${st}`);
  }
  await js(`document.querySelector('.page').scrollTop = 400`);
  await sleep(300);
  await shot('11-settings');
  await clickTab('Remnants');
  await shot('12-remnants');
  const html = await js(`document.body.innerText.slice(0, 200)`);
  log(`body: ${String(html).replace(/\s+/g, ' ')}`);
  log(errors.length ? `console errors:\n${errors.join('\n')}` : 'no console errors');
}

/** Shaped parts: CNC nesting of mixed outlines, saw blanks, mitred frame bars, the part shape editor. */
async function shapesScenario(
  repo: Repo, js: (c: string) => Promise<any>, shot: (n: string) => Promise<void>, clickTab: (l: string) => Promise<void>, log: (s: string) => void
) {
  const ply = repo.saveMaterial({ name: 'Plywood 18mm', kind: '2d', thickness: 18 });
  repo.saveStock({ materialId: ply.id, length: 2440, width: 1220, quantity: 20, label: 'Plywood 1220×2440', unitPrice: 45, currency: 'USD' });
  const tube = repo.saveMaterial({ name: 'Steel tube 40×40', kind: '1d', profileHeight: 40 });
  repo.saveStock({ materialId: tube.id, length: 6000, quantity: 30, label: 'Tube 6 m', unitPrice: 22, currency: 'USD' });
  const prj = repo.createProject({ name: 'Playground kit – shaped parts', customer: 'Demo customer' });
  repo.addParts(prj.id, [
    { code: 'T1', name: 'Gusset', materialId: ply.id, length: 600, width: 400, quantity: 8, shape: { type: 'triangle', apex: 0 } },
    { code: 'W', name: 'Wheel', materialId: ply.id, length: 450, width: 450, quantity: 4, shape: { type: 'circle' } },
    { code: 'AR', name: 'Arched door', materialId: ply.id, length: 700, width: 1000, quantity: 1, shape: { type: 'arch', rise: 350 } },
    { code: 'TR', name: 'Roof side', materialId: ply.id, length: 900, width: 350, quantity: 4, shape: { type: 'trapezoid', top: 500, offset: 200 } },
    { code: 'HX', name: 'Hex seat', materialId: ply.id, length: 400, width: 346.4, quantity: 2, shape: { type: 'polygon', sides: 6 } },
    { code: 'L', name: 'Bracket', materialId: ply.id, length: 500, width: 400, quantity: 3, shape: { type: 'lshape', cutLength: 300, cutWidth: 250 } },
    { code: 'F1', name: 'Frame top', materialId: tube.id, length: 1200, quantity: 6, shape: { type: 'miter', left: 45, right: 45 } },
    { code: 'F2', name: 'Frame side', materialId: tube.id, length: 800, quantity: 6, shape: { type: 'miter', left: 45, right: 45 } },
    { code: 'P', name: 'Post', materialId: tube.id, length: 1500, quantity: 4 },
  ]);
  repo.saveProjectSettings(prj.id, { ...prj.settings, timeLimitMs: 5000, cuttingMethod: 'cnc', kerf: 6, trim: 10 });
  await js(`localStorage.setItem('smartcut.project', ${JSON.stringify(prj.id)}); location.reload();`);
  await sleep(1800);
  await clickTab('Parts');
  await shot('s1-parts');
  // open the arched door in the editor
  await js(`Array.from(document.querySelectorAll('.table tbody tr')).find(r => r.textContent.includes('Arched door')).querySelector('.icon-btn').click()`);
  await sleep(600);
  await shot('s2-part-editor');
  await js(`Array.from(document.querySelectorAll('.shape-btn')).find(b => b.textContent.includes('L-shape')).click()`);
  await sleep(300);
  await js(`document.querySelector('.modal-body, .modal .body, .modal') && (document.querySelector('.modal-body') || document.querySelector('.modal')).scrollTo(0, 9999)`);
  await sleep(300);
  await shot('s3-part-editor-lshape');
  await js(`Array.from(document.querySelectorAll('.modal .btn')).find(b => b.textContent.trim() === 'Cancel').click()`);
  await sleep(300);
  await js(`Array.from(document.querySelectorAll('.table tbody tr')).find(r => r.textContent.includes('Frame top')).querySelector('.icon-btn').click()`);
  await sleep(600);
  await js(`(document.querySelector('.modal-body') || document.querySelector('.modal')).scrollTo(0, 9999)`);
  await sleep(300);
  await shot('s4-part-editor-mitre');
  await js(`Array.from(document.querySelectorAll('.modal .btn')).find(b => b.textContent.trim() === 'Cancel').click()`);
  await sleep(300);
  await clickTab('Optimize');
  await sleep(600);
  await js(`document.querySelector('.optimize-btn').click()`);
  for (let i = 0; i < 60; i++) {
    await sleep(500);
    if (await js(`!!document.querySelector('.results-grid')`)) break;
  }
  await sleep(1500);
  await shot('s5-results-cnc');
  for (let i = 0; i < 30; i++) {
    const is1d = await js(`(document.querySelector('.results-main .row.between strong')||{}).textContent === 'Steel tube 40×40'`);
    if (is1d) break;
    await js(`document.querySelector('[aria-label="Next pattern"]').click()`);
    await sleep(80);
  }
  await js(`Array.from(document.querySelectorAll('.results-main .toggle'))[0].click()`);
  await sleep(600);
  await shot('s6-results-mitre');
  // same job with a saw: blanks and pairs
  repo.saveProjectSettings(prj.id, { ...repo.getProject(prj.id).settings, cuttingMethod: 'saw' });
  await js(`location.reload();`);
  await sleep(1800);
  await clickTab('Optimize');
  await sleep(600);
  await js(`document.querySelector('.optimize-btn').click()`);
  for (let i = 0; i < 60; i++) {
    await sleep(500);
    if (await js(`!!document.querySelector('.results-grid')`)) break;
  }
  await sleep(1500);
  await shot('s7-results-saw');
  const body = await js(`document.body.innerText.slice(0, 300)`);
  log(`body: ${String(body).replace(/\s+/g, ' ')}`);
}
