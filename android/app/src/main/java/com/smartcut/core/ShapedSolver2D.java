package com.smartcut.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Shaped parts with straight-cut methods (saw, glass, shear) and the CNC contour count (port of shaped2d.ts).
 *
 * A saw or a glass cutter only makes straight cuts, so a shaped part is first cut out as its rectangular blank
 * (its bounding box), then trimmed to shape. Two identical triangles or trapezoids are cut head-to-tail from one
 * blank (the second turned 180°), sharing the slanted cut. The rectangle packer (Solver2D) lays out the blanks;
 * this class turns blanks back into real parts with their turn angle.
 */
public final class ShapedSolver2D implements Engine.CandidateSource {

    static final class Synth {
        final PartDemand part;
        final Shapes.PairPlan pair;

        Synth(PartDemand part, Shapes.PairPlan pair) {
            this.part = part;
            this.pair = pair;
        }
    }

    static final class SynthResult {
        final List<PartDemand> list = new ArrayList<>();
        final Map<String, Synth> map = new HashMap<>();
        boolean paired;
    }

    private static double ceil1(double v) {
        return Math.ceil(v * 10 - 1e-7) / 10;
    }

    /** Blank (and optionally pair) stand-ins for the shaped parts; rectangles stay as they are. */
    static SynthResult synthParts(List<PartDemand> parts, double gap, boolean pairing) {
        SynthResult r = new SynthResult();
        for (PartDemand p : parts) {
            if (Shapes.isRectShape(p.shape)) {
                r.list.add(p);
                continue;
            }
            Shapes.PairPlan pp = pairing && p.quantity >= 2 ? Shapes.pairPlan(Shapes.shapeOf(p), p.length, Validate.w(p.width), gap) : null;
            int pairs = pp != null ? (int) Math.floor(p.quantity / 2) : 0;
            if (pp != null && pairs > 0) {
                r.paired = true;
                double len = ceil1(pp.length);
                Shapes.PairPlan fixed = new Shapes.PairPlan();
                fixed.length = len;
                fixed.width = pp.width;
                fixed.diagonal = pp.diagonal;
                fixed.aAngle = pp.aAngle;
                fixed.bAngle = pp.bAngle;
                fixed.ax = pp.ax > 0 ? Units.roundMm(len - p.length) : pp.ax;
                fixed.bx = pp.bx > 0 ? Units.roundMm(len - p.length) : pp.bx;
                String id = "pair:" + p.id;
                PartDemand d = p.copy();
                d.id = id;
                d.shape = null;
                d.length = len;
                d.quantity = pairs;
                r.list.add(d);
                r.map.put(id, new Synth(p, fixed));
            }
            double single = p.quantity - 2 * pairs;
            if (single > 0) {
                String id = "blank:" + p.id;
                PartDemand d = p.copy();
                d.id = id;
                d.shape = null;
                d.quantity = single;
                r.list.add(d);
                r.map.put(id, new Synth(p, null));
            }
        }
        return r;
    }

    private static int addAngle(int a, int b) {
        return (((a + b) % 360) + 360) % 360;
    }

    /** Replace blank stand-ins by the real parts (with angle and blank id) and add the shaping cuts. */
    static Pattern expandPattern(Pattern pt, Map<String, Synth> map) {
        boolean any = false;
        for (Placement pl : pt.placements) if (map.containsKey(pl.partId)) any = true;
        if (!any) return pt;
        List<Placement> placements = new ArrayList<>();
        int extraCuts = 0, n = 0;
        for (Placement pl : pt.placements) {
            Synth sy = map.get(pl.partId);
            if (sy == null) {
                placements.add(pl);
                continue;
            }
            PartDemand p = sy.part;
            double L = p.length, W = Validate.w(p.width);
            String blank = "B" + (++n);
            int shaping = Shapes.shapingCuts(Shapes.shapeOf(p), L, W);
            if (sy.pair == null) {
                Placement q = pl.copy();
                q.partId = p.id;
                q.angle = pl.rotated ? 90 : 0;
                q.blank = blank;
                placements.add(q);
                extraCuts += shaping;
                continue;
            }
            double[][] members = {{sy.pair.ax, sy.pair.aAngle}, {sy.pair.bx, sy.pair.bAngle}};
            for (double[] m : members) {
                Placement q;
                if (pl.rotated) {
                    q = new Placement(p.id, pl.x, Units.roundMm(pl.y + m[0]), W, L, true);
                    q.angle = addAngle((int) m[1], 90);
                } else {
                    q = new Placement(p.id, Units.roundMm(pl.x + m[0]), pl.y, L, W, false);
                    q.angle = (int) m[1];
                }
                q.blank = blank;
                placements.add(q);
            }
            extraCuts += 2 * shaping - 1; // the slanted cut between the two pieces is shared
        }
        Pattern out = pt.shallowCopy();
        out.placements = placements;
        out.cutCount = pt.cutCount + extraCuts;
        out.scrapByDifference = true;
        return out;
    }

    /** CNC: every part is one contour cut (plus the edge trim); there is no straight-cut sequence. */
    public static Pattern toContourPattern(Pattern pt, double trim) {
        Pattern out = pt.shallowCopy();
        out.cuts = new ArrayList<>();
        out.cutCount = pt.placements.size() + (trim > 0 ? 4 : 0);
        out.cutCountEstimated = false;
        return out;
    }

    private final String materialId;
    private final List<PartDemand> parts;
    private final List<StockItem> stock;
    private final SolverSettings settings;

    private static final class Gen {
        final Solver2D g;
        final Map<String, Synth> map;
        final String label;

        Gen(Solver2D g, Map<String, Synth> map, String label) {
            this.g = g;
            this.map = map;
            this.label = label;
        }
    }

    private final List<Gen> live = new ArrayList<>();
    private int k = 0;

    public ShapedSolver2D(String materialId, Material material, List<PartDemand> parts, List<StockItem> stock, SolverSettings s,
                          Units.Rng rng, long deadline) {
        this.materialId = materialId;
        this.parts = parts;
        this.stock = stock;
        this.settings = s;
        double gap = Validate.cutGap(s);
        SynthResult plain = synthParts(parts, gap, false);
        boolean shaped = Validate.hasShapes(parts);
        if (shaped) {
            SynthResult pairs = synthParts(parts, gap, true);
            if (pairs.paired)
                live.add(new Gen(new Solver2D(materialId, material, pairs.list, stock, s, rng, deadline), pairs.map, " · shapes paired"));
        }
        live.add(new Gen(new Solver2D(materialId, material, plain.list, stock, s, rng, deadline), plain.map, shaped ? " · shapes from blanks" : ""));
    }

    /** Re-express a plan of stand-ins in terms of the real parts. */
    private Plan expand(Plan plan, Map<String, Synth> map, String label) {
        SolverSettings s = settings;
        boolean cnc = SolverSettings.CNC.equals(s.cuttingMethod);
        if (map.isEmpty() && !cnc) return plan;
        List<Pattern> pats = new ArrayList<>();
        for (Pattern p : plan.patterns) {
            Pattern e = expandPattern(p, map);
            pats.add(cnc ? toContourPattern(e, s.trim) : e);
        }
        boolean shaped = Validate.hasShapes(parts);
        return Layout.buildPlan(Engine.KIND_2D, materialId, plan.algorithm + label, pats, parts, stock, s, shaped ? null : plan.stockLowerBound);
    }

    /** Takes candidates from the paired and the plain packer in turn. */
    @Override
    public Plan next() {
        while (!live.isEmpty()) {
            if (k >= live.size()) k = 0;
            Gen g = live.get(k);
            Plan p = g.g.next();
            if (p == null) {
                live.remove(k);
                continue;
            }
            k++;
            return expand(p, g.map, g.label);
        }
        return null;
    }
}
