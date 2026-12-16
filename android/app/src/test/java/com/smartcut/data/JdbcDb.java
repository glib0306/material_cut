package com.smartcut.data;

import com.smartcut.core.Fixtures;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/** {@link Db} over sqlite-jdbc, so the repository runs in plain JVM unit tests with the real schema. */
public final class JdbcDb implements Db {
    private final Connection c;
    private boolean success;

    public JdbcDb(File file) throws SQLException {
        c = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
        try (Statement s = c.createStatement()) {
            s.execute("PRAGMA foreign_keys = ON");
        }
    }

    /** Opens a fresh temporary database with shared/schema.sql applied verbatim. */
    public static JdbcDb createTemp() throws Exception {
        File f = File.createTempFile("smartcut-test-", ".db");
        f.deleteOnExit();
        JdbcDb db = new JdbcDb(f);
        Schema.create(db, Fixtures.read("schema.sql"));
        return db;
    }

    private void bind(PreparedStatement ps, Object[] args) throws SQLException {
        for (int i = 0; i < args.length; i++) {
            Object a = args[i];
            if (a instanceof Boolean) a = ((Boolean) a) ? 1 : 0;
            ps.setObject(i + 1, a);
        }
    }

    @Override
    public int update(String sql, Object... args) {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, args);
            ps.execute();
            return ps.getUpdateCount() < 0 ? 0 : ps.getUpdateCount();
        } catch (SQLException e) {
            throw new RuntimeException(e.getMessage() + " in " + sql, e);
        }
    }

    @Override
    public List<Row> query(String sql, Object... args) {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, args);
            List<Row> out = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                ResultSetMetaData md = rs.getMetaData();
                while (rs.next()) {
                    Row r = new Row();
                    for (int i = 1; i <= md.getColumnCount(); i++) {
                        Object v = rs.getObject(i);
                        if (v instanceof Integer) v = ((Integer) v).longValue();
                        r.put(md.getColumnLabel(i), v);
                    }
                    out.add(r);
                }
            }
            return out;
        } catch (SQLException e) {
            throw new RuntimeException(e.getMessage() + " in " + sql, e);
        }
    }

    @Override
    public void beginTransaction() {
        try {
            c.setAutoCommit(false);
            success = false;
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public void setTransactionSuccessful() {
        success = true;
    }

    @Override
    public void endTransaction() {
        try {
            if (success) c.commit();
            else c.rollback();
            c.setAutoCommit(true);
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }
}
