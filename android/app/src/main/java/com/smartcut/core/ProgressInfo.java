package com.smartcut.core;

public final class ProgressInfo {
    public final String phase;
    public final double fraction;
    public final int candidates;
    /** Best utilization of a complete plan so far, or null. */
    public final Double bestUtilization;

    public ProgressInfo(String phase, double fraction, int candidates, Double bestUtilization) {
        this.phase = phase;
        this.fraction = fraction;
        this.candidates = candidates;
        this.bestUtilization = bestUtilization;
    }
}
