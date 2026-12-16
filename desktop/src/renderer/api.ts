import type { SmartCutApi } from '../shared/api';

declare global {
  interface Window {
    smartcut: SmartCutApi;
    smartcutMenu: { on(cb: (cmd: string) => void): () => void };
  }
}

export const api: SmartCutApi = window.smartcut;

export function errMsg(e: unknown): string {
  return e instanceof Error ? e.message : String(e);
}
