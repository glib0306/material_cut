package com.smartcut.report;

import com.smartcut.core.Layout;
import com.smartcut.core.Shapes;
import com.smartcut.core.Validate;
import com.smartcut.core.Material;
import com.smartcut.core.PartDemand;
import com.smartcut.core.Pattern;
import com.smartcut.core.Placement;
import com.smartcut.core.Plan;
import com.smartcut.core.PlanMetrics;
import com.smartcut.core.Remnant;
import com.smartcut.core.SolverSettings;
import com.smartcut.core.StockItem;
import com.smartcut.core.Units;
import com.smartcut.data.Records.ProjectRec;
import com.smartcut.data.Records.SolutionRec;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Builds the format-neutral {@link Report} for one stored alternative. Units: millimetres throughout. */
public final class ReportBuilder {
    private ReportBuilder() {}

    public static String fmt(double v, int d) {
        return Units.formatNumber(v, d);
    }

    public static String money(Double v, String currency) {
        if (v == null) return "unknown";
        return fmt(v, 2) + (currency != null ? " " + currency : "");
    }

    public static String partLabel(SolutionRec sol, String partId) {
        for (PartDemand p : sol.inputSnapshot.parts) if (p.id.equals(partId)) return p.name;
        return partId;
    }

    public static String stockLabel(SolutionRec sol, String stockId) {
        for (StockItem s : sol.inputSnapshot.stock)
            if (s.id.equals(stockId)) {
                if (s.label != null && !s.label.isEmpty()) return s.label;
                return "1d".equals(s.kind) ? Units.num(s.length) + " mm" : Units.num(s.length) + " × " + Units.num(s.width == null ? 0 : s.width) + " mm";
            }
        return stockId;
    }

    public static String materialName(SolutionRec sol, String materialId) {
        Material m = sol.inputSnapshot.material(materialId);
        return m != null ? m.name : materialId;
    }

    public static String methodLabel(SolverSettings s) {
        if (SolverSettings.GLASS.equals(s.cuttingMethod)) return "Glass (score & break), scoring allowance " + Units.num(s.scoringAllowance) + " mm";
        if (SolverSettings.SHEAR.equals(s.cuttingMethod)) return "Shear, kerf " + Units.num(s.kerf) + " mm";
        if (SolverSettings.CNC.equals(s.cuttingMethod)) return "CNC contour cutting (true-shape nesting), spacing " + Units.num(s.kerf) + " mm";
        return "Saw, kerf " + Units.num(s.kerf) + " mm";
    }

    /** "no", "yes" (90°), "180°", "270°" or "turned over" (mitred bar). */
    static String turnLabel(Placement pl) {
        if (pl.flip) return "turned over";
        int a = Shapes.normAngle(pl.angle, pl.rotated);
        if (a == 0) return "no";
        if (a == 90) return "yes";
        return a + "°";
    }

    public static Report build(ProjectRec project, SolutionRec sol, String generatedAt) {
        return build(project, sol, generatedAt, null);
    }

    /** As desktop buildReportModel: a non-empty company name heads the report header. */
    public static Report build(ProjectRec project, SolutionRec sol, String generatedAt, String company) {
        Report r = new Report();
        r.title = "SmartCut cutting plan – " + project.code + " " + project.name;
        if (company != null && !company.trim().isEmpty()) r.header.add(new String[]{"Company", company.trim()});
        r.header.add(new String[]{"Project code", project.code});
        r.header.add(new String[]{"Project ID", project.id});
        r.header.add(new String[]{"Project name", project.name});
        if (project.customer != null) r.header.add(new String[]{"Customer", project.customer});
        r.header.add(new String[]{"Input revision", String.valueOf(sol.inputRevision) + (sol.current ? "" : " (project now at revision " + project.revision + ": needs re-optimization)")});
        r.header.add(new String[]{"Alternative", sol.label});
        r.header.add(new String[]{"Approval", sol.approval});
        r.header.add(new String[]{"Generated", generatedAt});
        r.header.add(new String[]{"Units", "Lengths in millimetres (mm); 2D areas in mm²"});

        SolverSettings s = sol.settings;
        r.assumptions.add(new String[]{"Cutting method", methodLabel(s)});
        r.assumptions.add(new String[]{"Edge trim", Units.num(s.trim) + " mm per side"});
        r.assumptions.add(new String[]{"Minimum reusable remnant", Units.num(s.minRemnant) + " mm"});
        r.assumptions.add(new String[]{"Guillotine cuts only", SolverSettings.CNC.equals(s.cuttingMethod) ? "not applicable (contour cutting)" : s.guillotineRequired() ? "yes" : "no"});
        r.assumptions.add(new String[]{"Rotation", s.allowRotation ? "allowed unless the part is fixed or follows the grain" : "not allowed"});
        r.assumptions.add(new String[]{"Setup weight per pattern", Units.num(s.setupWeight)});
        r.assumptions.add(new String[]{"Cost per cut", s.costPerCut == null ? "not set" : Units.num(s.costPerCut)});
        boolean shaped = sol.inputSnapshot != null && Validate.hasShapes(sol.inputSnapshot.parts);
        if (shaped) {
            r.assumptions.add(new String[]{"Shaped parts", SolverSettings.CNC.equals(s.cuttingMethod)
                    ? "True outlines are nested; parts keep one tool width apart. Finished area = true part area."
                    : "Each shaped part is cut from its rectangular blank (bounding box); two identical triangles or trapezoids share one blank, "
                    + "the second turned 180°. Finished area = true part area; the rest of each blank is scrap."});
            r.assumptions.add(new String[]{"Mitred bars", "Length = long point; finished length = average of the two edges. Kerf along the bar = kerf ÷ sin(cut angle)."});
        }
        r.assumptions.add(new String[]{"Solver version", sol.solverVersion});

        PlanMetrics m = sol.metrics;
        boolean all1d = true;
        for (Plan p : sol.plans) if (!"1d".equals(p.kind)) all1d = false;
        String qty = all1d ? " (mm)" : " (mm²)";
        r.summary.add(new String[]{"Status", "complete".equals(sol.status) ? "Complete" : "INCOMPLETE – shortages"});
        r.summary.add(new String[]{"Stock pieces used", String.valueOf(m.stockPiecesUsed)});
        r.summary.add(new String[]{"Material utilization (%)", fmt(m.utilization, 1)});
        r.summary.add(new String[]{"Waste (%)", fmt(m.wastePercent, 1)});
        r.summary.add(new String[]{"Consumed stock" + qty, fmt(m.consumed, 0)});
        r.summary.add(new String[]{"Finished parts" + qty, fmt(m.finished, 0)});
        r.summary.add(new String[]{"Reusable remnants" + qty, fmt(m.reusableRemnant, 0)});
        r.summary.add(new String[]{"Scrap" + qty, fmt(m.scrap, 0)});
        r.summary.add(new String[]{"Process loss (kerf/trim)" + qty, fmt(m.processLoss, 0)});
        r.summary.add(new String[]{"Cuts", (m.cutCountEstimated ? "≈ " : "") + m.cutCount});
        r.summary.add(new String[]{"Distinct patterns", String.valueOf(m.distinctPatterns)});
        r.summary.add(new String[]{"Parts required / produced", m.partsRequired + " / " + m.partsProduced});
        r.summary.add(new String[]{"Material cost", money(m.materialCost, m.currency)});
        r.summary.add(new String[]{"Total cost", m.totalCost == null ? "cost unknown" : money(m.totalCost, m.currency)});
        if (m.costNote != null && !m.costNote.isEmpty()) r.summary.add(new String[]{"Cost note", m.costNote});
        r.notes.addAll(sol.notes);

        Report.Table parts = new Report.Table("Parts: required vs produced", "Parts", "Part", "Material", "Length (mm)", "Width (mm)", "Shape", "Required", "Produced", "Missing");
        Map<String, Integer> produced = new HashMap<>();
        for (Plan p : sol.plans)
            for (Pattern pt : p.patterns)
                for (Placement pl : pt.placements) {
                    Integer n = produced.get(pl.partId);
                    produced.put(pl.partId, (n == null ? 0 : n) + pt.repeat);
                }
        for (PartDemand p : sol.inputSnapshot.parts) {
            Integer n = produced.get(p.id);
            int made = n == null ? 0 : n;
            parts.row(p.name, materialName(sol, p.materialId), p.length, p.width == null ? "" : (Object) p.width,
                    Shapes.describeShape(p.shape, p.length, p.width), p.qty(), made, Math.max(0, p.qty() - made));
        }
        r.tables.add(parts);

        Report.Table patterns = new Report.Table("Cutting patterns", "Patterns", "Pattern", "Material", "Stock", "Stock length (mm)", "Stock width (mm)",
                "Repeat", "Parts per piece", "Cuts per piece", "Utilization (%)");
        Report.Table placements = new Report.Table("Placements", "Placements", "Pattern", "Part", "X (mm)", "Y (mm)", "Length (mm)", "Width (mm)", "Rotated");
        Report.Table remnants = new Report.Table("Remnants", "Remnants", "Pattern", "Length (mm)", "Width (mm)", "Quantity", "Kept as reusable");
        Map<String, Integer> stockUse = new LinkedHashMap<>();
        Map<String, String> stockMat = new HashMap<>();
        Map<String, PartDemand> partById = new HashMap<>();
        if (sol.inputSnapshot != null) for (PartDemand x : sol.inputSnapshot.parts) partById.put(x.id, x);
        int n = 0;
        for (Plan p : sol.plans) {
            boolean d1 = "1d".equals(p.kind);
            Material mat = sol.inputSnapshot == null ? null : sol.inputSnapshot.material(p.materialId);
            Double ph = mat == null ? null : mat.profileHeight;
            for (Pattern pt : p.patterns) {
                n++;
                double size = d1 ? pt.stockLength : pt.stockLength * pt.stockWidth;
                double used = 0;
                for (Placement pl : pt.placements) used += Layout.placedNet(p.kind, pl, partById.get(pl.partId), ph);
                patterns.row(n, materialName(sol, p.materialId), stockLabel(sol, pt.stockId), pt.stockLength, d1 ? "" : (Object) pt.stockWidth, pt.repeat,
                        pt.placements.size(), (pt.cutCountEstimated ? "≈ " : "") + pt.cutCount, Math.round(size > 0 ? used / size * 1000 : 0) / 10.0);
                for (Placement pl : pt.placements)
                    placements.row(n, partLabel(sol, pl.partId), pl.x, d1 ? "" : (Object) pl.y, pl.len, d1 ? "" : (Object) pl.wid, turnLabel(pl));
                for (Remnant rm : pt.remnants)
                    remnants.row(n, rm.len, d1 ? "" : (Object) rm.wid, pt.repeat, rm.reusable ? "yes" : "no (scrap)");
                Integer u = stockUse.get(pt.stockId);
                stockUse.put(pt.stockId, (u == null ? 0 : u) + pt.repeat);
                stockMat.put(pt.stockId, p.materialId);
            }
        }
        r.tables.add(patterns);
        r.tables.add(placements);

        Report.Table stock = new Report.Table("Stock consumption", "Stock", "Stock", "Material", "Length (mm)", "Width (mm)", "Pieces used", "Unit price", "Cost");
        for (Map.Entry<String, Integer> e : stockUse.entrySet()) {
            StockItem it = null;
            for (StockItem x : sol.inputSnapshot.stock) if (x.id.equals(e.getKey())) it = x;
            Double price = it == null ? null : it.unitPrice;
            String cur = it == null ? null : it.currency;
            stock.row(stockLabel(sol, e.getKey()) + (it != null && it.isRemnant ? " (remnant)" : ""), materialName(sol, stockMat.get(e.getKey())),
                    it == null ? "" : (Object) it.length, it == null || it.width == null ? "" : (Object) it.width, e.getValue(),
                    money(price, cur), price == null ? "unknown" : money(price * e.getValue(), cur));
        }
        r.tables.add(stock);
        r.tables.add(remnants);

        Report.Table shortages = new Report.Table("Shortages", "Shortages", "Part", "Required", "Produced", "Missing");
        for (Plan p : sol.plans)
            for (com.smartcut.core.Shortage sh : p.shortages) shortages.row(sh.name, sh.required, sh.produced, sh.missing);
        if (!shortages.rows.isEmpty()) r.tables.add(shortages);
        return r;
    }
}
