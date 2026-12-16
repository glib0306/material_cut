# SmartCut Desktop (Windows)

Electron 22 + React 18 + TypeScript. The app works fully offline and makes no network requests.

## Build and run (Node 12)

```
npm ci
npm run typecheck
npm test            # engine fixtures AT-01..AT-05, repository AT-04/06/08/09, license vectors
npm start           # build + launch
npm run package     # release/SmartCut-win32-x64/SmartCut.exe (portable folder)
node dist-test/test/bench.js   # performance check (1000 parts 1D, 500 parts 2D)
```

`npm run package` makes a portable folder, not an installer. Zip the folder and copy it to the target PC.

## Layout

| Path | What it is |
|---|---|
| `src/core/` | Optimization engine: 1D (FFD/BFD/pattern DP), 2D (guillotine + MaxRects), the independent verifier `verifyPlan`, alternatives selection and manual edits. Pure TS, with no Electron dependency. |
| `src/core/shapes.ts`, `shaped2d.ts`, `nest.ts`, `miter1d.ts`, `dxf.ts` | Part shapes: outline geometry and clearance checks; shaped parts cut from blanks and paired (saw/glass/shear); true-shape CNC nesting; mitred bars; the DXF outline reader. |
| `src/main/` | Main process: SQLite (sql.js, atomic save + `.bak`), repository, reports (XLSX/DOCX/HTML→PDF), license check, IPC. |
| `src/preload/` | `window.smartcut` bridge. Only the methods in `API_METHODS` are exposed. |
| `src/renderer/` | React UI. The solver runs in a Web Worker, so the UI stays responsive and can cancel a run. |
| `test/` | Node tests (shared fixtures in `../shared/fixtures`). |

## Data

- Database: `%APPDATA%\SmartCut\data\smartcut.db`. Every write is saved atomically (temp file + fsync + rename). A `.bak` copy is refreshed every 20 writes. On start-up the app recovers from `.tmp` or `.bak` if the main file is damaged.
- Backup and restore: **Settings → Backup**.
- Project transfer: export or import a `.smartcut.json` file (see [shared/PROJECT_FORMAT.md](../shared/PROJECT_FORMAT.md)).

## License

Without a license, export (Excel, Word, PDF) and printing are disabled. Everything else works. Activate in **Settings → License** with a camera, a QR image file, or by pasting the token.

## Environment variables (development only)

- `SMARTCUT_DEV=1`: allows DevTools.
- `SMARTCUT_SMOKE_DIR=<dir>`: runs the scripted UI smoke test, writes screenshots and `smoke.log` to `<dir>`, then exits. The app's data is put in that folder, not in your real data.
- `SMARTCUT_SMOKE_SCENARIO=shapes`: with `SMARTCUT_SMOKE_DIR`, runs the shaped-parts scenario: the shape editor, CNC nesting, mitred bars, and saw blanks.
- `SMARTCUT_SMOKE_QR=<png>`: during the smoke test, activates a license from that QR image.
