package com.smartcut.core;

import java.util.ArrayList;
import java.util.List;

public final class OptimizeResult {
    public List<Solution> alternatives = new ArrayList<>();
    public List<InputIssue> issues = new ArrayList<>();
    /** Explanations, e.g. why fewer than three alternatives were produced. */
    public List<String> notes = new ArrayList<>();
    public int candidatesEvaluated;
    public long elapsedMs;
    public boolean cancelled;
    public boolean timedOut;
    public String solverVersion = Engine.SOLVER_VERSION;

    public boolean hasErrors() {
        for (InputIssue i : issues) if (i.isError()) return true;
        return false;
    }
}
