package com.smartcut.data;

import com.smartcut.core.Fixtures;
import com.smartcut.core.Material;
import com.smartcut.core.OptimizeResult;
import com.smartcut.core.Optimizer;
import com.smartcut.core.PartDemand;
import com.smartcut.core.Pattern;
import com.smartcut.core.Placement;
import com.smartcut.core.Plan;
import com.smartcut.core.Problem;
import com.smartcut.core.Shape;
import com.smartcut.data.Records.MaterialRec;
import com.smartcut.data.Records.PartRec;
import com.smartcut.data.Records.ProjectRec;
import com.smartcut.data.Records.SolutionRec;
import com.smartcut.data.Records.StockRec;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Port of the desktop repo test "Shapes: schema v1 database migrates to v2; shapes and profile height round-trip
 * through save, solve and export/import", plus the CoreJson round trip of the new plan fields.
 */
public class ShapesRepositoryTest {

    private static PartRec part(String code, String mat, double len, Double wid, int qty, Shape shape) {
        PartRec p = new PartRec();
        p.code = code;
        p.name = code;
        p.materialId = mat;
        p.length = len;
        p.width = wid;
        p.quantity = qty;
        p.shape = shape;
        return p;
    }

    private static boolean hasColumn(Db db, String table, String column) {
        for (Row r : db.query("PRAGMA table_info(" + table + ")")) if (column.equals(r.str("name"))) return true;
        return false;
    }

    private static String schemaVersion(Db db) {
        return db.query("SELECT value FROM meta WHERE key = 'schema_version'").get(0).str("value");
    }

    @Test
    public void v1DatabaseUpgradesToV2() throws Exception {
        String sql = Fixtures.read("schema.sql");
        // A v1 database: the old tables without the new columns.
        String v1 = sql.replaceAll("\\s*profile_height REAL,[^\\n]*", "").replaceAll("\\s*shape_json   TEXT,[^\\n]*", "");
        assertFalse("test setup: v1 schema still has the new columns", v1.matches("(?s).*(profile_height REAL|shape_json +TEXT).*"));
        File f = File.createTempFile("smartcut-v1-", ".db");
        f.deleteOnExit();
        JdbcDb old = new JdbcDb(f);
        Schema.create(old, v1);
        old.update("UPDATE meta SET value = '1' WHERE key = 'schema_version'");
        assertFalse(hasColumn(old, "materials", "profile_height"));
        // data written by the old version survives the upgrade
        Repository r1 = new Repository(old);
        old.update("INSERT INTO materials(id, name, kind, thickness, has_grain, note, created_at, updated_at) VALUES ('m1','Old bar','1d',NULL,0,NULL,'x','x')");
        assertEquals(1, r1.count("materials"));

        Db db = new JdbcDb(f); // reopen, as SQLiteOpenHelper.onUpgrade(1, 2) would
        Schema.upgrade(db);
        assertEquals("2", schemaVersion(db));
        assertTrue(hasColumn(db, "materials", "profile_height"));
        assertTrue(hasColumn(db, "parts", "shape_json"));
        Schema.upgrade(db); // idempotent
        assertEquals("2", schemaVersion(db));
        Repository repo = new Repository(db);
        MaterialRec back = repo.getMaterial("m1");
        assertEquals("Old bar", back.name);
        assertNull(back.profileHeight);
        // a fresh database is created at v2 directly
        assertEquals("2", schemaVersion(JdbcDb.createTemp()));
    }

    @Test
    public void shapesAndProfileHeightRoundTrip() throws Exception {
        Repository repo = new Repository(JdbcDb.createTemp());
        MaterialRec t = new MaterialRec();
        t.name = "Tube 40";
        t.kind = "1d";
        t.profileHeight = 40.0;
        MaterialRec tube = repo.saveMaterial(t);
        assertEquals(40.0, tube.profileHeight, 0);
        MaterialRec pm = new MaterialRec();
        pm.name = "Ply";
        pm.kind = "2d";
        pm.profileHeight = 30.0; // ignored for sheets
        MaterialRec ply = repo.saveMaterial(pm);
        assertNull(ply.profileHeight);
        StockRec s1 = new StockRec();
        s1.materialId = tube.id;
        s1.length = 6000;
        s1.quantity = 3;
        repo.saveStock(s1);
        StockRec s2 = new StockRec();
        s2.materialId = ply.id;
        s2.length = 2440;
        s2.width = 1220.0;
        s2.quantity = 3;
        repo.saveStock(s2);
        ProjectRec prj = repo.createProject("Shapes", null, null, null);
        try {
            repo.savePart(prj.id, part("BAD", ply.id, 100, 100.0, 1, Shape.lshape(200, 10)));
            fail("invalid shape is refused");
        } catch (UserError e) {
            assertTrue(e.getMessage(), e.getMessage().contains("notch"));
        }
        repo.addParts(prj.id, Arrays.asList(
                part("F", tube.id, 900, null, 4, Shape.miter(45, 45)),
                part("C", ply.id, 500, 500.0, 2, new Shape(Shape.CIRCLE)),
                part("R", ply.id, 600, 400.0, 1, Shape.rect())));
        List<PartRec> parts = repo.listParts(prj.id);
        assertEquals(Shape.CIRCLE, find(parts, "C").shape.type);
        assertNull("rectangle stored as null", find(parts, "R").shape);
        assertNull(repo.db.query("SELECT shape_json FROM parts WHERE code = 'R'").get(0).str("shape_json"));
        assertEquals(45, find(parts, "F").shape.left, 0);

        Problem problem = repo.buildProblem(prj.id);
        assertEquals(40.0, problem.material(tube.id).profileHeight, 0);
        Problem q = CoreJsonRoundTrip.copy(problem);
        assertEquals("profile height survives the problem JSON", 40.0, q.material(tube.id).profileHeight, 0);
        for (PartDemand d : q.parts) if (d.name.equals("F")) assertEquals(Shape.MITER, d.shape.type);
        q.settings.timeLimitMs = 400;
        OptimizeResult r = Optimizer.optimize(q);
        assertTrue("no plan: " + r.notes + " " + r.issues, r.alternatives.size() > 0);
        List<SolutionRec> sols = repo.saveAlternatives(prj.id, problem, r);
        SolutionRec stored = repo.getSolution(sols.get(0).id);
        assertTrue("stored plan revalidates against the stored snapshot: " + repo.revalidate(stored), repo.revalidate(stored).isEmpty());
        assertEquals("plans round-trip through CoreJson", CoreJson.plansToJson(r.alternatives.get(0).plans).toString(),
                CoreJson.plansToJson(stored.plans).toString());
        boolean scrapByDiff = false, angled = false;
        for (Plan p : stored.plans)
            for (Pattern pt : p.patterns) {
                scrapByDiff |= pt.scrapByDifference;
                for (Placement pl : pt.placements) angled |= pl.angle != null;
            }
        assertTrue(scrapByDiff);
        assertTrue("2D shaped placements carry a turn angle", angled);

        // export / import into the same database (materials reused) and into a fresh one (materials created)
        ProjectTransfer tr = new ProjectTransfer(repo);
        JSONObject doc = tr.exportProject(prj.id, "test");
        JSONArray mats = doc.getJSONArray("materials");
        boolean phExported = false;
        for (int i = 0; i < mats.length(); i++) phExported |= mats.getJSONObject(i).optDouble("profileHeight", 0) == 40;
        assertTrue(phExported);
        ProjectRec copy = tr.importProject(Json.obj(doc.toString()), false);
        List<PartRec> back = repo.listParts(copy.id);
        assertEquals(Shape.MITER, find(back, "F").shape.type);
        assertEquals(Shape.CIRCLE, find(back, "C").shape.type);
        assertNull(find(back, "R").shape);

        Repository other = new Repository(JdbcDb.createTemp());
        ProjectRec imp = new ProjectTransfer(other).importProject(Json.obj(doc.toString()), false);
        List<PartRec> ob = other.listParts(imp.id);
        assertEquals(Shape.MITER, find(ob, "F").shape.type);
        assertEquals(40.0, other.getMaterial(find(ob, "F").materialId).profileHeight, 0);
        assertFalse(other.listSolutions(imp.id, false).isEmpty());
    }

    @Test
    public void oldJsonWithoutShapeFieldsStillLoads() throws Exception {
        JSONObject pl = new JSONObject().put("partId", "a").put("x", 0).put("y", 0).put("len", 100).put("wid", 50).put("rotated", false);
        JSONObject pat = new JSONObject().put("stockId", "s").put("stockLength", 1000).put("stockWidth", 500).put("repeat", 1)
                .put("placements", new JSONArray().put(pl)).put("remnants", new JSONArray()).put("cuts", new JSONArray())
                .put("cutCount", 2).put("cutCountEstimated", true);
        Pattern p = CoreJson.patternFromJson(pat);
        assertNull(p.placements.get(0).angle);
        assertFalse(p.placements.get(0).flip);
        assertNull(p.placements.get(0).blank);
        assertFalse(p.scrapByDifference);
        // and the new fields are written only when set
        JSONObject again = CoreJson.patternToJson(p);
        assertFalse(again.has("scrapByDifference"));
        assertFalse(again.getJSONArray("placements").getJSONObject(0).has("angle"));
        Placement q = p.placements.get(0);
        q.angle = 180;
        q.blank = "B1";
        q.flip = true;
        p.scrapByDifference = true;
        Pattern r = CoreJson.patternFromJson(Json.obj(CoreJson.patternToJson(p).toString()));
        assertEquals(Integer.valueOf(180), r.placements.get(0).angle);
        assertEquals("B1", r.placements.get(0).blank);
        assertTrue(r.placements.get(0).flip);
        assertTrue(r.scrapByDifference);
        // a material and part without the new fields
        Material m = CoreJson.materialFromJson(new JSONObject().put("id", "m").put("name", "M").put("kind", "1d"));
        assertNull(m.profileHeight);
        PartDemand d = CoreJson.partFromJson(new JSONObject().put("id", "a").put("name", "A").put("materialId", "m").put("kind", "2d")
                .put("length", 10).put("width", 5).put("quantity", 1));
        assertNull(d.shape);
        Shape c = CoreJson.shapeFromJson(new JSONObject("{\"type\":\"custom\",\"points\":[[0,0],[500,0],[250,400]]}"));
        assertNotNull(c);
        assertEquals(3, c.points.size());
        assertEquals(com.smartcut.core.EngineExtraTest.canon("{\"type\":\"custom\",\"points\":[[0,0],[500,0],[250,400]]}"),
                com.smartcut.core.EngineExtraTest.canon(CoreJson.shapeToJson(c).toString()));
    }

    private static PartRec find(List<PartRec> parts, String code) {
        for (PartRec p : parts) if (p.code.equals(code)) return p;
        throw new AssertionError("part " + code + " missing");
    }
}
