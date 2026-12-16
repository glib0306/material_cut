package com.smartcut.core;

/** Solver settings. Defaults match the desktop engine (DEFAULT_SETTINGS in types.ts). */
public final class SolverSettings {
    public static final String SAW = "saw";
    public static final String GLASS = "glass";
    public static final String SHEAR = "shear";
    /** Router, laser, waterjet: cuts any outline (true-shape nesting). */
    public static final String CNC = "cnc";

    /** Saw blade width, mm. Used when cuttingMethod is saw (and shear). */
    public double kerf = 3;
    /** Glass scoring/breaking allowance, mm. Used when cuttingMethod is glass. */
    public double scoringAllowance = 0;
    /** Edge trim removed from every side (2D) or each end (1D), mm. */
    public double trim = 0;
    /** Smallest offcut kept as reusable remnant: 1D minimum length, 2D minimum short side, mm. */
    public double minRemnant = 100;
    public boolean allowRotation = true;
    public String cuttingMethod = SAW;
    /** Restrict 2D layouts to edge-to-edge cuts. Forced on for glass. */
    public boolean guillotine = false;
    public double timeLimitMs = 5000;
    public double setupWeight = 5;
    public double balancedMaterialWeight = 0.6;
    public double balancedOperationsWeight = 0.4;
    /** Optional cost of one cut. null = unknown. */
    public Double costPerCut = null;
    public boolean preferRemnants = true;
    /** Seed for the randomised search; null means the default 12345. */
    public Double seed = 12345.0;

    public SolverSettings copy() {
        SolverSettings s = new SolverSettings();
        s.kerf = kerf;
        s.scoringAllowance = scoringAllowance;
        s.trim = trim;
        s.minRemnant = minRemnant;
        s.allowRotation = allowRotation;
        s.cuttingMethod = cuttingMethod;
        s.guillotine = guillotine;
        s.timeLimitMs = timeLimitMs;
        s.setupWeight = setupWeight;
        s.balancedMaterialWeight = balancedMaterialWeight;
        s.balancedOperationsWeight = balancedOperationsWeight;
        s.costPerCut = costPerCut;
        s.preferRemnants = preferRemnants;
        s.seed = seed;
        return s;
    }

    /** True when 2D layouts must be guillotine (user choice or glass; never for CNC contour cutting). */
    public boolean guillotineRequired() {
        return (guillotine && !CNC.equals(cuttingMethod)) || GLASS.equals(cuttingMethod);
    }
}
