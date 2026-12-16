-- SmartCut local database, schema version 2 (v2 added materials.profile_height and parts.shape_json).
-- Used unchanged by the desktop client (sql.js) and the Android client (android.database.sqlite).
-- Dimensions in millimetres (REAL, 0.1 mm precision), counts are INTEGER, money is REAL with a currency code.
-- Timestamps are ISO-8601 UTC strings.

PRAGMA foreign_keys = ON;

CREATE TABLE IF NOT EXISTS meta (
  key   TEXT PRIMARY KEY,
  value TEXT NOT NULL
);
-- meta keys: schema_version ('2'), app_settings (JSON), license_token (text)

CREATE TABLE IF NOT EXISTS materials (
  id          TEXT PRIMARY KEY,
  name        TEXT NOT NULL,
  kind        TEXT NOT NULL CHECK (kind IN ('1d','2d')),
  thickness   REAL,
  has_grain   INTEGER NOT NULL DEFAULT 0,
  note        TEXT,
  profile_height REAL,  -- 1D: height across which mitre cuts run (mm); NULL = not set
  created_at  TEXT NOT NULL,
  updated_at  TEXT NOT NULL
);

-- Stock inventory: new bars/sheets available for cutting.
CREATE TABLE IF NOT EXISTS stock (
  id          TEXT PRIMARY KEY,
  material_id TEXT NOT NULL REFERENCES materials(id) ON DELETE RESTRICT,
  kind        TEXT NOT NULL CHECK (kind IN ('1d','2d')),
  label       TEXT,
  length      REAL NOT NULL CHECK (length > 0),
  width       REAL,
  quantity    INTEGER NOT NULL CHECK (quantity >= 0),
  unit_price  REAL CHECK (unit_price IS NULL OR unit_price >= 0),
  currency    TEXT,
  note        TEXT,
  updated_at  TEXT NOT NULL
);

-- Reusable off-cuts produced by confirmed jobs (FR-17).
CREATE TABLE IF NOT EXISTS remnants (
  id                 TEXT PRIMARY KEY,
  material_id        TEXT NOT NULL REFERENCES materials(id) ON DELETE RESTRICT,
  kind               TEXT NOT NULL CHECK (kind IN ('1d','2d')),
  length             REAL NOT NULL CHECK (length > 0),
  width              REAL,
  quantity           INTEGER NOT NULL CHECK (quantity >= 0),
  status             TEXT NOT NULL CHECK (status IN ('available','used','scrapped')),
  source_stock_id    TEXT,
  source_solution_id TEXT,
  note               TEXT,
  created_at         TEXT NOT NULL,
  updated_at         TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS projects (
  id            TEXT PRIMARY KEY,
  code          TEXT NOT NULL UNIQUE,
  name          TEXT NOT NULL,
  customer      TEXT,
  status        TEXT NOT NULL CHECK (status IN ('draft','approved','in_production','completed','archived')),
  revision      INTEGER NOT NULL DEFAULT 1,
  settings_json TEXT NOT NULL,
  note          TEXT,
  created_at    TEXT NOT NULL,
  updated_at    TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS parts (
  id           TEXT PRIMARY KEY,
  project_id   TEXT NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
  code         TEXT NOT NULL,
  name         TEXT NOT NULL,
  material_id  TEXT NOT NULL REFERENCES materials(id) ON DELETE RESTRICT,
  kind         TEXT NOT NULL CHECK (kind IN ('1d','2d')),
  length       REAL NOT NULL CHECK (length > 0),
  width        REAL,
  quantity     INTEGER NOT NULL CHECK (quantity > 0),
  rotation     TEXT NOT NULL DEFAULT 'allowed' CHECK (rotation IN ('allowed','fixed')),
  follow_grain INTEGER NOT NULL DEFAULT 0,
  note         TEXT,
  shape_json   TEXT,  -- outline or mitre ends (PROJECT_FORMAT.md "Part shapes"); NULL = rectangle / square ends
  sort         INTEGER NOT NULL DEFAULT 0,
  UNIQUE (project_id, code)
);

-- One stored alternative (FR-14). plans_json is authoritative; patterns/placements are a queryable copy.
CREATE TABLE IF NOT EXISTS solutions (
  id                  TEXT PRIMARY KEY,
  project_id          TEXT NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
  input_revision      INTEGER NOT NULL,
  objective           TEXT NOT NULL,
  label               TEXT NOT NULL,
  status              TEXT NOT NULL CHECK (status IN ('complete','incomplete')),
  approval            TEXT NOT NULL CHECK (approval IN ('candidate','approved','produced','superseded')),
  metrics_json        TEXT NOT NULL,
  plans_json          TEXT NOT NULL,
  input_snapshot_json TEXT NOT NULL,
  settings_json       TEXT NOT NULL,
  solver_version      TEXT NOT NULL,
  notes_json          TEXT,
  manual_edit         INTEGER NOT NULL DEFAULT 0,
  created_at          TEXT NOT NULL,
  approved_at         TEXT,
  produced_at         TEXT
);

CREATE TABLE IF NOT EXISTS patterns (
  id           TEXT PRIMARY KEY,
  solution_id  TEXT NOT NULL REFERENCES solutions(id) ON DELETE CASCADE,
  material_id  TEXT NOT NULL,
  seq          INTEGER NOT NULL,
  stock_id     TEXT NOT NULL,
  repeat_count INTEGER NOT NULL CHECK (repeat_count >= 1),
  cut_count    INTEGER NOT NULL,
  utilization  REAL NOT NULL
);

CREATE TABLE IF NOT EXISTS placements (
  pattern_id TEXT NOT NULL REFERENCES patterns(id) ON DELETE CASCADE,
  seq        INTEGER NOT NULL,
  part_id    TEXT NOT NULL,
  x          REAL NOT NULL,
  y          REAL NOT NULL,
  len        REAL NOT NULL,
  wid        REAL NOT NULL,
  rotated    INTEGER NOT NULL,
  PRIMARY KEY (pattern_id, seq)
);

-- Production and audit trail (FR-17, FR-19, AT-08).
CREATE TABLE IF NOT EXISTS production_events (
  id          TEXT PRIMARY KEY,
  solution_id TEXT REFERENCES solutions(id) ON DELETE SET NULL,
  project_id  TEXT,
  action      TEXT NOT NULL,
  quantity    INTEGER,
  detail_json TEXT,
  created_at  TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS stock_movements (
  id          TEXT PRIMARY KEY,
  event_id    TEXT NOT NULL REFERENCES production_events(id) ON DELETE CASCADE,
  item_type   TEXT NOT NULL CHECK (item_type IN ('stock','remnant')),
  item_id     TEXT NOT NULL,
  delta       INTEGER NOT NULL,
  reason      TEXT NOT NULL,
  created_at  TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS ix_parts_project ON parts(project_id);
CREATE INDEX IF NOT EXISTS ix_solutions_project ON solutions(project_id);
CREATE INDEX IF NOT EXISTS ix_patterns_solution ON patterns(solution_id);
CREATE INDEX IF NOT EXISTS ix_remnants_material ON remnants(material_id, status);
CREATE INDEX IF NOT EXISTS ix_stock_material ON stock(material_id);
