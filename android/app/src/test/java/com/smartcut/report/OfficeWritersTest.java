package com.smartcut.report;

import com.smartcut.data.JdbcDb;
import com.smartcut.data.Records;
import com.smartcut.data.Repository;
import com.smartcut.core.Optimizer;
import com.smartcut.core.Problem;

import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class OfficeWritersTest {
    private Report report;

    @Before
    public void buildReport() throws Exception {
        Repository repo = new Repository(JdbcDb.createTemp());
        Records.MaterialRec m = new Records.MaterialRec();
        m.name = "Glass 6 mm & <clear>";
        m.kind = "2d";
        m.thickness = 6.0;
        m = repo.saveMaterial(m);
        Records.StockRec s = new Records.StockRec();
        s.materialId = m.id;
        s.length = 6000;
        s.width = 3000.0;
        s.quantity = 10;
        repo.saveStock(s);
        Records.ProjectRec p = repo.createProject("Office test", "ACME", null, null);
        Records.PartRec a = new Records.PartRec();
        a.code = "A";
        a.name = "Window A";
        a.materialId = m.id;
        a.length = 1500;
        a.width = 1200.0;
        a.quantity = 7;
        repo.addParts(p.id, Arrays.asList(a));
        Problem prob = repo.buildProblem(p.id);
        prob.settings.timeLimitMs = 300;
        Records.SolutionRec sol = repo.saveAlternatives(p.id, prob, Optimizer.optimize(prob)).get(0);
        report = ReportBuilder.build(repo.getProject(p.id), sol, "2026-12-16 10:00");
        // 1x1 PNG; the declared pixel size drives the EMU extent.
        byte[] png = com.smartcut.license.Base64Url.decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==");
        report.images.add(new Report.Image("Pattern 1 of 1 – ×1", png, 400, 200));
        report.images.add(new Report.Image("Pattern 2", png, 2000, 1000));
    }

    private static Map<String, byte[]> unzip(byte[] data) throws Exception {
        Map<String, byte[]> out = new HashMap<>();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry e;
            byte[] buf = new byte[8192];
            while ((e = z.getNextEntry()) != null) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                int n;
                while ((n = z.read(buf)) > 0) bo.write(buf, 0, n);
                out.put(e.getName(), bo.toByteArray());
            }
        }
        return out;
    }

    private static void assertWellFormed(Map<String, byte[]> files) throws Exception {
        for (Map.Entry<String, byte[]> e : files.entrySet())
            if (e.getKey().endsWith(".xml") || e.getKey().endsWith(".rels"))
                DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new ByteArrayInputStream(e.getValue()));
    }

    @Test
    public void xlsxHasRequiredPartsAndSheets() throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        XlsxWriter.write(bo, XlsxWriter.sheetsFor(report));
        Map<String, byte[]> f = unzip(bo.toByteArray());
        for (String req : new String[]{"[Content_Types].xml", "_rels/.rels", "xl/workbook.xml", "xl/_rels/workbook.xml.rels", "xl/styles.xml",
                "xl/worksheets/sheet1.xml", "xl/worksheets/sheet6.xml"})
            assertNotNull("missing " + req, f.get(req));
        assertWellFormed(f);
        String wb = new String(f.get("xl/workbook.xml"), StandardCharsets.UTF_8);
        for (String sheet : new String[]{"Summary", "Parts", "Patterns", "Placements", "Stock", "Remnants"})
            assertTrue("sheet " + sheet, wb.contains("name=\"" + sheet + "\""));
        String summary = new String(f.get("xl/worksheets/sheet1.xml"), StandardCharsets.UTF_8);
        assertTrue(summary.contains("millimetres"));
        assertTrue(summary.contains("Material utilization"));
        assertTrue("unknown price stays unknown", summary.contains("cost unknown"));
    }

    @Test
    public void docxHasRequiredPartsAndImages() throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        DocxWriter.write(bo, report);
        Map<String, byte[]> f = unzip(bo.toByteArray());
        for (String req : new String[]{"[Content_Types].xml", "_rels/.rels", "word/document.xml", "word/_rels/document.xml.rels", "word/styles.xml",
                "word/media/image1.png", "word/media/image2.png"})
            assertNotNull("missing " + req, f.get(req));
        assertWellFormed(f);
        String doc = new String(f.get("word/document.xml"), StandardCharsets.UTF_8);
        String rels = new String(f.get("word/_rels/document.xml.rels"), StandardCharsets.UTF_8);
        assertTrue(doc.contains("r:embed=\"rIdImg1\"") && rels.contains("Id=\"rIdImg1\"") && rels.contains("media/image1.png"));
        assertTrue("EMU size of a 400 px image", doc.contains("cx=\"3810000\" cy=\"1905000\""));
        assertTrue("large image is scaled to the text width", doc.contains("cx=\"5943600\" cy=\"2971800\""));
        assertTrue(doc.contains("Office test"));
        assertTrue(doc.contains("Glass 6 mm &amp; &lt;clear&gt;"));
        assertTrue(doc.contains("Input revision"));
        assertTrue(doc.contains("Solver version"));
        assertTrue(new String(f.get("[Content_Types].xml"), StandardCharsets.UTF_8).contains("Extension=\"png\""));
    }

    @Test
    public void htmlReportEmbedsImages() {
        String html = HtmlReport.render(report);
        assertTrue(html.contains("data:image/png;base64,iVBOR"));
        assertTrue(html.contains("Placements"));
        assertEquals("Parts, Patterns, Placements, Stock, Remnants", 5, report.tables.size());
    }
}
