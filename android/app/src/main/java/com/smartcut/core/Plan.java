package com.smartcut.core;

import java.util.ArrayList;
import java.util.List;

public final class Plan {
    public String kind;
    public String materialId;
    public String algorithm;
    public List<Pattern> patterns = new ArrayList<>();
    public List<Shortage> shortages = new ArrayList<>();
    /** "complete" or "incomplete". */
    public String status;
    public PlanMetrics metrics;
    public Integer stockLowerBound;
    public boolean provenMinimumStock;
    public String signature;

    public Plan withAlgorithm(String algorithm) {
        Plan p = new Plan();
        p.kind = kind;
        p.materialId = materialId;
        p.algorithm = algorithm;
        p.patterns = patterns;
        p.shortages = shortages;
        p.status = status;
        p.metrics = metrics;
        p.stockLowerBound = stockLowerBound;
        p.provenMinimumStock = provenMinimumStock;
        p.signature = signature;
        return p;
    }

    public boolean isComplete() {
        return "complete".equals(status);
    }
}
