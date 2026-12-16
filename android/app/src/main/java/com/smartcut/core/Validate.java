package com.smartcut.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** FR-04: input validation before solving (validateInput.ts). */
public final class Validate {
    private Validate() {}

    public static boolean isPosNumber(Double v) {
        return v != null && !Double.isNaN(v) && !Double.isInfinite(v) && v > 0;
    }

    public static boolean isNonNegInt(double v) {
        return !Double.isNaN(v) && !Double.isInfinite(v) && Math.floor(v) == v && v >= 0;
    }

    public static double w(Double v) {
        return v == null ? 0 : v;
    }

    public static boolean canRotate(PartDemand part, Material material, SolverSettings s) {
        if (!s.allowRotation) return false;
        if ("fixed".equals(part.rotation)) return false;
        if (material != null && material.hasGrain && part.followGrain) return false;
        return true;
    }

    /** The gap left by one cut, depending on the cutting method. */
    public static double cutGap(SolverSettings s) {
        return SolverSettings.GLASS.equals(s.cuttingMethod) ? s.scoringAllowance : s.kerf;
    }

    /** True when any part of the list has a non-rectangular outline or mitred ends. */
    public static boolean hasShapes(List<PartDemand> parts) {
        for (PartDemand p : parts) if (!Shapes.isRectShape(p.shape)) return true;
        return false;
    }

    /** Length a 1D part takes along the bar (mitred parts: from the first to the last point). */
    public static double barExtent(PartDemand part, Material material) {
        if (Shapes.isRectShape(part.shape) || material == null || !(material.profileHeight != null && material.profileHeight > 0)) return part.length;
        return Math.min(Shapes.miterGeometry(part, material.profileHeight, false).extent, Shapes.miterGeometry(part, material.profileHeight, true).extent);
    }

    public static double usableLength(StockItem stock, SolverSettings s) {
        return stock.length - 2 * s.trim;
    }

    public static double usableWidth(StockItem stock, SolverSettings s) {
        return w(stock.width) - 2 * s.trim;
    }

    public static boolean partFitsStock(PartDemand part, StockItem stock, boolean rot, SolverSettings s) {
        if (Engine.KIND_1D.equals(part.kind)) return part.length <= usableLength(stock, s) + 1e-9;
        double L = usableLength(stock, s);
        double W = usableWidth(stock, s);
        double pw = w(part.width);
        if (part.length <= L + 1e-9 && pw <= W + 1e-9) return true;
        return rot && pw <= L + 1e-9 && part.length <= W + 1e-9;
    }

    private static boolean ge0(double v) {
        return v >= 0; // false for NaN, like !(v >= 0) in TypeScript
    }

    public static List<InputIssue> validateProblem(Problem p) {
        final List<InputIssue> issues = new ArrayList<>();
        SolverSettings s = p.settings;

        if (!ge0(s.kerf)) err(issues, "settings.kerf", "Kerf (blade width) must be zero or positive.", null);
        if (!ge0(s.scoringAllowance)) err(issues, "settings.scoring", "Glass scoring allowance must be zero or positive.", null);
        if (!ge0(s.trim)) err(issues, "settings.trim", "Edge trim must be zero or positive.", null);
        if (!ge0(s.minRemnant)) err(issues, "settings.minRemnant", "Minimum reusable remnant must be zero or positive.", null);
        if (!(s.timeLimitMs > 0)) err(issues, "settings.time", "Time limit must be positive.", null);
        if (s.costPerCut != null && !(s.costPerCut >= 0)) err(issues, "settings.costPerCut", "Cost per cut must be zero or positive.", null);

        Map<String, Material> mats = new HashMap<>();
        for (Material m : p.materials) mats.put(m.id, m);

        for (StockItem st : p.stock) {
            String name = st.label != null && !st.label.isEmpty() ? st.label : st.id;
            Material m = mats.get(st.materialId);
            if (m == null) err(issues, "stock.material", "Stock \"" + name + "\" refers to an unknown material.", st.id);
            else if (!m.kind.equals(st.kind))
                err(issues, "stock.kind", "Stock \"" + name + "\" is " + st.kind.toUpperCase() + " but material \"" + m.name + "\" is " + m.kind.toUpperCase() + ".", st.id);
            if (!isPosNumber(st.length)) err(issues, "stock.length", "Stock \"" + name + "\": length must be a positive number.", st.id);
            if (Engine.KIND_2D.equals(st.kind) && !isPosNumber(st.width)) err(issues, "stock.width", "Stock \"" + name + "\": width must be a positive number.", st.id);
            if (!isNonNegInt(st.quantity)) err(issues, "stock.qty", "Stock \"" + name + "\": quantity must be a whole number of zero or more.", st.id);
            if (st.unitPrice != null && !(st.unitPrice >= 0))
                err(issues, "stock.price", "Stock \"" + name + "\": unit price must be zero or positive, or left empty when unknown.", st.id);
            if (isPosNumber(st.length) && usableLength(st, s) <= 0)
                err(issues, "stock.trim", "Stock \"" + name + "\": edge trim leaves no usable length.", st.id);
            if (Engine.KIND_2D.equals(st.kind) && isPosNumber(st.width) && usableWidth(st, s) <= 0)
                err(issues, "stock.trim", "Stock \"" + name + "\": edge trim leaves no usable width.", st.id);
        }

        Set<String> ids = new HashSet<>();
        for (PartDemand pt : p.parts) {
            String name = pt.name != null && !pt.name.isEmpty() ? pt.name : pt.id;
            if (ids.contains(pt.id)) err(issues, "part.dupId", "Part ID \"" + pt.id + "\" is used more than once.", pt.id);
            ids.add(pt.id);
            Material m = mats.get(pt.materialId);
            if (m == null) err(issues, "part.material", "Part \"" + name + "\" refers to an unknown material.", pt.id);
            else if (!m.kind.equals(pt.kind))
                err(issues, "part.kind", "Part \"" + name + "\" is " + pt.kind.toUpperCase() + " but material \"" + m.name + "\" is " + m.kind.toUpperCase() + ".", pt.id);
            if (!isPosNumber(pt.length)) err(issues, "part.length", "Part \"" + name + "\": length must be a positive number.", pt.id);
            if (Engine.KIND_2D.equals(pt.kind) && !isPosNumber(pt.width)) err(issues, "part.width", "Part \"" + name + "\": width must be a positive number.", pt.id);
            if (!(Math.floor(pt.quantity) == pt.quantity && pt.quantity > 0))
                err(issues, "part.qty", "Part \"" + name + "\": quantity must be a whole number of 1 or more (got " + Units.num(pt.quantity) + ").", pt.id);
            boolean d1 = Engine.KIND_1D.equals(pt.kind);
            if (pt.shape != null && isPosNumber(pt.length) && (d1 || isPosNumber(pt.width))) {
                for (String msg : Shapes.shapeProblems(pt.shape, pt.kind, pt.length, w(pt.width)))
                    err(issues, "part.shape", "Part \"" + name + "\" (" + Shapes.describeShape(pt.shape, pt.length, pt.width) + "): " + msg + ".", pt.id);
                boolean hasH = m != null && m.profileHeight != null && m.profileHeight > 0;
                if (d1 && !Shapes.isRectShape(pt.shape) && m != null && !hasH)
                    err(issues, "part.profileHeight", "Part \"" + name + "\" has mitre ends: set the profile height of material \"" + m.name + "\".", pt.id);
                if (d1 && !Shapes.isRectShape(pt.shape) && hasH) {
                    Shapes.MiterGeo g = Shapes.miterGeometry(pt, m.profileHeight, false);
                    if (Math.min(g.topEnd - g.topStart, g.botEnd - g.botStart) <= 0)
                        err(issues, "part.shape", "Part \"" + name + "\": the mitres meet before the end; the part is too short for these angles and profile height.", pt.id);
                }
            }
        }
        if (SolverSettings.CNC.equals(s.cuttingMethod) && s.guillotine)
            issues.add(new InputIssue("warning", "settings.cncGuillotine", "Edge-to-edge (guillotine) cutting does not apply to CNC contour cutting and is ignored.", null));
        if (p.parts.isEmpty()) err(issues, "parts.empty", "Add at least one part to cut.", null);
        for (InputIssue i : issues) if (i.isError()) return issues;

        for (PartDemand pt : p.parts) {
            Material m = mats.get(pt.materialId);
            List<StockItem> candidates = new ArrayList<>();
            for (StockItem st : p.stock) if (st.materialId.equals(pt.materialId) && st.kind.equals(pt.kind)) candidates.add(st);
            if (candidates.isEmpty()) {
                err(issues, "part.noStock", "Part \"" + pt.name + "\": no stock is registered for material \"" + m.name + "\".", pt.id);
                continue;
            }
            List<StockItem> withQty = new ArrayList<>();
            for (StockItem c : candidates) if (c.quantity > 0) withQty.add(c);
            if (withQty.isEmpty()) {
                err(issues, "part.noStockQty", "Part \"" + pt.name + "\": all stock of material \"" + m.name + "\" has quantity 0.", pt.id);
                continue;
            }
            boolean rot = canRotate(pt, m, s);
            boolean fits = false;
            PartDemand probe = pt;
            if (Engine.KIND_1D.equals(pt.kind)) {
                probe = pt.copy();
                probe.length = barExtent(pt, m);
            }
            for (StockItem st : withQty) if (partFitsStock(probe, st, rot, s)) { fits = true; break; }
            if (!fits) {
                boolean fitsIfRotated = false;
                if (!rot && Engine.KIND_2D.equals(pt.kind))
                    for (StockItem st : withQty) if (partFitsStock(pt, st, true, s)) { fitsIfRotated = true; break; }
                if (fitsIfRotated)
                    err(issues, "part.rotation", "Part \"" + pt.name + "\" fits only when rotated 90°, but rotation is not allowed for it.", pt.id);
                else
                    err(issues, "part.oversize", "Part \"" + pt.name + "\" (" + dims(pt) + ") is larger than every available " + m.name + " stock after edge trim.", pt.id);
            }
        }

        Set<String> matIds = new LinkedHashSet<>();
        for (PartDemand x : p.parts) matIds.add(x.materialId);
        for (String mid : matIds) {
            Material m = mats.get(mid);
            double need = 0, have = 0;
            for (PartDemand x : p.parts)
                if (x.materialId.equals(mid)) need += x.quantity * (Engine.KIND_2D.equals(x.kind) ? Shapes.partArea(x) : barExtent(x, m));
            for (StockItem x : p.stock)
                if (x.materialId.equals(mid))
                    have += x.quantity * usableLength(x, s) * (Engine.KIND_2D.equals(x.kind) ? usableWidth(x, s) : 1);
            if (need > have + 1e-6)
                issues.add(new InputIssue("warning", "stock.shortage", "Material \"" + m.name + "\": the parts need more "
                        + (Engine.KIND_1D.equals(m.kind) ? "length" : "area") + " than all available stock. The plan will report shortages.", null));
        }
        return issues;
    }

    private static void err(List<InputIssue> issues, String code, String message, String itemId) {
        issues.add(new InputIssue("error", code, message, itemId));
    }

    private static String dims(PartDemand p) {
        return Engine.KIND_2D.equals(p.kind) ? Units.num(w(p.width)) + " × " + Units.num(p.length) + " mm" : Units.num(p.length) + " mm";
    }
}
