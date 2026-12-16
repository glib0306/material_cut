package com.smartcut.data;

import java.util.LinkedHashMap;

/** One result row; column name to value (null, Long, Double, String or byte[]). */
public final class Row extends LinkedHashMap<String, Object> {
    public String str(String k) {
        Object v = get(k);
        return v == null ? null : String.valueOf(v);
    }

    public Double dbl(String k) {
        Object v = get(k);
        if (v == null) return null;
        if (v instanceof Number) return ((Number) v).doubleValue();
        return Double.parseDouble(String.valueOf(v));
    }

    public double d(String k) {
        Double v = dbl(k);
        return v == null ? 0 : v;
    }

    public int i(String k) {
        Double v = dbl(k);
        return v == null ? 0 : (int) Math.round(v);
    }

    public boolean bool(String k) {
        return i(k) != 0;
    }
}
