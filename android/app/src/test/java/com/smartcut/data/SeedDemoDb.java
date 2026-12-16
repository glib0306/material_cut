package com.smartcut.data;

import com.smartcut.core.Fixtures;
import com.smartcut.core.Optimizer;
import com.smartcut.core.Problem;
import com.smartcut.data.Records.MaterialRec;
import com.smartcut.data.Records.PartRec;
import com.smartcut.data.Records.ProjectRec;
import com.smartcut.data.Records.StockRec;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.io.FileWriter;
import java.util.Arrays;

/**
 * Dev tool, skipped unless SMARTCUT_SEED_DB is set: writes a demo smartcut.db (glass windows + aluminium profiles,
 * already optimized) for screenshots on a device. Not part of the app.
 */
public class SeedDemoDb {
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

    @Test
    public void seed() throws Exception {
        String out = System.getenv("SMARTCUT_SEED_DB");
        Assume.assumeTrue(out != null && !out.isEmpty());
        File f = new File(out);
        if (f.exists() && !f.delete()) throw new IllegalStateException("cannot replace " + f);
        JdbcDb db = new JdbcDb(f);
        Schema.create(db, Fixtures.read("schema.sql"));
        db.update("PRAGMA user_version = 1");
        Repository repo = new Repository(db);

        MaterialRec glass = new MaterialRec();
        glass.name = "Glass 6mm";
        glass.kind = "2d";
        glass.thickness = 6.0;
        glass = repo.saveMaterial(glass);
        StockRec sheet = new StockRec();
        sheet.materialId = glass.id;
        sheet.label = "Glass 3000×6000";
        sheet.length = 6000;
        sheet.width = 3000.0;
        sheet.quantity = 40;
        sheet.unitPrice = 180.0;
        sheet.currency = "USD";
        repo.saveStock(sheet);

        MaterialRec alu = new MaterialRec();
        alu.name = "Aluminum Profile";
        alu.kind = "1d";
        alu = repo.saveMaterial(alu);
        StockRec bar = new StockRec();
        bar.materialId = alu.id;
        bar.label = "Profile 6 m";
        bar.length = 6000;
        bar.quantity = 60;
        bar.unitPrice = 24.0;
        bar.currency = "USD";
        repo.saveStock(bar);

        ProjectRec prj = repo.createProject("Office windows – Block A", "ACME Offices", null, null);
        repo.addParts(prj.id, Arrays.asList(
                part("A", "Window A", glass.id, 1200, 1500.0, 20),
                part("B", "Window B", glass.id, 900, 1200.0, 25),
                part("C", "Window C", glass.id, 600, 900.0, 30),
                part("D", "Door panel D", glass.id, 1500, 2000.0, 12),
                part("F1", "Frame rail", alu.id, 1500, null, 40),
                part("F2", "Frame post", alu.id, 2100, null, 24),
                part("F3", "Mullion", alu.id, 900, null, 30)));
        repo.createProject("Shop front – Unit 3", "Corner Bakery", null, null);
        Problem p = repo.buildProblem(prj.id);
        Problem q = CoreJsonRoundTrip.copy(p);
        q.settings.timeLimitMs = 3000;
        repo.saveAlternatives(prj.id, p, Optimizer.optimize(q));

        try (FileWriter w = new FileWriter(new File(f.getParentFile(), "ui.xml"))) {
            w.write("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    <string name=\"project\">" + prj.id + "</string>\n</map>\n");
        }
        System.out.println("seeded " + f);
    }
}
