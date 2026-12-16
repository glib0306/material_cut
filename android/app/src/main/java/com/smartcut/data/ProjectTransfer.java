package com.smartcut.data;

import com.smartcut.core.SolverSettings;
import com.smartcut.data.Records.MaterialRec;
import com.smartcut.data.Records.PartRec;
import com.smartcut.data.Records.ProjectRec;
import com.smartcut.data.Records.StockRec;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Project transfer file (shared/PROJECT_FORMAT.md, format smartcut-project v1). */
public final class ProjectTransfer {
    public static final String FORMAT = "smartcut-project";

    private final Repository repo;

    public ProjectTransfer(Repository repo) {
        this.repo = repo;
    }

    public JSONObject exportProject(String id, String appName) {
        ProjectRec project = repo.getProject(id);
        List<PartRec> parts = repo.listParts(id);
        Set<String> matIds = new LinkedHashSet<>();
        for (PartRec p : parts) matIds.add(p.materialId);
        JSONObject doc = new JSONObject();
        Json.put(doc, "format", FORMAT);
        Json.put(doc, "version", 1);
        Json.put(doc, "exportedAt", Repository.now());
        Json.put(doc, "app", appName);
        JSONObject P = new JSONObject();
        Json.put(P, "id", project.id);
        Json.put(P, "code", project.code);
        Json.put(P, "name", project.name);
        Json.put(P, "customer", project.customer);
        Json.put(P, "status", project.status);
        Json.put(P, "revision", project.revision);
        Json.put(P, "settings", CoreJson.settingsToJson(project.settings));
        Json.put(P, "note", project.note);
        Json.put(P, "createdAt", project.createdAt);
        Json.put(P, "updatedAt", project.updatedAt);
        Json.put(doc, "project", P);

        JSONArray mats = new JSONArray();
        for (MaterialRec m : repo.listMaterials()) {
            if (!matIds.contains(m.id)) continue;
            JSONObject o = new JSONObject();
            Json.put(o, "id", m.id);
            Json.put(o, "name", m.name);
            Json.put(o, "kind", m.kind);
            Json.put(o, "thickness", m.thickness);
            Json.put(o, "hasGrain", m.hasGrain);
            Json.put(o, "note", m.note);
            Json.put(o, "profileHeight", m.profileHeight);
            mats.put(o);
        }
        Json.put(doc, "materials", mats);

        JSONArray stock = new JSONArray();
        for (StockRec s : repo.listStock(null)) {
            if (!matIds.contains(s.materialId)) continue;
            JSONObject o = new JSONObject();
            Json.put(o, "id", s.id);
            Json.put(o, "materialId", s.materialId);
            Json.put(o, "kind", s.kind);
            Json.put(o, "label", s.label);
            Json.put(o, "length", s.length);
            Json.put(o, "width", s.width);
            Json.put(o, "quantity", s.quantity);
            Json.put(o, "unitPrice", s.unitPrice);
            Json.put(o, "currency", s.currency);
            Json.put(o, "note", s.note);
            stock.put(o);
        }
        Json.put(doc, "stock", stock);

        JSONArray pa = new JSONArray();
        for (PartRec p : parts) {
            JSONObject o = new JSONObject();
            Json.put(o, "id", p.id);
            Json.put(o, "code", p.code);
            Json.put(o, "name", p.name);
            Json.put(o, "materialId", p.materialId);
            Json.put(o, "kind", p.kind);
            Json.put(o, "length", p.length);
            Json.put(o, "width", p.width);
            Json.put(o, "quantity", p.quantity);
            Json.put(o, "rotation", p.rotation);
            Json.put(o, "followGrain", p.followGrain);
            Json.put(o, "note", p.note);
            Json.put(o, "shape", p.shape == null ? null : CoreJson.shapeToJson(p.shape));
            pa.put(o);
        }
        Json.put(doc, "parts", pa);

        JSONArray sols = new JSONArray();
        for (Row r : repo.db.query("SELECT * FROM solutions WHERE project_id = ? AND approval <> 'superseded' ORDER BY created_at DESC, rowid ASC", id)) {
            JSONObject o = new JSONObject();
            Json.put(o, "id", r.str("id"));
            Json.put(o, "inputRevision", r.i("input_revision"));
            Json.put(o, "objective", r.str("objective"));
            Json.put(o, "label", r.str("label"));
            Json.put(o, "status", r.str("status"));
            Json.put(o, "approval", r.str("approval"));
            Json.put(o, "metrics", Json.obj(r.str("metrics_json")));
            Json.put(o, "plans", Json.arr(r.str("plans_json")));
            Json.put(o, "inputSnapshot", Json.obj(r.str("input_snapshot_json")));
            Json.put(o, "settings", Json.obj(r.str("settings_json")));
            Json.put(o, "solverVersion", r.str("solver_version"));
            Json.put(o, "notes", r.str("notes_json") == null ? new JSONArray() : Json.arr(r.str("notes_json")));
            Json.put(o, "createdAt", r.str("created_at"));
            sols.put(o);
        }
        Json.put(doc, "solutions", sols);
        return doc;
    }

    private static String s(JSONObject o, String k) {
        return o.isNull(k) ? null : (o.opt(k) instanceof String ? (String) o.opt(k) : null);
    }

    public ProjectRec importProject(final JSONObject doc, final boolean mergeStock) {
        if (doc == null || !FORMAT.equals(doc.optString("format")) || doc.optInt("version", 0) != 1)
            throw new UserError("This file is not a SmartCut project (format smartcut-project v1).");
        final JSONObject P = doc.optJSONObject("project");
        if (P == null || !(P.opt("name") instanceof String) || doc.optJSONArray("parts") == null || doc.optJSONArray("materials") == null)
            throw new UserError("The project file is incomplete.");
        final String[] newProjectId = {null};
        final Db db = repo.db;
        repo.tx(() -> {
            Map<String, String> matMap = new HashMap<>();
            JSONArray mats = doc.optJSONArray("materials");
            for (int i = 0; i < mats.length(); i++) {
                JSONObject m = mats.optJSONObject(i);
                String kind = m == null ? null : s(m, "kind");
                if (m == null || !("1d".equals(kind) || "2d".equals(kind)) || s(m, "name") == null) throw new UserError("Invalid material in file.");
                String mid = String.valueOf(m.opt("id"));
                Row byId = repo.get("SELECT * FROM materials WHERE id = ?", mid);
                if (byId != null && kind.equals(byId.str("kind"))) {
                    matMap.put(mid, byId.str("id"));
                    continue;
                }
                Row byName = repo.get("SELECT * FROM materials WHERE name = ? AND kind = ?", s(m, "name"), kind);
                if (byName != null) {
                    matMap.put(mid, byName.str("id"));
                    continue;
                }
                String nid = byId != null ? Repository.newId() : mid;
                Double ph = m.opt("profileHeight") instanceof Number ? CoreJson.optDouble(m, "profileHeight") : null;
                db.update("INSERT INTO materials(id, name, kind, thickness, has_grain, note, profile_height, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?)",
                        nid, s(m, "name"), kind, CoreJson.optDouble(m, "thickness"), m.optBoolean("hasGrain") ? 1 : 0, s(m, "note"),
                        "1d".equals(kind) && ph != null && ph > 0 ? ph : null, Repository.now(), Repository.now());
                matMap.put(mid, nid);
            }
            JSONArray stock = doc.optJSONArray("stock");
            if (mergeStock && stock != null)
                for (int i = 0; i < stock.length(); i++) {
                    JSONObject st = stock.optJSONObject(i);
                    String mid = matMap.get(String.valueOf(st.opt("materialId")));
                    if (mid == null) continue;
                    MaterialRec mat = repo.getMaterial(mid);
                    double len = CoreJson.getDouble(st, "length", Double.NaN);
                    Double wid = CoreJson.optDouble(st, "width");
                    double qty = CoreJson.getDouble(st, "quantity", Double.NaN);
                    Repository.checkDims(mat.kind, len, wid, "Imported stock");
                    Repository.checkQty(qty, 0, "Imported stock");
                    db.update("INSERT INTO stock(id, material_id, kind, label, length, width, quantity, unit_price, currency, note, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                            Repository.newId(), mid, mat.kind, s(st, "label"), len, "2d".equals(mat.kind) ? wid : null, (int) qty,
                            CoreJson.optDouble(st, "unitPrice"), s(st, "currency"), null, Repository.now());
                }
            String code = s(P, "code") != null ? s(P, "code") : repo.nextCode();
            if (repo.get("SELECT id FROM projects WHERE code = ?", code) != null) {
                int n = 1;
                while (repo.get("SELECT id FROM projects WHERE code = ?", code + "-IMPORTED-" + n) != null) n++;
                code = code + "-IMPORTED-" + n;
            }
            String srcId = s(P, "id");
            String pid = srcId == null || repo.get("SELECT id FROM projects WHERE id = ?", srcId) != null ? Repository.newId() : srcId;
            newProjectId[0] = pid;
            SolverSettings settings = CoreJson.settingsFromJson(P.optJSONObject("settings"));
            int revision = P.optInt("revision", 1) > 0 ? P.optInt("revision", 1) : 1;
            db.update("INSERT INTO projects(id, code, name, customer, status, revision, settings_json, note, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?)",
                    pid, code, s(P, "name"), s(P, "customer"), "draft", revision, CoreJson.settingsToJson(settings).toString(), s(P, "note"),
                    s(P, "createdAt") != null ? s(P, "createdAt") : Repository.now(), Repository.now());
            Map<String, String> partMap = new HashMap<>();
            JSONArray parts = doc.optJSONArray("parts");
            for (int i = 0; i < parts.length(); i++) {
                JSONObject p = parts.optJSONObject(i);
                String mid = matMap.get(String.valueOf(p.opt("materialId")));
                if (mid == null) throw new UserError("Part " + p.optString("code") + ": its material is missing from the file.");
                PartRec rec = new PartRec();
                rec.code = p.optString("code");
                rec.name = s(p, "name") != null ? s(p, "name") : rec.code;
                rec.materialId = mid;
                rec.length = CoreJson.getDouble(p, "length", Double.NaN);
                rec.width = CoreJson.optDouble(p, "width");
                double qty = CoreJson.getDouble(p, "quantity", Double.NaN);
                rec.rotation = "fixed".equals(s(p, "rotation")) ? "fixed" : "allowed";
                rec.followGrain = p.optBoolean("followGrain");
                rec.note = s(p, "note");
                rec.shape = CoreJson.shapeFromJson(p.opt("shape"));
                String kind = repo.checkPart(pid, rec, qty);
                rec.quantity = (int) qty;
                rec.kind = kind;
                rec.sort = i;
                partMap.put(String.valueOf(p.opt("id")), repo.insertPart(pid, rec));
            }
            // Solutions are kept as history (candidate), with part and material ids remapped. Approval never transfers.
            JSONArray sols = doc.optJSONArray("solutions");
            if (sols != null)
                for (int i = 0; i < sols.length(); i++) {
                    try {
                        JSONObject so = sols.optJSONObject(i);
                        JSONArray plans = (JSONArray) remap(so.optJSONArray("plans"), partMap, matMap);
                        JSONObject snapshot = (JSONObject) remap(so.optJSONObject("inputSnapshot"), partMap, matMap);
                        JSONArray sp = snapshot.optJSONArray("parts");
                        if (sp != null)
                            for (int k = 0; k < sp.length(); k++) {
                                JSONObject x = sp.optJSONObject(k);
                                String old = x.optString("id");
                                if (partMap.containsKey(old)) Json.put(x, "id", partMap.get(old));
                            }
                        List<String> notes = CoreJson.stringList(so.optJSONArray("notes"));
                        notes.add("Imported from another device; approve again before production.");
                        int rev = so.optInt("inputRevision", revision);
                        repo.insertSolution(pid, rev > 0 ? rev : revision, so.optString("objective"), so.optString("label"),
                                "complete".equals(so.optString("status")) ? "complete" : "incomplete",
                                so.optJSONObject("metrics") != null ? so.optJSONObject("metrics") : new JSONObject(),
                                CoreJson.plansFromJson(plans), snapshot, CoreJson.settingsFromJson(so.optJSONObject("settings")),
                                so.optString("solverVersion", "imported"), notes, false);
                    } catch (RuntimeException e) {
                        // a malformed historic solution is skipped; the project itself still imports
                    }
                }
        });
        return repo.getProject(newProjectId[0]);
    }

    /** Deep copy replacing every "partId" and "materialId" string value found in the maps. */
    static Object remap(Object v, Map<String, String> partMap, Map<String, String> matMap) {
        if (v instanceof JSONObject) {
            JSONObject src = (JSONObject) v;
            JSONObject out = new JSONObject();
            List<String> keys = new ArrayList<>();
            for (Iterator<String> it = src.keys(); it.hasNext(); ) keys.add(it.next());
            for (String k : keys) {
                Object x = src.opt(k);
                if ("partId".equals(k) && x instanceof String && partMap.containsKey(x)) x = partMap.get(x);
                else if ("materialId".equals(k) && x instanceof String && matMap.containsKey(x)) x = matMap.get(x);
                else x = remap(x, partMap, matMap);
                Json.put(out, k, x);
            }
            return out;
        }
        if (v instanceof JSONArray) {
            JSONArray src = (JSONArray) v;
            JSONArray out = new JSONArray();
            for (int i = 0; i < src.length(); i++) out.put(remap(src.opt(i), partMap, matMap));
            return out;
        }
        return v;
    }
}
