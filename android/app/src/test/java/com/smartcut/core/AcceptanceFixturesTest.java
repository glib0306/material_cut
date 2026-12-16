package com.smartcut.core;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** Runs every case of shared/fixtures/acceptance.json and shapes.json with the checks of desktop/test/run.ts. */
@RunWith(Parameterized.class)
public class AcceptanceFixturesTest {

    @Parameterized.Parameters(name = "{0}")
    public static Collection<Object[]> data() throws Exception {
        List<Object[]> out = new ArrayList<>();
        for (JSONArray a : new JSONArray[]{Fixtures.cases(), Fixtures.shapeCases()})
            for (int i = 0; i < a.length(); i++) out.add(new Object[]{a.getJSONObject(i).getString("id") + " " + a.getJSONObject(i).getString("title"), a.getJSONObject(i)});
        return out;
    }

    private final JSONObject c;

    public AcceptanceFixturesTest(String name, JSONObject c) {
        this.c = c;
    }

    @Test
    public void fixture() throws Exception {
        Problem problem = Fixtures.toProblem(c);
        OptimizeResult r = Optimizer.optimize(problem);
        JSONObject e = c.getJSONObject("expect");
        List<String> errCodes = new ArrayList<>();
        StringBuilder msgs = new StringBuilder();
        for (InputIssue i : r.issues) {
            if (i.isError()) errCodes.add(i.code);
            msgs.append(i.message).append(" | ");
        }
        JSONArray errors = e.getJSONArray("errors");
        for (int i = 0; i < errors.length(); i++)
            assertTrue("expected error " + errors.getString(i) + ", got " + errCodes, errCodes.contains(errors.getString(i)));
        if (errors.length() == 0) assertTrue("unexpected errors: " + msgs, errCodes.isEmpty());
        JSONArray warnings = e.optJSONArray("warnings");
        if (warnings != null)
            for (int i = 0; i < warnings.length(); i++) {
                boolean found = false;
                for (InputIssue is : r.issues) if (is.code.equals(warnings.getString(i))) found = true;
                assertTrue("expected warning " + warnings.getString(i), found);
            }
        int minAlt = e.getInt("minAlternatives");
        assertTrue("expected >= " + minAlt + " alternatives, got " + r.alternatives.size() + ": " + r.notes, r.alternatives.size() >= minAlt);
        if (e.has("maxAlternatives") && !e.isNull("maxAlternatives"))
            assertTrue("expected <= " + e.getInt("maxAlternatives") + " alternatives", r.alternatives.size() <= e.getInt("maxAlternatives"));
        if (e.has("noteContains")) {
            String needle = e.getString("noteContains");
            boolean found = false;
            for (String n : r.notes) if (n.contains(needle)) found = true;
            assertTrue("expected a note containing \"" + needle + "\"; notes: " + r.notes, found);
        }
        if (e.optBoolean("distinct", false)) {
            Set<String> sigs = new HashSet<>();
            for (Solution a : r.alternatives) sigs.add(a.signature);
            assertEquals("alternatives are not distinct", r.alternatives.size(), sigs.size());
        }
        for (Solution a : r.alternatives)
            for (Plan p : a.plans) {
                List<String> errs = Verify.verifyPlan(p, problem);
                assertTrue("returned plan failed validation: " + errs, errs.isEmpty());
            }
        if (r.alternatives.isEmpty()) return;
        Plan best = r.alternatives.get(0).plans.get(0);
        PlanMetrics m = best.metrics;
        JSONObject eb = e.optJSONObject("best");
        if (eb != null) {
            for (java.util.Iterator<String> it = eb.keys(); it.hasNext(); ) {
                String k = it.next();
                if (k.equals("status")) assertEquals("status", eb.getString(k), best.status);
                else if (k.equals("provenMinimumStock")) assertEquals("provenMinimumStock", eb.getBoolean(k), best.provenMinimumStock);
                else assertEquals(k, eb.getDouble(k), metric(m, k), 1e-6);
            }
        }
        if (e.has("hasAngle") && !e.isNull("hasAngle")) {
            int want = e.getInt("hasAngle");
            boolean found = false;
            for (Pattern pt : best.patterns)
                for (Placement pl : pt.placements) if (pl.angle != null && pl.angle == want) found = true;
            assertTrue("expected a part turned " + want + "°", found);
        }
        if (e.optBoolean("hasFlip", false)) {
            boolean found = false;
            for (Pattern pt : best.patterns)
                for (Placement pl : pt.placements) if (pl.flip) found = true;
            assertTrue("expected a part turned over", found);
        }
        JSONArray fa = e.optJSONArray("finishedApprox");
        if (fa != null) assertEquals("finished", fa.getDouble(0), m.finished, fa.getDouble(1));
        if (e.has("maxStockPieces"))
            assertTrue("used " + m.stockPiecesUsed + " sheets, more than " + e.getInt("maxStockPieces"), m.stockPiecesUsed <= e.getInt("maxStockPieces"));
        JSONObject sh = e.optJSONObject("shortage");
        if (sh != null) {
            Shortage s = null;
            for (Shortage x : best.shortages) if (x.partId.equals(sh.getString("partId"))) s = x;
            assertNotNull("shortage for " + sh.getString("partId"), s);
            assertEquals("missing for " + sh.getString("partId"), sh.getInt("missing"), s.missing);
        }
        if (e.optBoolean("zeroGapLayoutRejected", false)) {
            // Build the zero-allowance single-sheet layout and check the validator rejects it under the allowance.
            Problem zero = Fixtures.toProblem(c);
            zero.settings.scoringAllowance = 0;
            OptimizeResult r0 = Optimizer.optimize(zero);
            Plan layout = r0.alternatives.get(0).plans.get(0);
            assertEquals("zero-gap layout should use one sheet", 1, layout.metrics.stockPiecesUsed);
            List<String> errs = Verify.verifyPlan(layout, problem);
            assertTrue("zero-gap layout should be infeasible with a 3 mm allowance", !errs.isEmpty());
        }
    }

    static double metric(PlanMetrics m, String k) {
        switch (k) {
            case "stockPiecesUsed": return m.stockPiecesUsed;
            case "consumed": return m.consumed;
            case "finished": return m.finished;
            case "reusableRemnant": return m.reusableRemnant;
            case "scrap": return m.scrap;
            case "processLoss": return m.processLoss;
            case "utilization": return m.utilization;
            case "wastePercent": return m.wastePercent;
            case "cutCount": return m.cutCount;
            case "distinctPatterns": return m.distinctPatterns;
            case "operations": return m.operations;
            case "partsRequired": return m.partsRequired;
            case "partsProduced": return m.partsProduced;
            default: throw new IllegalArgumentException("unknown metric " + k);
        }
    }
}
