/* NFR-02 benchmark: first feasible 1D result for 1,000 parts and 2D result for 500 parts. */
import { DEFAULT_SETTINGS, Problem, optimize } from '../src/core';
import { makeRng } from '../src/core/units';

(async () => {
  const rng = makeRng(7);
  const parts1: Problem['parts'] = [];
  for (let i = 0; i < 40; i++)
    parts1.push({ id: 'p' + i, name: 'P' + i, materialId: 'alu', kind: '1d', length: Math.round(300 + rng() * 2700), quantity: 25 });
  const p1: Problem = {
    kind: '1d', materials: [{ id: 'alu', name: 'Alu', kind: '1d' }],
    stock: [{ id: 's', materialId: 'alu', kind: '1d', length: 6000, quantity: 2000 }],
    parts: parts1, settings: { ...DEFAULT_SETTINGS, timeLimitMs: 5000 },
  };
  let first = 0; const t1 = Date.now();
  const r1 = await optimize(p1, { onProgress: () => { if (!first) first = Date.now() - t1; } });
  const b1 = r1.alternatives[0].metrics;
  console.log(`1D 1000 parts: first progress ${first} ms, total ${r1.elapsedMs} ms, candidates ${r1.candidatesEvaluated}, bars ${b1.stockPiecesUsed}, utilization ${b1.utilization.toFixed(2)}%`);

  const parts2: Problem['parts'] = [];
  for (let i = 0; i < 25; i++)
    parts2.push({ id: 'q' + i, name: 'Q' + i, materialId: 'g', kind: '2d', length: Math.round(200 + rng() * 1800), width: Math.round(200 + rng() * 1000), quantity: 20 });
  const p2: Problem = {
    kind: '2d', materials: [{ id: 'g', name: 'Glass', kind: '2d' }],
    stock: [{ id: 's', materialId: 'g', kind: '2d', length: 6000, width: 3000, quantity: 500 }],
    parts: parts2, settings: { ...DEFAULT_SETTINGS, timeLimitMs: 30000 },
  };
  first = 0; const t2 = Date.now();
  const r2 = await optimize(p2, { onProgress: () => { if (!first) first = Date.now() - t2; } });
  const b2 = r2.alternatives[0].metrics;
  console.log(`2D 500 parts: first progress ${first} ms, total ${r2.elapsedMs} ms, candidates ${r2.candidatesEvaluated}, sheets ${b2.stockPiecesUsed}, utilization ${b2.utilization.toFixed(2)}%`);
})();
