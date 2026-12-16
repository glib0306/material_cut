# SmartCut – Android client (offline)

Native Android (Java 8) client of the SmartCut material cutting optimizer.
It has the same engine, database schema, project transfer format and
license scheme as the desktop app. The app requests no permissions, so it has
no INTERNET or CAMERA access.

## Toolchain (exact versions, do not change)

| Item | Version |
|---|---|
| Gradle | 5.4.1 (wrapper, `gradle/wrapper/gradle-wrapper.properties`) |
| Android Gradle Plugin | 3.4.0 |
| JDK | 1.8 (built and tested with 1.8.0_20) |
| compileSdk / targetSdk | 28 |
| buildToolsVersion | 28.0.3 |
| minSdk | 21 |
| Libraries | androidx.appcompat 1.0.2, material 1.0.0, recyclerview 1.0.0, androidx.core 1.0.1, zxing core 3.3.3 |
| Test libraries | junit 4.12, org.json 20180813, org.xerial sqlite-jdbc 3.36.0 (JVM tests only) |

`gradle.properties` sets `org.gradle.jvmargs=-Xmx2048m -Xverify:none`. This
works around a bytecode verifier bug in early JDK 8 builds (JDK-8050485,
"Uninitialized object exists on backward branch"), which AGP 3.4 hits under
JDK 8u20. Newer JDK 8 updates do not need the flag, and it does no harm there.

## Build and test

1. Install Android SDK Platform 28 and Build-Tools 28.0.3.
2. Put the SDK path in `android/local.properties`, using forward slashes:
   `sdk.dir=C:/Users/<you>/AppData/Local/Android/Sdk`
3. From `android/`:

   ```
   gradlew assembleDebug testDebugUnitTest      (Windows)
   ./gradlew assembleDebug testDebugUnitTest    (macOS/Linux)
   ```

   The first build has to download the Gradle and AGP dependencies from the
   network. Later builds work offline.

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

Install it on a device or emulator (Android 5.0 / API 21 or newer):

```
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The build copies `../shared/schema.sql` into the APK assets (task
`copySharedSchema`), so the database is created from the same file the
desktop app uses. The unit tests read `../shared/fixtures/acceptance.json`,
`../shared/fixtures/shapes.json`
and `../shared/license/test-vectors.json` through the `smartcut.shared` system
property, so keep the `shared/` folder next to `android/`.

## Structure

```
app/src/main/java/com/smartcut/
  core/     Pure-Java port of desktop/src/core (validation, 1D and 2D solvers,
            layout, verification, optimizer and ranking, mulberry32 RNG).
            No Android dependencies.
  data/     Repository (port of repo.ts) over a small Db interface,
            schema bootstrap, JSON mapping, PROJECT_FORMAT.md import/export.
  license/  ECDSA P-256 license token verification and machine ID.
  report/   Report model, XLSX and DOCX writers (Office Open XML written
            by hand), HTML used for printing.
  app/      Activities, fragments, background optimization runner, cutting
            viewer (zoom/pan), exporter (SAF, share, PrintManager),
            backup/restore, QR decoding (zxing), license manager.
app/src/test/java/com/smartcut/
  core/     Acceptance fixtures (shared/fixtures/acceptance.json and shapes.json)
            and engine tests.
  data/     Repository tests on SQLite through JDBC, using the same schema.sql
            (including the v1 -> v2 upgrade and manual edits of shaped plans).
  app/      Paste-CSV parsing with shape columns.
  license/  shared license test vectors.
  report/   XLSX/DOCX/HTML writer tests.
```

## Features

- Projects: create, edit, duplicate, archive or reopen, delete, search,
  and import or export project files (`.smartcut.json`, PROJECT_FORMAT.md).
- Materials, stock and remnant inventory, with filters and scrapping.
- Parts: edit one at a time or paste CSV in bulk. A bulk paste is saved
  completely or not at all. Parts can have shapes (see below).
- Solver settings and optimization in the background, with progress and
  cancel. Results come back as ranked alternatives.
- Result cards, a cutting-pattern viewer (pinch zoom, pan, double-tap),
  tables, approval or withdrawal, and confirming production. Confirming
  production deducts stock, books remnants and records damaged or rejected
  parts in one database transaction.
- XLSX and DOCX export, saved through "Save as…" (Storage Access Framework)
  or shared. Printing goes through the Android print service. Export and
  print need a valid license (`LicenseManager.REQUIRES_LICENSE`).
- Settings: display length unit (mm, cm, m, in; data is stored and reported
  in mm) and license activation. To activate, paste the token, pick a QR
  image, or take a photo with the system camera app (no CAMERA permission).
  Database backup and restore.

## Part shapes, CNC and mitres

Ported from the desktop engine (`desktop/src/core/shapes.ts` and the solvers
that use it); the shared `shapes.json` fixtures give the same results on both.

- Sheet parts (2D) can be a rectangle, triangle, trapezoid, parallelogram,
  circle, ellipse, regular polygon, arch, L-shape or a custom outline. The part
  dialog has a shape picker with the parameter fields and presets of the
  desktop editor (right triangle, isosceles, centred top edge, semicircle,
  "Set size from points"), a custom outline typed as "x, y" lines, and a
  small preview. Paste CSV accepts two optional columns: shape and shape
  parameters (for example `trapezoid,top=600;offset=300`, in mm).
- Saw and glass cutting cut a shaped part from its rectangular blank. Two
  triangles or trapezoids can share one blank. Reports count the extra
  shaping cuts.
- Optimize → method "CNC contour (router, laser, waterjet)" nests the true
  outlines (any angle in 90° steps, no guillotine rule). For CNC the kerf
  field is the tool width / spacing and the guillotine switch is hidden.
- Bar parts (1D) can have mitred ends (presets: square, 45°/45° frame,
  45°/square, parallel 45°, or any left/right angle from 15° to 165°).
  Mitred bars need the material's profile height (Materials → material →
  "Profile height"). Neighbouring mitres share a cut, and a part can be
  turned over.
- The viewer draws outlines as polygons with the blank dashed, and mitred
  bars as quadrilaterals. In edit mode, Rotate turns a part by 90°,
  "Turn 180°" (shaped sheet parts) and "Turn over" (mitred bars) are extra
  buttons, and the parts of a shared blank move together. Reports have a
  Shape column. Utilisation uses the net part area or length.
- DXF import of outlines is desktop-only (`desktop/src/core/dxf.ts` is not
  ported). On Android, type the outline points or import a project file made
  on the desktop.

### Database schema v2

Version 2 adds `materials.profile_height` and `parts.shape_json` (JSON of the
shape, NULL for rectangles). New databases get them from `shared/schema.sql`.
An existing v1 database is upgraded when it is opened (`Schema.upgrade`, from
`DbHelper.onUpgrade` and `onOpen`): each column is added with `ALTER TABLE`
only if it is missing, and `meta.schema_version` is set to 2. Backups from v1
and v2 can be restored. Project files keep format version 1: `shape` and
`profileHeight` are optional fields, and files without them still load.

## Look and feel

The UI follows the desktop app's "Modern (blue)" theme:
- a navy background with white rounded cards;
- the SmartCut header with a current-project chip;
- pill tabs: Projects · Optimize · Materials · Parts · Results · Remnants · Settings;
- blue primary and green success buttons;
- the desktop part colour palette in the cutting diagrams.

Screens are built in code through `Ui.java`. `BaseFragment` puts any loose texts and buttons on a page into a white card, so new screens get the look without extra work.

## Demo data for screenshots

`SeedDemoDb` (a JVM test, skipped by default) writes an optimized demo project for screenshots on a device:

```
set SMARTCUT_SEED_DB=C:\temp\seed\smartcut.db
gradlew testDebugUnitTest --tests com.smartcut.data.SeedDemoDb
adb push C:\temp\seed\smartcut.db /data/local/tmp/
adb shell run-as com.smartcut.app cp /data/local/tmp/smartcut.db databases/smartcut.db
```

## Known limitations

- The UI is in English only. The language selector offers only English.
- Decimal places are fixed per display unit (mm 1, cm 2, m 4, in 3), which
  matches the 0.1 mm precision. Company name (Settings) and the defaults for
  new projects (Optimize → "Make default for new projects") are editable.
- Manual layout editing (Viewer → Edit layout) works by tapping a part and
  then using Rotate, the arrow buttons (by a step) or Move to…. Parts are not
  dragged by finger, because dragging is used for panning. On bars, ← → change
  the order. The edit is saved as a new alternative only if it is valid.
- The camera QR scan saves a full-size photo (EXTRA_OUTPUT). If a QR code
  still does not decode, pick an image or paste the token.
- The solver time limit is a wall-clock limit. On slow devices, a large job
  may find fewer alternatives within the limit than on the desktop app.
- Hit testing in the viewer uses the part's bounding box, so tapping inside
  the box but outside a triangle still selects that triangle.
- UI testing so far is a manual smoke test on an API 34 emulator: launch,
  navigation, and material creation. The full optimize, export and print
  flows were not exercised on a device. The engine, repository, license
  and writers are covered by JVM unit tests.
