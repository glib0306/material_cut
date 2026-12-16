package com.smartcut.core;

import java.util.ArrayList;
import java.util.List;

/** One alternative: a plan per material, combined. */
public final class Solution {
    /** "min-waste", "min-operations" or "balanced". */
    public String objective;
    public String label;
    public String description;
    public List<Plan> plans = new ArrayList<>();
    public String status;
    public PlanMetrics metrics;
    public String signature;
}
