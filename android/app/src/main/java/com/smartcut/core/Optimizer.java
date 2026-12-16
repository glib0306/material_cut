package com.smartcut.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Optimization orchestrator (optimize.ts): validates input, solves each material separately within the time limit,
 * keeps only plans that pass the independent validator, picks up to three distinct alternatives, supports
 * cancellation (checked between candidates) and progress reporting, and keeps the best validated plans found so far.
 * Runs synchronously: call it from a background thread.
 */
public final class Optimizer {
    public static final String[] OBJECTIVES = {"min-waste", "min-operations", "balanced"};

    private Optimizer() {}

    public static String objectiveLabel(String objective) {
        if ("min-waste".equals(objective)) return "Minimum stock & waste";
        if ("min-operations".equals(objective)) return "Minimum cutting operations";
        if ("balanced".equals(objective)) return "Balanced cost / time";
        return objective;
    }

    public static String objectiveDescription(String objective) {
        if ("min-waste".equals(objective)) return "Uses the fewest stock pieces, then the least scrap and process loss.";
        if ("min-operations".equals(objective)) return "Fewest cuts plus pattern changes (setup weight), so the job is quickest to cut.";
        if ("balanced".equals(objective))
            return "Weighted balance of material (cost when all prices are known, otherwise stock used) and cutting operations.";
        return "";
    }

    public static final class Options {
        public Engine.ProgressListener onProgress;
        public Engine.CancelCheck isCancelled;
    }

    static int missing(Plan p) {
        int n = 0;
        for (Shortage s : p.shortages) n += s.missing;
        return n;
    }

    static double cmpArr(double[] a, double[] b) {
        for (int i = 0; i < a.length; i++) {
            double d = a[i] - b[i];
            if (Math.abs(d) > 1e-9) return d;
        }
        return 0;
    }

    public interface RankKey {
        double[] key(Plan p);
    }

    /** Sort key for one material's pool. Lower is better. */
    public static RankKey rankKey(String objective, List<Plan> pool, double wm, double wo) {
        if ("min-waste".equals(objective))
            return new RankKey() {
                @Override
                public double[] key(Plan p) {
                    return new double[]{missing(p), p.metrics.consumed, p.metrics.scrap + p.metrics.processLoss,
                            p.metrics.totalCost == null ? 0 : p.metrics.totalCost, -p.metrics.reusableRemnant, p.metrics.operations};
                }
            };
        if ("min-operations".equals(objective))
            return new RankKey() {
                @Override
                public double[] key(Plan p) {
                    return new double[]{missing(p), p.metrics.operations, p.metrics.consumed};
                }
            };
        boolean all = !pool.isEmpty();
        for (Plan p : pool) if (p.metrics.materialCost == null) all = false;
        final boolean useCost = all;
        int minMiss = Integer.MAX_VALUE;
        for (Plan p : pool) minMiss = Math.min(minMiss, missing(p));
        double mm = Double.POSITIVE_INFINITY, mo = Double.POSITIVE_INFINITY;
        for (Plan p : pool) {
            if (missing(p) != minMiss) continue;
            mm = Math.min(mm, mat(p, useCost));
            mo = Math.min(mo, p.metrics.operations);
        }
        final double minMat = Math.max(1e-9, mm);
        final double minOps = Math.max(1e-9, mo);
        double sum0 = wm + wo;
        final double sum = sum0 != 0 ? sum0 : 1;
        final double fwm = wm, fwo = wo;
        return new RankKey() {
            @Override
            public double[] key(Plan p) {
                return new double[]{missing(p), ((fwm / sum) * mat(p, useCost)) / minMat + ((fwo / sum) * p.metrics.operations) / minOps,
                        p.metrics.consumed};
            }
        };
    }

    private static double mat(Plan p, boolean useCost) {
        if (useCost) return p.metrics.totalCost == null ? 0 : p.metrics.totalCost;
        return p.metrics.consumed;
    }

    public static PlanMetrics aggregateMetrics(List<Plan> plans) {
        Set<String> kinds = new HashSet<>();
        for (Plan p : plans) kinds.add(p.kind);
        boolean mixed = kinds.size() > 1;
        PlanMetrics r = new PlanMetrics();
        double consumed = 0, finished = 0, scrap = 0, loss = 0, reusable = 0, ops = 0;
        int pieces = 0, cuts = 0, distinct = 0, req = 0, prod = 0;
        boolean est = false;
        boolean allMat = true, allCut = true;
        double matCost = 0, cutCost = 0;
        Set<String> currencies = new LinkedHashSet<>();
        Set<String> notes = new LinkedHashSet<>();
        for (Plan p : plans) {
            PlanMetrics m = p.metrics;
            consumed += m.consumed;
            finished += m.finished;
            scrap += m.scrap;
            loss += m.processLoss;
            reusable += m.reusableRemnant;
            pieces += m.stockPiecesUsed;
            cuts += m.cutCount;
            if (m.cutCountEstimated) est = true;
            distinct += m.distinctPatterns;
            ops += m.operations;
            req += m.partsRequired;
            prod += m.partsProduced;
            if (m.materialCost == null) allMat = false;
            else matCost += m.materialCost;
            if (m.cutCost == null) allCut = false;
            else cutCost += m.cutCost;
            if (m.currency != null) currencies.add(m.currency);
            if (m.costNote != null && !m.costNote.isEmpty()) notes.add(m.costNote);
        }
        r.stockPiecesUsed = pieces;
        r.consumed = mixed ? Double.NaN : consumed;
        r.finished = mixed ? Double.NaN : finished;
        r.reusableRemnant = mixed ? Double.NaN : reusable;
        r.scrap = mixed ? Double.NaN : scrap;
        r.processLoss = mixed ? Double.NaN : loss;
        r.utilization = mixed || !(consumed > 0) ? Double.NaN : (finished / consumed) * 100;
        r.wastePercent = mixed || !(consumed > 0) ? Double.NaN : ((scrap + loss) / consumed) * 100;
        r.cutCount = cuts;
        r.cutCountEstimated = est;
        r.distinctPatterns = distinct;
        r.operations = ops;
        r.partsRequired = req;
        r.partsProduced = prod;
        r.materialCost = allMat && currencies.size() <= 1 ? matCost : null;
        r.cutCost = allCut ? cutCost : null;
        r.totalCost = r.materialCost == null ? null : r.materialCost + (r.cutCost == null ? 0 : r.cutCost);
        r.currency = currencies.size() == 1 ? currencies.iterator().next() : null;
        r.costNote = Units.join(notes, " ");
        return r;
    }

    static Solution makeSolution(String objective, List<Plan> plans) {
        Solution s = new Solution();
        s.objective = objective;
        s.label = objectiveLabel(objective);
        s.description = objectiveDescription(objective);
        s.plans = plans;
        boolean inc = false;
        for (Plan p : plans) if (!p.isComplete()) inc = true;
        s.status = inc ? "incomplete" : "complete";
        s.metrics = aggregateMetrics(plans);
        List<String> sigs = new ArrayList<>();
        for (Plan p : plans) sigs.add(p.signature);
        s.signature = Units.join(sigs, "##");
        return s;
    }

    private static List<Plan> sortByKey(List<Plan> pool, final RankKey key) {
        final Map<Plan, double[]> keys = new LinkedHashMap<>();
        for (Plan p : pool) keys.put(p, key.key(p));
        List<Plan> sorted = new ArrayList<>(pool);
        Collections.sort(sorted, new Comparator<Plan>() {
            @Override
            public int compare(Plan a, Plan b) {
                double d = cmpArr(keys.get(a), keys.get(b));
                return d < 0 ? -1 : d > 0 ? 1 : 0;
            }
        });
        return sorted;
    }

    private static String comboSig(List<Plan> combo) {
        List<String> s = new ArrayList<>();
        for (Plan p : combo) s.add(p.signature);
        return Units.join(s, "##");
    }

    public static final class Choice {
        public final List<Solution> alternatives;
        public final List<String> notes;

        Choice(List<Solution> alternatives, List<String> notes) {
            this.alternatives = alternatives;
            this.notes = notes;
        }
    }

    /** Choose up to three distinct alternatives from per-material pools. */
    public static Choice chooseAlternatives(LinkedHashMap<String, List<Plan>> pools, double wm, double wo) {
        List<String> mats = new ArrayList<>(pools.keySet());
        List<Solution> chosen = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (String obj : OBJECTIVES) {
            Map<String, List<Plan>> ranked = new LinkedHashMap<>();
            for (String m : mats) {
                List<Plan> pool = pools.get(m);
                ranked.put(m, sortByKey(pool, rankKey(obj, pool, wm, wo)));
            }
            List<Plan> found = null;
            List<Plan> first = pick(mats, ranked, null, 0);
            String firstSig = comboSig(first);
            if (!used.contains(firstSig)) found = first;
            else {
                Solution same = null;
                for (Solution c : chosen) if (c.signature.equals(firstSig)) { same = c; break; }
                notes.add("The best plan for \"" + objectiveLabel(obj) + "\" is the same as \"" + (same != null ? same.label : "another option")
                        + "\"; the next-best distinct plan for this goal is shown instead.");
            }
            int maxRank = 0;
            for (String m : mats) maxRank = Math.max(maxRank, ranked.get(m).size());
            for (int r = 1; found == null && r < maxRank; r++) {
                for (String m : mats) {
                    if (r >= ranked.get(m).size()) continue;
                    List<Plan> combo = pick(mats, ranked, m, r);
                    if (!used.contains(comboSig(combo))) {
                        found = combo;
                        break;
                    }
                }
            }
            if (found == null) {
                notes.add("No distinct plan was found for \"" + objectiveLabel(obj)
                        + "\": the best plan for this goal is the same as an alternative already shown.");
                continue;
            }
            Solution sol = makeSolution(obj, found);
            used.add(sol.signature);
            chosen.add(sol);
        }
        if (chosen.size() < 3)
            notes.add("Only " + chosen.size() + " distinct feasible plan" + (chosen.size() == 1 ? "" : "s") + " found within the search limit. "
                    + "This happens when the demand allows few different layouts; no plans were invented to fill the gap.");
        return new Choice(chosen, notes);
    }

    private static List<Plan> pick(List<String> mats, Map<String, List<Plan>> ranked, String altMat, int altRank) {
        List<Plan> out = new ArrayList<>();
        for (String m : mats) out.add(ranked.get(m).get(m.equals(altMat) ? altRank : 0));
        return out;
    }

    public static OptimizeResult optimize(Problem problem) {
        return optimize(problem, new Options());
    }

    public static OptimizeResult optimize(Problem problem, Options opts) {
        long t0 = System.currentTimeMillis();
        SolverSettings s = problem.settings;
        OptimizeResult res = new OptimizeResult();
        res.issues = Validate.validateProblem(problem);
        if (res.hasErrors()) {
            res.notes.add("Fix the input errors before optimizing.");
            res.elapsedMs = System.currentTimeMillis() - t0;
            return res;
        }

        Units.Rng rng = new Units.Rng(s.seed == null ? 12345 : s.seed);
        Set<String> matSet = new LinkedHashSet<>();
        for (PartDemand p : problem.parts) matSet.add(p.materialId);
        List<String> matIds = new ArrayList<>(matSet);
        int totalParts = 0;
        for (PartDemand p : problem.parts) totalParts += p.qty();
        LinkedHashMap<String, List<Plan>> pools = new LinkedHashMap<>();
        List<String> notes = new ArrayList<>();
        int evaluated = 0, invalid = 0;
        boolean cancelled = false, timedOut = false;
        long lastYield = System.currentTimeMillis();
        long start = t0;
        long end = t0 + (long) s.timeLimitMs;

        for (int mi = 0; mi < matIds.size(); mi++) {
            String mid = matIds.get(mi);
            List<PartDemand> parts = new ArrayList<>();
            int matParts = 0;
            for (PartDemand p : problem.parts)
                if (p.materialId.equals(mid)) {
                    parts.add(p);
                    matParts += p.qty();
                }
            List<StockItem> stock = new ArrayList<>();
            for (StockItem x : problem.stock) if (x.materialId.equals(mid) && x.quantity > 0) stock.add(x);
            Material material = problem.material(mid);
            double share = (double) matParts / totalParts;
            int remainingMats = matIds.size() - mi;
            long deadline = mi == matIds.size() - 1 ? end
                    : (long) Math.min(end, start + Math.max((end - start) * share, (double) (end - start) / remainingMats));
            String kind = parts.get(0).kind;
            boolean shaped = Validate.hasShapes(parts);
            Engine.CandidateSource gen;
            if (Engine.KIND_1D.equals(kind))
                gen = shaped ? new MiterSolver1D(mid, material, parts, stock, s, rng, deadline) : new Solver1D(mid, parts, stock, s, rng, deadline);
            else if (SolverSettings.CNC.equals(s.cuttingMethod) && shaped)
                gen = interleave(new NestSolver(mid, material, parts, stock, s, rng, deadline), new ShapedSolver2D(mid, material, parts, stock, s, rng, deadline));
            else gen = new ShapedSolver2D(mid, material, parts, stock, s, rng, deadline);
            LinkedHashMap<String, Plan> pool = new LinkedHashMap<>();
            Verify.Context vctx = new Verify.Context(problem.materials, problem.stock, problem.parts, s);
            String matName = material != null ? material.name : mid;
            for (; ; ) {
                if (opts.isCancelled != null && opts.isCancelled.isCancelled()) {
                    cancelled = true;
                    break;
                }
                Plan plan = gen.next();
                if (plan == null) break;
                evaluated++;
                if (!pool.containsKey(plan.signature)) {
                    List<String> errs = Verify.verifyPlan(plan, vctx);
                    if (!errs.isEmpty()) invalid++;
                    else pool.put(plan.signature, plan);
                }
                if (pool.size() > 400) prunePool(pool, s.balancedMaterialWeight, s.balancedOperationsWeight);
                if (System.currentTimeMillis() - lastYield > 40) {
                    Double bestU = null;
                    for (Plan p : pool.values())
                        if (p.isComplete() && (bestU == null || p.metrics.utilization > bestU)) bestU = p.metrics.utilization;
                    if (opts.onProgress != null)
                        opts.onProgress.onProgress(new ProgressInfo("Optimizing " + matName + " (" + (mi + 1) + "/" + matIds.size() + ")",
                                Math.min(1, (System.currentTimeMillis() - t0) / s.timeLimitMs), evaluated, bestU));
                    lastYield = System.currentTimeMillis();
                }
            }
            if (System.currentTimeMillis() >= deadline - 5) timedOut = true;
            pools.put(mid, new ArrayList<>(pool.values()));
            if (pool.isEmpty())
                notes.add("No valid plan could be produced for " + matName + (cancelled ? " before the run was cancelled" : "") + ".");
            start = System.currentTimeMillis();
            if (cancelled) break;
        }
        if (invalid > 0) notes.add(invalid + " candidate plan(s) failed independent validation and were discarded.");
        boolean full = pools.size() == matIds.size();
        for (List<Plan> p : pools.values()) if (p.isEmpty()) full = false;
        res.candidatesEvaluated = evaluated;
        res.cancelled = cancelled;
        res.timedOut = timedOut;
        if (!full) {
            if (cancelled) notes.add("Run cancelled before every material had a plan. Run again to get a complete result.");
            res.notes = notes;
            res.elapsedMs = System.currentTimeMillis() - t0;
            return res;
        }
        Choice ch = chooseAlternatives(pools, s.balancedMaterialWeight, s.balancedOperationsWeight);
        if (cancelled) notes.add("Run cancelled: showing the best validated plans found so far.");
        for (Map.Entry<String, List<Plan>> e : pools.entrySet()) {
            Material m = problem.material(e.getKey());
            for (Plan p : e.getValue())
                if (p.provenMinimumStock) {
                    notes.add((m != null ? m.name : e.getKey()) + ": the minimum number of stock pieces is proven (lower bound reached).");
                    break;
                }
        }
        res.alternatives = ch.alternatives;
        List<String> all = new ArrayList<>(ch.notes);
        all.addAll(notes);
        res.notes = all;
        res.elapsedMs = System.currentTimeMillis() - t0;
        return res;
    }

    /** Take candidates from several sources in turn. */
    static Engine.CandidateSource interleave(final Engine.CandidateSource... sources) {
        final List<Engine.CandidateSource> live = new ArrayList<>(java.util.Arrays.asList(sources));
        return new Engine.CandidateSource() {
            int k = 0;

            @Override
            public Plan next() {
                while (!live.isEmpty()) {
                    if (k >= live.size()) k = 0;
                    Plan p = live.get(k).next();
                    if (p == null) {
                        live.remove(k);
                        continue;
                    }
                    k++;
                    return p;
                }
                return null;
            }
        };
    }

    private static void prunePool(LinkedHashMap<String, Plan> pool, double wm, double wo) {
        List<Plan> all = new ArrayList<>(pool.values());
        Set<String> keep = new HashSet<>();
        for (String obj : OBJECTIVES) {
            List<Plan> sorted = sortByKey(all, rankKey(obj, all, wm, wo));
            for (int i = 0; i < Math.min(60, sorted.size()); i++) keep.add(sorted.get(i).signature);
        }
        List<String> keys = new ArrayList<>(pool.keySet());
        for (String k : keys) if (!keep.contains(k)) pool.remove(k);
    }
}
