# SmartCut – Intelligent Material Cutting Optimization System

SmartCut is offline cutting optimization software for bars and profiles (1D) and for sheets of glass, wood and metal (2D). It runs as a Windows desktop app and an Android app, and uses offline QR license activation.

| Folder | Contents | Toolchain |
|---|---|---|
| `desktop/` | Windows client (Electron + React + TypeScript). See [desktop/README.md](desktop/README.md). | Node 12 |
| `android/` | Android client (Java 8, minSdk 21, targetSdk 28, no permissions). See [android/README.md](android/README.md). | Gradle 5.4.1, Android Gradle Plugin 3.4.0, JDK 8 |
| `license-generator/` | Vendor tool: SmartCut License QR Generator, also built as a single Windows exe (`dist\SmartCutLicenseGenerator.exe`). See [license-generator/README.md](license-generator/README.md). | Python 3.7 |
| `shared/` | Things both clients share: DB schema, acceptance fixtures, project transfer format, license format, public key and test vectors. | — |

## Quick start

```
cd desktop && npm ci && npm test && npm start
cd android && gradlew assembleDebug testDebugUnitTest
cd license-generator && py -3.7 -m pip install -r requirements.txt && py -3.7 smartcut_license_generator.py
```

## How it fits together

- **Engine.** It is written in TypeScript (`desktop/src/core`) with a Java port (`android/.../com/smartcut/core`). Both ports are tested against the same fixtures in `shared/fixtures/acceptance.json`.
  - Lengths are in mm with 0.1 mm precision. The solvers work in integers.
  - Each run returns three alternatives: **A** minimum stock & waste, **B** minimum cutting operations, **C** balanced.
  - Every plan is checked by an independent verifier before it is shown. The verifier checks for overlaps and that parts stay inside the stock. It checks rotation rules, part counts and stock availability. It checks that consumed = finished + reusable remnant + scrap + kerf, and that glass layouts can be cut with guillotine cuts.
- **Part shapes.** A part can have any outline: rectangle, triangle (any apex, right or isosceles), trapezoid, parallelogram, circle, ellipse, regular polygon, arched (window) top, L-shape, or a custom outline typed as points or imported from DXF (desktop). Bars can have mitred ends at any angle. The part's length × width is its bounding box. See "Part shapes" in [shared/PROJECT_FORMAT.md](shared/PROJECT_FORMAT.md).
  - **Saw, glass, shear** cut straight lines only. Each shaped part is cut from its rectangular blank. Two identical triangles or trapezoids share one blank, the second turned 180°, with the kerf kept across the shared slanted cut.
  - **CNC contour** (router, laser, waterjet) nests the true outlines. Parts may turn 180°, and 90° when rotation is allowed. Slanted and round parts interlock.
  - **Mitres** need the material's profile height. Parts that may be turned over alternate, so neighbouring 45° ends share one cut.
  - Utilization uses the true part area (or the average edge length of a mitred bar). Everything else in a shaped pattern, apart from reusable remnants and edge trim, counts as scrap.
- **Kerf.**
  - 1D: one kerf after each part, unless the part ends exactly at the end of the bar.
  - 2D: parts are spaced by the cut gap (saw kerf, or the glass scoring allowance). Glass always uses guillotine layouts.
- **Data.** Each client keeps its own SQLite database (`shared/schema.sql`).
  - Saves are atomic, and the app recovers from a `.tmp` or `.bak` copy if the main file is damaged.
  - Backup and restore are available on both clients.
  - Projects move between devices as `smartcut-project v1` JSON files.
- **Workflow.** A project moves from draft to optimized, then approved, then production confirmed.
  - Confirming production uses up stock and remnants and adds the new reusable remnants to inventory, all in one transaction.
  - Editing an approved project bumps its revision and clears the approval.
- **License.** The token is ECDSA P-256 signed and bound to a Machine ID (see `shared/license/LICENSE_FORMAT.md`).
  - Without a license, export and print are disabled.
  - The private key is in `license-generator/keys/` and must never ship. See [license-generator/keys/README.txt](license-generator/keys/README.txt).

## Acceptance tests

| ID | Where it is checked |
|---|---|
| AT-01..AT-05 engine cases (1D/2D, kerf, alternatives) | `desktop/test/run.ts`, Android `AcceptanceFixturesTest` |
| SH-01..SH-07 part shapes (paired triangles, CNC discs and mixed outlines, glass blanks, mitred frames with and without turning over, shape input errors) | `shared/fixtures/shapes.json`, run by both test suites |
| AT-04 approval rule, AT-06 reports, AT-08 inventory exactly once, AT-09 interrupted write / cancelled solve, FR-18 project transfer | `desktop/test/repo.test.ts` |
| Offline license | license vectors in all three test suites, plus a live QR round trip in the desktop smoke test |
| Performance (NFR) | `desktop/test/bench.ts` |

## Deviations from the SRS

- **Engine language.** The engine is TypeScript and Java, not a shared C++ core, because no C++ or NDK toolchain was available. The shared fixtures keep the two ports in step.
- **Windows packaging.** It is a portable folder built with electron-packager (`npm run package`), not an MSI or NSIS installer.
- **Electron 22.** This is the newest Electron whose tooling still runs on Node 12.

## Known gaps

- **Android: partly tested on a device.** All 54 JVM tests pass (1 demo-seed test is skipped by default). On the emulator, the v1 database upgraded on first start. Shaped parts were added in the part dialog and by Paste CSV, optimized with saw and with CNC (true-outline nesting), and viewed and edited (select, Turn 180°, overlap warning). Mitred bars and the Turn over button were not tried on a device. On an emulator with a seeded demo project, every tab, the results screen, the viewer and layout editing were checked. A real run of the optimizer on a device, export and print were not checked (export and print need a license).
- **Android: different from desktop.** The UI is English only. Manual layout edits use tap, then buttons, instead of dragging.
- **Shapes.**
  - Holes inside a part are not modelled. A DXF file's largest closed outline is used.
  - Curves are cut as fine polygons in the layout. These polygons contain the true curve, so clearances are never too small.
  - CNC nesting is a heuristic (bottom-left placement with sliding), so the stock count is not proven optimal for shaped parts.
  - DXF import is desktop-only. On Android, outlines are entered as points.
- **Signing key.** The key in `license-generator/keys/` was generated during development. Rotate it on a trusted offline machine before issuing real licenses.
