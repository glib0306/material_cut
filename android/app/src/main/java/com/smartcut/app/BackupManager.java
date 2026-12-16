package com.smartcut.app;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Backup = copy of the database file to a user-chosen document; restore validates, then atomically replaces it. */
public final class BackupManager {
    private BackupManager() {}

    public static void backup(Context c, Uri target) throws IOException {
        SmartCutApp app = SmartCutApp.of(c);
        File db = c.getDatabasePath(DbHelper.NAME);
        synchronized (app) {
            app.closeDb(); // flush and release the file so the copy is consistent
            try (InputStream in = new FileInputStream(db); OutputStream out = c.getContentResolver().openOutputStream(target, "w")) {
                if (out == null) throw new IOException("Cannot open the chosen location.");
                Exporter.copy(in, out);
            } finally {
                app.openDb();
            }
        }
    }

    /** Restores from a document. The current database is kept unless the file is a valid SmartCut database. */
    public static void restore(Context c, Uri source) throws IOException {
        SmartCutApp app = SmartCutApp.of(c);
        File db = c.getDatabasePath(DbHelper.NAME);
        File tmp = new File(db.getParentFile(), DbHelper.NAME + ".restore.tmp");
        try (InputStream in = c.getContentResolver().openInputStream(source); OutputStream out = new FileOutputStream(tmp)) {
            if (in == null) throw new IOException("Cannot read the chosen file.");
            Exporter.copy(in, out);
        }
        try {
            validate(tmp);
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw e;
        }
        synchronized (app) {
            app.closeDb();
            try {
                for (String suffix : new String[]{"-journal", "-wal", "-shm"}) {
                    File f = new File(db.getPath() + suffix);
                    if (f.exists() && !f.delete()) throw new IOException("Cannot remove " + f.getName());
                }
                if (!tmp.renameTo(db)) throw new IOException("Could not replace the database file.");
            } finally {
                app.openDb();
            }
        }
    }

    static void validate(File f) throws IOException {
        byte[] head = new byte[16];
        try (InputStream in = new FileInputStream(f)) {
            if (in.read(head) != 16 || !new String(head, 0, 15, "US-ASCII").equals("SQLite format 3"))
                throw new IOException("This file is not a SQLite database.");
        }
        SQLiteDatabase db = null;
        try {
            db = SQLiteDatabase.openDatabase(f.getPath(), null, SQLiteDatabase.OPEN_READONLY);
            Cursor cur = db.rawQuery("SELECT value FROM meta WHERE key = 'schema_version'", null);
            try {
                if (!cur.moveToFirst() || !("1".equals(cur.getString(0)) || "2".equals(cur.getString(0))))
                    throw new IOException("This database is not a SmartCut backup (schema_version 1 or 2 missing).");
            } finally {
                cur.close();
            }
            for (String t : new String[]{"materials", "stock", "remnants", "projects", "parts", "solutions"}) {
                Cursor x = db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name=?", new String[]{t});
                try {
                    if (!x.moveToFirst()) throw new IOException("Backup is missing table " + t + ".");
                } finally {
                    x.close();
                }
            }
        } catch (android.database.sqlite.SQLiteException e) {
            throw new IOException("The backup cannot be opened: " + e.getMessage());
        } finally {
            if (db != null) db.close();
        }
    }
}
