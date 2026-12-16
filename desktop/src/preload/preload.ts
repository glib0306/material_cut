/** Preload: exposes a narrow, typed API to the isolated renderer. No Node access leaks to the page. */
import { contextBridge, ipcRenderer } from 'electron';
import { API_METHODS, IpcResult } from '../shared/api';

const api: Record<string, (...args: unknown[]) => Promise<unknown>> = {};
for (const name of API_METHODS) {
  api[name] = async (...args: unknown[]) => {
    const r = (await ipcRenderer.invoke(`api:${name}`, ...args)) as IpcResult<unknown>;
    if (!r.ok) {
      const e = new Error(r.error || 'Unknown error');
      (e as any).userError = !!r.userError;
      throw e;
    }
    return r.value;
  };
}

contextBridge.exposeInMainWorld('smartcut', api);
contextBridge.exposeInMainWorld('smartcutMenu', {
  on: (cb: (cmd: string) => void) => {
    const h = (_e: unknown, cmd: string) => cb(String(cmd));
    ipcRenderer.on('menu', h);
    return () => ipcRenderer.removeListener('menu', h);
  },
});
