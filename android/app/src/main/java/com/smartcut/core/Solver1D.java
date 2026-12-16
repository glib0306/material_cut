package com.smartcut.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 1D cutting stock (bars, profiles, pipes), port of solver1d.ts.
 * First Fit Decreasing, Best Fit Decreasing, and a sequential pattern heuristic that builds each pattern with a
 * bounded-knapsack dynamic programme and repeats it as often as demand allows. Integer units of 0.1 mm.
 */
public final class Solver1D implements Engine.CandidateSource {
    private final String materialId;
    private final List<PartDemand> parts;
    private final List<StockItem> stock;
    private final SolverSettings settings;
    private final Units.Rng rng;
    private final long deadline;

    private final int[] P; // part lengths (int)
    private final int[] D; // demand
    private final int[] U; // usable stock length (int)
    private final int[] A; // availability
    private final int g;
    private final boolean[] remnantFirst;

    private static final class Bar {
        int t;
        int load;
        final List<Integer> items = new ArrayList<>();

        Bar(int t) {
            this.t = t;
        }
    }

    private static final class RawBar {
        final int t;
        final List<Integer> items;
        final int repeat;

        RawBar(int t, List<Integer> items, int repeat) {
            this.t = t;
            this.items = items;
            this.repeat = repeat;
        }
    }

    public Solver1D(String materialId, List<PartDemand> parts, List<StockItem> stock, SolverSettings s, Units.Rng rng, long deadline) {
        this.materialId = materialId;
        this.parts = parts;
        this.stock = stock;
        this.settings = s;
        this.rng = rng;
        this.deadline = deadline;
        this.g = Units.toInt(Validate.cutGap(s));
        P = new int[parts.size()];
        D = new int[parts.size()];
        for (int i = 0; i < parts.size(); i++) {
            P[i] = Units.toInt(parts.get(i).length);
            D[i] = parts.get(i).qty();
        }
        U = new int[stock.size()];
        A = new int[stock.size()];
        remnantFirst = new boolean[stock.size()];
        for (int j = 0; j < stock.size(); j++) {
            StockItem st = stock.get(j);
            U[j] = Units.toInt(st.length - 2 * s.trim);
            A[j] = st.qty();
            remnantFirst[j] = st.isRemnant && s.preferRemnants;
        }
    }

    public Integer lowerBound() {
        if (stock.size() != 1) return null;
        double cap = U[0] + g;
        double tot = 0;
        for (int i = 0; i < P.length; i++) tot += (double) D[i] * (P[i] + g);
        return (int) Math.ceil(tot / cap - 1e-9);
    }

    private double noiseFactor(double noise) {
        return 1 + (noise != 0 ? (rng.next() - 0.5) * noise : 0);
    }

    /** First/Best Fit Decreasing over individual pieces. {@code noise} > 0 perturbs the order. */
    public Plan fitDecreasing(boolean best, boolean openSmallest, double noise) {
        final List<Integer> items = new ArrayList<>();
        for (int i = 0; i < P.length; i++) for (int k = 0; k < D[i]; k++) items.add(i);
        final double[] key = new double[items.size()];
        for (int k = 0; k < items.size(); k++) key[k] = P[items.get(k)] * noiseFactor(noise);
        List<Integer> order = new ArrayList<>();
        for (int k = 0; k < items.size(); k++) order.add(k);
        Collections.sort(order, new Comparator<Integer>() {
            @Override
            public int compare(Integer a, Integer b) {
                return Double.compare(key[b], key[a]);
            }
        });
        int[] avail = A.clone();
        List<Bar> bars = new ArrayList<>();
        for (int k : order) {
            int i = items.get(k);
            int p = P[i];
            int chosen = -1;
            long bestRem = Long.MAX_VALUE;
            for (int b = 0; b < bars.size(); b++) {
                int rem = U[bars.get(b).t] - bars.get(b).load - p;
                if (rem >= 0) {
                    if (!best) {
                        chosen = b;
                        break;
                    }
                    if (rem < bestRem) {
                        bestRem = rem;
                        chosen = b;
                    }
                }
            }
            if (chosen < 0) {
                int t = chooseNewStock(p, avail, openSmallest);
                if (t < 0) continue; // unplaced -> reported as shortage
                avail[t]--;
                bars.add(new Bar(t));
                chosen = bars.size() - 1;
            }
            Bar bar = bars.get(chosen);
            bar.items.add(i);
            bar.load += p + g;
        }
        downsize(bars);
        List<RawBar> raw = new ArrayList<>();
        for (Bar b : bars) raw.add(new RawBar(b.t, b.items, 1));
        return toPlan(raw, (best ? "Best" : "First") + " Fit Decreasing" + (openSmallest ? " (small stock)" : "") + (noise != 0 ? " randomised" : ""));
    }

    private int chooseNewStock(int p, int[] avail, boolean smallest) {
        int t = -1;
        // Remnant inventory first when preferred: the smallest remnant that holds the piece.
        for (int j = 0; j < U.length; j++)
            if (remnantFirst[j] && avail[j] > 0 && U[j] >= p && (t < 0 || U[j] < U[t])) t = j;
        if (t >= 0) return t;
        for (int j = 0; j < U.length; j++) {
            if (avail[j] <= 0 || U[j] < p) continue;
            if (t < 0 || (smallest ? U[j] < U[t] : U[j] > U[t])) t = j;
        }
        return t;
    }

    /** After packing, move each bar to the smallest stock size that still holds its content. */
    private void downsize(final List<Bar> bars) {
        if (U.length < 2) return;
        int[] avail = A.clone();
        for (Bar b : bars) avail[b.t]--;
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < bars.size(); i++) order.add(i);
        Collections.sort(order, new Comparator<Integer>() {
            @Override
            public int compare(Integer a, Integer b) {
                return Integer.compare(bars.get(b).load, bars.get(a).load);
            }
        });
        for (int k : order) {
            Bar b = bars.get(k);
            int need = b.load - g;
            avail[b.t]++;
            int t = b.t;
            for (int j = 0; j < U.length; j++)
                if (avail[j] > 0 && U[j] >= need && U[j] < U[t]) t = j;
            b.t = t;
            avail[t]--;
        }
    }

    /**
     * Sequential heuristic: repeatedly pick the best single-bar pattern (bounded knapsack maximising used length,
     * values optionally perturbed) and apply it as many times as demand and stock allow.
     */
    public Plan sequentialPatterns(double valueExp, double noise) {
        int[] Dl = D.clone();
        int[] avail = A.clone();
        List<RawBar> out = new ArrayList<>();
        double[] vals = new double[P.length];
        for (int i = 0; i < P.length; i++) vals[i] = Math.pow(P[i], valueExp) * noiseFactor(noise);
        while (anyPositive(Dl)) {
            if (System.currentTimeMillis() > deadline && !out.isEmpty()) return null; // out of time, discard partial
            int bestT = -1;
            int[] bestCounts = null;
            double bestScore = 0;
            for (int t = 0; t < U.length; t++) {
                if (avail[t] <= 0) continue;
                int[] counts = knapsack(U[t] + g, Dl, vals);
                if (counts == null) continue;
                double used = 0;
                for (int i = 0; i < counts.length; i++) used += (double) counts[i] * P[i];
                double score = used / U[t];
                if (remnantFirst[t]) score += 1; // consume remnants first
                if (bestCounts == null || score > bestScore + 1e-12) {
                    bestT = t;
                    bestCounts = counts;
                    bestScore = score;
                }
            }
            if (bestCounts == null) break; // nothing left fits any available stock -> shortages
            int r = avail[bestT];
            for (int i = 0; i < Dl.length; i++) if (bestCounts[i] > 0) r = Math.min(r, Dl[i] / bestCounts[i]);
            r = Math.max(1, r);
            List<Integer> items = new ArrayList<>();
            for (int i = 0; i < Dl.length; i++) {
                for (int k = 0; k < bestCounts[i]; k++) items.add(i);
                Dl[i] -= bestCounts[i] * r;
            }
            avail[bestT] -= r;
            out.add(new RawBar(bestT, items, r));
        }
        return toPlan(out, "Pattern DP" + (valueExp != 1 ? " (large first)" : "") + (noise != 0 ? " randomised" : ""));
    }

    private static boolean anyPositive(int[] a) {
        for (int v : a) if (v > 0) return true;
        return false;
    }

    private static int gcd(int a, int b) {
        a = Math.abs(a);
        b = Math.abs(b);
        while (b != 0) {
            int t = a % b;
            a = b;
            b = t;
        }
        return a;
    }

    /** Bounded knapsack over integer capacity; returns counts per part type or null if nothing fits. */
    private int[] knapsack(int capacity, int[] Dl, double[] vals) {
        int[] W = new int[P.length];
        for (int i = 0; i < P.length; i++) W[i] = P[i] + g;
        List<Integer> active = new ArrayList<>();
        for (int i = 0; i < W.length; i++) if (Dl[i] > 0 && W[i] <= capacity) active.add(i);
        if (active.isEmpty()) return null;
        // Capacity can be floored to a multiple of the gcd of all weights.
        int G = W[active.get(0)];
        for (int i : active) G = gcd(G, W[i]);
        int C = capacity / G;
        // Binary splitting of bounded counts into 0/1 items.
        List<Integer> itType = new ArrayList<>();
        List<Integer> itMul = new ArrayList<>();
        for (int i : active) {
            int n = Math.min(Dl[i], capacity / W[i]);
            int m = 1;
            while (n > 0) {
                int take = Math.min(m, n);
                itType.add(i);
                itMul.add(take);
                n -= take;
                m *= 2;
            }
        }
        int K = itType.size();
        double[] best = new double[C + 1];
        byte[][] keep = new byte[K][];
        for (int k = 0; k < K; k++) {
            int w = (W[itType.get(k)] / G) * itMul.get(k);
            double v = vals[itType.get(k)] * itMul.get(k);
            byte[] kp = new byte[C + 1];
            for (int c = C; c >= w; c--) {
                double cand = best[c - w] + v;
                if (cand > best[c] + 1e-9) {
                    best[c] = cand;
                    kp[c] = 1;
                }
            }
            keep[k] = kp;
        }
        int c = C;
        int[] counts = new int[P.length];
        boolean any = false;
        for (int k = K - 1; k >= 0; k--) {
            if (keep[k][c] != 0) {
                counts[itType.get(k)] += itMul.get(k);
                c -= (W[itType.get(k)] / G) * itMul.get(k);
                any = true;
            }
        }
        return any ? counts : null;
    }

    private Plan toPlan(List<RawBar> bars, String algorithm) {
        List<Pattern> pats = new ArrayList<>();
        for (RawBar b : bars) {
            List<Integer> items = new ArrayList<>(b.items);
            Collections.sort(items, new Comparator<Integer>() {
                @Override
                public int compare(Integer x, Integer y) {
                    if (P[y] != P[x]) return Integer.compare(P[y], P[x]);
                    return Integer.compare(x, y);
                }
            });
            List<String> ids = new ArrayList<>();
            List<Double> lens = new ArrayList<>();
            for (int i : items) {
                ids.add(parts.get(i).id);
                lens.add(Units.fromInt(P[i]));
            }
            Pattern pat = Layout.layoutBar(stock.get(b.t), ids, lens, settings);
            pat.repeat = b.repeat;
            pats.add(pat);
        }
        return Layout.buildPlan(Engine.KIND_1D, materialId, algorithm, pats, parts, stock, settings, lowerBound());
    }

    // ---- candidate generator (deterministic variants first, then randomised ones until the deadline) ----
    private int phase = 0;
    private int iter = 0;

    @Override
    public Plan next() {
        for (; ; ) {
            switch (phase) {
                case 0:
                    phase = 1;
                    return fitDecreasing(false, false, 0);
                case 1:
                    phase = 2;
                    return fitDecreasing(true, false, 0);
                case 2:
                    phase = 3;
                    return fitDecreasing(true, true, 0);
                case 3: {
                    phase = 4;
                    Plan a = sequentialPatterns(1, 0);
                    if (a != null) return a;
                    break;
                }
                case 4: {
                    phase = 5;
                    Plan b = sequentialPatterns(1.08, 0);
                    if (b != null) return b;
                    break;
                }
                case 5: {
                    if (System.currentTimeMillis() < deadline && iter < 400) {
                        iter++;
                        if (iter % 3 == 0) return fitDecreasing(iter % 2 == 0, false, 0.15);
                        Plan p = sequentialPatterns(1 + rng.next() * 0.1, 0.06);
                        if (p != null) return p;
                        break;
                    }
                    phase = 6;
                    return null;
                }
                default:
                    return null;
            }
        }
    }
}
