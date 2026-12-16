package com.smartcut.data;

import com.smartcut.core.Material;
import com.smartcut.core.OptimizeResult;
import com.smartcut.core.Optimizer;
import com.smartcut.core.PartDemand;
import com.smartcut.core.Shapes;
import com.smartcut.core.Pattern;
import com.smartcut.core.Placement;
import com.smartcut.core.Plan;
import com.smartcut.core.Problem;
import com.smartcut.core.Solution;
import com.smartcut.core.SolverSettings;
import com.smartcut.core.StockItem;
import com.smartcut.core.Units;
import com.smartcut.core.Verify;
import com.smartcut.data.Records.EventRec;
import com.smartcut.data.Records.MaterialRec;
import com.smartcut.data.Records.PartRec;
import com.smartcut.data.Records.ProductionInput;
import com.smartcut.data.Records.ProductionResult;
import com.smartcut.data.Records.ProjectRec;
import com.smartcut.data.Records.RemnantRec;
import com.smartcut.data.Records.SolutionRec;
import com.smartcut.data.Records.StockRec;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;

/**
 * Repository and application services over the local SQLite database (port of desktop repo.ts).
 * All SQL is parameterised. Multi-row changes run in one transaction.
 */
public class Repository {
    public static final String REMNANT_PREFIX = "rem:";
    public final Db db;
    private int txDepth = 0;
    private boolean txFailed = false;

    public Repository(Db db) {
        this.db = db;
    }

    public interface Tx {
        void run();
    }

    /** Runs body in one transaction; nested calls join the outer transaction. */
    public synchronized void tx(Tx body) {
        if (txDepth == 0) {
            db.beginTransaction();
            txFailed = false;
        }
        txDepth++;
        boolean ok = false;
        try {
            body.run();
            ok = true;
        } finally {
            txDepth--;
            if (!ok) txFailed = true;
            if (txDepth == 0) {
                if (!txFailed) db.setTransactionSuccessful();
                db.endTransaction();
            }
        }
    }

    public static String newId() {
        return UUID.randomUUID().toString();
    }

    public static String now() {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date());
    }

    Row get(String sql, Object... args) {
        List<Row> r = db.query(sql, args);
        return r.isEmpty() ? null : r.get(0);
    }

    static String emptyToNull(String s) {
        return s == null || s.trim().isEmpty() ? null : s.trim();
    }

    static void checkDims(String kind, double length, Double width, String what) {
        if (!(!Double.isNaN(length) && !Double.isInfinite(length) && length > 0)) throw new UserError(what + ": length must be a positive number.");
        if ("2d".equals(kind) && !(width != null && !width.isNaN() && !width.isInfinite() && width > 0))
            throw new UserError(what + ": width must be a positive number.");
    }

    static void checkQty(double q, int min, String what) {
        if (!(Math.floor(q) == q && q >= min)) throw new UserError(what + ": quantity must be a whole number of " + min + " or more.");
    }

    private static String firstLines(List<String> errs, int n) {
        return Units.join(errs.subList(0, Math.min(n, errs.size())), "\n");
    }

    // ---------- meta, app settings ----------
    public String getMeta(String key) {
        Row r = get("SELECT value FROM meta WHERE key = ?", key);
        return r == null ? null : r.str("value");
    }

    public void setMeta(final String key, final String value) {
        tx(() -> {
            if (value == null) db.update("DELETE FROM meta WHERE key = ?", key);
            else db.update("INSERT OR REPLACE INTO meta(key, value) VALUES (?, ?)", key, value);
        });
    }

    public AppSettings getAppSettings() {
        String v = getMeta("app_settings");
        return AppSettings.fromJson(v == null ? null : Json.obj(v));
    }

    public void saveAppSettings(AppSettings s) {
        setMeta("app_settings", s.toJson().toString());
    }

    // ---------- materials ----------
    public List<MaterialRec> listMaterials() {
        List<MaterialRec> out = new ArrayList<>();
        for (Row r : db.query("SELECT * FROM materials ORDER BY name COLLATE NOCASE")) out.add(Mappers.material(r));
        return out;
    }

    public MaterialRec getMaterial(String id) {
        Row r = id == null ? null : get("SELECT * FROM materials WHERE id = ?", id);
        return r == null ? null : Mappers.material(r);
    }

    public MaterialRec saveMaterial(final MaterialRec m) {
        if (m.name == null || m.name.trim().isEmpty()) throw new UserError("Material name is required.");
        if (!"1d".equals(m.kind) && !"2d".equals(m.kind)) throw new UserError("Material type must be Bar (1D) or Sheet (2D).");
        if (m.thickness != null && !(m.thickness > 0)) throw new UserError("Thickness must be positive or empty.");
        if (m.profileHeight != null && !(m.profileHeight > 0)) throw new UserError("Profile height must be positive or empty.");
        final Double ph = "1d".equals(m.kind) && m.profileHeight != null ? m.profileHeight : null;
        final String id = m.id != null ? m.id : newId();
        tx(() -> {
            Row ex = get("SELECT * FROM materials WHERE id = ?", id);
            if (ex != null) {
                if (!m.kind.equals(ex.str("kind"))) {
                    Row used = get("SELECT (SELECT COUNT(*) FROM stock WHERE material_id = ?) + (SELECT COUNT(*) FROM parts WHERE material_id = ?) AS n", id, id);
                    if (used != null && used.i("n") > 0) throw new UserError("Cannot change the type of a material that already has stock or parts.");
                }
                db.update("UPDATE materials SET name=?, kind=?, thickness=?, has_grain=?, note=?, profile_height=?, updated_at=? WHERE id=?",
                        m.name.trim(), m.kind, m.thickness, m.hasGrain ? 1 : 0, m.note, ph, now(), id);
            } else {
                db.update("INSERT INTO materials(id, name, kind, thickness, has_grain, note, profile_height, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?)",
                        id, m.name.trim(), m.kind, m.thickness, m.hasGrain ? 1 : 0, m.note, ph, now(), now());
            }
        });
        return getMaterial(id);
    }

    public void deleteMaterial(final String id) {
        Row used = get("SELECT (SELECT COUNT(*) FROM stock WHERE material_id = ?) + (SELECT COUNT(*) FROM parts WHERE material_id = ?)"
                + " + (SELECT COUNT(*) FROM remnants WHERE material_id = ?) AS n", id, id, id);
        if (used != null && used.i("n") > 0) throw new UserError("This material is still used by stock, remnants or parts. Remove those first.");
        tx(() -> db.update("DELETE FROM materials WHERE id = ?", id));
    }

    // ---------- stock ----------
    public List<StockRec> listStock(String materialId) {
        List<Row> rows = materialId != null
                ? db.query("SELECT * FROM stock WHERE material_id = ? ORDER BY length DESC", materialId)
                : db.query("SELECT s.* FROM stock s JOIN materials m ON m.id = s.material_id ORDER BY m.name COLLATE NOCASE, s.length DESC");
        List<StockRec> out = new ArrayList<>();
        for (Row r : rows) out.add(Mappers.stock(r));
        return out;
    }

    public StockRec getStock(String id) {
        Row r = get("SELECT * FROM stock WHERE id = ?", id);
        return r == null ? null : Mappers.stock(r);
    }

    public StockRec saveStock(final StockRec s) {
        MaterialRec mat = getMaterial(s.materialId);
        if (mat == null) throw new UserError("Choose a material for this stock item.");
        final String kind = mat.kind;
        checkDims(kind, s.length, s.width, "Stock");
        checkQty(s.quantity, 0, "Stock");
        if (s.unitPrice != null && !(s.unitPrice >= 0)) throw new UserError("Unit price must be zero or positive, or empty when unknown.");
        final String id = s.id != null ? s.id : newId();
        tx(() -> {
            Row ex = get("SELECT id FROM stock WHERE id = ?", id);
            String cur = s.unitPrice != null ? (s.currency != null && !s.currency.isEmpty() ? s.currency : "USD") : emptyToNull(s.currency);
            Object width = "2d".equals(kind) ? s.width : null;
            if (ex != null)
                db.update("UPDATE stock SET material_id=?, kind=?, label=?, length=?, width=?, quantity=?, unit_price=?, currency=?, note=?, updated_at=? WHERE id=?",
                        s.materialId, kind, emptyToNull(s.label), s.length, width, s.quantity, s.unitPrice, cur, s.note, now(), id);
            else
                db.update("INSERT INTO stock(material_id, kind, label, length, width, quantity, unit_price, currency, note, updated_at, id) VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                        s.materialId, kind, emptyToNull(s.label), s.length, width, s.quantity, s.unitPrice, cur, s.note, now(), id);
        });
        return getStock(id);
    }

    public void deleteStock(final String id) {
        tx(() -> db.update("DELETE FROM stock WHERE id = ?", id));
    }

    // ---------- remnants ----------
    public List<RemnantRec> listRemnants(String materialId, String status) {
        List<String> where = new ArrayList<>();
        List<Object> p = new ArrayList<>();
        if (materialId != null) {
            where.add("material_id = ?");
            p.add(materialId);
        }
        if (status != null) {
            where.add("status = ?");
            p.add(status);
        }
        List<RemnantRec> out = new ArrayList<>();
        for (Row r : db.query("SELECT * FROM remnants " + (where.isEmpty() ? "" : "WHERE " + Units.join(where, " AND ")) + " ORDER BY created_at DESC",
                p.toArray()))
            out.add(Mappers.remnant(r));
        return out;
    }

    public RemnantRec saveRemnant(final RemnantRec r) {
        MaterialRec mat = getMaterial(r.materialId);
        if (mat == null) throw new UserError("Choose a material for this remnant.");
        final String kind = mat.kind;
        checkDims(kind, r.length, r.width, "Remnant");
        checkQty(r.quantity, 0, "Remnant");
        final String id = r.id != null ? r.id : newId();
        tx(() -> {
            Object width = "2d".equals(kind) ? r.width : null;
            String status = r.status != null ? r.status : "available";
            if (get("SELECT id FROM remnants WHERE id = ?", id) != null)
                db.update("UPDATE remnants SET material_id=?, kind=?, length=?, width=?, quantity=?, status=?, note=?, updated_at=? WHERE id=?",
                        r.materialId, kind, r.length, width, r.quantity, status, r.note, now(), id);
            else
                db.update("INSERT INTO remnants(id, material_id, kind, length, width, quantity, status, source_stock_id, source_solution_id, note, created_at, updated_at)"
                        + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?)", id, r.materialId, kind, r.length, width, r.quantity, status, null, null, r.note, now(), now());
        });
        return Mappers.remnant(get("SELECT * FROM remnants WHERE id = ?", id));
    }

    public void setRemnantStatus(final String id, final String status) {
        tx(() -> db.update("UPDATE remnants SET status = ?, updated_at = ? WHERE id = ?", status, now(), id));
    }

    // ---------- projects ----------
    public List<ProjectRec> listProjects(String search, boolean includeArchived) {
        List<String> where = new ArrayList<>();
        List<Object> p = new ArrayList<>();
        if (search != null && !search.isEmpty()) {
            where.add("(p.name LIKE ? OR p.code LIKE ? OR IFNULL(p.customer, '') LIKE ?)");
            String s = "%" + search + "%";
            p.add(s);
            p.add(s);
            p.add(s);
        }
        if (!includeArchived) where.add("p.status <> 'archived'");
        List<Row> rows = db.query("SELECT p.*,"
                + " (SELECT COUNT(*) FROM parts x WHERE x.project_id = p.id) AS part_count,"
                + " (SELECT IFNULL(SUM(quantity), 0) FROM parts x WHERE x.project_id = p.id) AS piece_count,"
                + " (SELECT COUNT(*) FROM solutions s WHERE s.project_id = p.id AND s.approval <> 'superseded') AS solution_count,"
                + " (SELECT id FROM solutions s WHERE s.project_id = p.id AND s.approval IN ('approved','produced') ORDER BY s.approved_at DESC LIMIT 1) AS approved_id"
                + " FROM projects p " + (where.isEmpty() ? "" : "WHERE " + Units.join(where, " AND ")) + " ORDER BY p.updated_at DESC", p.toArray());
        List<ProjectRec> out = new ArrayList<>();
        for (Row r : rows) {
            ProjectRec x = Mappers.project(r);
            x.partCount = r.i("part_count");
            x.pieceCount = r.i("piece_count");
            x.solutionCount = r.i("solution_count");
            x.approvedSolutionId = r.str("approved_id");
            out.add(x);
        }
        return out;
    }

    public ProjectRec getProject(String id) {
        ProjectRec p = findProject(id);
        if (p == null) throw new UserError("Project not found.");
        return p;
    }

    public ProjectRec findProject(String id) {
        Row r = id == null ? null : get("SELECT * FROM projects WHERE id = ?", id);
        return r == null ? null : Mappers.project(r);
    }

    String nextCode() {
        int max = 0;
        for (Row r : db.query("SELECT code FROM projects WHERE code LIKE 'PRJ-%'")) {
            String c = r.str("code").substring(4);
            int end = 0;
            while (end < c.length() && Character.isDigit(c.charAt(end))) end++;
            if (end > 0 && end < 10) max = Math.max(max, Integer.parseInt(c.substring(0, end)));
        }
        return String.format(Locale.US, "PRJ-%04d", max + 1);
    }

    public ProjectRec createProject(final String name, final String customer, final String note, SolverSettings settings) {
        if (name == null || name.trim().isEmpty()) throw new UserError("Project name is required.");
        final String id = newId();
        final SolverSettings s = settings != null ? settings : getAppSettings().defaultSolver;
        tx(() -> db.update("INSERT INTO projects(id, code, name, customer, status, revision, settings_json, note, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?)",
                id, nextCode(), name.trim(), emptyToNull(customer), "draft", 1, CoreJson.settingsToJson(s).toString(), emptyToNull(note), now(), now()));
        return getProject(id);
    }

    public ProjectRec updateProject(final String id, String name, final String customer, final String note) {
        getProject(id);
        final String n = name == null ? "" : name.trim();
        if (n.isEmpty()) throw new UserError("Project name is required.");
        tx(() -> db.update("UPDATE projects SET name=?, customer=?, note=?, updated_at=? WHERE id=?", n, emptyToNull(customer), emptyToNull(note), now(), id));
        return getProject(id);
    }

    /** Solver settings are part of the input: changing them bumps the revision and invalidates approval. */
    public ProjectRec saveProjectSettings(final String id, final SolverSettings s) {
        tx(() -> {
            db.update("UPDATE projects SET settings_json=?, updated_at=? WHERE id=?", CoreJson.settingsToJson(s).toString(), now(), id);
            bumpRevision(id);
        });
        return getProject(id);
    }

    void bumpRevision(String projectId) {
        db.update("UPDATE projects SET revision = revision + 1, updated_at = ? WHERE id = ?", now(), projectId);
        // An approved-but-not-produced plan no longer matches the input: back to draft until re-approved.
        if (!db.query("SELECT id FROM solutions WHERE project_id = ? AND approval = 'approved'", projectId).isEmpty()) {
            db.update("UPDATE solutions SET approval = 'candidate', approved_at = NULL WHERE project_id = ? AND approval = 'approved'", projectId);
            db.update("UPDATE projects SET status = 'draft' WHERE id = ? AND status = 'approved'", projectId);
            logEvent(null, projectId, "approval-invalidated", null, Json.put(new JSONObject(), "reason", "Project input changed"));
        }
    }

    public ProjectRec duplicateProject(String id) {
        final ProjectRec src = getProject(id);
        final List<PartRec> parts = listParts(id);
        final String nid = newId();
        tx(() -> {
            db.update("INSERT INTO projects(id, code, name, customer, status, revision, settings_json, note, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?)",
                    nid, nextCode(), src.name + " (copy)", src.customer, "draft", 1, CoreJson.settingsToJson(src.settings).toString(), src.note, now(), now());
            for (PartRec p : parts) insertPart(nid, p);
        });
        return getProject(nid);
    }

    /** "archived" archives; "draft" reopens and restores the status implied by the project's solutions. */
    public ProjectRec setProjectStatus(final String id, String status) {
        ProjectRec cur = getProject(id);
        if ("draft".equals(status) && !"archived".equals(cur.status)) return cur;
        String next = status;
        if ("draft".equals(status)) {
            boolean prod = get("SELECT id FROM solutions WHERE project_id = ? AND approval = 'produced'", id) != null;
            boolean appr = get("SELECT id FROM solutions WHERE project_id = ? AND approval = 'approved'", id) != null;
            next = prod ? "completed" : appr ? "approved" : "draft";
        }
        final String n = next;
        tx(() -> db.update("UPDATE projects SET status=?, updated_at=? WHERE id=?", n, now(), id));
        return getProject(id);
    }

    public void deleteProject(final String id) {
        if (get("SELECT id FROM solutions WHERE project_id = ? AND approval = 'produced'", id) != null)
            throw new UserError("This project has confirmed production records. Archive it instead of deleting.");
        tx(() -> db.update("DELETE FROM projects WHERE id = ?", id));
    }

    // ---------- parts ----------
    public List<PartRec> listParts(String projectId) {
        List<PartRec> out = new ArrayList<>();
        for (Row r : db.query("SELECT * FROM parts WHERE project_id = ? ORDER BY sort, code", projectId)) out.add(Mappers.part(r));
        return out;
    }

    String insertPart(String projectId, PartRec p) {
        String id = newId();
        db.update("INSERT INTO parts(id, project_id, code, name, material_id, kind, length, width, quantity, rotation, follow_grain, note, sort, shape_json) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                id, projectId, p.code, p.name, p.materialId, p.kind, p.length, "2d".equals(p.kind) ? p.width : null, p.quantity,
                "fixed".equals(p.rotation) ? "fixed" : "allowed", p.followGrain ? 1 : 0, p.note, p.sort, CoreJson.shapeJson(p.shape));
        return id;
    }

    /** Validates one part row and returns its material kind. */
    String checkPart(String projectId, PartRec p, double quantity) {
        MaterialRec mat = getMaterial(p.materialId);
        if (mat == null) throw new UserError("Part " + (p.code == null ? "" : p.code) + ": choose a material.");
        if (p.code == null || p.code.trim().isEmpty()) throw new UserError("Part ID is required.");
        checkDims(mat.kind, p.length, p.width, "Part " + p.code);
        checkQty(quantity, 1, "Part " + p.code);
        if (get("SELECT id FROM parts WHERE project_id = ? AND code = ? AND id <> ?", projectId, p.code.trim(), p.id == null ? "" : p.id) != null)
            throw new UserError("Part ID \"" + p.code + "\" already exists in this project.");
        if (p.shape != null && !Shapes.isRectShape(p.shape)) {
            List<String> probs = Shapes.shapeProblems(p.shape, mat.kind, p.length, p.width == null ? 0 : p.width);
            if (!probs.isEmpty()) throw new UserError("Part " + p.code + ": " + probs.get(0) + ".");
        }
        return mat.kind;
    }

    static PartRec normalised(PartRec p, String kind) {
        PartRec rec = new PartRec();
        rec.code = p.code.trim();
        rec.name = (p.name != null && !p.name.trim().isEmpty() ? p.name : p.code).trim();
        rec.materialId = p.materialId;
        rec.kind = kind;
        rec.length = p.length;
        rec.width = "2d".equals(kind) ? p.width : null;
        rec.quantity = p.quantity;
        rec.rotation = "fixed".equals(p.rotation) ? "fixed" : "allowed";
        rec.followGrain = p.followGrain;
        rec.note = p.note;
        rec.sort = p.sort;
        rec.shape = Shapes.isRectShape(p.shape) ? null : p.shape;
        return rec;
    }

    public PartRec savePart(final String projectId, final PartRec p) {
        getProject(projectId);
        final String kind = checkPart(projectId, p, p.quantity);
        final String[] id = {p.id};
        tx(() -> {
            PartRec rec = normalised(p, kind);
            if (rec.sort == 0) rec.sort = System.currentTimeMillis() % 1000000000L;
            if (id[0] != null && get("SELECT id FROM parts WHERE id = ?", id[0]) != null)
                db.update("UPDATE parts SET code=?, name=?, material_id=?, kind=?, length=?, width=?, quantity=?, rotation=?, follow_grain=?, note=?, shape_json=? WHERE id=?",
                        rec.code, rec.name, rec.materialId, kind, rec.length, rec.width, rec.quantity, rec.rotation, rec.followGrain ? 1 : 0, rec.note,
                        CoreJson.shapeJson(rec.shape), id[0]);
            else id[0] = insertPart(projectId, rec);
            bumpRevision(projectId);
        });
        return Mappers.part(get("SELECT * FROM parts WHERE id = ?", id[0]));
    }

    /** Bulk entry / import: all rows are validated first; nothing is saved if any row fails. */
    public int addParts(final String projectId, List<PartRec> rows) {
        getProject(projectId);
        Set<String> seen = new HashSet<>();
        List<String> errors = new ArrayList<>();
        final List<PartRec> ok = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            PartRec r = rows.get(i);
            try {
                String c = r.code == null ? "" : r.code.trim();
                if (seen.contains(c)) throw new UserError("Part ID \"" + c + "\" appears twice in the import.");
                seen.add(c);
                ok.add(normalised(r, checkPart(projectId, r, r.quantity)));
            } catch (UserError e) {
                errors.add("Row " + (i + 1) + ": " + e.getMessage());
            }
        }
        if (!errors.isEmpty())
            throw new UserError(firstLines(errors, 15) + (errors.size() > 15 ? "\n…and " + (errors.size() - 15) + " more" : ""));
        tx(() -> {
            long sort = System.currentTimeMillis() % 1000000000L;
            for (PartRec r : ok) {
                r.sort = sort++;
                insertPart(projectId, r);
            }
            bumpRevision(projectId);
        });
        return ok.size();
    }

    public void deleteParts(final String projectId, final List<String> ids) {
        tx(() -> {
            for (String id : ids) db.update("DELETE FROM parts WHERE id = ? AND project_id = ?", id, projectId);
            bumpRevision(projectId);
        });
    }

    // ---------- optimization input ----------
    /** Solver input: project parts and settings, all stock of the used materials, and available remnants as stock. */
    public Problem buildProblem(String projectId) {
        ProjectRec project = getProject(projectId);
        List<PartRec> parts = listParts(projectId);
        Set<String> matIds = new LinkedHashSet<>();
        for (PartRec p : parts) matIds.add(p.materialId);
        Problem pr = new Problem();
        for (MaterialRec m : listMaterials()) {
            if (!matIds.contains(m.id)) continue;
            Material x = new Material(m.id, m.name, m.kind);
            x.thickness = m.thickness;
            x.hasGrain = m.hasGrain;
            x.profileHeight = m.profileHeight;
            pr.materials.add(x);
        }
        for (String mid : matIds) {
            for (StockRec s : listStock(mid)) {
                StockItem it = new StockItem(s.id, s.materialId, s.kind, s.length, s.width, s.quantity);
                it.unitPrice = s.unitPrice;
                it.currency = s.currency;
                it.label = s.label != null && !s.label.isEmpty() ? s.label : null;
                pr.stock.add(it);
            }
            for (RemnantRec r : listRemnants(mid, "available")) {
                if (r.quantity <= 0) continue;
                // Remnants have no purchase price: unknown stays unknown.
                StockItem it = new StockItem(REMNANT_PREFIX + r.id, r.materialId, r.kind, r.length, r.width, r.quantity);
                it.isRemnant = true;
                it.label = "Remnant " + ("2d".equals(r.kind) ? Units.num(r.width == null ? 0 : r.width) + "×" + Units.num(r.length) : Units.num(r.length));
                pr.stock.add(it);
            }
        }
        boolean all1d = !parts.isEmpty();
        for (PartRec p : parts) {
            PartDemand d = new PartDemand(p.id, p.code.equals(p.name) ? p.code : p.code + " " + p.name, p.materialId, p.kind, p.length, p.width, p.quantity);
            d.rotation = p.rotation;
            d.followGrain = p.followGrain;
            d.shape = Shapes.isRectShape(p.shape) ? null : p.shape;
            pr.parts.add(d);
            if (!"1d".equals(p.kind)) all1d = false;
        }
        pr.kind = all1d ? "1d" : "2d";
        pr.settings = project.settings;
        return pr;
    }

    // ---------- solutions ----------
    /** Stores the alternatives of one run. Earlier unapproved candidates are marked superseded. */
    public List<SolutionRec> saveAlternatives(final String projectId, final Problem problem, final OptimizeResult result) {
        final ProjectRec project = getProject(projectId);
        final List<String> ids = new ArrayList<>();
        tx(() -> {
            db.update("UPDATE solutions SET approval = 'superseded' WHERE project_id = ? AND approval = 'candidate'", projectId);
            for (Solution alt : result.alternatives)
                ids.add(insertSolution(projectId, project.revision, alt.objective, alt.label, alt.status, CoreJson.metricsToJson(alt.metrics),
                        alt.plans, CoreJson.problemToJson(problem), project.settings, result.solverVersion, result.notes, false));
            db.update("UPDATE projects SET updated_at = ? WHERE id = ?", now(), projectId);
        });
        List<SolutionRec> out = new ArrayList<>();
        for (String id : ids) out.add(getSolution(id));
        return out;
    }

    /** FR-15: a manually adjusted layout is stored as a new alternative only after full revalidation. */
    public SolutionRec saveManualSolution(final String projectId, final String baseSolutionId, final List<Plan> plans) {
        final SolutionRec base = getSolution(baseSolutionId);
        getProject(projectId);
        if (!base.projectId.equals(projectId)) throw new UserError("The plan belongs to another project.");
        List<String> errs = new ArrayList<>();
        for (Plan pl : plans) errs.addAll(Verify.verifyPlan(pl, base.inputSnapshot));
        if (!errs.isEmpty())
            throw new UserError("The edited layout is not valid:\n" + Units.join(errs.subList(0, Math.min(10, errs.size())), "\n"));
        boolean incomplete = false;
        for (Plan pl : plans) incomplete |= !pl.isComplete();
        final String status = incomplete ? "incomplete" : "complete";
        final String[] id = new String[1];
        tx(() -> id[0] = insertSolution(projectId, base.inputRevision, "manual", base.label + " (manual edit)", status,
                CoreJson.metricsToJson(Optimizer.aggregateMetrics(plans)), plans, CoreJson.problemToJson(base.inputSnapshot), base.settings,
                base.solverVersion + " + manual edit", Collections.singletonList("Manually adjusted from \"" + base.label + "\" and revalidated."), true));
        return getSolution(id[0]);
    }

    String insertSolution(String projectId, int revision, String objective, String label, String status, JSONObject metrics,
                          List<Plan> plans, JSONObject snapshot, SolverSettings settings, String solverVersion, List<String> notes, boolean manual) {
        String id = newId();
        db.update("INSERT INTO solutions(id, project_id, input_revision, objective, label, status, approval, metrics_json, plans_json,"
                        + " input_snapshot_json, settings_json, solver_version, notes_json, manual_edit, created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                id, projectId, revision, objective, label, status, "candidate", metrics.toString(), CoreJson.plansToJson(plans).toString(),
                snapshot.toString(), CoreJson.settingsToJson(settings).toString(), solverVersion, CoreJson.strings(notes).toString(), manual ? 1 : 0, now());
        int seq = 0;
        for (Plan plan : plans) {
            boolean d1 = "1d".equals(plan.kind);
            for (Pattern pt : plan.patterns) {
                String pid = newId();
                double stockSize = d1 ? pt.stockLength : pt.stockLength * pt.stockWidth;
                double used = 0;
                for (Placement x : pt.placements) used += d1 ? x.len : x.len * x.wid;
                db.update("INSERT INTO patterns(id, solution_id, material_id, seq, stock_id, repeat_count, cut_count, utilization) VALUES (?,?,?,?,?,?,?,?)",
                        pid, id, plan.materialId, ++seq, pt.stockId, pt.repeat, pt.cutCount, stockSize > 0 ? (used / stockSize) * 100 : 0);
                for (int k = 0; k < pt.placements.size(); k++) {
                    Placement pl = pt.placements.get(k);
                    db.update("INSERT INTO placements(pattern_id, seq, part_id, x, y, len, wid, rotated) VALUES (?,?,?,?,?,?,?,?)",
                            pid, k + 1, pl.partId, pl.x, pl.y, pl.len, pl.wid, pl.rotated ? 1 : 0);
                }
            }
        }
        return id;
    }

    public List<SolutionRec> listSolutions(String projectId, boolean includeSuperseded) {
        ProjectRec project = getProject(projectId);
        List<SolutionRec> out = new ArrayList<>();
        for (Row r : db.query("SELECT * FROM solutions WHERE project_id = ? " + (includeSuperseded ? "" : "AND approval <> 'superseded'")
                + " ORDER BY rowid ASC", projectId)) {
            SolutionRec s = Mappers.solution(r);
            s.current = s.inputRevision == project.revision;
            out.add(s);
        }
        return out;
    }

    public SolutionRec getSolution(String id) {
        Row r = get("SELECT * FROM solutions WHERE id = ?", id);
        if (r == null) throw new UserError("Solution not found.");
        SolutionRec s = Mappers.solution(r);
        Row p = get("SELECT revision FROM projects WHERE id = ?", s.projectId);
        s.current = p != null && p.i("revision") == s.inputRevision;
        return s;
    }

    /** Revalidate a stored plan against current inventory (stock and remnant quantities may have changed). */
    public List<String> revalidate(SolutionRec sol) {
        Problem problem = buildProblem(sol.projectId);
        List<String> errs = new ArrayList<>();
        Verify.Context ctx = new Verify.Context(problem.materials, problem.stock, problem.parts, sol.settings);
        for (Plan plan : sol.plans) errs.addAll(Verify.verifyPlan(plan, ctx));
        return errs;
    }

    public SolutionRec approveSolution(final String id) {
        final SolutionRec sol = getSolution(id);
        if ("produced".equals(sol.approval)) throw new UserError("This plan has already been produced.");
        if (!sol.isComplete())
            throw new UserError("An incomplete plan (with shortages) cannot be approved as complete. Add stock or reduce demand, then optimize again.");
        if (!sol.current) throw new UserError("The project changed after this plan was generated. Optimize again before approving.");
        List<String> errs = revalidate(sol);
        if (!errs.isEmpty()) throw new UserError("The plan no longer matches the current inventory:\n" + firstLines(errs, 8));
        tx(() -> {
            db.update("UPDATE solutions SET approval = 'candidate', approved_at = NULL WHERE project_id = ? AND approval = 'approved'", sol.projectId);
            db.update("UPDATE solutions SET approval = 'approved', approved_at = ? WHERE id = ?", now(), id);
            db.update("UPDATE projects SET status = 'approved', updated_at = ? WHERE id = ?", now(), sol.projectId);
            logEvent(id, sol.projectId, "approve", null, Json.put(new JSONObject(), "label", sol.label));
        });
        return getSolution(id);
    }

    public SolutionRec unapproveSolution(final String id) {
        final SolutionRec sol = getSolution(id);
        if (!"approved".equals(sol.approval)) return sol;
        tx(() -> {
            db.update("UPDATE solutions SET approval = 'candidate', approved_at = NULL WHERE id = ?", id);
            db.update("UPDATE projects SET status = 'draft', updated_at = ? WHERE id = ?", now(), sol.projectId);
            logEvent(id, sol.projectId, "unapprove", null, null);
        });
        return getSolution(id);
    }

    /**
     * Confirm production in ONE transaction: check approval state, revalidate against current inventory, deduct stock
     * and used remnants, add new reusable remnants, record events and movements, mark the solution produced.
     * A repeated confirmation fails the state check inside the transaction, so stock is never deducted twice.
     */
    public ProductionResult confirmProduction(final String id, final ProductionInput input) {
        final ProductionResult res = new ProductionResult();
        tx(() -> {
            Row r = get("SELECT * FROM solutions WHERE id = ?", id);
            if (r == null) throw new UserError("Solution not found.");
            SolutionRec sol = Mappers.solution(r);
            if ("produced".equals(sol.approval)) throw new UserError("Production for this plan was already confirmed. Stock was not changed again.");
            if (!"approved".equals(sol.approval)) throw new UserError("Approve the plan before confirming production.");
            ProjectRec proj = getProject(sol.projectId);
            if (proj.revision != sol.inputRevision) throw new UserError("The project changed after approval. Optimize and approve again.");
            List<String> errs = revalidate(sol);
            if (!errs.isEmpty()) throw new UserError("Inventory changed since approval:\n" + firstLines(errs, 8));

            String eventId = newId();
            int pieces = 0;
            for (Plan p : sol.plans) pieces += p.metrics.stockPiecesUsed;
            JSONObject detail = Json.put(Json.put(new JSONObject(), "label", sol.label), "note", input != null ? input.note : null);
            db.update("INSERT INTO production_events(id, solution_id, project_id, action, quantity, detail_json, created_at) VALUES (?,?,?,?,?,?,?)",
                    eventId, id, sol.projectId, "confirm-production", pieces, detail.toString(), now());
            int newRemnants = 0;
            for (Plan plan : sol.plans)
                for (Pattern pt : plan.patterns) {
                    deductStock(eventId, pt.stockId, pt.repeat, "cut per approved plan");
                    for (com.smartcut.core.Remnant rem : pt.remnants) {
                        if (!rem.reusable) continue;
                        String rid = newId();
                        db.update("INSERT INTO remnants(id, material_id, kind, length, width, quantity, status, source_stock_id, source_solution_id, note, created_at, updated_at)"
                                        + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
                                rid, plan.materialId, plan.kind, rem.len, "2d".equals(plan.kind) ? rem.wid : null, pt.repeat, "available", pt.stockId, id, null, now(), now());
                        move(eventId, "remnant", rid, pt.repeat, "remnant from production");
                        newRemnants += pt.repeat;
                    }
                }
            if (input != null) {
                for (Map.Entry<String, Integer> e : input.damagedStock.entrySet()) {
                    Integer n = e.getValue();
                    if (n == null || n <= 0) continue;
                    deductStock(eventId, e.getKey(), n, "damaged during production");
                    logEvent(id, sol.projectId, "damaged-stock", n, Json.put(Json.put(new JSONObject(), "stockId", e.getKey()), "parentEvent", eventId));
                }
                for (Map.Entry<String, Integer> e : input.rejectedParts.entrySet()) {
                    Integer n = e.getValue();
                    if (n == null || n <= 0) continue;
                    logEvent(id, sol.projectId, "rejected-parts", n, Json.put(Json.put(new JSONObject(), "partId", e.getKey()), "parentEvent", eventId));
                }
            }
            db.update("UPDATE solutions SET approval = 'produced', produced_at = ? WHERE id = ?", now(), id);
            db.update("UPDATE projects SET status = 'completed', updated_at = ? WHERE id = ?", now(), sol.projectId);
            res.eventId = eventId;
            res.newRemnants = newRemnants;
        });
        res.solution = getSolution(id);
        return res;
    }

    private void move(String eventId, String type, String itemId, int delta, String reason) {
        db.update("INSERT INTO stock_movements(id, event_id, item_type, item_id, delta, reason, created_at) VALUES (?,?,?,?,?,?,?)",
                newId(), eventId, type, itemId, delta, reason, now());
    }

    private void deductStock(String eventId, String stockId, int n, String reason) {
        if (stockId.startsWith(REMNANT_PREFIX)) {
            String rid = stockId.substring(REMNANT_PREFIX.length());
            Row rem = get("SELECT * FROM remnants WHERE id = ?", rid);
            if (rem == null || rem.i("quantity") < n || !"available".equals(rem.str("status")))
                throw new UserError("A remnant used by the plan is no longer available.");
            int left = rem.i("quantity") - n;
            db.update("UPDATE remnants SET quantity = ?, status = ?, updated_at = ? WHERE id = ?", left, left == 0 ? "used" : "available", now(), rid);
            move(eventId, "remnant", rid, -n, reason);
        } else {
            Row st = get("SELECT * FROM stock WHERE id = ?", stockId);
            String name = st != null && st.str("label") != null ? st.str("label") : stockId;
            if (st == null || st.i("quantity") < n) throw new UserError("Not enough stock left for " + name + ".");
            int changed = db.update("UPDATE stock SET quantity = quantity - ?, updated_at = ? WHERE id = ? AND quantity >= ?", n, now(), stockId, n);
            if (changed != 1) throw new UserError("Not enough stock left for " + name + ".");
            move(eventId, "stock", stockId, -n, reason);
        }
    }

    void logEvent(String solutionId, String projectId, String action, Integer quantity, JSONObject detail) {
        db.update("INSERT INTO production_events(id, solution_id, project_id, action, quantity, detail_json, created_at) VALUES (?,?,?,?,?,?,?)",
                newId(), solutionId, projectId, action, quantity, detail == null ? null : detail.toString(), now());
    }

    public List<EventRec> listEvents(String projectId) {
        List<Row> rows = projectId != null
                ? db.query("SELECT * FROM production_events WHERE project_id = ? ORDER BY created_at DESC", projectId)
                : db.query("SELECT * FROM production_events ORDER BY created_at DESC LIMIT 500");
        List<EventRec> out = new ArrayList<>();
        for (Row r : rows) {
            EventRec e = new EventRec();
            e.id = r.str("id");
            e.solutionId = r.str("solution_id");
            e.projectId = r.str("project_id");
            e.action = r.str("action");
            e.quantity = r.get("quantity") == null ? null : r.i("quantity");
            e.detailJson = r.str("detail_json");
            e.createdAt = r.str("created_at");
            out.add(e);
        }
        return out;
    }

    public int count(String table) {
        return get("SELECT COUNT(*) AS n FROM " + table).i("n");
    }
}
