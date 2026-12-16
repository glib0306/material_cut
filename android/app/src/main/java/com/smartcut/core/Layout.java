package com.smartcut.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Builds concrete patterns and plan metrics from raw packing output (layout.ts). */
public final class Layout {
    private Layout() {}

    /**
     * 1D layout of one bar (matches acceptance test AT-01):
     * usable region is [trim, length - trim]; trim > 0 adds one cut at the start; every part is followed by one cut
     * (consuming the kerf) unless it ends exactly at the usable end; what is left is the remnant.
     */
    public static Pattern layoutBar(StockItem stock, List<String> partIds, List<Double> lengths, SolverSettings s) {
        double gap = Validate.cutGap(s);
        double end = stock.length - s.trim;
        Pattern pat = new Pattern();
        double pos = s.trim;
        int seq = 1;
        if (s.trim > 0) pat.cuts.add(new Cut(seq++, s.trim, 0, s.trim, 0));
        for (int i = 0; i < partIds.size(); i++) {
            pat.placements.add(new Placement(partIds.get(i), Units.roundMm(pos), 0, lengths.get(i), 0, false));
            pos = Units.roundMm(pos + lengths.get(i));
            if (pos < end - 1e-9) {
                pat.cuts.add(new Cut(seq++, pos, 0, pos, 0));
                pos = Units.roundMm(Math.min(pos + gap, end));
            }
        }
        double rem = Units.roundMm(end - pos);
        if (rem > 1e-9) pat.remnants.add(new Remnant(pos, 0, rem, 0, rem >= s.minRemnant));
        pat.stockId = stock.id;
        pat.stockLength = stock.length;
        pat.stockWidth = 0;
        pat.repeat = 1;
        pat.cutCount = pat.cuts.size();
        pat.cutCountEstimated = false;
        return pat;
    }

    public static String patternSignature(Pattern p) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < p.placements.size(); i++) {
            Placement x = p.placements.get(i);
            if (i > 0) sb.append(';');
            sb.append(x.partId).append('@').append(Units.num(x.x)).append(',').append(Units.num(x.y));
            if (x.rotated) sb.append('r');
            if (x.angle != null && x.angle != 0) sb.append('a').append(x.angle);
            if (x.flip) sb.append('f');
            if (x.blank != null && !x.blank.isEmpty()) sb.append('b').append(x.blank);
        }
        return p.stockId + "|" + sb;
    }

    /** Group identical patterns (same stock, same placements) and add up their repeat counts. */
    public static List<Pattern> groupPatterns(List<Pattern> list) {
        Map<String, Pattern> map = new LinkedHashMap<>();
        for (Pattern p : list) {
            String sig = patternSignature(p);
            Pattern ex = map.get(sig);
            if (ex != null) ex.repeat += p.repeat;
            else map.put(sig, p.shallowCopy());
        }
        return new ArrayList<>(map.values());
    }

    private static boolean is1d(String kind) {
        return Engine.KIND_1D.equals(kind);
    }

    public static List<Shortage> computeShortages(List<PartDemand> parts, List<Pattern> patterns) {
        Map<String, Integer> produced = new HashMap<>();
        for (Pattern pt : patterns)
            for (Placement pl : pt.placements) {
                Integer n = produced.get(pl.partId);
                produced.put(pl.partId, (n == null ? 0 : n) + pt.repeat);
            }
        List<Shortage> out = new ArrayList<>();
        for (PartDemand p : parts) {
            Integer nn = produced.get(p.id);
            int n = nn == null ? 0 : nn;
            if (n < p.quantity) out.add(new Shortage(p.id, p.name, p.qty(), n, p.qty() - n));
        }
        return out;
    }

    /** Finished size of one placed part: its true length (mitred bar: average edge) or true area (shaped part). */
    public static double placedNet(String kind, Placement p, PartDemand part, Double profileHeight) {
        if (part != null && !Shapes.isRectShape(part.shape)) {
            if (!is1d(kind)) return Shapes.partArea(part);
            if (profileHeight != null && profileHeight > 0) return Shapes.miterGeometry(part, profileHeight, p.flip).netLength;
        }
        return is1d(kind) ? p.len : p.len * p.wid;
    }

    public static PlanMetrics computeMetrics(String kind, List<Pattern> patterns, List<PartDemand> parts, List<StockItem> stock, SolverSettings s) {
        return computeMetrics(kind, patterns, parts, stock, s, null);
    }

    public static PlanMetrics computeMetrics(String kind, List<Pattern> patterns, List<PartDemand> parts, List<StockItem> stock, SolverSettings s,
                                             Double profileHeight) {
        Map<String, PartDemand> partById = new HashMap<>();
        for (PartDemand x : parts) partById.put(x.id, x);
        double consumed = 0, finished = 0, reusable = 0, scrap = 0;
        int cuts = 0, pieces = 0, produced = 0;
        boolean estimated = false;
        Map<String, StockItem> stockById = new HashMap<>();
        for (StockItem x : stock) stockById.put(x.id, x);
        Double materialCost = 0.0;
        String currency = null;
        List<String> unknown = new ArrayList<>();
        boolean mixedCurrency = false;
        boolean d1 = is1d(kind);
        for (Pattern p : patterns) {
            pieces += p.repeat;
            consumed += p.repeat * (d1 ? p.stockLength : p.stockLength * p.stockWidth);
            cuts += p.repeat * p.cutCount;
            if (p.cutCountEstimated) estimated = true;
            double fin = 0, reu = 0, scr = 0;
            for (Placement pl : p.placements) {
                fin += placedNet(kind, pl, partById.get(pl.partId), profileHeight);
                produced += p.repeat;
            }
            for (Remnant r : p.remnants) {
                if (r.reusable) reu += d1 ? r.len : r.len * r.wid;
                else scr += d1 ? r.len : r.len * r.wid;
            }
            if (p.scrapByDifference) {
                // Offcuts around shaped parts are not rectangles: everything that is not a part, a reusable remnant or the
                // edge trim is scrap (kerf included).
                double usable = d1 ? p.stockLength - 2 * s.trim : (p.stockLength - 2 * s.trim) * (p.stockWidth - 2 * s.trim);
                scr = Math.max(0, usable - fin - reu);
            }
            finished += p.repeat * fin;
            reusable += p.repeat * reu;
            scrap += p.repeat * scr;
            StockItem st = stockById.get(p.stockId);
            if (st == null || st.unitPrice == null) {
                unknown.add(st != null ? (st.label != null && !st.label.isEmpty() ? st.label : st.id) : p.stockId);
            } else if (materialCost != null) {
                materialCost += p.repeat * st.unitPrice;
                String c = st.currency == null ? "" : st.currency;
                if (currency == null) currency = c;
                else if (!currency.equals(c)) mixedCurrency = true;
            }
        }
        List<String> notes = new ArrayList<>();
        if (!unknown.isEmpty()) {
            materialCost = null;
            notes.add("Material cost not calculated: unit price unknown for " + Units.join(new LinkedHashSet<>(unknown), ", ") + ".");
        }
        if (mixedCurrency) {
            materialCost = null;
            notes.add("Material cost not calculated: stock prices use different currencies.");
        }
        Double cutCost = s.costPerCut != null ? cuts * s.costPerCut : null;
        if (cutCost == null) notes.add("Cutting labour cost excluded (cost per cut not set).");
        if (estimated && cutCost != null) notes.add("Cut count is an estimate for non-guillotine layouts.");
        Double totalCost = materialCost == null ? null : materialCost + (cutCost == null ? 0 : cutCost);
        if (totalCost != null)
            notes.add("Cost = stock pieces consumed × unit price" + (cutCost != null ? " + cuts × cost per cut." : ".") + " Unused stock is not costed.");
        double processLoss = consumed - finished - reusable - scrap;
        int required = 0;
        for (PartDemand x : parts) required += x.qty();
        PlanMetrics m = new PlanMetrics();
        m.stockPiecesUsed = pieces;
        m.consumed = consumed;
        m.finished = finished;
        m.reusableRemnant = reusable;
        m.scrap = scrap;
        m.processLoss = Math.abs(processLoss) < 1e-6 ? 0 : processLoss;
        m.utilization = consumed > 0 ? (finished / consumed) * 100 : 0;
        m.wastePercent = consumed > 0 ? ((scrap + processLoss) / consumed) * 100 : 0;
        m.cutCount = cuts;
        m.cutCountEstimated = estimated;
        m.distinctPatterns = patterns.size();
        m.operations = cuts + s.setupWeight * patterns.size();
        m.partsRequired = required;
        m.partsProduced = produced;
        m.materialCost = materialCost;
        m.cutCost = cutCost;
        m.totalCost = totalCost;
        m.currency = currency == null || currency.isEmpty() ? null : currency;
        m.costNote = Units.join(notes, " ");
        return m;
    }

    public static Plan buildPlan(String kind, String materialId, String algorithm, List<Pattern> rawPatterns, List<PartDemand> parts,
                                 List<StockItem> stock, SolverSettings s, Integer stockLowerBound) {
        return buildPlan(kind, materialId, algorithm, rawPatterns, parts, stock, s, stockLowerBound, null);
    }

    public static Plan buildPlan(String kind, String materialId, String algorithm, List<Pattern> rawPatterns, List<PartDemand> parts,
                                 List<StockItem> stock, SolverSettings s, Integer stockLowerBound, Double profileHeight) {
        List<Pattern> patterns = groupPatterns(rawPatterns);
        // Stable order: most repeated first, then by stock id.
        Collections.sort(patterns, new Comparator<Pattern>() {
            @Override
            public int compare(Pattern a, Pattern b) {
                if (b.repeat != a.repeat) return b.repeat - a.repeat;
                return a.stockId.compareTo(b.stockId);
            }
        });
        List<Shortage> shortages = computeShortages(parts, patterns);
        PlanMetrics metrics = computeMetrics(kind, patterns, parts, stock, s, profileHeight);
        List<String> sigs = new ArrayList<>();
        for (Pattern p : patterns) sigs.add(p.repeat + "x" + patternSignature(p));
        Collections.sort(sigs);
        Plan plan = new Plan();
        plan.kind = kind;
        plan.materialId = materialId;
        plan.algorithm = algorithm;
        plan.patterns = patterns;
        plan.shortages = shortages;
        plan.status = shortages.isEmpty() ? "complete" : "incomplete";
        plan.metrics = metrics;
        plan.stockLowerBound = stockLowerBound;
        plan.provenMinimumStock = stockLowerBound != null && shortages.isEmpty() && metrics.stockPiecesUsed == stockLowerBound;
        plan.signature = Units.join(sigs, "#");
        return plan;
    }

    /** Merge collinear, touching cut segments so the count approximates straight cutting passes. */
    public static List<Cut> mergeSegments(List<Cut> segs, double gap) {
        Map<Double, List<double[]>> vert = new LinkedHashMap<>();
        Map<Double, List<double[]>> hor = new LinkedHashMap<>();
        for (Cut c : segs) {
            if (c.x1 == c.x2) {
                List<double[]> l = vert.get(c.x1);
                if (l == null) vert.put(c.x1, l = new ArrayList<>());
                l.add(new double[]{Math.min(c.y1, c.y2), Math.max(c.y1, c.y2)});
            } else {
                List<double[]> l = hor.get(c.y1);
                if (l == null) hor.put(c.y1, l = new ArrayList<>());
                l.add(new double[]{Math.min(c.x1, c.x2), Math.max(c.x1, c.x2)});
            }
        }
        List<Cut> out = new ArrayList<>();
        merge(vert, true, gap, out);
        merge(hor, false, gap, out);
        return out;
    }

    private static void merge(Map<Double, List<double[]>> m, boolean vertical, double gap, List<Cut> out) {
        for (Map.Entry<Double, List<double[]>> e : m.entrySet()) {
            double k = e.getKey();
            List<double[]> list = e.getValue();
            Collections.sort(list, new Comparator<double[]>() {
                @Override
                public int compare(double[] p, double[] q) {
                    return Double.compare(p[0], q[0]);
                }
            });
            double[] cur = list.get(0).clone();
            double tol = gap + 1e-6; // segments separated by at most one kerf belong to one pass
            for (int i = 1; i < list.size(); i++) {
                if (list.get(i)[0] <= cur[1] + tol) cur[1] = Math.max(cur[1], list.get(i)[1]);
                else {
                    out.add(vertical ? new Cut(0, k, cur[0], k, cur[1]) : new Cut(0, cur[0], k, cur[1], k));
                    cur = list.get(i).clone();
                }
            }
            out.add(vertical ? new Cut(0, k, cur[0], k, cur[1]) : new Cut(0, cur[0], k, cur[1], k));
        }
    }

    /** Area (2D) or length (1D) of a stock piece in a pattern. */
    public static double stockSize(String kind, Pattern p) {
        return is1d(kind) ? p.stockLength : p.stockLength * p.stockWidth;
    }

}
