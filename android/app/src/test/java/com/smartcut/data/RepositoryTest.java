package com.smartcut.data;

import com.smartcut.core.Engine;
import com.smartcut.core.OptimizeResult;
import com.smartcut.core.Optimizer;
import com.smartcut.core.Problem;
import com.smartcut.data.Records.MaterialRec;
import com.smartcut.data.Records.PartRec;
import com.smartcut.data.Records.ProjectRec;
import com.smartcut.data.Records.RemnantRec;
import com.smartcut.data.Records.SolutionRec;
import com.smartcut.data.Records.StockRec;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Repository tests over the real shared schema (desktop repo.test.ts: AT-04, AT-08, FR-14, FR-18). */
public class RepositoryTest {
    private Repository repo;
    private MaterialRec alu;
    private StockRec bar;
    private ProjectRec prj;

    private static PartRec part(String code, String name, String mat, double len, Double wid, int qty) {
        PartRec p = new PartRec();
        p.code = code;
        p.name = name;
        p.materialId = mat;
        p.length = len;
        p.width = wid;
        p.quantity = qty;
        return p;
    }

    @Before
    public void seed() throws Exception {
        repo = new Repository(JdbcDb.createTemp());
        MaterialRec m = new MaterialRec();
        m.name = "Aluminium profile";
        m.kind = "1d";
        alu = repo.saveMaterial(m);
        StockRec s = new StockRec();
        s.materialId = alu.id;
        s.length = 6000;
        s.quantity = 10;
        s.unitPrice = 30.0;
        s.currency = "USD";
        s.label = "Profile 6 m";
        bar = repo.saveStock(s);
        prj = repo.createProject("Window frames", null, null, null);
        repo.addParts(prj.id, Arrays.asList(part("A", "Rail A", alu.id, 2000, null, 2), part("B", "Rail B", alu.id, 1000, null, 1)));
    }

    private SolutionRec optimizeAndSave(String projectId) {
        Problem p = repo.buildProblem(projectId);
        Problem q = CoreJsonRoundTrip.copy(p);
        q.settings.timeLimitMs = 300;
        OptimizeResult r = Optimizer.optimize(q);
        return repo.saveAlternatives(projectId, p, r).get(0);
    }

    private static void throwsUser(Runnable fn, String needle, String msg) {
        try {
            fn.run();
        } catch (UserError e) {
            assertTrue(msg + ": message \"" + e.getMessage() + "\" lacks " + needle, e.getMessage().contains(needle));
            return;
        }
        fail(msg + ": expected a UserError");
    }

    @Test
    public void projectCodesAreSequential() {
        assertEquals("PRJ-0001", prj.code);
        assertEquals("PRJ-0002", repo.createProject("Second", null, null, null).code);
        ProjectRec dup = repo.duplicateProject(prj.id);
        assertEquals("PRJ-0003", dup.code);
        assertEquals(2, repo.listParts(dup.id).size());
        assertEquals(1, dup.revision);
        repo.setProjectStatus(dup.id, "archived");
        assertEquals(2, repo.listProjects(null, false).size());
        assertEquals("draft", repo.setProjectStatus(dup.id, "draft").status);
    }

    @Test
    public void at08InventoryUpdatedExactlyOnce() {
        final SolutionRec best = optimizeAndSave(prj.id);
        throwsUser(() -> repo.confirmProduction(best.id, null), "Approve", "confirm before approval");
        repo.approveSolution(best.id);
        Records.ProductionInput in = new Records.ProductionInput();
        in.note = "shift 1";
        Records.ProductionResult res = repo.confirmProduction(best.id, in);
        assertEquals("produced", res.solution.approval);
        assertEquals(9, repo.getStock(bar.id).quantity);
        List<RemnantRec> rems = repo.listRemnants(null, "available");
        assertEquals(1, rems.size());
        assertEquals(991, rems.get(0).length, 1e-9);
        assertEquals(1, rems.get(0).quantity);
        throwsUser(() -> repo.confirmProduction(best.id, null), "already confirmed", "second confirmation");
        assertEquals("repeat confirmation must not deduct again", 9, repo.getStock(bar.id).quantity);
        assertEquals("repeat confirmation must not add remnants again", 1, repo.listRemnants(null, null).size());
        assertEquals(2, repo.count("stock_movements"));
        assertEquals("completed", repo.getProject(prj.id).status);
    }

    @Test
    public void at08bRemnantsOfferedToNextJobAndConsumed() {
        SolutionRec s1 = optimizeAndSave(prj.id);
        repo.approveSolution(s1.id);
        repo.confirmProduction(s1.id, null);
        ProjectRec prj2 = repo.createProject("Second job", null, null, null);
        repo.savePart(prj2.id, part("S", "Short", alu.id, 900, null, 1));
        Problem p2 = repo.buildProblem(prj2.id);
        boolean offered = false;
        for (com.smartcut.core.StockItem s : p2.stock) if (s.isRemnant) offered = true;
        assertTrue("remnant should be offered as stock", offered);
        SolutionRec s2 = optimizeAndSave(prj2.id);
        assertTrue("remnant should be used first", s2.plans.get(0).patterns.get(0).stockId.startsWith("rem:"));
        repo.approveSolution(s2.id);
        repo.confirmProduction(s2.id, null);
        RemnantRec used = null;
        for (RemnantRec r : repo.listRemnants(null, null)) if (Math.abs(r.length - 991) < 1e-9) used = r;
        assertEquals("used", used.status);
        assertEquals(0, used.quantity);
    }

    @Test
    public void at04IncompleteCannotBeApprovedAndChangeInvalidatesApproval() {
        ProjectRec prj2 = repo.createProject("Too big", null, null, null);
        repo.savePart(prj2.id, part("X", "X", alu.id, 5000, null, 20));
        final SolutionRec sol = optimizeAndSave(prj2.id);
        assertEquals("incomplete", sol.status);
        throwsUser(() -> repo.approveSolution(sol.id), "incomplete", "approve incomplete");

        final SolutionRec s1 = optimizeAndSave(prj.id);
        repo.approveSolution(s1.id);
        int rev = repo.getProject(prj.id).revision;
        repo.savePart(prj.id, part("C", "C", alu.id, 500, null, 1));
        assertEquals(rev + 1, repo.getProject(prj.id).revision);
        SolutionRec after = repo.getSolution(s1.id);
        assertEquals("candidate", after.approval);
        assertFalse("approval should be invalidated by the change", after.current);
        throwsUser(() -> repo.approveSolution(s1.id), "changed", "approve stale plan");
    }

    @Test
    public void settingsChangeBumpsRevision() {
        int rev = repo.getProject(prj.id).revision;
        com.smartcut.core.SolverSettings s = repo.getProject(prj.id).settings;
        s.kerf = 4;
        ProjectRec p = repo.saveProjectSettings(prj.id, s);
        assertEquals(rev + 1, p.revision);
        assertEquals(4, p.settings.kerf, 0);
    }

    @Test
    public void approvalRefusedWhenInventoryNoLongerCoversPlan() {
        final SolutionRec s = optimizeAndSave(prj.id);
        StockRec st = repo.getStock(bar.id);
        st.quantity = 0;
        repo.saveStock(st);
        throwsUser(() -> repo.approveSolution(s.id), "inventory", "approve without stock");
    }

    @Test
    public void bulkPartsAreAllOrNothing() {
        int before = repo.listParts(prj.id).size();
        try {
            repo.addParts(prj.id, Arrays.asList(part("D", "D", alu.id, 100, null, 1), part("E", "E", alu.id, -5, null, 1)));
            fail("expected error");
        } catch (UserError e) {
            assertTrue(e.getMessage(), e.getMessage().contains("Row 2") && e.getMessage().contains("length"));
        }
        assertEquals(before, repo.listParts(prj.id).size());
        throwsUser(() -> repo.savePart(prj.id, part("A", "dup", alu.id, 100, null, 1)), "already exists", "duplicate code");
    }

    @Test
    public void unknownPriceStaysNull() {
        StockRec s = new StockRec();
        s.materialId = alu.id;
        s.length = 3000;
        s.quantity = 2;
        StockRec saved = repo.saveStock(s);
        assertEquals(null, saved.unitPrice);
        assertEquals(null, saved.currency);
    }

    @Test
    public void fr18ProjectExportImportRoundTrip() {
        SolutionRec s1 = optimizeAndSave(prj.id);
        repo.approveSolution(s1.id);
        ProjectTransfer t = new ProjectTransfer(repo);
        JSONObject doc = Json.obj(t.exportProject(prj.id, "SmartCut Android test").toString());
        ProjectRec imported = t.importProject(doc, false);
        assertEquals("PRJ-0001-IMPORTED-1", imported.code);
        assertEquals(2, repo.listParts(imported.id).size());
        assertEquals(1, repo.listMaterials().size()); // reused by id
        List<SolutionRec> sols = repo.listSolutions(imported.id, false);
        assertTrue(sols.size() >= 1);
        for (SolutionRec s : sols) assertEquals("approval never moves between devices", "candidate", s.approval);
        // plan part ids are remapped to the new project's parts, so the stored plan still validates
        assertTrue(repo.revalidate(sols.get(0)).isEmpty());
        assertEquals(1, repo.listStock(null).size()); // stock not merged unless chosen
        t.importProject(doc, true);
        assertEquals(2, repo.listStock(null).size());
    }

    @Test
    public void importRejectsForeignFiles() {
        throwsUser(() -> new ProjectTransfer(repo).importProject(Json.obj("{\"format\":\"other\"}"), false), "not a SmartCut project", "bad format");
    }

    @Test
    public void foreignKeysAreEnforced() {
        try {
            repo.db.update("INSERT INTO parts(id, project_id, code, name, material_id, kind, length, quantity) VALUES ('x','nope','c','n','nope','1d',1,1)");
            fail("foreign key violation expected");
        } catch (RuntimeException expected) {
            // ok
        }
        assertEquals(Engine.SOLVER_VERSION, repo.getSolution(optimizeAndSave(prj.id).id).solverVersion);
    }
}
