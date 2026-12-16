import type { OptimizeResult, Problem, ProgressInfo } from '../core/types';

export interface SolverHandle {
  promise: Promise<OptimizeResult>;
  cancel(): void;
}

export function runSolver(problem: Problem, onProgress: (p: ProgressInfo) => void): SolverHandle {
  const worker = new Worker('solver.worker.js');
  let settled = false;
  const promise = new Promise<OptimizeResult>((resolve, reject) => {
    worker.onmessage = (ev) => {
      const m = ev.data;
      if (m.type === 'progress') onProgress(m.progress);
      else if (m.type === 'done') { settled = true; worker.terminate(); resolve(m.result); }
      else if (m.type === 'error') { settled = true; worker.terminate(); reject(new Error(m.error)); }
    };
    worker.onerror = (e) => { if (!settled) { settled = true; worker.terminate(); reject(new Error(e.message || 'Solver crashed')); } };
    worker.postMessage({ type: 'run', problem });
  });
  return { promise, cancel: () => worker.postMessage({ type: 'cancel' }) };
}
