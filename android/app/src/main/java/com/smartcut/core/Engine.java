package com.smartcut.core;

/** Engine constants and callback interfaces (no java.util.function: minSdk 21). */
public final class Engine {
    public static final String SOLVER_VERSION = "smartcut-core 1.0.0";
    public static final String KIND_1D = "1d";
    public static final String KIND_2D = "2d";

    private Engine() {}

    public interface ProgressListener {
        void onProgress(ProgressInfo info);
    }

    public interface CancelCheck {
        boolean isCancelled();
    }

    /** Lazily produces candidate plans; returns null when exhausted. */
    public interface CandidateSource {
        Plan next();
    }
}
