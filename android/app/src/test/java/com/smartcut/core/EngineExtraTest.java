package com.smartcut.core;

import com.smartcut.data.CoreJson;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** The extra engine tests of desktop/test/run.ts. */
public class EngineExtraTest {

    private static Plan deepCopy(Plan p) throws Exception {
        return CoreJson.planFromJson(new JSONObject(CoreJson.planToJson(p).toString()));
    }

    private static boolean anyContains(List<String> errs, String needle) {
        for (String e : errs) if (e.contains(needle)) return true;
        return false;
    }

    @Test
    public void validatorCatchesOverlapOutOfBoundsAndOverUse() throws Exception {
        Problem problem = Fixtures.toProblem(Fixtures.caseById("AT-02a"));
        OptimizeResult r = Optimizer.optimize(problem);
        Plan base = r.alternatives.get(0).plans.get(0);
        assertTrue("base plan valid", Verify.verifyPlan(base, problem).isEmpty());

        Plan plan = deepCopy(base);
        List<Placement> pl = plan.patterns.get(0).placements;
        pl.get(1).x = pl.get(0).x;
        pl.get(1).y = pl.get(0).y; // overlap
        assertTrue("overlap not detected", anyContains(Verify.verifyPlan(plan, problem), "overlap"));

        Plan p2 = deepCopy(base);
        p2.patterns.get(0).placements.get(0).x = 5000;
        assertTrue("out-of-bounds not detected", anyContains(Verify.verifyPlan(p2, problem), "outside"));

        Plan p3 = deepCopy(base);
        p3.patterns.get(0).repeat = 101;
        assertTrue("stock over-use not detected", anyContains(Verify.verifyPlan(p3, problem), "available"));
    }

    private static Placement R(double x, double y, double len, double wid) {
        return new Placement("p", x, y, len, wid, false);
    }

    @Test
    public void guillotineChecker() {
        assertTrue("two stacked rectangles are guillotine", Verify.isGuillotine(Arrays.asList(R(0, 0, 2, 1), R(0, 1, 2, 1)), 0));
        // Pinwheel: classic non-guillotine arrangement of four rectangles around a centre square.
        List<Placement> pin = Arrays.asList(R(0, 0, 2, 1), R(2, 0, 1, 2), R(1, 2, 2, 1), R(0, 1, 1, 2), R(1, 1, 1, 1));
        assertFalse("pinwheel is not guillotine", Verify.isGuillotine(pin, 0));
    }

    @Test
    public void guillotineOnlySettingsReturnGuillotineLayouts() throws Exception {
        Problem problem = Fixtures.toProblem(Fixtures.caseById("SCREEN-2D"));
        problem.settings.guillotine = true;
        problem.settings.timeLimitMs = 1500;
        OptimizeResult r = Optimizer.optimize(problem);
        assertTrue(r.alternatives.size() >= 1);
        for (Solution a : r.alternatives)
            for (Plan p : a.plans)
                for (Pattern pt : p.patterns) assertTrue("non-guillotine layout returned", Verify.isGuillotine(pt.placements, 3));
        Pattern pt = r.alternatives.get(0).plans.get(0).patterns.get(0);
        assertTrue("guillotine layouts carry an exact cut sequence", pt.cuts.size() == pt.cutCount && !pt.cutCountEstimated);
    }

    @Test
    public void cancellationKeepsBestValidatedResult() throws Exception {
        Problem problem = Fixtures.toProblem(Fixtures.caseById("SCREEN-2D"));
        problem.settings.timeLimitMs = 20000;
        final long t = System.currentTimeMillis();
        Optimizer.Options o = new Optimizer.Options();
        o.isCancelled = new Engine.CancelCheck() {
            @Override
            public boolean isCancelled() {
                return System.currentTimeMillis() - t > 600;
            }
        };
        OptimizeResult r = Optimizer.optimize(problem, o);
        assertTrue("run should report cancellation", r.cancelled);
        assertTrue("cancel should stop the run quickly", System.currentTimeMillis() - t < 5000);
        assertTrue("best plan so far should be kept", r.alternatives.size() >= 1);
    }

    @Test
    public void remnantStockIsUsedFirstWhenPreferred() throws Exception {
        Problem problem = new Problem();
        problem.kind = "1d";
        problem.materials.add(new Material("alu", "Alu", "1d"));
        problem.stock.add(new StockItem("new", "alu", "1d", 6000, null, 5));
        StockItem rem = new StockItem("rem", "alu", "1d", 1500, null, 1);
        rem.isRemnant = true;
        problem.stock.add(rem);
        problem.parts.add(new PartDemand("a", "a", "alu", "1d", 1400, null, 1));
        problem.settings.timeLimitMs = 300;
        OptimizeResult r = Optimizer.optimize(problem);
        Plan best = r.alternatives.get(0).plans.get(0);
        assertEquals("expected remnant to be used", "rem", best.patterns.get(0).stockId);
    }

    @Test
    public void unknownPricesAreNotTreatedAsZero() throws Exception {
        OptimizeResult r = Optimizer.optimize(Fixtures.toProblem(Fixtures.caseById("AT-01")));
        PlanMetrics m = r.alternatives.get(0).metrics;
        assertNull("material cost must be null when price is unknown", m.materialCost);
        assertNull("total cost must be null when price is unknown", m.totalCost);
        assertTrue("cost note must explain the unknown price", m.costNote.contains("unknown"));
    }

    @Test
    public void rngMatchesTypeScriptMulberry32() {
        // First outputs of makeRng(12345) from units.ts, computed with Node.
        Units.Rng rng = new Units.Rng(12345);
        assertEquals(0.97972826776094735, rng.next(), 1e-15);
        assertEquals(0.30675226449966431, rng.next(), 1e-15);
        assertEquals(0.48420542152598500, rng.next(), 1e-15);
    }

    @Test
    public void metricIdentityHoldsForEveryAlternative() throws Exception {
        Problem problem = Fixtures.toProblem(Fixtures.caseById("AT-03a"));
        problem.settings.timeLimitMs = 800;
        OptimizeResult r = Optimizer.optimize(problem);
        for (Solution s : r.alternatives) {
            PlanMetrics m = s.metrics;
            assertEquals(m.consumed, m.finished + m.reusableRemnant + m.scrap + m.processLoss, 1e-3);
            assertTrue(m.materialCost != null); // all prices known in AT-03a
        }
    }

    private static String shapeText(Shape s) {
        return s == null ? "null" : canon(CoreJson.shapeToJson(s).toString());
    }

    /** JSON object text with sorted keys and numbers written like JavaScript, so key order does not matter. */
    public static String canon(String json) {
        try {
            JSONObject o = new JSONObject(json);
            java.util.TreeMap<String, String> m = new java.util.TreeMap<>();
            for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) {
                String k = it.next();
                Object v = o.get(k);
                m.put(k, v instanceof Number ? Units.num(((Number) v).doubleValue()) : String.valueOf(v));
            }
            return m.toString();
        } catch (org.json.JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    public void importTextForShapes() {
        assertNull(Shapes.parseShapeText("", "", 100, 50));
        assertNull(Shapes.parseShapeText("Rectangle", "", 100, 50));
        assertEquals(canon("{\"type\":\"trapezoid\",\"top\":600,\"offset\":300}"), shapeText(Shapes.parseShapeText("trapezoid", "top=600; offset=300", 1200, 800)));
        assertEquals(canon("{\"type\":\"triangle\",\"apex\":0}"), shapeText(Shapes.parseShapeText("Right triangle", "", 100, 50)));
        assertEquals(canon("{\"type\":\"polygon\",\"sides\":6}"), shapeText(Shapes.parseShapeText("hexagon", "", 100, 87)));
        assertEquals(canon("{\"type\":\"miter\",\"left\":45,\"right\":45}"), shapeText(Shapes.parseShapeText("mitre", "45/45", 900, 0)));
        assertEquals(canon("{\"type\":\"lshape\",\"cutLength\":200,\"cutWidth\":150}"),
                shapeText(Shapes.parseShapeText("l-shape", "cut_length=200 cut_width=150", 500, 400)));
        assertEquals(canon("{\"type\":\"custom\",\"points\":[[0,0],[500,0],[250,400]]}"), shapeText(Shapes.parseShapeText("custom", "0,0 500,0 250,400", 500, 400)));
        boolean threw = false;
        try {
            Shapes.parseShapeText("banana", "", 1, 1);
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        assertTrue("unknown shape refused", threw);
    }

    @Test
    public void shapeGeometryBasics() {
        // exact areas and circumscribed outlines
        assertEquals(Math.PI * 300 * 300 / 4, Shapes.shapeArea(new Shape(Shape.CIRCLE), 300, 300), 1e-9);
        assertEquals(30000, Shapes.shapeArea(Shape.triangle(0), 300, 200), 1e-9);
        assertTrue(Shapes.polygonArea(Shapes.shapePolygon(new Shape(Shape.CIRCLE), 300, 300)) >= Math.PI * 150 * 150);
        assertEquals("Circle \u00d8600", Shapes.describeShape(new Shape(Shape.CIRCLE), 600.0, 600.0));
        assertEquals("Mitre 45\u00b0 / 45\u00b0", Shapes.describeShape(Shape.miter(45, 45)));
        // 45/45 mitre on a 50 mm profile: long point 1000, short edge 900, net 950; turned over it nests with one cut
        PartDemand m = new PartDemand("M", "M", "t", "1d", 1000, null, 1);
        m.shape = Shape.miter(45, 45);
        Shapes.MiterGeo g = Shapes.miterGeometry(m, 50, false);
        assertEquals(1000, g.extent, 1e-9);
        assertEquals(950, g.netLength, 1e-9);
        assertEquals(3 * Math.sqrt(2), Shapes.kerfAlong(3, 45), 1e-9);
        // clearance between outlines is Euclidean
        Shapes.Shape2 a = Shapes.mkShape(Shapes.placedPolygon(squarePart(), 0, 0, 0));
        Shapes.Shape2 b = Shapes.mkShape(Shapes.placedPolygon(squarePart(), 102, 102, 0));
        assertFalse(Shapes.tooClose(a, b, 2.5));
        assertTrue(Shapes.tooClose(a, b, 3));
        assertFalse(Shapes.isSimplePolygon(Arrays.asList(new double[]{0, 0}, new double[]{100, 100}, new double[]{100, 0}, new double[]{0, 100})));
    }

    private static PartDemand squarePart() {
        return new PartDemand("q", "q", "m", "2d", 100, 100.0, 1);
    }
}
