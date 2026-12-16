package com.smartcut.core;

import java.util.Locale;

/** Canonical unit handling: millimetres stored with a fixed precision of 0.1 mm (units.ts). */
public final class Units {
    public static final int SCALE = 10; // 1 internal integer unit = 0.1 mm
    public static final double EPS_LEN = 1e-6;
    public static final double EPS_AREA = 1e-3;

    public static final String[] LENGTH_UNITS = {"mm", "cm", "m", "in"};

    private Units() {}

    /** JavaScript Math.round semantics (half rounds towards +infinity). */
    public static double jsRound(double v) {
        return Math.floor(v + 0.5);
    }

    public static double roundMm(double v) {
        return jsRound(v * SCALE) / SCALE;
    }

    public static int toInt(double v) {
        return (int) jsRound(v * SCALE);
    }

    public static double fromInt(double v) {
        return v / SCALE;
    }

    public static double lengthFactor(String unit) {
        if ("cm".equals(unit)) return 10;
        if ("m".equals(unit)) return 1000;
        if ("in".equals(unit)) return 25.4;
        return 1;
    }

    /** Convert a value entered in {@code unit} to canonical mm, rounded to 0.1 mm. */
    public static double lengthToMm(double v, String unit) {
        return roundMm(v * lengthFactor(unit));
    }

    public static double mmToLength(double mm, String unit) {
        return mm / lengthFactor(unit);
    }

    /** Number formatting like JavaScript String(n) for the values used here (integers without ".0"). */
    public static String num(double v) {
        if (Double.isNaN(v)) return "NaN";
        if (v == Math.rint(v) && Math.abs(v) < 1e15) return Long.toString((long) v);
        String s = Double.toString(v);
        if (s.contains("E")) return s;
        return s;
    }

    /** Fixed decimals with thousands separators, like formatNumber in units.ts. */
    public static String formatNumber(double v, int decimals) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return "–";
        String s = String.format(Locale.US, "%,." + decimals + "f", v);
        return s;
    }

    /** Small deterministic PRNG (mulberry32), identical to makeRng in units.ts. */
    public static final class Rng {
        private int a;

        public Rng(double seed) {
            // seed >>> 0 in JavaScript: ToUint32
            long s = (long) seed;
            this.a = (int) (s & 0xffffffffL);
        }

        public double next() {
            a = a + 0x6d2b79f5;
            int t = a;
            t = (t ^ (t >>> 15)) * (t | 1);
            t ^= t + (t ^ (t >>> 7)) * (t | 61);
            return ((t ^ (t >>> 14)) & 0xffffffffL) / 4294967296.0;
        }
    }

    public static String join(Iterable<?> items, String sep) {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (Object o : items) {
            if (!first) sb.append(sep);
            sb.append(o);
            first = false;
        }
        return sb.toString();
    }
}
