package com.smartcut.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 2D rectangular cutting (sheets, panels, glass), port of solver2d.ts.
 *
 * Kerf model: every part and the usable sheet are inflated by one cut width g. A part placed at (x, y) with inflated
 * size (l+g, w+g) owns the cut on its high X and high Y sides.
 * Packers: Guillotine (disjoint free rectangles split edge-to-edge, gives a cut sequence) and MaxRects (denser, not
 * guaranteed guillotine, cut count estimated). All arithmetic in integer units of 0.1 mm; areas as long.
 */
public final class Solver2D implements Engine.CandidateSource {

    static final class Rect {
        final int x, y, w, h;

        Rect(int x, int y, int w, int h) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }
    }

    static final class Placed {
        final int i, x, y, w, h;
        final boolean rot;

        Placed(int i, int x, int y, int w, int h, boolean rot) {
            this.i = i;
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
            this.rot = rot;
        }
    }

    static final class ICut {
        final int x1, y1, x2, y2;

        ICut(int x1, int y1, int x2, int y2) {
            this.x1 = x1;
            this.y1 = y1;
            this.x2 = x2;
            this.y2 = y2;
        }
    }

    static final class Found {
        final int r;
        final boolean rot;
        final long s1, s2;

        Found(int r, boolean rot, long s1, long s2) {
            this.r = r;
            this.rot = rot;
            this.s1 = s1;
            this.s2 = s2;
        }
    }

    enum FitHeur {BAF, BSSF, BLSF, BL}

    enum SplitRule {SLAS, LLAS, MINAS, MAXAS, SAS, LAS}

    interface Packer {
        Found find(int w, int h, boolean canRot);

        void place(int i, int w, int h, Found f);

        List<Placed> placed();

        List<Rect> freeRects();

        /** null when no physical sequence is available. */
        List<ICut> cuts();
    }

    static long[] score(Rect fr, int w, int h, FitHeur heur) {
        long lw = fr.w - w, lh = fr.h - h;
        switch (heur) {
            case BAF:
                return new long[]{(long) fr.w * fr.h - (long) w * h, Math.min(lw, lh)};
            case BSSF:
                return new long[]{Math.min(lw, lh), Math.max(lw, lh)};
            case BLSF:
                return new long[]{Math.max(lw, lh), Math.min(lw, lh)};
            case BL:
            default:
                return new long[]{(long) fr.y + h, fr.x};
        }
    }

    static boolean better(long a1, long a2, long b1, long b2) {
        return a1 < b1 || (a1 == b1 && a2 < b2);
    }

    static Found findIn(List<Rect> free, int w, int h, boolean canRot, FitHeur heur) {
        Found best = null;
        for (int r = 0; r < free.size(); r++) {
            Rect fr = free.get(r);
            if (w <= fr.w && h <= fr.h) {
                long[] s = score(fr, w, h, heur);
                if (best == null || better(s[0], s[1], best.s1, best.s2)) best = new Found(r, false, s[0], s[1]);
            }
            if (canRot && w != h && h <= fr.w && w <= fr.h) {
                long[] s = score(fr, h, w, heur);
                if (best == null || better(s[0], s[1], best.s1, best.s2)) best = new Found(r, true, s[0], s[1]);
            }
        }
        return best;
    }

    static final class GuillotinePacker implements Packer {
        final List<Rect> free = new ArrayList<>();
        final List<Placed> placed = new ArrayList<>();
        final List<ICut> cuts = new ArrayList<>();
        private final int g;
        private final FitHeur heur;
        private final SplitRule split;

        GuillotinePacker(int L, int W, int g, FitHeur heur, SplitRule split) {
            this.g = g;
            this.heur = heur;
            this.split = split;
            free.add(new Rect(0, 0, L, W));
        }

        @Override
        public Found find(int w, int h, boolean canRot) {
            return findIn(free, w, h, canRot, heur);
        }

        @Override
        public void place(int i, int w0, int h0, Found f) {
            int w = f.rot ? h0 : w0, h = f.rot ? w0 : h0;
            Rect fr = free.remove(f.r);
            placed.add(new Placed(i, fr.x, fr.y, w, h, f.rot));
            int lw = fr.w - w, lh = fr.h - h;
            boolean horiz;
            switch (split) {
                case SLAS:
                    horiz = lw <= lh;
                    break;
                case LLAS:
                    horiz = lw > lh;
                    break;
                case SAS:
                    horiz = fr.w <= fr.h;
                    break;
                case LAS:
                    horiz = fr.w > fr.h;
                    break;
                case MINAS:
                    horiz = Math.min((long) lw * h, (long) fr.w * lh) < Math.min((long) lw * fr.h, (long) w * lh);
                    break;
                case MAXAS:
                default:
                    horiz = Math.min((long) lw * h, (long) fr.w * lh) >= Math.min((long) lw * fr.h, (long) w * lh);
                    break;
            }
            Rect right, top;
            if (horiz) {
                // First cut across the whole free rectangle along Y = y + h, then split the strip at X = x + w.
                if (lh > 0) cuts.add(new ICut(fr.x, fr.y + h - g, fr.x + fr.w - g, fr.y + h - g));
                if (lw > 0) cuts.add(new ICut(fr.x + w - g, fr.y, fr.x + w - g, fr.y + h - g));
                right = new Rect(fr.x + w, fr.y, lw, h);
                top = new Rect(fr.x, fr.y + h, fr.w, lh);
            } else {
                if (lw > 0) cuts.add(new ICut(fr.x + w - g, fr.y, fr.x + w - g, fr.y + fr.h - g));
                if (lh > 0) cuts.add(new ICut(fr.x, fr.y + h - g, fr.x + w - g, fr.y + h - g));
                right = new Rect(fr.x + w, fr.y, lw, fr.h);
                top = new Rect(fr.x, fr.y + h, w, lh);
            }
            // A free piece must be wider than one kerf to hold anything real.
            if (right.w > g && right.h > g) free.add(right);
            if (top.w > g && top.h > g) free.add(top);
        }

        @Override
        public List<Placed> placed() {
            return placed;
        }

        @Override
        public List<Rect> freeRects() {
            return new ArrayList<>(free);
        }

        @Override
        public List<ICut> cuts() {
            return cuts;
        }
    }

    static final class MaxRectsPacker implements Packer {
        List<Rect> free = new ArrayList<>();
        final List<Placed> placed = new ArrayList<>();
        private final FitHeur heur;

        MaxRectsPacker(int L, int W, FitHeur heur) {
            this.heur = heur;
            free.add(new Rect(0, 0, L, W));
        }

        @Override
        public Found find(int w, int h, boolean canRot) {
            return findIn(free, w, h, canRot, heur);
        }

        @Override
        public void place(int i, int w0, int h0, Found f) {
            int w = f.rot ? h0 : w0, h = f.rot ? w0 : h0;
            Rect fr = free.get(f.r);
            Rect used = new Rect(fr.x, fr.y, w, h);
            placed.add(new Placed(i, used.x, used.y, w, h, f.rot));
            free = subtractAll(free, used);
        }

        @Override
        public List<Placed> placed() {
            return placed;
        }

        @Override
        public List<Rect> freeRects() {
            // Turn overlapping maximal rectangles into a disjoint cover, largest pieces first.
            List<Rect> rest = new ArrayList<>(free);
            List<Rect> out = new ArrayList<>();
            int guard = 0;
            while (!rest.isEmpty() && guard++ < 10000) {
                int bi = 0;
                for (int k = 1; k < rest.size(); k++)
                    if ((long) rest.get(k).w * rest.get(k).h > (long) rest.get(bi).w * rest.get(bi).h) bi = k;
                Rect r = rest.remove(bi);
                out.add(r);
                rest = subtractAll(rest, r);
            }
            return out;
        }

        @Override
        public List<ICut> cuts() {
            return null;
        }
    }

    static boolean intersects(Rect a, Rect b) {
        return a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h;
    }

    /** Remove {@code used} from every rectangle, keeping maximal pieces and pruning contained ones. */
    static List<Rect> subtractAll(List<Rect> list, Rect used) {
        List<Rect> out = new ArrayList<>();
        for (Rect fr : list) {
            if (!intersects(fr, used)) {
                out.add(fr);
                continue;
            }
            if (used.x > fr.x) out.add(new Rect(fr.x, fr.y, used.x - fr.x, fr.h));
            if (used.x + used.w < fr.x + fr.w) out.add(new Rect(used.x + used.w, fr.y, fr.x + fr.w - used.x - used.w, fr.h));
            if (used.y > fr.y) out.add(new Rect(fr.x, fr.y, fr.w, used.y - fr.y));
            if (used.y + used.h < fr.y + fr.h) out.add(new Rect(fr.x, used.y + used.h, fr.w, fr.y + fr.h - used.y - used.h));
        }
        List<Rect> keep = new ArrayList<>();
        for (int i = 0; i < out.size(); i++) {
            Rect a = out.get(i);
            boolean contained = false;
            for (int j = 0; j < out.size() && !contained; j++) {
                if (i == j) continue;
                Rect b = out.get(j);
                if (a.x >= b.x && a.y >= b.y && a.x + a.w <= b.x + b.w && a.y + a.h <= b.y + b.h) {
                    // identical rectangles: keep the first only
                    if (a.x == b.x && a.y == b.y && a.w == b.w && a.h == b.h) contained = j < i;
                    else contained = true;
                }
            }
            if (!contained) keep.add(a);
        }
        return keep;
    }

    /** One packing strategy. order is one of area,long,short,perim,len,wid,global. */
    static final class Variant {
        String packer; // "guillotine" | "maxrects"
        FitHeur heur;
        SplitRule split;
        String order;
        double noise;
        /** Sheet-by-sheet best fill: each new sheet is packed with every listed variant and the fullest kept. */
        List<Variant> bestOf;

        Variant(String packer, FitHeur heur, SplitRule split, String order, double noise) {
            this.packer = packer;
            this.heur = heur;
            this.split = split;
            this.order = order;
            this.noise = noise;
        }

        Variant copy() {
            Variant v = new Variant(packer, heur, split, order, noise);
            v.bestOf = bestOf;
            return v;
        }

        String key() {
            return packer + "|" + heur + "|" + split + "|" + order + "|" + noise;
        }

        boolean isGuillotine() {
            return "guillotine".equals(packer);
        }
    }

    private final String materialId;
    private final List<PartDemand> parts;
    private final List<StockItem> stock;
    private final SolverSettings settings;
    private final Units.Rng rng;
    private final long deadline;

    private final int[] L; // inflated usable length per stock type
    private final int[] W;
    private final int[] A;
    private final int[] pl; // inflated part sizes
    private final int[] pw;
    private final boolean[] rot;
    private final int g;
    private final int tr;
    private final boolean guillotineOnly;
    private final boolean[] remnantFirst;

    public Solver2D(String materialId, Material material, List<PartDemand> parts, List<StockItem> stock, SolverSettings s,
                    Units.Rng rng, long deadline) {
        this.materialId = materialId;
        this.parts = parts;
        this.stock = stock;
        this.settings = s;
        this.rng = rng;
        this.deadline = deadline;
        g = Units.toInt(Validate.cutGap(s));
        tr = Units.toInt(s.trim);
        L = new int[stock.size()];
        W = new int[stock.size()];
        A = new int[stock.size()];
        remnantFirst = new boolean[stock.size()];
        for (int t = 0; t < stock.size(); t++) {
            StockItem st = stock.get(t);
            L[t] = Units.toInt(st.length) - 2 * tr + g;
            W[t] = Units.toInt(Validate.w(st.width)) - 2 * tr + g;
            A[t] = st.qty();
            remnantFirst[t] = st.isRemnant && s.preferRemnants;
        }
        pl = new int[parts.size()];
        pw = new int[parts.size()];
        rot = new boolean[parts.size()];
        for (int i = 0; i < parts.size(); i++) {
            PartDemand p = parts.get(i);
            pl[i] = Units.toInt(p.length) + g;
            pw[i] = Units.toInt(Validate.w(p.width)) + g;
            rot[i] = Validate.canRotate(p, material, s);
        }
        guillotineOnly = s.guillotineRequired();
    }

    public Integer lowerBound() {
        if (stock.size() != 1) return null;
        double tot = 0;
        for (int i = 0; i < pl.length; i++) tot += parts.get(i).quantity * (double) pl[i] * pw[i];
        return (int) Math.ceil(tot / ((double) L[0] * W[0]) - 1e-9);
    }

    private Packer makePacker(int t, Variant v) {
        return v.isGuillotine()
                ? new GuillotinePacker(L[t], W[t], g, v.heur, v.split == null ? SplitRule.SLAS : v.split)
                : new MaxRectsPacker(L[t], W[t], v.heur);
    }

    private List<Integer> orderTypes(String key, double noise) {
        final double[] keys = new double[pl.length];
        for (int i = 0; i < pl.length; i++) {
            double a = pl[i], b = pw[i];
            double v;
            switch (key) {
                case "area":
                    v = a * b;
                    break;
                case "long":
                    v = Math.max(a, b) * 1e6 + Math.min(a, b);
                    break;
                case "short":
                    v = Math.min(a, b) * 1e6 + Math.max(a, b);
                    break;
                case "perim":
                    v = a + b;
                    break;
                case "len":
                    v = a * 1e6 + b;
                    break;
                case "wid":
                default:
                    v = b * 1e6 + a;
                    break;
            }
            keys[i] = v * (1 + (noise != 0 ? (rng.next() - 0.5) * noise : 0));
        }
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < pl.length; i++) idx.add(i);
        Collections.sort(idx, new Comparator<Integer>() {
            @Override
            public int compare(Integer x, Integer y) {
                int c = Double.compare(keys[y], keys[x]);
                return c != 0 ? c : Integer.compare(x, y);
            }
        });
        return idx;
    }

    /** Fill one sheet of stock type t from remaining demand D (works on a copy). */
    private Packer fillSheet(int t, int[] D, Variant v, List<Integer> typeOrder) {
        Packer pk = makePacker(t, v);
        int[] left = D.clone();
        boolean[] failed = new boolean[D.length];
        if ("global".equals(v.order)) {
            for (; ; ) {
                int bi = -1;
                Found bf = null;
                for (int i : typeOrder) {
                    if (left[i] <= 0 || failed[i]) continue;
                    Found f = pk.find(pl[i], pw[i], rot[i]);
                    if (f == null) {
                        failed[i] = true;
                        continue;
                    }
                    if (bf == null || better(f.s1, f.s2, bf.s1, bf.s2)) {
                        bf = f;
                        bi = i;
                    }
                }
                if (bf == null) break;
                pk.place(bi, pl[bi], pw[bi], bf);
                left[bi]--;
            }
        } else {
            for (int i : typeOrder) {
                while (left[i] > 0 && !failed[i]) {
                    Found f = pk.find(pl[i], pw[i], rot[i]);
                    if (f == null) {
                        failed[i] = true;
                        break;
                    }
                    pk.place(i, pl[i], pw[i], f);
                    left[i]--;
                }
            }
        }
        return pk;
    }

    private static boolean anyPositive(int[] a) {
        for (int v : a) if (v > 0) return true;
        return false;
    }

    /** Pack all demand with one variant. Returns null if the deadline passes (unless force). */
    Plan run(Variant v, boolean force) {
        int[] D = new int[parts.size()];
        for (int i = 0; i < D.length; i++) D[i] = parts.get(i).qty();
        int[] avail = A.clone();
        List<Variant> subs = v.bestOf != null && !v.bestOf.isEmpty() ? v.bestOf : Collections.singletonList(v);
        List<List<Integer>> fixedOrders = new ArrayList<>();
        for (Variant sv : subs) fixedOrders.add(orderTypes("global".equals(sv.order) ? "area" : sv.order, sv.noise));
        List<Integer> sheetT = new ArrayList<>();
        List<Packer> sheetPk = new ArrayList<>();
        while (anyPositive(D)) {
            if (!force && System.currentTimeMillis() > deadline && !sheetT.isEmpty()) return null;
            int bestT = -1;
            Packer bestPk = null;
            double bestScore = 0;
            for (int t = 0; t < L.length; t++) {
                if (avail[t] <= 0) continue;
                for (int k = 0; k < subs.size(); k++) {
                    Variant sv = subs.get(k);
                    // With noise, the part order is re-drawn for every sheet to diversify the search.
                    List<Integer> order = sv.noise != 0 ? orderTypes("global".equals(sv.order) ? "area" : sv.order, sv.noise) : fixedOrders.get(k);
                    Packer pk = fillSheet(t, D, sv, order);
                    if (pk.placed().isEmpty()) continue;
                    double area = 0;
                    for (Placed p : pk.placed()) area += (double) p.w * p.h;
                    double sc = area / ((double) L[t] * W[t]);
                    if (remnantFirst[t]) sc += 1;
                    if (bestPk == null || sc > bestScore + 1e-12) {
                        bestT = t;
                        bestPk = pk;
                        bestScore = sc;
                    }
                }
            }
            if (bestPk == null) break; // nothing else fits the remaining stock -> shortages
            for (Placed p : bestPk.placed()) D[p.i]--;
            avail[bestT]--;
            sheetT.add(bestT);
            sheetPk.add(bestPk);
        }
        List<Pattern> pats = new ArrayList<>();
        for (int k = 0; k < sheetT.size(); k++) pats.add(toPattern(sheetT.get(k), sheetPk.get(k)));
        return Layout.buildPlan(Engine.KIND_2D, materialId, variantName(v), pats, parts, stock, settings, lowerBound());
    }

    private double R(int v) {
        return Units.fromInt(v + tr);
    }

    /**
     * Rebuilds one pattern from user-edited placements on stock type t (manual edit, FR-15): remnants and cut
     * estimate are recomputed, while the user's coordinates and order are kept. Overlaps are left for Verify to report.
     */
    public Pattern rebuildPattern(int t, List<Placement> placements) {
        MaxRectsPacker pk = new MaxRectsPacker(L[t], W[t], FitHeur.BAF);
        for (Placement pl : placements) {
            int i = -1;
            for (int k = 0; k < parts.size(); k++)
                if (parts.get(k).id.equals(pl.partId)) {
                    i = k;
                    break;
                }
            if (i < 0) throw new IllegalArgumentException("Unknown part " + pl.partId);
            Rect r = new Rect(Units.toInt(pl.x) - tr, Units.toInt(pl.y) - tr, Units.toInt(pl.len) + g, Units.toInt(pl.wid) + g);
            pk.placed.add(new Placed(i, r.x, r.y, r.w, r.h, pl.rotated));
            pk.free = subtractAll(pk.free, r);
        }
        Pattern pat = toPattern(t, pk);
        List<Placement> kept = new ArrayList<>();
        for (Placement p : placements) kept.add(p.copy());
        pat.placements = kept;
        return pat;
    }

    private Pattern toPattern(int t, Packer pk) {
        SolverSettings s = settings;
        StockItem st = stock.get(t);
        List<Placed> sorted = new ArrayList<>(pk.placed());
        Collections.sort(sorted, new Comparator<Placed>() {
            @Override
            public int compare(Placed a, Placed b) {
                if (a.y != b.y) return Integer.compare(a.y, b.y);
                return Integer.compare(a.x, b.x);
            }
        });
        Pattern pat = new Pattern();
        for (Placed p : sorted)
            pat.placements.add(new Placement(parts.get(p.i).id, R(p.x), R(p.y), Units.fromInt(p.w - g), Units.fromInt(p.h - g), p.rot));
        for (Rect fr : pk.freeRects()) {
            double len = Units.fromInt(fr.w - g), wid = Units.fromInt(fr.h - g);
            if (len <= 0 || wid <= 0) continue;
            pat.remnants.add(new Remnant(R(fr.x), R(fr.y), len, wid, Math.min(len, wid) >= s.minRemnant));
        }
        Collections.sort(pat.remnants, new Comparator<Remnant>() {
            @Override
            public int compare(Remnant a, Remnant b) {
                return Double.compare(b.len * b.wid, a.len * a.wid);
            }
        });
        List<Cut> trimCuts = new ArrayList<>();
        if (tr > 0) {
            double Ls = st.length, Ws = Validate.w(st.width), t0 = s.trim;
            trimCuts.add(new Cut(0, 0, t0, Ls, t0));
            trimCuts.add(new Cut(0, 0, Ws - t0, Ls, Ws - t0));
            trimCuts.add(new Cut(0, t0, t0, t0, Ws - t0));
            trimCuts.add(new Cut(0, Ls - t0, t0, Ls - t0, Ws - t0));
        }
        List<ICut> pc = pk.cuts();
        if (pc != null) {
            List<Cut> cuts = new ArrayList<>(trimCuts);
            for (ICut c : pc) cuts.add(new Cut(0, R(c.x1), R(c.y1), R(c.x2), R(c.y2)));
            for (int k = 0; k < cuts.size(); k++) cuts.get(k).seq = k + 1;
            pat.cuts = cuts;
            pat.cutCount = cuts.size();
            pat.cutCountEstimated = false;
        } else {
            // Estimate: merge the part edges that need cutting into straight passes.
            List<Cut> segs = new ArrayList<>();
            int Lp = L[t], Wp = W[t];
            for (Placed p : pk.placed()) {
                int x0 = p.x, y0 = p.y, x1 = p.x + p.w - g, y1 = p.y + p.h - g;
                if (p.x + p.w < Lp) segs.add(new Cut(0, R(x1), R(y0), R(x1), R(y1)));
                if (p.y + p.h < Wp) segs.add(new Cut(0, R(x0), R(y1), R(x1), R(y1)));
                if (p.x > 0) segs.add(new Cut(0, R(x0 - g), R(y0), R(x0 - g), R(y1)));
                if (p.y > 0) segs.add(new Cut(0, R(x0), R(y0 - g), R(x1), R(y0 - g)));
            }
            pat.cuts = new ArrayList<>();
            pat.cutCount = trimCuts.size() + Layout.mergeSegments(segs, Units.fromInt(g)).size();
            pat.cutCountEstimated = true;
        }
        pat.stockId = st.id;
        pat.stockLength = st.length;
        pat.stockWidth = Validate.w(st.width);
        pat.repeat = 1;
        return pat;
    }

    List<Variant> variants() {
        String[] orders = {"area", "long", "short", "perim", "len", "wid"};
        List<Variant> out = new ArrayList<>();
        // Strong defaults first so a good plan exists early even under a short time limit.
        out.add(new Variant("guillotine", FitHeur.BSSF, SplitRule.SLAS, "area", 0));
        out.add(new Variant("guillotine", FitHeur.BAF, SplitRule.MINAS, "long", 0));
        if (!guillotineOnly) {
            out.add(new Variant("maxrects", FitHeur.BSSF, null, "area", 0));
            out.add(new Variant("maxrects", FitHeur.BAF, null, "global", 0));
            out.add(new Variant("maxrects", FitHeur.BL, null, "long", 0));
        }
        out.add(new Variant("guillotine", FitHeur.BAF, SplitRule.SLAS, "global", 0));
        FitHeur[] heurs = {FitHeur.BAF, FitHeur.BSSF, FitHeur.BLSF};
        SplitRule[] splits = {SplitRule.SLAS, SplitRule.LLAS, SplitRule.MINAS, SplitRule.MAXAS, SplitRule.SAS, SplitRule.LAS};
        for (String o : orders)
            for (FitHeur h : heurs)
                for (SplitRule sp : splits) out.add(new Variant("guillotine", h, sp, o, 0));
        for (FitHeur h : heurs)
            for (SplitRule sp : splits) out.add(new Variant("guillotine", h, sp, "global", 0));
        if (!guillotineOnly) {
            List<String> ords = new ArrayList<>(Arrays.asList(orders));
            ords.add("global");
            for (FitHeur h : new FitHeur[]{FitHeur.BSSF, FitHeur.BLSF, FitHeur.BAF, FitHeur.BL})
                for (String o : ords) out.add(new Variant("maxrects", h, null, o, 0));
        }
        Set<String> seen = new LinkedHashSet<>();
        List<Variant> dedup = new ArrayList<>();
        for (Variant v : out) if (seen.add(v.key())) dedup.add(v);
        return dedup;
    }

    // ---- candidate generator ----
    private List<Variant> base;
    private List<Variant> strong;
    private int phase = 0;
    private int baseIdx = 0;
    private int iter = 0;

    @Override
    public Plan next() {
        if (base == null) base = variants();
        for (; ; ) {
            switch (phase) {
                case 0: {
                    if (baseIdx >= base.size()) {
                        phase = 1;
                        break;
                    }
                    boolean first = baseIdx == 0;
                    if (!first && System.currentTimeMillis() > deadline) {
                        phase = 3;
                        return null;
                    }
                    Variant v = base.get(baseIdx++);
                    Plan p = run(v, first); // the first variant always completes, so a plan always exists
                    if (p != null) return p;
                    break;
                }
                case 1: {
                    // Sheet-by-sheet best fill over a strong subset, then randomised versions of it.
                    strong = new ArrayList<>();
                    for (Variant v : base)
                        if (!"global".equals(v.order) && (!v.isGuillotine() || v.split == SplitRule.SLAS || v.split == SplitRule.MINAS))
                            strong.add(v);
                    phase = 2;
                    Variant full = strong.get(0).copy();
                    full.bestOf = new ArrayList<>(strong.subList(0, Math.min(24, strong.size())));
                    if (System.currentTimeMillis() < deadline) {
                        Plan p = run(full, false);
                        if (p != null) return p.withAlgorithm("Best fill per sheet");
                    }
                    break;
                }
                case 2: {
                    if (System.currentTimeMillis() < deadline && iter < 100000) {
                        iter++;
                        Variant v;
                        if (iter % 2 == 0) {
                            v = strong.get(0).copy();
                            v.bestOf = pick(6, 0.25);
                        } else {
                            v = base.get((int) Math.floor(rng.next() * base.size())).copy();
                            v.noise = 0.3;
                            if ("global".equals(v.order)) v.order = "area";
                        }
                        Plan p = run(v, false);
                        if (p != null) return p;
                        break;
                    }
                    phase = 3;
                    return null;
                }
                default:
                    return null;
            }
        }
    }

    private List<Variant> pick(int n, double noise) {
        List<Variant> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Variant v = strong.get((int) Math.floor(rng.next() * strong.size())).copy();
            v.noise = noise;
            out.add(v);
        }
        return out;
    }

    static String variantName(Variant v) {
        if (v.bestOf != null && !v.bestOf.isEmpty()) {
            boolean rnd = false;
            for (Variant x : v.bestOf) if (x.noise != 0) rnd = true;
            return "Best fill per sheet (" + v.bestOf.size() + " strategies" + (rnd ? ", randomised" : "") + ")";
        }
        return v.isGuillotine()
                ? "Guillotine " + v.heur + "/" + v.split + " " + v.order + (v.noise != 0 ? " randomised" : "")
                : "MaxRects " + v.heur + " " + v.order + (v.noise != 0 ? " randomised" : "");
    }
}
