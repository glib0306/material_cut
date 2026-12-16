package com.smartcut.app;

import com.smartcut.core.Units;

/** Display-unit formatting. Storage and reports stay in mm; the UI shows and accepts the chosen unit. */
public final class Fmt {
    public final String unit;

    public Fmt(String unit) {
        this.unit = unit == null ? "mm" : unit;
    }

    public static Fmt current() {
        return new Fmt(SmartCutApp.get().settings().lengthUnit);
    }

    private int decimals() {
        switch (unit) {
            case "cm": return 2;
            case "m": return 4;
            case "in": return 3;
            default: return 1;
        }
    }

    /** Value in the display unit, trimmed of trailing zeros, without the unit. */
    public String num(double mm) {
        double v = Units.mmToLength(mm, unit);
        String s = String.format(java.util.Locale.US, "%." + decimals() + "f", v);
        if (s.contains(".")) s = s.replaceAll("0+$", "").replaceAll("\\.$", "");
        return s;
    }

    public String len(double mm) {
        return num(mm) + " " + unit;
    }

    public String dims(double l, Double w) {
        return w == null ? len(l) : num(l) + " × " + num(w) + " " + unit;
    }

    /** Converts a value typed in the display unit to mm (0.1 mm precision). */
    public double toMm(double v) {
        return Units.lengthToMm(v, unit);
    }

    public Double toMm(Double v) {
        return v == null ? null : toMm(v.doubleValue());
    }

    public static String pct(double v) {
        return Double.isNaN(v) ? "–" : Units.formatNumber(v, 1) + " %";
    }

    public static String area(double mm2) {
        return Double.isNaN(mm2) ? "–" : Units.formatNumber(mm2 / 1e6, 3) + " m²";
    }
}
