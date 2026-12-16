package com.smartcut.app;

import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.smartcut.core.Editing;
import com.smartcut.core.Layout;
import com.smartcut.core.PartDemand;
import com.smartcut.core.Pattern;
import com.smartcut.core.Placement;
import com.smartcut.core.Plan;
import com.smartcut.core.Shapes;
import com.smartcut.core.Units;
import com.smartcut.core.Verify;
import com.smartcut.data.Records.SolutionRec;
import com.smartcut.report.ReportBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Cutting viewer: navigate the patterns of one alternative ("Pattern 2 of 7 – ×12"), pinch-zoom and pan.
 * Edit mode (FR-15): tap a part to select it, rotate or move it; every change is revalidated, and a valid result is
 * saved as a new alternative ("… (manual edit)") — the original plan is never changed.
 */
public class ViewerActivity extends AppCompatActivity {
    public static final String EXTRA_SOLUTION = "solution";

    private final List<Pattern> patterns = new ArrayList<>();
    private final List<Integer> planOf = new ArrayList<>();
    private final List<Integer> indexInPlan = new ArrayList<>();
    private SolutionRec sol;
    private List<Plan> plans;
    private Map<String, String> codes;
    private Map<String, PartDemand> parts;
    private int index = 0;
    private TextView heading, details, hint, status;
    private CuttingView view;
    private MaterialButton prev, next, editBtn;
    private LinearLayout editBar;

    // edit state
    private boolean editing = false, dirty = false;
    private int selected = -1;
    private List<String> errors = new ArrayList<>();
    private EditText step;
    private MaterialButton up, down, rotateBtn, turnBtn, moveBtn;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        try {
            sol = SmartCutApp.of(this).repo().getSolution(getIntent().getStringExtra(EXTRA_SOLUTION));
        } catch (RuntimeException e) {
            finish();
            return;
        }
        codes = Exporter.partCodes(this, sol);
        parts = Exporter.partMap(sol);
        plans = new ArrayList<>(sol.plans);
        flatten();
        if (b != null) index = b.getInt("index", 0);
        LinearLayout outer = Ui.vbox(this, 0);
        outer.addView(Ui.backHeader(this, sol.label));
        LinearLayout root = Ui.vbox(this, 12);
        heading = Ui.title(this, "");
        details = Ui.small(this, "");
        root.addView(heading);
        root.addView(details);
        view = new CuttingView(this);
        view.setColors(Exporter.partColors(sol));
        view.setOnPartTap(i -> {
            if (!editing) return;
            selected = i;
            redraw();
        });
        // Height set by the sheet's proportions (capped), so the drawing keeps its size when edit controls or messages appear; the card scrolls.
        int drawingHeight = Math.max(Ui.dp(this, 220), (int) (getResources().getDisplayMetrics().heightPixels * 0.42f));
        view.setMaxHeight(drawingHeight);
        root.addView(view, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        hint = Ui.small(this, "");
        root.addView(hint);
        status = Ui.small(this, "");
        root.addView(status);
        editBar = buildEditBar();
        root.addView(editBar);
        prev = Ui.outlined(this, "◀ Previous", v -> show(index - 1));
        next = Ui.button(this, "Next ▶", v -> show(index + 1));
        editBtn = Ui.outlined(this, "Edit layout", v -> startEdit());
        root.addView(Ui.buttonRow(this, prev, editBtn, next));
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(root);
        android.view.View card = Ui.card(this, scroll);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
        clp.setMargins(Ui.dp(this, 6), 0, Ui.dp(this, 6), Ui.dp(this, 6));
        outer.addView(card, clp);
        setContentView(outer);
        setEditing(false);
        show(index);
    }

    private void flatten() {
        patterns.clear();
        planOf.clear();
        indexInPlan.clear();
        for (int p = 0; p < plans.size(); p++)
            for (int t = 0; t < plans.get(p).patterns.size(); t++) {
                patterns.add(plans.get(p).patterns.get(t));
                planOf.add(p);
                indexInPlan.add(t);
            }
    }

    private LinearLayout buildEditBar() {
        LinearLayout bar = Ui.vbox(this, 0);
        LinearLayout stepRow = Ui.hbox(this);
        LinearLayout stepBox = Ui.vbox(this, 0);
        step = Ui.field(stepBox, "Move step (" + Fmt.current().unit + ")", Fmt.current().num(10),
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        stepRow.addView(stepBox, Ui.weight(1));
        rotateBtn = Ui.outlined(this, "Rotate ↻", v -> rotate());
        stepRow.addView(rotateBtn, Ui.weight(1));
        moveBtn = Ui.outlined(this, "Move to…", v -> moveTo());
        stepRow.addView(moveBtn, Ui.weight(1));
        bar.addView(stepRow);
        turnBtn = Ui.outlined(this, "Turn 180°", v -> turn());
        bar.addView(Ui.buttonRow(this, turnBtn));
        up = Ui.outlined(this, "↑", v -> nudge(0, -1));
        down = Ui.outlined(this, "↓", v -> nudge(0, 1));
        bar.addView(Ui.buttonRow(this, Ui.outlined(this, "←", v -> nudge(-1, 0)), up, down, Ui.outlined(this, "→", v -> nudge(1, 0))));
        bar.addView(Ui.buttonRow(this, Ui.outlined(this, "Cancel edit", v -> cancelEdit()), Ui.green(this, "Save as new alternative", v -> save())));
        return bar;
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("index", index);
    }

    @Override
    public boolean onSupportNavigateUp() {
        onBackPressed();
        return true;
    }

    @Override
    public void onBackPressed() {
        if (editing && dirty) {
            Ui.confirm(this, "Discard changes", "Your layout changes have not been saved.", "Discard", this::finish);
            return;
        }
        super.onBackPressed();
    }

    private Plan planAt(int i) {
        return plans.get(planOf.get(i));
    }

    private void show(int i) {
        if (patterns.isEmpty()) {
            heading.setText("No patterns");
            return;
        }
        index = Math.max(0, Math.min(i, patterns.size() - 1));
        selected = -1;
        Pattern p = patterns.get(index);
        view.setPattern(p, "1d".equals(planAt(index).kind), sol.settings.trim, codes);
        view.setParts(parts, Exporter.profileHeight(sol, planAt(index).materialId));
        redraw();
    }

    /** Refreshes texts, highlight and buttons for the current pattern without resetting zoom. */
    private void redraw() {
        Pattern p = patterns.get(index);
        Plan plan = planAt(index);
        boolean is1d = "1d".equals(plan.kind);
        heading.setText("Pattern " + (index + 1) + " of " + patterns.size() + " – ×" + p.repeat);
        double size = is1d ? p.stockLength : p.stockLength * p.stockWidth, used = 0;
        Double ph = Exporter.profileHeight(sol, plan.materialId);
        for (Placement pl : p.placements) used += Layout.placedNet(plan.kind, pl, parts.get(pl.partId), ph);
        Fmt f = Fmt.current();
        details.setText(ReportBuilder.materialName(sol, plan.materialId) + " · stock " + ReportBuilder.stockLabel(sol, p.stockId) + " ("
                + f.dims(p.stockLength, is1d ? null : p.stockWidth) + ") · " + p.placements.size() + " parts · utilization "
                + Fmt.pct(size > 0 ? used / size * 100 : 0) + " · cuts " + (p.cutCountEstimated ? "≈" : "") + p.cutCount
                + (p.cuts.isEmpty() && !is1d ? " (no sequence for non-guillotine layouts)" : ""));
        view.update(p, editing ? selected : -1, editing ? invalidSet(p, plan) : null);
        prev.setEnabled(index > 0);
        next.setEnabled(index < patterns.size() - 1);
        up.setEnabled(!is1d);
        down.setEnabled(!is1d);
        rotateBtn.setEnabled(!is1d);
        moveBtn.setEnabled(!is1d);
        boolean shapedSel = selected >= 0 && selected < p.placements.size() && isShaped(p.placements.get(selected));
        turnBtn.setText(is1d ? "Turn over (mitre ends)" : "Turn 180°");
        turnBtn.setVisibility(shapedSel ? View.VISIBLE : View.GONE);
        if (editing) {
            String sel = selected < 0 ? "Tap a part to select it." : "Selected: " + code(p.placements.get(selected)) + " at "
                    + (is1d ? f.len(p.placements.get(selected).x) : f.num(p.placements.get(selected).x) + ", " + f.len(p.placements.get(selected).y));
            hint.setText(sel + (is1d ? " · ← → change the order." : " · red = overlap or off the sheet.")
                    + (p.repeat > 1 ? " Applies to all " + p.repeat + " copies." : ""));
            if (!errors.isEmpty()) {
                status.setTextColor(Ui.ERROR);
                status.setText("✖ " + readable(errors.get(0)) + (errors.size() > 1 ? " (+" + (errors.size() - 1) + " more)" : ""));
            } else {
                status.setTextColor(Ui.GREEN);
                status.setText(dirty ? "✔ Layout valid – save it as a new alternative." : "");
            }
        } else {
            hint.setText("Pinch to zoom, drag to pan, double-tap to reset. Coloured: parts (↻ rotated, ⇅ turned over) · dashed: blank of a shaped part"
                    + " · green hatched: reusable remnant · grey: scrap · red: cuts in order.");
            status.setText("");
        }
    }

    /** Verifier messages name parts by id; show the part codes the user knows instead. */
    private String readable(String msg) {
        String out = msg;
        for (Map.Entry<String, String> e : codes.entrySet()) out = out.replace(e.getKey(), e.getValue());
        return out;
    }

    private String code(Placement pl) {
        String c = codes.get(pl.partId);
        return c != null ? c : pl.partId;
    }

    /** Same check as the desktop editor (Verify.invalidPlacements): blanks for straight cuts, outlines for CNC, mitre kerf for bars. */
    private Set<Integer> invalidSet(Pattern pt, Plan plan) {
        return Verify.invalidPlacements(pt, plan.kind, plan.materialId, Verify.Context.of(sol.inputSnapshot));
    }

    private boolean isShaped(Placement pl) {
        PartDemand part = parts.get(pl.partId);
        return part != null && !Shapes.isRectShape(part.shape);
    }

    // ---------- edit mode ----------
    private void setEditing(boolean on) {
        editing = on;
        editBar.setVisibility(on ? View.VISIBLE : View.GONE);
        editBtn.setVisibility(on ? View.GONE : View.VISIBLE);
    }

    private void startEdit() {
        if ("produced".equals(sol.approval)) {
            Ui.message(this, "Already produced", "This plan was produced. Edit another alternative or optimize again.");
            return;
        }
        if (!sol.current) {
            Ui.message(this, "Needs re-optimization", "The project changed after this plan was made. Optimize again before editing.");
            return;
        }
        plans = new ArrayList<>(sol.plans);
        flatten();
        errors = new ArrayList<>();
        dirty = false;
        selected = -1;
        setEditing(true);
        redraw();
    }

    private void cancelEdit() {
        Runnable stop = () -> {
            plans = new ArrayList<>(sol.plans);
            flatten();
            errors = new ArrayList<>();
            dirty = false;
            setEditing(false);
            show(Math.min(index, patterns.size() - 1));
        };
        if (dirty) Ui.confirm(this, "Discard changes", "Your layout changes have not been saved.", "Discard", stop);
        else stop.run();
    }

    private interface Mutation {
        /** Changes the copied placements; returns the new selected index. */
        int apply(List<Placement> pls, int sel);
    }

    private void apply(Mutation m) {
        if (selected < 0) {
            Ui.toast(this, "Tap a part first.");
            return;
        }
        Pattern cur = patterns.get(index);
        List<Placement> pls = new ArrayList<>();
        for (Placement p : cur.placements) pls.add(p.copy());
        int newSel;
        Editing.Result r;
        try {
            newSel = m.apply(pls, selected);
            r = Editing.editPattern(sol.inputSnapshot, planAt(index), indexInPlan.get(index), pls);
        } catch (RuntimeException e) {
            Ui.error(this, e);
            return;
        }
        int pi = planOf.get(index);
        plans.set(pi, r.plan);
        flatten();
        // keep showing the edited pattern (grouping may reorder patterns)
        int base = 0;
        for (int k = 0; k < pi; k++) base += plans.get(k).patterns.size();
        if (r.patternIndex >= 0) index = base + r.patternIndex;
        errors = r.errors;
        dirty = true;
        selected = newSel;
        redraw();
    }

    private double stepMm() {
        Double v = Ui.num(step, "Move step");
        if (v == null || v <= 0) throw new com.smartcut.data.UserError("Enter a move step greater than 0.");
        return Units.roundMm(Units.lengthToMm(v, Fmt.current().unit));
    }

    private void nudge(final int dx, final int dy) {
        final boolean is1d = "1d".equals(planAt(index).kind);
        if (is1d) {
            if (dy != 0) return;
            apply((pls, sel) -> {
                // reorder: swap with the neighbour on the bar
                List<Placement> sorted = new ArrayList<>(pls);
                java.util.Collections.sort(sorted, (a, b) -> Double.compare(a.x, b.x));
                Placement me = pls.get(sel);
                int pos = sorted.indexOf(me), other = pos + dx;
                if (other < 0 || other >= sorted.size()) return sel;
                Placement o = sorted.get(other);
                double t = me.x;
                me.x = o.x + (dx > 0 ? 0.05 : -0.05);
                o.x = t;
                // after layoutBar re-lays the bar, the moved part sits at position `other`
                return other;
            });
            return;
        }
        final double d;
        try {
            d = stepMm();
        } catch (RuntimeException e) {
            Ui.error(this, e);
            return;
        }
        apply((pls, sel) -> {
            moveWithBlank(pls, sel, dx * d, dy * d);
            return sel;
        });
    }

    private void rotate() {
        if ("1d".equals(planAt(index).kind)) {
            Ui.toast(this, "Bar parts cannot be rotated.");
            return;
        }
        apply((pls, sel) -> {
            // turn by 90° clockwise; a part leaves its shared blank when turned on its own
            Placement p = pls.get(sel);
            int a = (Shapes.normAngle(p.angle, p.rotated) + 90) % 360;
            double l = p.len;
            p.len = p.wid;
            p.wid = l;
            p.rotated = a == 90 || a == 270;
            p.angle = a;
            p.blank = null;
            return sel;
        });
    }

    /** 2D shaped part: turn 180° (keeps the grain direction). 1D mitred part: turn over (swaps the mitre ends). */
    private void turn() {
        final boolean is1d = "1d".equals(planAt(index).kind);
        apply((pls, sel) -> {
            Placement p = pls.get(sel);
            if (!isShaped(p)) return sel;
            if (is1d) p.flip = !p.flip;
            else {
                p.angle = (Shapes.normAngle(p.angle, p.rotated) + 180) % 360;
                p.blank = null;
            }
            return sel;
        });
    }

    /** Moves a placement; a pair cut from one blank moves together. */
    private static void moveWithBlank(List<Placement> pls, int sel, double dx, double dy) {
        Placement p = pls.get(sel);
        String b = p.blank;
        for (int k = 0; k < pls.size(); k++) {
            Placement q = pls.get(k);
            if (k == sel || (b != null && b.equals(q.blank))) {
                q.x = Units.roundMm(q.x + dx);
                q.y = Units.roundMm(q.y + dy);
            }
        }
    }

    private void moveTo() {
        if (selected < 0) {
            Ui.toast(this, "Tap a part first.");
            return;
        }
        if ("1d".equals(planAt(index).kind)) {
            Ui.toast(this, "On a bar, use ← → to change the order.");
            return;
        }
        final Fmt f = Fmt.current();
        Placement p = patterns.get(index).placements.get(selected);
        LinearLayout form = Ui.vbox(this, 16);
        form.addView(Ui.small(this, "Position of the part's top-left corner from the sheet's top-left corner (trim included)."));
        final EditText x = Ui.field(form, "X (" + f.unit + ")", f.num(p.x), InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        final EditText y = Ui.field(form, "Y (" + f.unit + ")", f.num(p.y), InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        Ui.form(this, "Move " + code(p), form, "Move", () -> {
            final double nx = Units.roundMm(Units.lengthToMm(Ui.req(x, "X"), f.unit));
            final double ny = Units.roundMm(Units.lengthToMm(Ui.req(y, "Y"), f.unit));
            apply((pls, sel) -> {
                moveWithBlank(pls, sel, nx - pls.get(sel).x, ny - pls.get(sel).y);
                return sel;
            });
            return true;
        });
    }

    private void save() {
        if (!dirty) {
            Ui.toast(this, "Nothing changed yet.");
            return;
        }
        if (!errors.isEmpty()) {
            List<String> shown = new ArrayList<>();
            for (String e : errors.subList(0, Math.min(10, errors.size()))) shown.add(readable(e));
            Ui.message(this, "Layout not valid", "Fix these problems first:\n" + Units.join(shown, "\n"));
            return;
        }
        try {
            SolutionRec saved = SmartCutApp.of(this).repo().saveManualSolution(sol.projectId, sol.id, plans);
            SmartCutApp.of(this).setSelectedSolution(saved.id);
            Ui.toast(this, "Saved as \"" + saved.label + "\".");
            finish();
        } catch (RuntimeException e) {
            Ui.message(this, "Please check", readable(e.getMessage() == null ? e.toString() : e.getMessage()));
        }
    }
}
