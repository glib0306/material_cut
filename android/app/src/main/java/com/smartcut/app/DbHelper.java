package com.smartcut.app;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.smartcut.data.Schema;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Opens smartcut.db; creates it from the verbatim shared schema (assets/schema.sql) and upgrades v1 databases to v2. */
final class DbHelper extends SQLiteOpenHelper {
    static final String NAME = "smartcut.db";
    private final Context context;

    DbHelper(Context context) {
        super(context, NAME, null, Schema.VERSION);
        this.context = context.getApplicationContext();
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        Schema.create(new AndroidDb(db), readSchema(context));
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // v1 -> v2: materials.profile_height and parts.shape_json (NULL = old behaviour).
        Schema.upgrade(new AndroidDb(db));
    }

    @Override
    public void onOpen(SQLiteDatabase db) {
        // A restored backup may carry an older schema under the current user_version; the upgrade is idempotent.
        if (!db.isReadOnly()) Schema.upgrade(new AndroidDb(db));
    }

    static String readSchema(Context c) {
        try (InputStream in = c.getAssets().open("schema.sql")) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), "UTF-8");
        } catch (IOException e) {
            throw new IllegalStateException("schema.sql missing from assets", e);
        }
    }
}
