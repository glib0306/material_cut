package com.smartcut.data;

import com.smartcut.core.Optimizer;
import com.smartcut.core.Problem;
import com.smartcut.core.SolverSettings;
import com.smartcut.data.Records.MaterialRec;
import com.smartcut.data.Records.PartRec;
import com.smartcut.data.Records.ProjectRec;
import com.smartcut.data.Records.SolutionRec;
import com.smartcut.data.Records.StockRec;
import com.smartcut.report.Report;
import com.smartcut.report.ReportBuilder;

import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** App-level settings: defaults for new projects and the company name on reports. */
public class AppDefaultsTest {
    @Test
    public void newProjectsStartWithSavedDefaultsAndOldOnesKeepTheirs() throws Exception {
        Repository repo = new Repository(JdbcDb.createTemp());
        ProjectRec before = repo.createProject("Before", null, null, null);
        AppSettings as = repo.getAppSettings();
        as.defaultSolver = new SolverSettings();
        as.defaultSolver.cuttingMethod = SolverSettings.GLASS;
        as.defaultSolver.scoringAllowance = 0.5;
        as.defaultSolver.minRemnant = 250;
        as.companyName = "ACME Glass";
        repo.saveAppSettings(as);

        AppSettings back = repo.getAppSettings();
        assertEquals("ACME Glass", back.companyName);
        ProjectRec after = repo.createProject("After", null, null, null);
        assertEquals(SolverSettings.GLASS, after.settings.cuttingMethod);
        assertEquals(0.5, after.settings.scoringAllowance, 1e-9);
        assertEquals(250, after.settings.minRemnant, 1e-9);
        assertEquals(SolverSettings.SAW, repo.getProject(before.id).settings.cuttingMethod);
    }

    @Test
    public void companyNameHeadsTheReportOnlyWhenSet() throws Exception {
        Repository repo = new Repository(JdbcDb.createTemp());
        MaterialRec m = new MaterialRec();
        m.name = "Profile";
        m.kind = "1d";
        m = repo.saveMaterial(m);
        StockRec s = new StockRec();
        s.materialId = m.id;
        s.length = 6000;
        s.quantity = 2;
        repo.saveStock(s);
        ProjectRec p = repo.createProject("R", null, null, null);
        PartRec a = new PartRec();
        a.code = "A";
        a.name = "A";
        a.materialId = m.id;
        a.length = 1000;
        a.quantity = 2;
        repo.addParts(p.id, Collections.singletonList(a));
        Problem prob = repo.buildProblem(p.id);
        prob.settings.timeLimitMs = 200;
        SolutionRec sol = repo.saveAlternatives(p.id, prob, Optimizer.optimize(prob)).get(0);

        Report with = ReportBuilder.build(repo.getProject(p.id), sol, "2026-12-16 10:00", "ACME Glass");
        assertEquals("Company", with.header.get(0)[0]);
        assertEquals("ACME Glass", with.header.get(0)[1]);
        Report without = ReportBuilder.build(repo.getProject(p.id), sol, "2026-12-16 10:00", "  ");
        for (String[] h : without.header) assertFalse("Company".equals(h[0]));
        assertTrue(without.header.size() == with.header.size() - 1);
    }
}
