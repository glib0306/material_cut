package com.smartcut.data;

import com.smartcut.core.Cut;
import com.smartcut.core.Material;
import com.smartcut.core.PartDemand;
import com.smartcut.core.Pattern;
import com.smartcut.core.Placement;
import com.smartcut.core.Plan;
import com.smartcut.core.PlanMetrics;
import com.smartcut.core.Problem;
import com.smartcut.core.Remnant;
import com.smartcut.core.Shape;
import com.smartcut.core.Shapes;
import com.smartcut.core.Shortage;
import com.smartcut.core.SolverSettings;
import com.smartcut.core.StockItem;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** JSON mapping of engine types, field names identical to the desktop engine (types.ts). */
public final class CoreJson {
    private CoreJson() {}

    // ---------- helpers ----------
    static Object num(Double v) {
        if (v == null || v.isNaN() || v.isInfinite()) return JSONObject.NULL;
        return v;
    }

    static Object num(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return JSONObject.NULL;
        return v;
    }

    static Object str(String v) {
        return v == null ? JSONObject.NULL : v;
    }

    public static Double optDouble(JSONObject o, String k) {
        if (!o.has(k) || o.isNull(k)) return null;
        Object v = o.opt(k);
        if (v instanceof Number) return ((Number) v).doubleValue();
        try {
            return Double.parseDouble(String.valueOf(v));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static double getDouble(JSONObject o, String k, double def) {
        Double d = optDouble(o, k);
        return d == null ? def : d;
    }

    public static String optString(JSONObject o, String k) {
        if (!o.has(k) || o.isNull(k)) return null;
        return String.valueOf(o.opt(k));
    }

    // ---------- settings ----------
    public static JSONObject settingsToJson(SolverSettings s) {
        try {
            JSONObject o = new JSONObject();
            o.put("kerf", s.kerf);
            o.put("scoringAllowance", s.scoringAllowance);
            o.put("trim", s.trim);
            o.put("minRemnant", s.minRemnant);
            o.put("allowRotation", s.allowRotation);
            o.put("cuttingMethod", s.cuttingMethod);
            o.put("guillotine", s.guillotine);
            o.put("timeLimitMs", s.timeLimitMs);
            o.put("setupWeight", s.setupWeight);
            o.put("balancedMaterialWeight", s.balancedMaterialWeight);
            o.put("balancedOperationsWeight", s.balancedOperationsWeight);
            o.put("costPerCut", num(s.costPerCut));
            o.put("preferRemnants", s.preferRemnants);
            o.put("seed", num(s.seed));
            return o;
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Defaults merged with the given (possibly partial) object, like {...DEFAULT_SETTINGS, ...o}. */
    public static SolverSettings settingsFromJson(JSONObject o) {
        return settingsFromJson(o, new SolverSettings());
    }

    public static SolverSettings settingsFromJson(JSONObject o, SolverSettings defaults) {
        SolverSettings s = defaults.copy();
        if (o == null) return s;
        s.kerf = getDouble(o, "kerf", s.kerf);
        s.scoringAllowance = getDouble(o, "scoringAllowance", s.scoringAllowance);
        s.trim = getDouble(o, "trim", s.trim);
        s.minRemnant = getDouble(o, "minRemnant", s.minRemnant);
        if (o.has("allowRotation")) s.allowRotation = o.optBoolean("allowRotation", s.allowRotation);
        if (o.has("cuttingMethod") && !o.isNull("cuttingMethod")) s.cuttingMethod = o.optString("cuttingMethod");
        if (o.has("guillotine")) s.guillotine = o.optBoolean("guillotine", s.guillotine);
        s.timeLimitMs = getDouble(o, "timeLimitMs", s.timeLimitMs);
        s.setupWeight = getDouble(o, "setupWeight", s.setupWeight);
        s.balancedMaterialWeight = getDouble(o, "balancedMaterialWeight", s.balancedMaterialWeight);
        s.balancedOperationsWeight = getDouble(o, "balancedOperationsWeight", s.balancedOperationsWeight);
        if (o.has("costPerCut")) s.costPerCut = optDouble(o, "costPerCut");
        if (o.has("preferRemnants")) s.preferRemnants = o.optBoolean("preferRemnants", s.preferRemnants);
        if (o.has("seed")) s.seed = optDouble(o, "seed");
        return s;
    }

    // ---------- shapes (PROJECT_FORMAT.md "Part shapes") ----------
    private static void putNum(JSONObject o, String k, double v) throws JSONException {
        o.put(k, num(v));
    }

    /** JSON form of a shape, with only the fields of its type. */
    public static JSONObject shapeToJson(Shape s) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", s.type);
            switch (s.type) {
                case Shape.TRIANGLE: putNum(o, "apex", s.apex); break;
                case Shape.TRAPEZOID: putNum(o, "top", s.top); putNum(o, "offset", s.offset); break;
                case Shape.PARALLELOGRAM: putNum(o, "offset", s.offset); break;
                case Shape.POLYGON: putNum(o, "sides", s.sides); break;
                case Shape.ARCH: putNum(o, "rise", s.rise); break;
                case Shape.LSHAPE: putNum(o, "cutLength", s.cutLength); putNum(o, "cutWidth", s.cutWidth); break;
                case Shape.MITER: putNum(o, "left", s.left); putNum(o, "right", s.right); break;
                case Shape.CUSTOM: {
                    JSONArray pts = new JSONArray();
                    for (double[] p : s.points) {
                        JSONArray q = new JSONArray();
                        q.put(num(p[0]));
                        q.put(num(p[1]));
                        pts.put(q);
                    }
                    o.put("points", pts);
                    break;
                }
                default: break;
            }
            return o;
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** null for a rectangle / square ends (stored as SQL NULL). */
    public static String shapeJson(Shape s) {
        return s == null || Shapes.isRectShape(s) ? null : shapeToJson(s).toString();
    }

    /** Parses a shape object; null when missing, not an object with a string type, or a rectangle. */
    public static Shape shapeFromJson(Object v) {
        if (!(v instanceof JSONObject)) return null;
        JSONObject o = (JSONObject) v;
        if (!(o.opt("type") instanceof String)) return null;
        Shape s = new Shape(o.optString("type"));
        s.apex = getDouble(o, "apex", Double.NaN);
        s.top = getDouble(o, "top", Double.NaN);
        s.offset = getDouble(o, "offset", Double.NaN);
        s.sides = getDouble(o, "sides", Double.NaN);
        s.rise = getDouble(o, "rise", Double.NaN);
        s.cutLength = getDouble(o, "cutLength", Double.NaN);
        s.cutWidth = getDouble(o, "cutWidth", Double.NaN);
        s.left = getDouble(o, "left", Double.NaN);
        s.right = getDouble(o, "right", Double.NaN);
        JSONArray pts = o.optJSONArray("points");
        if (pts != null)
            for (int i = 0; i < pts.length(); i++) {
                JSONArray q = pts.optJSONArray(i);
                if (q != null) s.points.add(new double[]{q.optDouble(0, Double.NaN), q.optDouble(1, Double.NaN)});
            }
        return Shapes.isRectShape(s) ? null : s;
    }

    /** Parses shape_json text; null for NULL, invalid JSON or a rectangle. */
    public static Shape parseShape(String text) {
        if (text == null || text.isEmpty()) return null;
        try {
            return shapeFromJson(new JSONObject(text));
        } catch (JSONException e) {
            return null;
        }
    }

    // ---------- problem ----------
    public static JSONObject materialToJson(Material m) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", m.id);
        o.put("name", m.name);
        o.put("kind", m.kind);
        o.put("thickness", num(m.thickness));
        o.put("hasGrain", m.hasGrain);
        o.put("profileHeight", num(m.profileHeight));
        return o;
    }

    public static Material materialFromJson(JSONObject o) {
        Material m = new Material(optString(o, "id"), optString(o, "name"), optString(o, "kind"));
        m.thickness = optDouble(o, "thickness");
        m.hasGrain = o.optBoolean("hasGrain", false);
        m.profileHeight = optDouble(o, "profileHeight");
        return m;
    }

    public static JSONObject stockToJson(StockItem s) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", s.id);
        o.put("materialId", s.materialId);
        o.put("kind", s.kind);
        o.put("length", s.length);
        o.put("width", num(s.width));
        o.put("quantity", s.quantity);
        o.put("unitPrice", num(s.unitPrice));
        o.put("currency", str(s.currency));
        if (s.isRemnant) o.put("isRemnant", true);
        if (s.label != null) o.put("label", s.label);
        return o;
    }

    public static StockItem stockFromJson(JSONObject o) {
        StockItem s = new StockItem(optString(o, "id"), optString(o, "materialId"), optString(o, "kind"),
                getDouble(o, "length", Double.NaN), optDouble(o, "width"), getDouble(o, "quantity", Double.NaN));
        s.unitPrice = optDouble(o, "unitPrice");
        s.currency = optString(o, "currency");
        s.isRemnant = o.optBoolean("isRemnant", false);
        s.label = optString(o, "label");
        return s;
    }

    public static JSONObject partToJson(PartDemand p) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", p.id);
        o.put("name", p.name);
        o.put("materialId", p.materialId);
        o.put("kind", p.kind);
        o.put("length", p.length);
        o.put("width", num(p.width));
        o.put("quantity", p.quantity);
        o.put("rotation", p.rotation);
        o.put("followGrain", p.followGrain);
        o.put("shape", Shapes.isRectShape(p.shape) ? JSONObject.NULL : shapeToJson(p.shape));
        return o;
    }

    public static PartDemand partFromJson(JSONObject o) {
        PartDemand p = new PartDemand(optString(o, "id"), optString(o, "name"), optString(o, "materialId"), optString(o, "kind"),
                getDouble(o, "length", Double.NaN), optDouble(o, "width"), getDouble(o, "quantity", Double.NaN));
        p.rotation = "fixed".equals(optString(o, "rotation")) ? "fixed" : "allowed";
        p.followGrain = o.optBoolean("followGrain", false);
        p.shape = shapeFromJson(o.opt("shape"));
        return p;
    }

    public static JSONObject problemToJson(Problem p) {
        try {
            JSONObject o = new JSONObject();
            o.put("kind", p.kind);
            JSONArray m = new JSONArray();
            for (Material x : p.materials) m.put(materialToJson(x));
            o.put("materials", m);
            JSONArray s = new JSONArray();
            for (StockItem x : p.stock) s.put(stockToJson(x));
            o.put("stock", s);
            JSONArray pa = new JSONArray();
            for (PartDemand x : p.parts) pa.put(partToJson(x));
            o.put("parts", pa);
            o.put("settings", settingsToJson(p.settings));
            return o;
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    public static Problem problemFromJson(JSONObject o) {
        Problem p = new Problem();
        p.kind = optString(o, "kind");
        JSONArray m = o.optJSONArray("materials");
        if (m != null) for (int i = 0; i < m.length(); i++) p.materials.add(materialFromJson(m.optJSONObject(i)));
        JSONArray s = o.optJSONArray("stock");
        if (s != null) for (int i = 0; i < s.length(); i++) p.stock.add(stockFromJson(s.optJSONObject(i)));
        JSONArray pa = o.optJSONArray("parts");
        if (pa != null) for (int i = 0; i < pa.length(); i++) p.parts.add(partFromJson(pa.optJSONObject(i)));
        p.settings = settingsFromJson(o.optJSONObject("settings"));
        return p;
    }

    // ---------- plans ----------
    public static JSONObject metricsToJson(PlanMetrics m) {
        try {
            JSONObject o = new JSONObject();
            o.put("stockPiecesUsed", m.stockPiecesUsed);
            o.put("consumed", num(m.consumed));
            o.put("finished", num(m.finished));
            o.put("reusableRemnant", num(m.reusableRemnant));
            o.put("scrap", num(m.scrap));
            o.put("processLoss", num(m.processLoss));
            o.put("utilization", num(m.utilization));
            o.put("wastePercent", num(m.wastePercent));
            o.put("cutCount", m.cutCount);
            o.put("cutCountEstimated", m.cutCountEstimated);
            o.put("distinctPatterns", m.distinctPatterns);
            o.put("operations", num(m.operations));
            o.put("partsRequired", m.partsRequired);
            o.put("partsProduced", m.partsProduced);
            o.put("materialCost", num(m.materialCost));
            o.put("cutCost", num(m.cutCost));
            o.put("totalCost", num(m.totalCost));
            o.put("currency", str(m.currency));
            o.put("costNote", m.costNote == null ? "" : m.costNote);
            return o;
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    public static PlanMetrics metricsFromJson(JSONObject o) {
        PlanMetrics m = new PlanMetrics();
        if (o == null) return m;
        m.stockPiecesUsed = o.optInt("stockPiecesUsed");
        m.consumed = getDouble(o, "consumed", Double.NaN);
        m.finished = getDouble(o, "finished", Double.NaN);
        m.reusableRemnant = getDouble(o, "reusableRemnant", Double.NaN);
        m.scrap = getDouble(o, "scrap", Double.NaN);
        m.processLoss = getDouble(o, "processLoss", Double.NaN);
        m.utilization = getDouble(o, "utilization", Double.NaN);
        m.wastePercent = getDouble(o, "wastePercent", Double.NaN);
        m.cutCount = o.optInt("cutCount");
        m.cutCountEstimated = o.optBoolean("cutCountEstimated");
        m.distinctPatterns = o.optInt("distinctPatterns");
        m.operations = getDouble(o, "operations", 0);
        m.partsRequired = o.optInt("partsRequired");
        m.partsProduced = o.optInt("partsProduced");
        m.materialCost = optDouble(o, "materialCost");
        m.cutCost = optDouble(o, "cutCost");
        m.totalCost = optDouble(o, "totalCost");
        m.currency = optString(o, "currency");
        m.costNote = o.optString("costNote", "");
        return m;
    }

    public static JSONObject patternToJson(Pattern p) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("stockId", p.stockId);
        o.put("stockLength", p.stockLength);
        o.put("stockWidth", p.stockWidth);
        o.put("repeat", p.repeat);
        JSONArray pl = new JSONArray();
        for (Placement x : p.placements) {
            JSONObject j = new JSONObject();
            j.put("partId", x.partId);
            j.put("x", x.x);
            j.put("y", x.y);
            j.put("len", x.len);
            j.put("wid", x.wid);
            j.put("rotated", x.rotated);
            if (x.angle != null) j.put("angle", x.angle);
            if (x.flip) j.put("flip", true);
            if (x.blank != null) j.put("blank", x.blank);
            pl.put(j);
        }
        o.put("placements", pl);
        JSONArray rs = new JSONArray();
        for (Remnant r : p.remnants) {
            JSONObject j = new JSONObject();
            j.put("x", r.x);
            j.put("y", r.y);
            j.put("len", r.len);
            j.put("wid", r.wid);
            j.put("reusable", r.reusable);
            rs.put(j);
        }
        o.put("remnants", rs);
        JSONArray cs = new JSONArray();
        for (Cut c : p.cuts) {
            JSONObject j = new JSONObject();
            j.put("seq", c.seq);
            j.put("x1", c.x1);
            j.put("y1", c.y1);
            j.put("x2", c.x2);
            j.put("y2", c.y2);
            cs.put(j);
        }
        o.put("cuts", cs);
        o.put("cutCount", p.cutCount);
        o.put("cutCountEstimated", p.cutCountEstimated);
        if (p.scrapByDifference) o.put("scrapByDifference", true);
        return o;
    }

    public static Pattern patternFromJson(JSONObject o) {
        Pattern p = new Pattern();
        p.stockId = optString(o, "stockId");
        p.stockLength = getDouble(o, "stockLength", 0);
        p.stockWidth = getDouble(o, "stockWidth", 0);
        p.repeat = o.optInt("repeat", 1);
        JSONArray pl = o.optJSONArray("placements");
        if (pl != null)
            for (int i = 0; i < pl.length(); i++) {
                JSONObject j = pl.optJSONObject(i);
                Placement x = new Placement(optString(j, "partId"), getDouble(j, "x", 0), getDouble(j, "y", 0),
                        getDouble(j, "len", 0), getDouble(j, "wid", 0), j.optBoolean("rotated"));
                Double angle = optDouble(j, "angle");
                x.angle = angle == null ? null : (int) Math.round(angle);
                x.flip = j.optBoolean("flip", false);
                x.blank = optString(j, "blank");
                p.placements.add(x);
            }
        JSONArray rs = o.optJSONArray("remnants");
        if (rs != null)
            for (int i = 0; i < rs.length(); i++) {
                JSONObject j = rs.optJSONObject(i);
                p.remnants.add(new Remnant(getDouble(j, "x", 0), getDouble(j, "y", 0), getDouble(j, "len", 0), getDouble(j, "wid", 0),
                        j.optBoolean("reusable")));
            }
        JSONArray cs = o.optJSONArray("cuts");
        if (cs != null)
            for (int i = 0; i < cs.length(); i++) {
                JSONObject j = cs.optJSONObject(i);
                p.cuts.add(new Cut(j.optInt("seq"), getDouble(j, "x1", 0), getDouble(j, "y1", 0), getDouble(j, "x2", 0), getDouble(j, "y2", 0)));
            }
        p.cutCount = o.optInt("cutCount");
        p.cutCountEstimated = o.optBoolean("cutCountEstimated");
        p.scrapByDifference = o.optBoolean("scrapByDifference", false);
        return p;
    }

    public static JSONObject planToJson(Plan p) {
        try {
            JSONObject o = new JSONObject();
            o.put("kind", p.kind);
            o.put("materialId", p.materialId);
            o.put("algorithm", p.algorithm);
            JSONArray pats = new JSONArray();
            for (Pattern x : p.patterns) pats.put(patternToJson(x));
            o.put("patterns", pats);
            JSONArray sh = new JSONArray();
            for (Shortage s : p.shortages) {
                JSONObject j = new JSONObject();
                j.put("partId", s.partId);
                j.put("name", s.name);
                j.put("required", s.required);
                j.put("produced", s.produced);
                j.put("missing", s.missing);
                sh.put(j);
            }
            o.put("shortages", sh);
            o.put("status", p.status);
            o.put("metrics", metricsToJson(p.metrics));
            o.put("stockLowerBound", p.stockLowerBound == null ? JSONObject.NULL : p.stockLowerBound);
            o.put("provenMinimumStock", p.provenMinimumStock);
            o.put("signature", p.signature);
            return o;
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    public static Plan planFromJson(JSONObject o) {
        Plan p = new Plan();
        p.kind = optString(o, "kind");
        p.materialId = optString(o, "materialId");
        p.algorithm = optString(o, "algorithm");
        JSONArray pats = o.optJSONArray("patterns");
        if (pats != null) for (int i = 0; i < pats.length(); i++) p.patterns.add(patternFromJson(pats.optJSONObject(i)));
        JSONArray sh = o.optJSONArray("shortages");
        if (sh != null)
            for (int i = 0; i < sh.length(); i++) {
                JSONObject j = sh.optJSONObject(i);
                p.shortages.add(new Shortage(optString(j, "partId"), optString(j, "name"), j.optInt("required"), j.optInt("produced"), j.optInt("missing")));
            }
        p.status = o.optString("status", "incomplete");
        p.metrics = metricsFromJson(o.optJSONObject("metrics"));
        p.stockLowerBound = o.isNull("stockLowerBound") || !o.has("stockLowerBound") ? null : o.optInt("stockLowerBound");
        p.provenMinimumStock = o.optBoolean("provenMinimumStock");
        p.signature = optString(o, "signature");
        return p;
    }

    public static JSONArray plansToJson(List<Plan> plans) {
        JSONArray a = new JSONArray();
        for (Plan p : plans) a.put(planToJson(p));
        return a;
    }

    public static List<Plan> plansFromJson(JSONArray a) {
        List<Plan> out = new ArrayList<>();
        if (a != null) for (int i = 0; i < a.length(); i++) out.add(planFromJson(a.optJSONObject(i)));
        return out;
    }

    public static JSONArray strings(List<String> list) {
        JSONArray a = new JSONArray();
        for (String s : list) a.put(s);
        return a;
    }

    public static List<String> stringList(JSONArray a) {
        List<String> out = new ArrayList<>();
        if (a != null) for (int i = 0; i < a.length(); i++) out.add(a.optString(i));
        return out;
    }
}
