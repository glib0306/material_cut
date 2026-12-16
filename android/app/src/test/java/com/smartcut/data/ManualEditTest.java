package com.smartcut.data;

import com.smartcut.core.Editing;
import com.smartcut.core.Fixtures;
import com.smartcut.core.OptimizeResult;
import com.smartcut.core.Optimizer;
import com.smartcut.core.Pattern;
import com.smartcut.core.Placement;
import com.smartcut.core.Plan;
import com.smartcut.core.Problem;
import com.smartcut.data.Records.MaterialRec;
import com.smartcut.data.Records.PartRec;
import com.smartcut.data.Records.ProjectRec;
import com.smartcut.data.Records.SolutionRec;
import com.smartcut.data.Records.StockRec;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** FR-15 manual layout edit: Editing.editPattern (port of editing.ts) and Repository.saveManualSolution. */
public class ManualEditTest {

    private static PartRec part(String code, String mat, double len, Double wid, int qty) {
        PartRec p = new PartRec();
        p.code = code;
        p.name = code;
        p.materialId = mat;
        p.length = len;
        p.width = wid;
        p.quantity = qty;
        return p;
    }

    private static List<Placement> copy(List<Placement> in) {
        List<Placement> out = new ArrayList<>();
        for (Placement p : in) out.add(p.copy());
        return out;
    }

    private static SolutionRec optimize(Repository repo, String projectId) {
        Problem p = repo.buildProblem(projectId);
        Problem q = CoreJsonRoundTrip.copy(p);
        q.settings.timeLimitMs = 300;
        OptimizeResult r = Optimizer.optimize(q);
        return repo.saveAlternatives(projectId, p, r).get(0);
    }

    @Test
    public void reorder1dBarIsRevalidatedSavedAndApprovable() throws Exception {
        Repository repo = new Repository(JdbcDb.createTemp());
        MaterialRec m = new MaterialRec();
        m.name = "Profile";
        m.kind = "1d";
        m = repo.saveMaterial(m);
        StockRec s = new StockRec();
        s.materialId = m.id;
        s.length = 6000;
        s.quantity = 5;
        repo.saveStock(s);
        ProjectRec prj = repo.createProject("Frames", null, null, null);
        List<PartRec> parts = new ArrayList<>();
        parts.add(part("A", m.id, 2500, null, 1));
        parts.add(part("B", m.id, 1200, null, 1));
        repo.addParts(prj.id, parts);
        SolutionRec sol = optimize(repo, prj.id);

        Plan plan = sol.plans.get(0);
        Pattern pat = plan.patterns.get(0);
        assertEquals(2, pat.placements.size());
        String firstBefore = pat.placements.get(0).partId;
        // swap the order on the bar
        List<Placement> edited = copy(pat.placements);
        double x0 = edited.get(0).x;
        edited.get(0).x = edited.get(1).x + 1;
        edited.get(1).x = x0;
        Editing.Result r = Editing.editPattern(sol.inputSnapshot, plan, 0, edited);
        assertTrue("errors: " + r.errors, r.errors.isEmpty());
        Pattern after = r.plan.patterns.get(r.patternIndex);
        assertFalse(firstBefore.equals(after.placements.get(0).partId));
        assertEquals(0.0, after.placements.get(0).x, 1e-9);

        List<Plan> plans = new ArrayList<>(sol.plans);
        plans.set(0, r.plan);
        SolutionRec manual = repo.saveManualSolution(prj.id, sol.id, plans);
        assertTrue(manual.manualEdit);
        assertTrue(manual.label.endsWith("(manual edit)"));
        assertEquals("candidate", manual.approval);
        assertEquals("approved", repo.approveSolution(manual.id).approval);
    }

    @Test
    public void moving2dPartOverlapIsReportedAndRefused() throws Exception {
        Repository repo = new Repository(JdbcDb.createTemp());
        MaterialRec m = new MaterialRec();
        m.name = "Plywood";
        m.kind = "2d";
        m = repo.saveMaterial(m);
        StockRec s = new StockRec();
        s.materialId = m.id;
        s.length = 1000;
        s.width = 1000.0;
        s.quantity = 2;
        repo.saveStock(s);
        ProjectRec prj = repo.createProject("Panels", null, null, null);
        repo.addParts(prj.id, Collections.singletonList(part("P", m.id, 400, 300.0, 2)));
        SolutionRec sol = optimize(repo, prj.id);
        Plan plan = sol.plans.get(0);
        int pi = -1;
        for (int i = 0; i < plan.patterns.size(); i++) if (plan.patterns.get(i).placements.size() == 2) pi = i;
        assertTrue("expected both parts on one sheet", pi >= 0);
        Pattern pat = plan.patterns.get(pi);

        // 1) put the second part on top of the first: invalid, and the repository refuses it
        List<Placement> bad = copy(pat.placements);
        bad.get(1).x = bad.get(0).x;
        bad.get(1).y = bad.get(0).y;
        Editing.Result r = Editing.editPattern(sol.inputSnapshot, plan, pi, bad);
        assertFalse(r.errors.isEmpty());
        List<Plan> plans = new ArrayList<>(sol.plans);
        plans.set(0, r.plan);
        try {
            repo.saveManualSolution(prj.id, sol.id, plans);
            fail("overlapping layout was saved");
        } catch (UserError e) {
            assertTrue(e.getMessage().contains("not valid"));
        }

        // 2) move it to a free corner and rotate it: valid, remnants recomputed
        List<Placement> good = copy(pat.placements);
        Placement mv = good.get(1);
        double l = mv.len;
        mv.len = mv.wid;
        mv.wid = l;
        mv.rotated = !mv.rotated;
        mv.x = 1000 - mv.len;
        mv.y = 1000 - mv.wid;
        if (Math.abs(good.get(0).x - mv.x) < 500 && Math.abs(good.get(0).y - mv.y) < 500) {
            good.get(0).x = 0;
            good.get(0).y = 0;
        }
        Editing.Result ok = Editing.editPattern(sol.inputSnapshot, plan, pi, good);
        assertTrue("errors: " + ok.errors, ok.errors.isEmpty());
        Pattern np = ok.plan.patterns.get(ok.patternIndex);
        assertEquals(mv.x, np.placements.get(1).x, 1e-9);
        assertFalse(np.remnants.isEmpty());
        plans.set(0, ok.plan);
        SolutionRec saved = repo.saveManualSolution(prj.id, sol.id, plans);
        assertTrue(saved.manualEdit);
        assertTrue(repo.revalidate(saved).isEmpty());
    }

    /** Port of "Shaped plans: manual edit keeps turn angles and blanks; moving a part onto another is rejected". */
    @Test
    public void shapedPlanEditKeepsAnglesAndBlanks() throws Exception {
        Problem problem = Fixtures.toProblem(Fixtures.shapeCaseById("SH-01"));
        Problem fast = CoreJsonRoundTrip.copy(problem);
        fast.settings.timeLimitMs = 300;
        OptimizeResult r = Optimizer.optimize(fast);
        Plan plan = r.alternatives.get(0).plans.get(0);
        List<Placement> pls = plan.patterns.get(0).placements;
        Editing.Result same = Editing.editPattern(problem, plan, 0, copy(pls));
        assertTrue("unchanged edit should pass: " + same.errors, same.errors.isEmpty());
        boolean turned = false;
        for (Placement p : same.plan.patterns.get(0).placements) if (p.angle != null && p.angle == 180) turned = true;
        assertTrue("turn angle kept", turned);
        assertEquals("finished area kept", plan.metrics.finished, same.plan.metrics.finished, 1e-6);
        List<Placement> moved = copy(pls);
        moved.get(2).y = pls.get(0).y;
        moved.get(2).blank = "X";
        Editing.Result bad = Editing.editPattern(problem, plan, 0, moved);
        assertFalse("overlapping edit must be rejected", bad.errors.isEmpty());
    }
}
