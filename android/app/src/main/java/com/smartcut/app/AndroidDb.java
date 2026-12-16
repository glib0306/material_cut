package com.smartcut.app;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;

import com.smartcut.data.Db;
import com.smartcut.data.Row;

import java.util.ArrayList;
import java.util.List;

/** {@link Db} over android.database.sqlite. */
final class AndroidDb implements Db {
    private final SQLiteDatabase db;

    AndroidDb(SQLiteDatabase db) {
        this.db = db;
    }

    private static void bind(SQLiteStatement st, Object[] args) {
        for (int i = 0; i < args.length; i++) {
            Object a = args[i];
            int k = i + 1;
            if (a == null) st.bindNull(k);
            else if (a instanceof Boolean) st.bindLong(k, ((Boolean) a) ? 1 : 0);
            else if (a instanceof Integer || a instanceof Long || a instanceof Short) st.bindLong(k, ((Number) a).longValue());
            else if (a instanceof Number) st.bindDouble(k, ((Number) a).doubleValue());
            else if (a instanceof byte[]) st.bindBlob(k, (byte[]) a);
            else st.bindString(k, String.valueOf(a));
        }
    }

    @Override
    public int update(String sql, Object... args) {
        SQLiteStatement st = db.compileStatement(sql);
        try {
            bind(st, args);
            String head = sql.trim().toUpperCase(java.util.Locale.US);
            if (head.startsWith("UPDATE") || head.startsWith("DELETE")) return st.executeUpdateDelete();
            if (head.startsWith("INSERT")) return st.executeInsert() >= 0 ? 1 : 0;
            st.execute();
            return 0;
        } finally {
            st.close();
        }
    }

    @Override
    public List<Row> query(String sql, Object... args) {
        String[] sargs = new String[args.length];
        for (int i = 0; i < args.length; i++) sargs[i] = args[i] == null ? null : String.valueOf(args[i]);
        Cursor c = db.rawQuery(sql, sargs);
        List<Row> out = new ArrayList<>();
        try {
            String[] names = c.getColumnNames();
            while (c.moveToNext()) {
                Row r = new Row();
                for (int i = 0; i < names.length; i++) {
                    switch (c.getType(i)) {
                        case Cursor.FIELD_TYPE_NULL: r.put(names[i], null); break;
                        case Cursor.FIELD_TYPE_INTEGER: r.put(names[i], c.getLong(i)); break;
                        case Cursor.FIELD_TYPE_FLOAT: r.put(names[i], c.getDouble(i)); break;
                        case Cursor.FIELD_TYPE_BLOB: r.put(names[i], c.getBlob(i)); break;
                        default: r.put(names[i], c.getString(i));
                    }
                }
                out.add(r);
            }
        } finally {
            c.close();
        }
        return out;
    }

    @Override
    public void beginTransaction() {
        db.beginTransaction();
    }

    @Override
    public void setTransactionSuccessful() {
        db.setTransactionSuccessful();
    }

    @Override
    public void endTransaction() {
        db.endTransaction();
    }
}
