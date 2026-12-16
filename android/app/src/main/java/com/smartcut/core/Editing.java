package com.smartcut.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Manual layout adjustment (FR-15): rebuild an edited pattern and revalidate the whole plan. Port of editing.ts. */
public final class Editing {
    private Editing() {
    }

    public static final class Result {
        public final Plan plan;
        public final List<String> errors;
        /** Index of the edited pattern in the new plan (grouping may reorder patterns), or -1. */
        public final int patternIndex;

        Result(Plan plan, List<String> errors, int patternIndex) {
            this.plan = plan;
            this.errors = errors;
            this.patternIndex = patternIndex;
        }
    }

    public static Result editPattern(Problem problem, Plan plan, int patternIndex, List<Placement> placements) {
        SolverSettings s = problem.settings;
        List<PartDemand> parts = new ArrayList<>();
        for (PartDemand p : problem.parts) if (p.materialId.equals(plan.materialId)) parts.add(p);
        List<StockItem> stock = new ArrayList<>();
        for (StockItem x : problem.stock) if (x.materialId.equals(plan.materialId)) stock.add(x);
        Pattern old = plan.patterns.get(patternIndex);
        int t = -1;
        for (int k = 0; k < stock.size(); k++)
            if (stock.get(k).id.equals(old.stockId)) {
                t = k;
                break;
            }
        if (t < 0) return new Result(plan, Collections.singletonList("The stock of this pattern is no longer in the input."), patternIndex);
        Pattern pat;
        Material material = problem.material(plan.materialId);
        double h = material != null && material.profileHeight != null ? material.profileHeight : 0;
        boolean shaped = Validate.hasShapes(parts);
        if (Engine.KIND_1D.equals(plan.kind) && shaped) {
            // Mitred bars: the order and the turn-over of each part are kept; positions follow the kerf rule.
            List<Placement> ordered = byX(placements);
            List<MiterSolver1D.MiterItem> items = new ArrayList<>();
            for (Placement p : ordered) {
                PartDemand part = null;
                for (PartDemand x : parts) if (x.id.equals(p.partId)) { part = x; break; }
                if (part == null) return new Result(plan, Collections.singletonList("A part of this pattern is no longer in the input."), patternIndex);
                items.add(new MiterSolver1D.MiterItem(part, p.flip));
            }
            Pattern laid = MiterSolver1D.layoutMiterBar(stock.get(t), items, s, h);
            if (laid == null) return new Result(plan, Collections.singletonList("The parts no longer fit on this bar."), patternIndex);
            pat = laid;
        } else if (Engine.KIND_1D.equals(plan.kind)) {
            // 1D edits change the order of parts on the bar; positions follow the cut convention.
            List<Placement> ordered = byX(placements);
            List<String> ids = new ArrayList<>();
            List<Double> lens = new ArrayList<>();
            for (Placement p : ordered) {
                ids.add(p.partId);
                lens.add(p.len);
            }
            pat = Layout.layoutBar(stock.get(t), ids, lens, s);
        } else {
            Solver2D solver = new Solver2D(plan.materialId, material, parts, stock, s, new Units.Rng(12345), 0);
            pat = solver.rebuildPattern(t, placements);
            if (SolverSettings.CNC.equals(s.cuttingMethod)) {
                pat.scrapByDifference = shaped;
                pat = ShapedSolver2D.toContourPattern(pat, s.trim);
            } else if (shaped) {
                // shaping cuts: one set per blank; a pair shares its slanted cut
                java.util.Set<String> seen = new java.util.HashSet<>();
                int extra = 0;
                for (Placement pl : placements) {
                    PartDemand part = null;
                    for (PartDemand x : parts) if (x.id.equals(pl.partId)) { part = x; break; }
                    if (part == null || Shapes.isRectShape(part.shape)) continue;
                    extra += Shapes.shapingCuts(Shapes.shapeOf(part), part.length, Validate.w(part.width));
                    if (pl.blank != null) {
                        if (seen.contains(pl.blank)) extra--;
                        seen.add(pl.blank);
                    }
                }
                pat.cutCount = pat.cutCount + extra;
                pat.scrapByDifference = true;
            }
        }
        pat.repeat = old.repeat;
        List<Pattern> patterns = new ArrayList<>(plan.patterns);
        patterns.set(patternIndex, pat);
        Plan next = Layout.buildPlan(plan.kind, plan.materialId, "Manual edit", patterns, parts, stock, s, shaped ? null : plan.stockLowerBound, h);
        int idx = next.patterns.indexOf(pat);
        if (idx < 0) idx = findSame(next.patterns, pat);
        return new Result(next, Verify.verifyPlan(next, problem), idx);
    }

    private static List<Placement> byX(List<Placement> placements) {
        List<Placement> ordered = new ArrayList<>(placements);
        Collections.sort(ordered, new Comparator<Placement>() {
            @Override
            public int compare(Placement a, Placement b) {
                return Double.compare(a.x, b.x);
            }
        });
        return ordered;
    }

    private static int findSame(List<Pattern> list, Pattern pat) {
        for (int i = 0; i < list.size(); i++) {
            Pattern p = list.get(i);
            if (!p.stockId.equals(pat.stockId) || p.placements.size() != pat.placements.size()) continue;
            boolean same = true;
            for (int k = 0; k < p.placements.size() && same; k++) {
                Placement a = p.placements.get(k), b = pat.placements.get(k);
                same = a.partId.equals(b.partId) && a.x == b.x && a.y == b.y && a.rotated == b.rotated && a.flip == b.flip;
            }
            if (same) return i;
        }
        return -1;
    }
}
