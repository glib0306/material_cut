package com.smartcut.core;

import java.util.ArrayList;
import java.util.List;

/** A cutting pattern applied to {@code repeat} identical stock pieces. */
public final class Pattern {
    public String stockId;
    public double stockLength;
    public double stockWidth;
    public int repeat = 1;
    public List<Placement> placements = new ArrayList<>();
    public List<Remnant> remnants = new ArrayList<>();
    /** Cut sequence. Empty when the method cannot give a physical sequence (non-guillotine 2D). */
    public List<Cut> cuts = new ArrayList<>();
    /** Number of cuts for ONE piece of stock with this pattern. */
    public int cutCount;
    /** true when cutCount is an estimate (non-guillotine 2D). */
    public boolean cutCountEstimated;
    /** Shaped parts: scrap = consumed - finished - remnants - process loss (offcuts are not rectangles). */
    public boolean scrapByDifference;

    /** Shallow copy (lists shared), like the object spread in the TypeScript engine. */
    public Pattern shallowCopy() {
        Pattern p = new Pattern();
        p.stockId = stockId;
        p.stockLength = stockLength;
        p.stockWidth = stockWidth;
        p.repeat = repeat;
        p.placements = placements;
        p.remnants = remnants;
        p.cuts = cuts;
        p.cutCount = cutCount;
        p.cutCountEstimated = cutCountEstimated;
        p.scrapByDifference = scrapByDifference;
        return p;
    }
}
