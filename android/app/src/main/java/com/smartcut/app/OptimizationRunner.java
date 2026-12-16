package com.smartcut.app;

import com.smartcut.core.Engine;
import com.smartcut.core.OptimizeResult;
import com.smartcut.core.Optimizer;
import com.smartcut.core.Problem;
import com.smartcut.core.ProgressInfo;
import com.smartcut.data.Records.SolutionRec;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs the optimizer on the background executor (never on the UI thread), reports progress to an attached
 * listener on the UI thread, supports Cancel (the best validated plans found so far are kept) and stores the
 * alternatives in the database when the run ends.
 */
public final class OptimizationRunner {
    public interface Listener {
        void onProgress(ProgressInfo info);

        void onFinished(Outcome outcome);
    }

    public static final class Outcome {
        public String projectId;
        public OptimizeResult result;
        public List<SolutionRec> saved = new ArrayList<>();
        public String error;
    }

    private final SmartCutApp app;
    private final AtomicBoolean cancel = new AtomicBoolean(false);
    private volatile boolean running;
    private volatile ProgressInfo lastProgress;
    private volatile Outcome lastOutcome;
    private Listener listener;

    OptimizationRunner(SmartCutApp app) {
        this.app = app;
    }

    public boolean isRunning() {
        return running;
    }

    public ProgressInfo lastProgress() {
        return lastProgress;
    }

    /** The last finished run, delivered once to a newly attached listener if it missed it. */
    public Outcome takeOutcome() {
        Outcome o = lastOutcome;
        lastOutcome = null;
        return o;
    }

    public void setListener(Listener l) {
        listener = l;
    }

    public void cancel() {
        cancel.set(true);
    }

    /** Starts a run for an already validated problem. */
    public synchronized boolean start(final String projectId, final Problem problem) {
        if (running) return false;
        running = true;
        cancel.set(false);
        lastProgress = new ProgressInfo("Starting…", 0, 0, null);
        app.bg(() -> {
            final Outcome out = new Outcome();
            out.projectId = projectId;
            try {
                Optimizer.Options o = new Optimizer.Options();
                o.isCancelled = cancel::get;
                o.onProgress = new Engine.ProgressListener() {
                    @Override
                    public void onProgress(final ProgressInfo info) {
                        lastProgress = info;
                        app.ui(() -> {
                            if (listener != null) listener.onProgress(info);
                        });
                    }
                };
                OptimizeResult r = Optimizer.optimize(problem, o);
                out.result = r;
                if (!r.alternatives.isEmpty()) out.saved = app.repo().saveAlternatives(projectId, problem, r);
            } catch (RuntimeException e) {
                out.error = e.getMessage() != null ? e.getMessage() : e.toString();
            }
            app.ui(() -> {
                running = false;
                if (listener != null) listener.onFinished(out);
                else lastOutcome = out;
            });
        });
        return true;
    }
}
