/* Runs the optimizer off the UI thread (NFR, FR-10). Messages: run / cancel -> progress / done / error. */
import { optimize } from '../core/optimize';
import type { Problem } from '../core/types';

let cancelled = false;

self.onmessage = async (ev: MessageEvent) => {
  const msg = ev.data as { type: 'run'; problem: Problem } | { type: 'cancel' };
  if (msg.type === 'cancel') { cancelled = true; return; }
  if (msg.type === 'run') {
    cancelled = false;
    try {
      const result = await optimize(msg.problem, {
        isCancelled: () => cancelled,
        onProgress: (p) => (self as any).postMessage({ type: 'progress', progress: p }),
      });
      (self as any).postMessage({ type: 'done', result });
    } catch (e) {
      (self as any).postMessage({ type: 'error', error: e instanceof Error ? e.message : String(e) });
    }
  }
};
