package com.smartcut.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 1D cutting with mitred ends (frames, profiles, handrails); port of miter1d.ts.
 *
 * A mitred part is a trapezoid or parallelogram in the bar's height plane: the top and bottom edges have
 * different start and end points (see Shapes.miterGeometry). Parts are packed along the bar so that every
 * cut's kerf misses the neighbouring part. When the facing ends of two neighbours are parallel the two parts
 * share one cut, which is why turning a part over ("flip", allowed when the part may rotate) saves material:
 * 45°/45° frame pieces alternate long-top / long-bottom and nest with a single cut between them.
 */
public final class MiterSolver1D implements Engine.CandidateSource {

    public static final class MiterItem {
        public final PartDemand part;
        public final boolean flip;

        public MiterItem(PartDemand part, boolean flip) {
            this.part = part;
            this.flip = flip;
        }
    }

    static final class BarEnd {
        double topEnd, botEnd; // absolute positions of the last part's right end
        double rightAngle, dR;

        BarEnd(double topEnd, double botEnd, double rightAngle, double dR) {
            this.topEnd = topEnd;
            this.botEnd = botEnd;
            this.rightAngle = rightAngle;
            this.dR = dR;
        }
    }

    private static final double EPS = 1e-6;

    private static double ceil1(double v) {
        return Math.ceil(v * 10 - 1e-6) / 10;
    }

    /** Separation along the bar needed on each edge between a part ending at prev and the next part. */
    public static double miterSeparation(double kerf, double prevRightAngle, double nextLeftAngle) {
        return Math.max(Shapes.kerfAlong(kerf, prevRightAngle), Shapes.kerfAlong(kerf, nextLeftAngle));
    }

    /** Position (extent start) of the next part, on the 0.1 mm grid. */
    private static double nextX(BarEnd prev, Shapes.MiterGeo g, double kerf, double trim) {
        if (prev == null) return trim;
        double sep = miterSeparation(kerf, prev.rightAngle, g.leftAngle);
        return ceil1(Math.max(Math.max(prev.topEnd + sep - g.topStart, prev.botEnd + sep - g.botStart), trim));
    }

    /** True when the facing ends are parallel, so one cut separates the two parts. */
    private static boolean sharedCut(BarEnd prev, Shapes.MiterGeo g) {
        return Math.abs(-prev.dR - g.dL) < EPS;
    }

    /**
     * Lay out one bar from an ordered list of parts. Returns null when they do not fit.
     * Cut records: x1 = position on the top edge, x2 = on the bottom edge, y1 = 0, y2 = 1 (straight cut: x1 = x2).
     */
    public static Pattern layoutMiterBar(StockItem stock, List<MiterItem> items, SolverSettings s, double h) {
        double k = Validate.cutGap(s);
        double end = stock.length - s.trim;
        Pattern pat = new Pattern();
        List<Cut> cuts = pat.cuts;
        if (s.trim > 0) cuts.add(new Cut(cuts.size() + 1, s.trim, 0, s.trim, 1));
        BarEnd prev = null;
        for (int n = 0; n < items.size(); n++) {
            MiterItem it = items.get(n);
            Shapes.MiterGeo g = Shapes.miterGeometry(it.part, h, it.flip);
            double X = nextX(prev, g, k, s.trim);
            if (X + g.extent > end + EPS) return null;
            if (prev == null) {
                if (Math.abs(g.dL) > EPS) cuts.add(new Cut(cuts.size() + 1, X + g.topStart, 0, X + g.botStart, 1));
            } else if (!sharedCut(prev, g)) cuts.add(new Cut(cuts.size() + 1, X + g.topStart, 0, X + g.botStart, 1));
            Placement pl = new Placement(it.part.id, Units.roundMm(X), 0, g.extent, 0, false);
            pl.flip = it.flip;
            pat.placements.add(pl);
            boolean last = n == items.size() - 1;
            boolean flushEnd = Math.abs(g.dR) < EPS && X + g.extent >= end - EPS;
            if (!(last && flushEnd)) cuts.add(new Cut(cuts.size() + 1, X + g.topEnd, 0, X + g.botEnd, 1));
            prev = new BarEnd(X + g.topEnd, X + g.botEnd, g.rightAngle, g.dR);
        }
        double start = s.trim;
        if (prev != null) {
            double far = Math.max(prev.topEnd, prev.botEnd);
            start = far >= end - EPS ? end : ceil1(far + Shapes.kerfAlong(k, prev.rightAngle));
        }
        if (start < end - EPS) {
            double len = Units.roundMm(end - start);
            if (len > 0) pat.remnants.add(new Remnant(Units.roundMm(start), 0, len, 0, len >= s.minRemnant));
        }
        pat.stockId = stock.id;
        pat.stockLength = stock.length;
        pat.stockWidth = 0;
        pat.repeat = 1;
        pat.cutCount = cuts.size();
        pat.cutCountEstimated = false;
        pat.scrapByDifference = true;
        return pat;
    }

    private static final class Bar {
        int t;
        final List<MiterItem> items = new ArrayList<>();
        BarEnd end;
        double far;

        Bar(int t) {
            this.t = t;
        }
    }

    private static final class Pick {
        final boolean flip;
        final double far;
        final BarEnd end;

        Pick(boolean flip, double far, BarEnd end) {
            this.flip = flip;
            this.far = far;
            this.end = end;
        }
    }

    private final String materialId;
    private final List<PartDemand> parts;
    private final List<StockItem> stock;
    private final SolverSettings settings;
    private final Units.Rng rng;
    private final long deadline;
    private final double h;
    private final double k;
    private final Shapes.MiterGeo[][] geo; // per part: [no flip, flip]
    private final boolean[] flipOk;

    public MiterSolver1D(String materialId, Material material, List<PartDemand> parts, List<StockItem> stock, SolverSettings s,
                         Units.Rng rng, long deadline) {
        this.materialId = materialId;
        this.parts = parts;
        this.stock = stock;
        this.settings = s;
        this.rng = rng;
        this.deadline = deadline;
        this.h = material != null && material.profileHeight != null ? material.profileHeight : 0;
        this.k = Validate.cutGap(s);
        geo = new Shapes.MiterGeo[parts.size()][];
        flipOk = new boolean[parts.size()];
        for (int i = 0; i < parts.size(); i++) {
            PartDemand p = parts.get(i);
            geo[i] = new Shapes.MiterGeo[]{Shapes.miterGeometry(p, h, false), Shapes.miterGeometry(p, h, true)};
            flipOk[i] = !Shapes.isRectShape(p.shape) && Validate.canRotate(p, material, s);
        }
    }

    private double usableEnd(int t) {
        return stock.get(t).length - settings.trim;
    }

    /** Try adding part i to the bar; returns the best flip and the new far end, or null. */
    private Pick tryAdd(Bar bar, int i) {
        Pick best = null;
        double end = usableEnd(bar.t);
        boolean[] flips = flipOk[i] ? new boolean[]{false, true} : new boolean[]{false};
        for (boolean flip : flips) {
            Shapes.MiterGeo g = geo[i][flip ? 1 : 0];
            double X = nextX(bar.end, g, k, settings.trim);
            if (X + g.extent > end + EPS) continue;
            BarEnd e = new BarEnd(X + g.topEnd, X + g.botEnd, g.rightAngle, g.dR);
            // prefer the flip that ends earliest, then the one whose free end is square or easy to share
            double far = Math.max(e.topEnd, e.botEnd) + Math.abs(e.topEnd - e.botEnd) * 0.01;
            if (best == null || far < best.far - EPS) best = new Pick(flip, far, e);
        }
        return best;
    }

    private Bar openBar(int i, int[] avail, boolean smallest) {
        int t = -1;
        boolean prefer = settings.preferRemnants;
        for (int j = 0; j < stock.size(); j++)
            if (prefer && stock.get(j).isRemnant && avail[j] > 0 && tryAdd(new Bar(j), i) != null
                    && (t < 0 || stock.get(j).length < stock.get(t).length)) t = j;
        if (t < 0)
            for (int j = 0; j < stock.size(); j++) {
                if (avail[j] <= 0 || tryAdd(new Bar(j), i) == null) continue;
                if (t < 0 || (smallest ? stock.get(j).length < stock.get(t).length : stock.get(j).length > stock.get(t).length)) t = j;
            }
        if (t < 0) return null;
        avail[t]--;
        return new Bar(t);
    }

    private double ext(int i) {
        return Math.min(geo[i][0].extent, geo[i][1].extent);
    }

    public Plan run(final String order, boolean bestFit, double noise, boolean smallest) {
        final List<Integer> units = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) for (int q = 0; q < parts.get(i).qty(); q++) units.add(i);
        final double[] key = new double[units.size()];
        for (int n = 0; n < units.size(); n++) {
            int i = units.get(n);
            key[n] = ("grouped".equals(order) ? ext(i) * 1e3 + i : ext(i)) * (1 + (noise != 0 ? (rng.next() - 0.5) * noise : 0));
        }
        List<Integer> idx = new ArrayList<>();
        for (int n = 0; n < units.size(); n++) idx.add(n);
        Collections.sort(idx, new Comparator<Integer>() {
            @Override
            public int compare(Integer a, Integer b) {
                int c = Double.compare(key[b], key[a]);
                return c != 0 ? c : a - b;
            }
        });
        int[] avail = new int[stock.size()];
        for (int t = 0; t < avail.length; t++) avail[t] = stock.get(t).qty();
        List<Bar> bars = new ArrayList<>();
        for (int n : idx) {
            int i = units.get(n);
            int chosen = -1;
            Pick pick = null;
            double bestLeft = Double.POSITIVE_INFINITY;
            for (int b = 0; b < bars.size(); b++) {
                Pick r = tryAdd(bars.get(b), i);
                if (r == null) continue;
                double left = usableEnd(bars.get(b).t) - r.far;
                if (!bestFit) {
                    chosen = b;
                    pick = r;
                    break;
                }
                if (left < bestLeft) {
                    bestLeft = left;
                    chosen = b;
                    pick = r;
                }
            }
            if (chosen < 0) {
                Bar bar = openBar(i, avail, smallest);
                if (bar == null) continue; // reported as shortage
                bars.add(bar);
                chosen = bars.size() - 1;
                pick = tryAdd(bar, i);
            }
            Bar bar = bars.get(chosen);
            bar.items.add(new MiterItem(parts.get(i), pick.flip));
            bar.end = pick.end;
            bar.far = pick.far;
        }
        SolverSettings s = settings;
        List<Pattern> pats = new ArrayList<>();
        for (Bar b : bars) {
            // move the bar to the shortest available stock that still holds it
            Pattern pat = layoutMiterBar(stock.get(b.t), b.items, s, h);
            for (int j = 0; j < stock.size(); j++) {
                if (j == b.t || avail[j] <= 0 || stock.get(j).length >= stock.get(b.t).length) continue;
                Pattern alt = layoutMiterBar(stock.get(j), b.items, s, h);
                if (alt != null && alt.stockLength < pat.stockLength) {
                    avail[b.t]++;
                    avail[j]--;
                    b.t = j;
                    pat = alt;
                }
            }
            pats.add(pat);
        }
        String name = "Mitre " + (bestFit ? "best" : "first") + " fit (" + order + (smallest ? ", small stock" : "") + (noise != 0 ? ", randomised" : "") + ")";
        return Layout.buildPlan(Engine.KIND_1D, materialId, name, pats, parts, stock, s, null, h);
    }

    // ---- candidate generator ----
    private int step = 0;
    private int iter = 0;

    @Override
    public Plan next() {
        switch (step++) {
            case 0: return run("extent", false, 0, false);
            case 1: return run("extent", true, 0, false);
            case 2: return run("grouped", true, 0, false);
            case 3: return run("extent", true, 0, true);
            default:
                if (System.currentTimeMillis() < deadline && iter < 600) {
                    iter++;
                    return run(iter % 2 != 0 ? "extent" : "grouped", iter % 3 != 0, 0.2, false);
                }
                return null;
        }
    }
}
