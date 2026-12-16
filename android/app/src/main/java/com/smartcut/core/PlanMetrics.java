package com.smartcut.core;

/** Plan metrics. Identity: consumed = finished + reusableRemnant + scrap + processLoss. */
public final class PlanMetrics {
    public int stockPiecesUsed;
    /** Total consumed stock length (1D, mm) or area (2D, mm^2). NaN when kinds are mixed. */
    public double consumed;
    public double finished;
    public double reusableRemnant;
    public double scrap;
    public double processLoss;
    public double utilization;
    public double wastePercent;
    public int cutCount;
    public boolean cutCountEstimated;
    public int distinctPatterns;
    /** cutCount + setupWeight x distinctPatterns. */
    public double operations;
    public int partsRequired;
    public int partsProduced;
    /** null when any used stock piece has an unknown price. */
    public Double materialCost;
    public Double cutCost;
    public Double totalCost;
    public String currency;
    public String costNote = "";
}
