package com.smartcut.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Independent plan validator (verify.ts). Re-checks geometry, demand, stock availability and metric identities from
 * the plan alone, without trusting solver internals.
 */
public final class Verify {
    private static final double EPS = 1e-6;

    private Verify() {}

    public static final class Context {
        public final List<Material> materials;
        public final List<StockItem> stock;
        public final List<PartDemand> parts;
        public final SolverSettings settings;

        public Context(List<Material> materials, List<StockItem> stock, List<PartDemand> parts, SolverSettings settings) {
            this.materials = materials;
            this.stock = stock;
            this.parts = parts;
            this.settings = settings;
        }

        public static Context of(Problem p) {
            return new Context(p.materials, p.stock, p.parts, p.settings);
        }
    }

    public static List<String> verifyPlan(Plan plan, Problem p) {
        return verifyPlan(plan, Context.of(p));
    }

    public static List<String> verifyPlan(Plan plan, Context ctx) {
        List<String> errs = new ArrayList<>();
        SolverSettings s = ctx.settings;
        double gap = Validate.cutGap(s);
        Map<String, StockItem> stockById = new HashMap<>();
        for (StockItem x : ctx.stock) stockById.put(x.id, x);
        Map<String, PartDemand> partById = new HashMap<>();
        for (PartDemand x : ctx.parts) partById.put(x.id, x);
        Material mat = null;
        for (Material m : ctx.materials) if (m.id.equals(plan.materialId)) { mat = m; break; }
        boolean is1d = Engine.KIND_1D.equals(plan.kind);
        boolean guillotineRequired = !is1d && s.guillotineRequired();
        double h = mat != null && mat.profileHeight != null ? mat.profileHeight : 0;

        Map<String, Integer> usedStock = new LinkedHashMap<>();
        Map<String, Integer> produced = new HashMap<>();

        for (int pi = 0; pi < plan.patterns.size(); pi++) {
            Pattern pt = plan.patterns.get(pi);
            String tag = "Pattern " + (pi + 1);
            if (!(pt.repeat >= 1)) errs.add(tag + ": repeat count must be a positive integer.");
            StockItem st = stockById.get(pt.stockId);
            if (st == null) {
                errs.add(tag + ": unknown stock " + pt.stockId + ".");
                continue;
            }
            if (!st.materialId.equals(plan.materialId)) errs.add(tag + ": stock material does not match the plan material.");
            if (st.length != pt.stockLength || (!is1d && Validate.w(st.width) != pt.stockWidth))
                errs.add(tag + ": stock dimensions differ from the stock record.");
            Integer u = usedStock.get(st.id);
            usedStock.put(st.id, (u == null ? 0 : u) + pt.repeat);

            for (Placement pl : pt.placements) {
                PartDemand part = partById.get(pl.partId);
                if (part == null) {
                    errs.add(tag + ": unknown part " + pl.partId + ".");
                    continue;
                }
                if (!part.materialId.equals(plan.materialId)) errs.add(tag + ": part " + part.name + " has a different material.");
                Integer n = produced.get(part.id);
                produced.put(part.id, (n == null ? 0 : n) + pt.repeat);
                boolean shaped = !Shapes.isRectShape(part.shape);
                if (is1d) {
                    if (shaped && !(h > 0)) errs.add(tag + ": part " + part.name + " has mitre ends but the material has no profile height.");
                    double want = shaped && h > 0 ? Shapes.miterGeometry(part, h, pl.flip).extent : part.length;
                    if (Math.abs(pl.len - want) > EPS) errs.add(tag + ": part " + part.name + " has the wrong length.");
                    if (pl.flip && !(shaped && Validate.canRotate(part, mat, s))) errs.add(tag + ": part " + part.name + " is turned over but may not be.");
                } else {
                    double w = Validate.w(part.width);
                    int angle = Shapes.normAngle(pl.angle, pl.rotated);
                    if (pl.angle != null && pl.angle != angle) errs.add(tag + ": part " + part.name + " has an invalid turn angle " + pl.angle + "°.");
                    double[] tlw = Shapes.turnedSize(part.length, w, angle);
                    if (Math.abs(pl.len - tlw[0]) > EPS || Math.abs(pl.wid - tlw[1]) > EPS || pl.rotated != (angle == 90 || angle == 270))
                        errs.add(tag + ": part " + part.name + " has the wrong size or orientation flag.");
                    if ((angle == 90 || angle == 270) && !Validate.canRotate(part, mat, s) && (shaped || Math.abs(part.length - w) > EPS))
                        errs.add(tag + ": part " + part.name + " is rotated but rotation is not allowed.");
                }
            }
            if (is1d) verify1D(pt, s.trim, gap, tag, errs, partById, h);
            else verify2D(pt, s.trim, gap, tag, errs, guillotineRequired, partById, SolverSettings.CNC.equals(s.cuttingMethod));
        }

        for (Map.Entry<String, Integer> e : usedStock.entrySet()) {
            StockItem st = stockById.get(e.getKey());
            if (e.getValue() > st.quantity)
                errs.add("Stock " + (st.label != null && !st.label.isEmpty() ? st.label : e.getKey()) + ": plan uses " + e.getValue()
                        + " but only " + Units.num(st.quantity) + " available.");
        }

        int missing = 0;
        for (PartDemand p : ctx.parts) {
            if (!p.materialId.equals(plan.materialId)) continue;
            Integer nn = produced.get(p.id);
            int n = nn == null ? 0 : nn;
            if (n > p.quantity) errs.add("Part " + p.name + ": plan produces " + n + " but only " + Units.num(p.quantity) + " required.");
            if (n < p.quantity) missing += p.qty() - n;
            Shortage sh = null;
            for (Shortage x : plan.shortages) if (x.partId.equals(p.id)) { sh = x; break; }
            if (n < p.quantity && (sh == null || sh.missing != p.qty() - n)) errs.add("Part " + p.name + ": shortage not reported correctly.");
        }
        if ((missing > 0) != "incomplete".equals(plan.status)) errs.add("Plan status does not match its shortages.");

        PlanMetrics m = plan.metrics;
        double tol = is1d ? 1e-3 : 1;
        if (Math.abs(m.consumed - (m.finished + m.reusableRemnant + m.scrap + m.processLoss)) > tol)
            errs.add("Metric identity failed: consumed ≠ finished + remnants + scrap + process loss.");
        if (m.processLoss < -tol) errs.add("Negative process loss: parts and remnants exceed the consumed stock.");
        double consumed = 0, finished = 0;
        for (Pattern pt : plan.patterns) {
            consumed += pt.repeat * (is1d ? pt.stockLength : pt.stockLength * pt.stockWidth);
            for (Placement pl : pt.placements) finished += pt.repeat * Layout.placedNet(plan.kind, pl, partById.get(pl.partId), h);
        }
        if (Math.abs(consumed - m.consumed) > tol || Math.abs(finished - m.finished) > tol)
            errs.add("Reported consumed/finished totals do not match the patterns.");
        if (plan.provenMinimumStock && (plan.stockLowerBound == null || m.stockPiecesUsed != plan.stockLowerBound))
            errs.add("Plan is labelled optimal without reaching the lower bound.");
        return errs;
    }

    private static Shapes.MiterGeo geo(Placement pl, Map<String, PartDemand> parts, double h) {
        PartDemand part = parts.get(pl.partId);
        if (part != null && !Shapes.isRectShape(part.shape) && h > 0) return Shapes.miterGeometry(part, h, pl.flip);
        return Shapes.MiterGeo.square(pl.len);
    }

    private static List<Integer> byX(final List<Placement> P) {
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < P.size(); i++) order.add(i);
        Collections.sort(order, new Comparator<Integer>() {
            @Override
            public int compare(Integer a, Integer b) {
                return Double.compare(P.get(a).x, P.get(b).x);
            }
        });
        return order;
    }

    private static void verify1D(Pattern pt, double trim, double gap, String tag, List<String> errs, Map<String, PartDemand> parts, double h) {
        double end = pt.stockLength - trim;
        List<Placement> items = new ArrayList<>();
        for (int i : byX(pt.placements)) items.add(pt.placements.get(i));
        // Geometry of each placed part's top and bottom edge (square ends: both equal to the extent).
        List<Shapes.MiterGeo> geo = new ArrayList<>();
        for (Placement pl : items) geo.add(geo(pl, parts, h));
        for (int n = 0; n < items.size(); n++) {
            Placement pl = items.get(n);
            if (pl.x < trim - EPS || pl.x + pl.len > end + EPS) errs.add(tag + ": a part lies outside the usable bar length.");
            if (n == 0) continue;
            Placement a = items.get(n - 1);
            Shapes.MiterGeo ga = geo.get(n - 1), gb = geo.get(n);
            // Each cut's kerf lies on the waste side of its part and must miss the neighbour, on both edges.
            double sep = Math.max(Shapes.kerfAlong(gap, ga.rightAngle), Shapes.kerfAlong(gap, gb.leftAngle));
            if (pl.x + gb.topStart < a.x + ga.topEnd + sep - EPS || pl.x + gb.botStart < a.x + ga.botEnd + sep - EPS)
                errs.add(tag + ": parts overlap or are closer than one cut width.");
        }
        for (Remnant r : pt.remnants) {
            if (r.x < trim - EPS || r.x + r.len > end + EPS) errs.add(tag + ": remnant outside the bar.");
            for (Placement pl : items)
                if (r.x < pl.x + pl.len - EPS && pl.x < r.x + r.len - EPS) errs.add(tag + ": remnant overlaps a part.");
        }
    }

    private static final class Blank {
        double x, y, len, wid;
        final List<Placement> members = new ArrayList<>();

        Blank(Placement p) {
            x = p.x;
            y = p.y;
            len = p.len;
            wid = p.wid;
            members.add(p);
        }
    }

    private static Shapes.Shape2 outline(Placement p, Map<String, PartDemand> parts) {
        PartDemand part = parts.get(p.partId);
        if (part != null) return Shapes.mkShape(Shapes.placedPolygon(part, p.x, p.y, Shapes.normAngle(p.angle, p.rotated)));
        List<double[]> r = new ArrayList<>();
        r.add(new double[]{p.x, p.y});
        r.add(new double[]{p.x + p.len, p.y});
        r.add(new double[]{p.x + p.len, p.y + p.wid});
        r.add(new double[]{p.x, p.y + p.wid});
        return Shapes.mkShape(r);
    }

    private static void verify2D(Pattern pt, double trim, double gap, String tag, List<String> errs, boolean guillotine,
                                 Map<String, PartDemand> parts, boolean contour) {
        double L = pt.stockLength - trim, W = pt.stockWidth - trim;
        List<Placement> P = pt.placements;
        for (Placement p : P)
            if (p.x < trim - EPS || p.y < trim - EPS || p.x + p.len > L + EPS || p.y + p.wid > W + EPS)
                errs.add(tag + ": part " + p.partId + " is outside the usable sheet.");
        Map<Placement, Shapes.Shape2> outlines = new HashMap<>();
        // Straight-cut methods: each part (or pair) is cut out as a rectangular blank, and blanks are separated by
        // straight cuts. CNC: only the true outlines must keep one cut width apart.
        List<Blank> blanks = new ArrayList<>();
        Map<String, Blank> byId = new HashMap<>();
        for (Placement p : P) {
            Blank b = p.blank != null && !contour ? byId.get(p.blank) : null;
            if (b != null) {
                double x1 = Math.max(b.x + b.len, p.x + p.len), y1 = Math.max(b.y + b.wid, p.y + p.wid);
                b.x = Math.min(b.x, p.x);
                b.y = Math.min(b.y, p.y);
                b.len = x1 - b.x;
                b.wid = y1 - b.y;
                b.members.add(p);
            } else {
                Blank nb = new Blank(p);
                blanks.add(nb);
                if (p.blank != null && !contour) byId.put(p.blank, nb);
            }
        }
        if (contour) {
            for (int i = 0; i < P.size() && errs.size() <= 50; i++)
                for (int j = i + 1; j < P.size(); j++)
                    if (Shapes.tooClose(shape(P.get(i), parts, outlines), shape(P.get(j), parts, outlines), gap)) {
                        errs.add(tag + ": parts " + P.get(i).partId + " and " + P.get(j).partId + " overlap or are closer than one cut width.");
                        if (errs.size() > 50) return;
                    }
        } else {
            for (Blank b : blanks) {
                if (b.members.size() > 2) errs.add(tag + ": a blank holds more than two parts.");
                for (int i = 0; i < b.members.size(); i++)
                    for (int j = i + 1; j < b.members.size(); j++)
                        if (Shapes.tooClose(shape(b.members.get(i), parts, outlines), shape(b.members.get(j), parts, outlines), gap))
                            errs.add(tag + ": parts " + b.members.get(i).partId + " and " + b.members.get(j).partId + " overlap or are closer than one cut width.");
            }
            for (int i = 0; i < blanks.size(); i++)
                for (int j = i + 1; j < blanks.size(); j++) {
                    Blank a = blanks.get(i), b = blanks.get(j);
                    boolean sepX = a.x + a.len + gap <= b.x + EPS || b.x + b.len + gap <= a.x + EPS;
                    boolean sepY = a.y + a.wid + gap <= b.y + EPS || b.y + b.wid + gap <= a.y + EPS;
                    if (!sepX && !sepY) {
                        errs.add(tag + ": parts " + a.members.get(0).partId + " and " + b.members.get(0).partId + " overlap or are closer than one cut width.");
                        if (errs.size() > 50) return;
                    }
                }
        }
        for (Remnant r : pt.remnants) {
            if (r.x < trim - EPS || r.y < trim - EPS || r.x + r.len > L + EPS || r.y + r.wid > W + EPS)
                errs.add(tag + ": remnant outside the usable sheet.");
            for (Blank p : blanks)
                if (r.x < p.x + p.len - EPS && p.x < r.x + r.len - EPS && r.y < p.y + p.wid - EPS && p.y < r.y + r.wid - EPS)
                    errs.add(tag + ": remnant overlaps part " + p.members.get(0).partId + ".");
        }
        if (guillotine) {
            List<Placement> rects = new ArrayList<>();
            for (Blank b : blanks) rects.add(new Placement("", b.x, b.y, b.len, b.wid, false));
            if (!isGuillotine(rects, gap)) errs.add(tag + ": layout cannot be cut with edge-to-edge (guillotine) cuts.");
        }
    }

    private static Shapes.Shape2 shape(Placement p, Map<String, PartDemand> parts, Map<Placement, Shapes.Shape2> cache) {
        Shapes.Shape2 sh = cache.get(p);
        if (sh == null) {
            sh = outline(p, parts);
            cache.put(p, sh);
        }
        return sh;
    }

    /** True if the rectangles can be separated by recursive edge-to-edge cuts of width {@code gap}. */
    public static boolean isGuillotine(List<Placement> rects, double gap) {
        if (rects.size() <= 1) return true;
        for (int axis = 0; axis < 2; axis++) {
            TreeSet<Double> ends = new TreeSet<>();
            for (Placement r : rects) ends.add(pos(r, axis) + size(r, axis));
            for (double e : ends) {
                List<Placement> lo = new ArrayList<>(), hi = new ArrayList<>();
                boolean ok = true;
                for (Placement r : rects) {
                    if (pos(r, axis) + size(r, axis) <= e + EPS) lo.add(r);
                    else if (pos(r, axis) >= e + gap - EPS) hi.add(r);
                    else {
                        ok = false;
                        break;
                    }
                }
                if (ok && !lo.isEmpty() && !hi.isEmpty()) return isGuillotine(lo, gap) && isGuillotine(hi, gap);
            }
        }
        return false;
    }

    private static double pos(Placement r, int axis) {
        return axis == 0 ? r.x : r.y;
    }

    private static double size(Placement r, int axis) {
        return axis == 0 ? r.len : r.wid;
    }

    /**
     * Indexes of placements that are outside the usable stock, overlap or come too close to another part (for
     * highlighting during manual edits). Uses the same rules as verifyPlan: blanks for straight-cut methods,
     * true outlines for CNC, edge-wise kerf for mitred bars.
     */
    public static Set<Integer> invalidPlacements(Pattern pt, String kind, String materialId, Context ctx) {
        Set<Integer> out = new HashSet<>();
        SolverSettings s = ctx.settings;
        double gap = Validate.cutGap(s), trim = s.trim;
        Map<String, PartDemand> parts = new HashMap<>();
        for (PartDemand x : ctx.parts) parts.put(x.id, x);
        Material mat = null;
        for (Material m : ctx.materials) if (m.id.equals(materialId)) { mat = m; break; }
        double h = mat != null && mat.profileHeight != null ? mat.profileHeight : 0;
        List<Placement> P = pt.placements;
        if (Engine.KIND_1D.equals(kind)) {
            List<Integer> order = byX(P);
            for (int n = 0; n < order.size(); n++) {
                int i = order.get(n);
                Placement pl = P.get(i);
                if (pl.x < trim - EPS || pl.x + pl.len > pt.stockLength - trim + EPS) out.add(i);
                if (n == 0) continue;
                int j = order.get(n - 1);
                Placement a = P.get(j);
                Shapes.MiterGeo ga = geo(a, parts, h), gb = geo(pl, parts, h);
                double sep = Math.max(Shapes.kerfAlong(gap, ga.rightAngle), Shapes.kerfAlong(gap, gb.leftAngle));
                if (pl.x + gb.topStart < a.x + ga.topEnd + sep - EPS || pl.x + gb.botStart < a.x + ga.botEnd + sep - EPS) {
                    out.add(i);
                    out.add(j);
                }
            }
            return out;
        }
        boolean contour = SolverSettings.CNC.equals(s.cuttingMethod);
        double L = pt.stockLength - trim, W = pt.stockWidth - trim;
        List<Shapes.Shape2> shapes = new ArrayList<>();
        for (Placement p : P) {
            PartDemand part = parts.get(p.partId);
            shapes.add(part != null ? Shapes.mkShape(Shapes.placedPolygon(part, p.x, p.y, Shapes.normAngle(p.angle, p.rotated))) : null);
        }
        // blank rectangle of each placement (union with its partner)
        List<double[]> box = new ArrayList<>();
        for (Placement p : P) {
            double x0 = p.x, y0 = p.y, x1 = p.x + p.len, y1 = p.y + p.wid;
            if (p.blank != null && !contour)
                for (Placement q : P)
                    if (p.blank.equals(q.blank)) {
                        x0 = Math.min(x0, q.x);
                        y0 = Math.min(y0, q.y);
                        x1 = Math.max(x1, q.x + q.len);
                        y1 = Math.max(y1, q.y + q.wid);
                    }
            box.add(new double[]{x0, y0, x1, y1});
        }
        for (int i = 0; i < P.size(); i++) {
            Placement a = P.get(i);
            if (a.x < trim - EPS || a.y < trim - EPS || a.x + a.len > L + EPS || a.y + a.wid > W + EPS) out.add(i);
            for (int j = i + 1; j < P.size(); j++) {
                Placement b = P.get(j);
                boolean sameBlank = !contour && a.blank != null && a.blank.equals(b.blank);
                boolean bad;
                if (contour || sameBlank) bad = shapes.get(i) != null && shapes.get(j) != null && Shapes.tooClose(shapes.get(i), shapes.get(j), gap);
                else {
                    double[] A = box.get(i), B = box.get(j);
                    boolean sx = A[2] + gap <= B[0] + EPS || B[2] + gap <= A[0] + EPS;
                    boolean sy = A[3] + gap <= B[1] + EPS || B[3] + gap <= A[1] + EPS;
                    bad = !sx && !sy;
                }
                if (bad) {
                    out.add(i);
                    out.add(j);
                }
            }
        }
        return out;
    }
}
