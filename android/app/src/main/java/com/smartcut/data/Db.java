package com.smartcut.data;

import java.util.List;

/** Minimal SQL access used by {@link Repository}; implemented over android.database.sqlite and (in tests) JDBC. */
public interface Db {
    /** Executes a statement and returns the number of changed rows (0 for DDL). Args: null, Number, Boolean, String. */
    int update(String sql, Object... args);

    List<Row> query(String sql, Object... args);

    void beginTransaction();

    void setTransactionSuccessful();

    void endTransaction();
}
