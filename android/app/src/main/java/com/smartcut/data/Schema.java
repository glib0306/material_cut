package com.smartcut.data;

import java.util.ArrayList;
import java.util.List;

/** Splits shared/schema.sql (used verbatim) into executable statements. */
public final class Schema {
    /** v2 added materials.profile_height and parts.shape_json (part shapes, mitre ends). */
    public static final int VERSION = 2;

    private Schema() {}

    public static List<String> statements(String sql) {
        StringBuilder clean = new StringBuilder();
        for (String line : sql.split("\r?\n")) {
            int c = line.indexOf("--");
            clean.append(c >= 0 ? line.substring(0, c) : line).append('\n');
        }
        List<String> out = new ArrayList<>();
        for (String s : clean.toString().split(";")) {
            String t = s.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    /** Creates all tables on an empty database and records the schema version. PRAGMA lines are skipped
     *  (foreign keys are enabled per connection by the caller). */
    public static void create(Db db, String sql) {
        for (String st : statements(sql)) {
            if (st.toUpperCase(java.util.Locale.US).startsWith("PRAGMA")) continue;
            db.update(st);
        }
        db.update("INSERT OR REPLACE INTO meta(key, value) VALUES ('schema_version', ?)", String.valueOf(VERSION));
    }

    /**
     * Brings an older database up to {@link #VERSION} (like migrate() in desktop db.ts): v1 -> v2 adds the new
     * columns (NULL = old behaviour) only if they are missing, then records the schema version. Safe to run twice.
     */
    public static void upgrade(Db db) {
        addColumn(db, "materials", "profile_height", "REAL");
        addColumn(db, "parts", "shape_json", "TEXT");
        List<Row> v = db.query("SELECT value FROM meta WHERE key = 'schema_version'");
        int cur = 0;
        try {
            cur = v.isEmpty() ? 0 : Integer.parseInt(v.get(0).str("value").trim());
        } catch (RuntimeException e) {
            cur = 0;
        }
        if (cur < VERSION) db.update("INSERT OR REPLACE INTO meta(key, value) VALUES ('schema_version', ?)", String.valueOf(VERSION));
    }

    static void addColumn(Db db, String table, String column, String type) {
        for (Row r : db.query("PRAGMA table_info(" + table + ")")) if (column.equals(r.str("name"))) return;
        db.update("ALTER TABLE " + table + " ADD COLUMN " + column + " " + type);
    }
}
