package com.smartcut.data;

import com.smartcut.data.Records.MaterialRec;
import com.smartcut.data.Records.PartRec;
import com.smartcut.data.Records.ProjectRec;
import com.smartcut.data.Records.RemnantRec;
import com.smartcut.data.Records.SolutionRec;
import com.smartcut.data.Records.StockRec;

import java.util.ArrayList;

/** Row to record mapping. */
final class Mappers {
    private Mappers() {}

    static MaterialRec material(Row r) {
        MaterialRec m = new MaterialRec();
        m.id = r.str("id");
        m.name = r.str("name");
        m.kind = r.str("kind");
        m.thickness = r.dbl("thickness");
        m.hasGrain = r.bool("has_grain");
        m.note = r.str("note");
        m.profileHeight = r.dbl("profile_height");
        return m;
    }

    static StockRec stock(Row r) {
        StockRec s = new StockRec();
        s.id = r.str("id");
        s.materialId = r.str("material_id");
        s.kind = r.str("kind");
        s.label = r.str("label");
        s.length = r.d("length");
        s.width = r.dbl("width");
        s.quantity = r.i("quantity");
        s.unitPrice = r.dbl("unit_price");
        s.currency = r.str("currency");
        s.note = r.str("note");
        return s;
    }

    static RemnantRec remnant(Row r) {
        RemnantRec x = new RemnantRec();
        x.id = r.str("id");
        x.materialId = r.str("material_id");
        x.kind = r.str("kind");
        x.length = r.d("length");
        x.width = r.dbl("width");
        x.quantity = r.i("quantity");
        x.status = r.str("status");
        x.sourceStockId = r.str("source_stock_id");
        x.sourceSolutionId = r.str("source_solution_id");
        x.note = r.str("note");
        x.createdAt = r.str("created_at");
        return x;
    }

    static ProjectRec project(Row r) {
        ProjectRec p = new ProjectRec();
        p.id = r.str("id");
        p.code = r.str("code");
        p.name = r.str("name");
        p.customer = r.str("customer");
        p.status = r.str("status");
        p.revision = r.i("revision");
        p.settings = CoreJson.settingsFromJson(Json.obj(r.str("settings_json")));
        p.note = r.str("note");
        p.createdAt = r.str("created_at");
        p.updatedAt = r.str("updated_at");
        return p;
    }

    static PartRec part(Row r) {
        PartRec p = new PartRec();
        p.id = r.str("id");
        p.projectId = r.str("project_id");
        p.code = r.str("code");
        p.name = r.str("name");
        p.materialId = r.str("material_id");
        p.kind = r.str("kind");
        p.length = r.d("length");
        p.width = r.dbl("width");
        p.quantity = r.i("quantity");
        p.rotation = "fixed".equals(r.str("rotation")) ? "fixed" : "allowed";
        p.followGrain = r.bool("follow_grain");
        p.note = r.str("note");
        p.sort = (long) r.d("sort");
        p.shape = CoreJson.parseShape(r.str("shape_json"));
        return p;
    }

    static SolutionRec solution(Row r) {
        SolutionRec s = new SolutionRec();
        s.id = r.str("id");
        s.projectId = r.str("project_id");
        s.inputRevision = r.i("input_revision");
        s.objective = r.str("objective");
        s.label = r.str("label");
        s.status = r.str("status");
        s.approval = r.str("approval");
        s.metrics = CoreJson.metricsFromJson(Json.obj(r.str("metrics_json")));
        s.plans = CoreJson.plansFromJson(Json.arr(r.str("plans_json")));
        s.inputSnapshot = CoreJson.problemFromJson(Json.obj(r.str("input_snapshot_json")));
        s.settings = CoreJson.settingsFromJson(Json.obj(r.str("settings_json")));
        s.solverVersion = r.str("solver_version");
        s.notes = r.str("notes_json") != null ? CoreJson.stringList(Json.arr(r.str("notes_json"))) : new ArrayList<String>();
        s.manualEdit = r.bool("manual_edit");
        s.createdAt = r.str("created_at");
        s.approvedAt = r.str("approved_at");
        s.producedAt = r.str("produced_at");
        return s;
    }
}
