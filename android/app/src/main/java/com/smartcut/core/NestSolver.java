package com.smartcut.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * True-shape nesting for CNC contour cutting (router, laser, waterjet, plasma); port of nest.ts.
 *
 * Parts are placed one by one at the first free spot in "left" or "top" order, among candidate corners next to
 * parts already placed, then slid towards the sheet origin as far as the outline allows, so slanted and curved
 * parts interlock. Every part may turn 180° (grain direction kept); 90°/270° only when rotation is allowed.
 * Collision = the outlines come closer than the cut gap (Euclidean distance), see Shapes.tooClose.
 * Coordinates are mm on the 0.1 mm grid.
 */
public final class NestSolver implements Engine.CandidateSource {

    /** Axis-aligned rectangle in mm (doubles). */
    static final class R {
        final double x, y, w, h;

        R(double x, double y, double w, double h) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }
    }

    static final class Orient {
        int angle;
        List<double[]> pts; // local, turned, inside [0,w]×[0,h]
        double w, h;
        R core; // axis box known to lie inside the outline (fast overlap test)
    }

    static final class Placed {
        int i, angle;
        double x, y;
        Shapes.Shape2 sh;
        R core;
    }

    static final class Variant {
        String order; // area | long | perim | height | width
        String mode; // left | top
        double noise;
        /** Allow 90°/270° turns (when the part may rotate). Without them parts keep their direction or turn 180°. */
        boolean turns;

        Variant(String order, String mode, double noise, boolean turns) {
            this.order = order;
            this.mode = mode;
            this.noise = noise;
            this.turns = turns;
        }
    }

    private static final double[] STEPS = {256, 128, 64, 32, 16, 8, 4, 2, 1, 0.5, 0.2, 0.1};

    /** A rectangle well inside the outline, used to reject overlapping candidates without polygon tests. */
    static R coreBox(List<double[]> pts, double w, double h) {
        double[] fs = {0.8, 0.6, 0.45, 0.3, 0.18};
        double[][] cs = {{0.5, 0.5}, {0.5, 0.65}, {0.5, 0.35}, {0.35, 0.5}, {0.65, 0.5}};
        for (double f : fs) {
            double cw = w * f, ch = h * f;
            for (double[] c : cs) {
                R r = new R(w * c[0] - cw / 2, h * c[1] - ch / 2, cw, ch);
                List<double[]> corners = new ArrayList<>();
                corners.add(new double[]{r.x, r.y});
                corners.add(new double[]{r.x + r.w, r.y});
                corners.add(new double[]{r.x + r.w, r.y + r.h});
                corners.add(new double[]{r.x, r.y + r.h});
                boolean all = true;
                for (double[] k : corners) if (!Shapes.pointInPolygon(k, pts)) { all = false; break; }
                if (!all) continue;
                // no outline vertex inside the box and no outline edge through it
                boolean inside = false;
                for (double[] p : pts) if (p[0] > r.x && p[0] < r.x + r.w && p[1] > r.y && p[1] < r.y + r.h) { inside = true; break; }
                if (inside) continue;
                if (!edgesClear(corners, pts)) continue;
                return r;
            }
        }
        return null;
    }

    private static boolean edgesClear(List<double[]> box, List<double[]> pts) {
        for (int i = 0; i < 4; i++)
            for (int j = 0; j < pts.size(); j++)
                if (Shapes.segmentsIntersect(box.get(i), box.get((i + 1) % 4), pts.get(j), pts.get((j + 1) % pts.size()))) return false;
        return true;
    }

    // ---- free rectangles (same as subtractAll / disjointCover in solver2d.ts, on mm values) ----
    private static boolean intersects(R a, R b) {
        return a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h;
    }

    static List<R> subtractAll(List<R> list, R used) {
        List<R> out = new ArrayList<>();
        for (R fr : list) {
            if (!intersects(fr, used)) {
                out.add(fr);
                continue;
            }
            if (used.x > fr.x) out.add(new R(fr.x, fr.y, used.x - fr.x, fr.h));
            if (used.x + used.w < fr.x + fr.w) out.add(new R(used.x + used.w, fr.y, fr.x + fr.w - used.x - used.w, fr.h));
            if (used.y > fr.y) out.add(new R(fr.x, fr.y, fr.w, used.y - fr.y));
            if (used.y + used.h < fr.y + fr.h) out.add(new R(fr.x, used.y + used.h, fr.w, fr.y + fr.h - used.y - used.h));
        }
        List<R> keep = new ArrayList<>();
        for (int i = 0; i < out.size(); i++) {
            R a = out.get(i);
            boolean contained = false;
            for (int j = 0; j < out.size() && !contained; j++) {
                if (i == j) continue;
                R b = out.get(j);
                if (a.x >= b.x && a.y >= b.y && a.x + a.w <= b.x + b.w && a.y + a.h <= b.y + b.h) {
                    if (a.x == b.x && a.y == b.y && a.w == b.w && a.h == b.h) contained = j < i;
                    else contained = true;
                }
            }
            if (!contained) keep.add(a);
        }
        return keep;
    }

    static List<R> disjointCover(List<R> free) {
        List<R> rest = new ArrayList<>(free);
        List<R> out = new ArrayList<>();
        int guard = 0;
        while (!rest.isEmpty() && guard++ < 10000) {
            int bi = 0;
            for (int k = 1; k < rest.size(); k++) if (rest.get(k).w * rest.get(k).h > rest.get(bi).w * rest.get(bi).h) bi = k;
            R r = rest.remove(bi);
            out.add(r);
            rest = subtractAll(rest, r);
        }
        return out;
    }

    private final String materialId;
    private final List<PartDemand> parts;
    private final List<StockItem> stock;
    private final SolverSettings settings;
    private final Units.Rng rng;
    private final long deadline;
    private final List<List<Orient>> orients = new ArrayList<>();
    private final double[] areas;
    private final double gap;

    public NestSolver(String materialId, Material material, List<PartDemand> parts, List<StockItem> stock, SolverSettings s,
                      Units.Rng rng, long deadline) {
        this.materialId = materialId;
        this.parts = parts;
        this.stock = stock;
        this.settings = s;
        this.rng = rng;
        this.deadline = deadline;
        this.gap = Validate.cutGap(s);
        areas = new double[parts.size()];
        for (int i = 0; i < parts.size(); i++) {
            PartDemand p = parts.get(i);
            areas[i] = Shapes.partArea(p);
            double L = p.length, W = Validate.w(p.width);
            List<double[]> base = Shapes.shapePolygon(Shapes.shapeOf(p), L, W);
            int[] angles = Validate.canRotate(p, material, s) ? new int[]{0, 90, 180, 270} : new int[]{0, 180};
            List<Orient> out = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (int a : angles) {
                List<double[]> pts = Shapes.turn(base, L, W, a); // same arithmetic as the verifier's placedPolygon
                List<String> keys = new ArrayList<>();
                for (double[] q : pts) keys.add(fix3(q[0]) + "," + fix3(q[1]));
                Collections.sort(keys);
                String key = Units.join(keys, ";");
                if (!seen.add(key)) continue; // symmetric shapes: skip identical turns
                double[] b = Shapes.bounds(pts);
                Orient o = new Orient();
                o.angle = a;
                o.pts = pts;
                o.w = b[2];
                o.h = b[3];
                o.core = coreBox(pts, b[2], b[3]);
                out.add(o);
            }
            orients.add(out);
        }
    }

    private static String fix3(double v) {
        return String.format(Locale.US, "%.3f", v);
    }

    private List<Integer> order(String o, double noise) {
        final double[] keys = new double[parts.size()];
        for (int i = 0; i < parts.size(); i++) {
            PartDemand p = parts.get(i);
            double L = p.length, W = Validate.w(p.width);
            double v;
            switch (o) {
                case "area": v = areas[i]; break;
                case "long": v = Math.max(L, W) * 1e6 + Math.min(L, W); break;
                case "perim": v = L + W; break;
                case "height": v = Math.min(L, W) * 1e6 + areas[i] / 1e6; break;
                default: v = L * W; break;
            }
            keys[i] = v * (1 + (noise != 0 ? (rng.next() - 0.5) * noise : 0));
        }
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) idx.add(i);
        Collections.sort(idx, new Comparator<Integer>() {
            @Override
            public int compare(Integer a, Integer b) {
                int c = Double.compare(keys[b], keys[a]);
                return c != 0 ? c : a - b;
            }
        });
        return idx;
    }

    private boolean fits(Orient o, double x, double y, List<Placed> placed, double X1, double Y1, double X0, double Y0) {
        if (x < X0 - 1e-9 || y < Y0 - 1e-9 || x + o.w > X1 + 1e-9 || y + o.h > Y1 + 1e-9) return false;
        double g = gap;
        Shapes.Shape2 sh = null;
        for (Placed p : placed) {
            if (x + o.w + g <= p.sh.x0 || p.sh.x1 + g <= x || y + o.h + g <= p.sh.y0 || p.sh.y1 + g <= y) continue;
            if (o.core != null && p.core != null) {
                R a = o.core, b = p.core;
                if (x + a.x < b.x + b.w && b.x < x + a.x + a.w && y + a.y < b.y + b.h && b.y < y + a.y + a.h) return false;
            }
            if (sh == null) {
                List<double[]> moved = new ArrayList<>();
                for (double[] q : o.pts) moved.add(new double[]{q[0] + x, q[1] + y});
                sh = Shapes.mkShape(moved);
            }
            if (Shapes.tooClose(sh, p.sh, g)) return false;
        }
        return true;
    }

    private static final class Spot {
        Orient o;
        double x, y, s1, s2;
    }

    private static List<Double> uniqueSorted(List<Double> vals, double lo, double size, double hi) {
        TreeSet<Double> set = new TreeSet<>();
        for (double v : vals) if (v >= lo - 1e-9 && v + size <= hi + 1e-9) set.add(v);
        return new ArrayList<>(set);
    }

    /** Best spot for part i on the sheet, or null. */
    private Spot spot(int i, List<Placed> placed, String mode, boolean turns, double X0, double Y0, double X1, double Y1) {
        Spot best = null;
        double g = gap;
        boolean left = "left".equals(mode);
        for (Orient o : orients.get(i)) {
            if (!turns && (o.angle == 90 || o.angle == 270)) continue;
            if (o.w > X1 - X0 + 1e-9 || o.h > Y1 - Y0 + 1e-9) continue;
            List<Double> xs = new ArrayList<>(), ys = new ArrayList<>();
            xs.add(X0);
            xs.add(Units.roundMm(Math.floor((X1 - o.w) * 10 + 1e-6) / 10));
            ys.add(Y0);
            ys.add(Units.roundMm(Math.floor((Y1 - o.h) * 10 + 1e-6) / 10));
            for (Placed p : placed) {
                xs.add(Units.roundMm(p.sh.x1 + g));
                xs.add(Units.roundMm(p.sh.x0 - g - o.w));
                xs.add(p.x);
                ys.add(Units.roundMm(p.sh.y1 + g));
                ys.add(Units.roundMm(p.sh.y0 - g - o.h));
                ys.add(p.y);
            }
            List<Double> ux = uniqueSorted(xs, X0, o.w, X1), uy = uniqueSorted(ys, Y0, o.h, Y1);
            double[] found = null;
            List<Double> outer = left ? ux : uy, inner = left ? uy : ux;
            for (double a : outer) {
                for (double b : inner) {
                    double x = left ? a : b, y = left ? b : a;
                    if (fits(o, x, y, placed, X1, Y1, X0, Y0)) {
                        found = new double[]{x, y};
                        break;
                    }
                }
                if (found != null) break;
            }
            if (found == null) continue;
            double x = found[0], y = found[1];
            // slide towards the origin: first along the packing direction, then across, until nothing moves
            int[] axes = left ? new int[]{0, 1} : new int[]{1, 0};
            for (int round = 0; round < 6; round++) {
                boolean moved = false;
                for (int axis : axes) {
                    for (double st : STEPS) {
                        for (int k = 0; k < 40; k++) {
                            double nx = axis == 0 ? Units.roundMm(x - st) : x, ny = axis == 1 ? Units.roundMm(y - st) : y;
                            if (!fits(o, nx, ny, placed, X1, Y1, X0, Y0)) break;
                            x = nx;
                            y = ny;
                            moved = true;
                        }
                    }
                }
                if (!moved) break;
            }
            double s1 = left ? x + o.w : y + o.h, s2 = left ? y + o.h : x + o.w;
            if (best == null || s1 < best.s1 - 1e-9 || (Math.abs(s1 - best.s1) < 1e-9 && s2 < best.s2)) {
                best = new Spot();
                best.o = o;
                best.x = x;
                best.y = y;
                best.s1 = s1;
                best.s2 = s2;
            }
        }
        return best;
    }

    private List<Placed> fillSheet(int t, int[] D, Variant v, List<Integer> order) {
        SolverSettings s = settings;
        StockItem st = stock.get(t);
        double X0 = s.trim, Y0 = s.trim, X1 = st.length - s.trim, Y1 = Validate.w(st.width) - s.trim;
        List<Placed> placed = new ArrayList<>();
        int[] left = D.clone();
        for (int i : order) {
            while (left[i] > 0) {
                if (!placed.isEmpty() && System.currentTimeMillis() > deadline + 2 * (long) settings.timeLimitMs) return placed; // runaway guard
                Spot b = spot(i, placed, v.mode, v.turns, X0, Y0, X1, Y1);
                if (b == null && !v.turns) b = spot(i, placed, v.mode, true, X0, Y0, X1, Y1);
                if (b == null) break;
                List<double[]> pts = new ArrayList<>();
                for (double[] q : b.o.pts) pts.add(new double[]{q[0] + b.x, q[1] + b.y});
                Placed p = new Placed();
                p.i = i;
                p.angle = b.o.angle;
                p.x = b.x;
                p.y = b.y;
                p.sh = Shapes.mkShape(pts);
                p.core = b.o.core != null ? new R(b.o.core.x + b.x, b.o.core.y + b.y, b.o.core.w, b.o.core.h) : null;
                placed.add(p);
                left[i]--;
            }
        }
        return placed;
    }

    private Pattern toPattern(int t, List<Placed> placed) {
        SolverSettings s = settings;
        StockItem st = stock.get(t);
        double g = gap;
        List<Placed> sorted = new ArrayList<>(placed);
        Collections.sort(sorted, new Comparator<Placed>() {
            @Override
            public int compare(Placed a, Placed b) {
                int c = Double.compare(a.y, b.y);
                return c != 0 ? c : Double.compare(a.x, b.x);
            }
        });
        Pattern pat = new Pattern();
        for (Placed p : sorted) {
            Orient o = null;
            for (Orient q : orients.get(p.i)) if (q.angle == p.angle) { o = q; break; }
            Placement pl = new Placement(parts.get(p.i).id, p.x, p.y, Units.roundMm(o.w), Units.roundMm(o.h), p.angle == 90 || p.angle == 270);
            pl.angle = p.angle;
            pat.placements.add(pl);
        }
        // Reusable off-cuts: free rectangles once each part's box plus one cut width is removed.
        double SW = Validate.w(st.width);
        List<R> free = new ArrayList<>();
        free.add(new R(s.trim, s.trim, st.length - 2 * s.trim, SW - 2 * s.trim));
        for (Placement p : pat.placements) free = subtractAll(free, new R(p.x - g, p.y - g, p.len + 2 * g, p.wid + 2 * g));
        for (R r : disjointCover(free)) {
            double x = Units.roundMm(Math.max(r.x, s.trim)), y = Units.roundMm(Math.max(r.y, s.trim));
            double len = Units.roundMm(Math.floor((Math.min(r.x + r.w, st.length - s.trim) - x) * 10 + 1e-6) / 10);
            double wid = Units.roundMm(Math.floor((Math.min(r.y + r.h, SW - s.trim) - y) * 10 + 1e-6) / 10);
            if (len > 0 && wid > 0 && Math.min(len, wid) >= s.minRemnant) pat.remnants.add(new Remnant(x, y, len, wid, true));
        }
        Collections.sort(pat.remnants, new Comparator<Remnant>() {
            @Override
            public int compare(Remnant a, Remnant b) {
                return Double.compare(b.len * b.wid, a.len * a.wid);
            }
        });
        pat.stockId = st.id;
        pat.stockLength = st.length;
        pat.stockWidth = SW;
        pat.repeat = 1;
        pat.scrapByDifference = true;
        return ShapedSolver2D.toContourPattern(pat, s.trim);
    }

    private static final class Sheet {
        final int t;
        final List<Placed> placed;
        final double score;

        Sheet(int t, List<Placed> placed, double score) {
            this.t = t;
            this.placed = placed;
            this.score = score;
        }
    }

    Plan run(Variant v, boolean force) {
        int[] D = new int[parts.size()];
        for (int i = 0; i < D.length; i++) D[i] = parts.get(i).qty();
        int[] avail = new int[stock.size()];
        for (int t = 0; t < avail.length; t++) avail[t] = stock.get(t).qty();
        List<Sheet> sheets = new ArrayList<>();
        List<Integer> fixed = order(v.order, v.noise);
        while (anyLeft(D)) {
            if (!force && System.currentTimeMillis() > deadline && !sheets.isEmpty()) return null;
            Sheet best = null;
            for (int t = 0; t < stock.size(); t++) {
                if (avail[t] <= 0) continue;
                List<Placed> placed = fillSheet(t, D, v, v.noise != 0 ? order(v.order, v.noise) : fixed);
                if (placed.isEmpty()) continue;
                StockItem st = stock.get(t);
                double sum = 0;
                for (Placed p : placed) sum += areas[p.i];
                double sc = sum / (st.length * Validate.w(st.width));
                if (st.isRemnant && settings.preferRemnants) sc += 1;
                if (best == null || sc > best.score + 1e-12) best = new Sheet(t, placed, sc);
            }
            if (best == null) break;
            for (Placed p : best.placed) D[p.i]--;
            avail[best.t]--;
            sheets.add(best);
        }
        List<Pattern> pats = new ArrayList<>();
        for (Sheet sh : sheets) pats.add(toPattern(sh.t, sh.placed));
        String name = "True-shape nesting (" + v.order + ", " + v.mode + (v.turns ? ", 90° turns" : "") + (v.noise != 0 ? ", randomised" : "") + ")";
        return Layout.buildPlan(Engine.KIND_2D, materialId, name, pats, parts, stock, settings, null);
    }

    private static boolean anyLeft(int[] D) {
        for (int d : D) if (d > 0) return true;
        return false;
    }

    // ---- candidate generator ----
    private List<Variant> base;
    private int baseIdx = 0;
    private int iter = 0;

    private List<Variant> variants() {
        List<Variant> out = new ArrayList<>();
        boolean canTurn = false;
        for (List<Orient> os : orients)
            for (Orient o : os) if (o.angle == 90 || o.angle == 270) canTurn = true;
        boolean[] turnsList = canTurn ? new boolean[]{false, true} : new boolean[]{false};
        for (boolean turns : turnsList)
            for (String order : new String[]{"area", "long", "height", "perim"})
                for (String mode : new String[]{"top", "left"}) out.add(new Variant(order, mode, 0, turns));
        return out;
    }

    @Override
    public Plan next() {
        if (base == null) base = variants();
        while (baseIdx < base.size()) {
            boolean first = baseIdx == 0;
            if (!first && System.currentTimeMillis() > deadline) {
                baseIdx = base.size();
                iter = Integer.MAX_VALUE;
                return null;
            }
            Plan p = run(base.get(baseIdx++), first);
            if (p != null) return p;
        }
        while (System.currentTimeMillis() < deadline && iter < 2000) {
            iter++;
            Variant b = base.get((int) Math.floor(rng.next() * base.size()));
            Plan p = run(new Variant(b.order, b.mode, 0.35, b.turns), false);
            if (p != null) return p;
        }
        return null;
    }
}
