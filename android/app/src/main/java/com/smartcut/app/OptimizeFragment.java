package com.smartcut.app;

import android.content.Context;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.TextView;

import com.google.android.material.button.MaterialButton;
import com.smartcut.core.InputIssue;
import com.smartcut.core.Problem;
import com.smartcut.core.ProgressInfo;
import com.smartcut.core.SolverSettings;
import com.smartcut.core.Units;
import com.smartcut.core.Validate;
import com.smartcut.data.CoreJson;
import com.smartcut.data.Records.ProjectRec;

import java.util.Arrays;
import java.util.List;

/** Optimize tab: current project, solver settings, input validation, run with progress and Cancel. */
public class OptimizeFragment extends BaseFragment implements OptimizationRunner.Listener {
    private static final List<String> METHODS = Arrays.asList(SolverSettings.SAW, SolverSettings.GLASS, SolverSettings.SHEAR, SolverSettings.CNC);
    private static final List<String> METHOD_LABELS = Arrays.asList("Saw (kerf)", "Glass (score & break)", "Shear", "CNC contour (router, laser, waterjet)");

    private EditText kerf, scoring, trim, minRem, timeS, setupW, wMat, wOps, costCut;
    private Spinner method;
    private CheckBox guillotine, rotation, preferRem;
    private ProgressBar progress;
    private TextView progressText;
    private MaterialButton optimizeBtn, cancelBtn;
    private LinearLayout issuesBox;

    @Override
    public void onResume() {
        super.onResume();
        OptimizationRunner r = app().runner();
        r.setListener(this);
        OptimizationRunner.Outcome missed = r.takeOutcome();
        if (missed != null) onFinished(missed);
    }

    @Override
    public void onPause() {
        super.onPause();
        app().runner().setListener(null);
    }

    @Override
    protected void build(LinearLayout page) {
        Context c = getContext();
        ProjectRec p = project();
        if (p == null) {
            noProject(page);
            return;
        }
        Fmt f = fmt();
        LinearLayout head = Ui.vbox(c, 12);
        head.addView(Ui.title(c, p.code + " – " + p.name));
        List<com.smartcut.data.Records.PartRec> parts = repo().listParts(p.id);
        int pieces = 0;
        for (com.smartcut.data.Records.PartRec x : parts) pieces += x.quantity;
        head.addView(Ui.small(c, "Status: " + p.status + " · Revision " + p.revision + " · " + parts.size() + " part types, " + pieces + " pieces"
                + (p.customer != null ? " · Customer: " + p.customer : "")));
        head.addView(Ui.buttonRow(c, Ui.outlined(c, "Projects", v -> startActivity(new android.content.Intent(c, ProjectsActivity.class))),
                Ui.outlined(c, "Edit parts", v -> ((MainActivity) getActivity()).selectTab(R.id.nav_parts))));
        page.addView(Ui.card(c, head));

        SolverSettings s = p.settings;
        LinearLayout form = Ui.vbox(c, 12);
        form.addView(Ui.title(c, "Solver settings"));
        form.addView(Ui.small(c, "Lengths in " + f.unit + ". Changing settings creates a new project revision."));
        form.addView(Ui.small(c, "Any outline: rectangles, triangles, trapezoids, circles, arches, L-shapes, polygons (Parts tab), and mitred bar ends. "
                + "Saw and glass cut shapes from rectangular blanks; CNC nests true outlines."));
        method = Ui.labeledSpinner(form, "Cutting method", METHOD_LABELS, Math.max(0, METHODS.indexOf(s.cuttingMethod)));
        kerf = Ui.field(form, "Kerf / blade width (" + f.unit + ")", f.num(s.kerf), Ui.NUMBER);
        scoring = Ui.field(form, "Glass scoring allowance (" + f.unit + ")", f.num(s.scoringAllowance), Ui.NUMBER);
        trim = Ui.field(form, "Edge trim per side (" + f.unit + ")", f.num(s.trim), Ui.NUMBER);
        minRem = Ui.field(form, "Minimum reusable remnant (" + f.unit + ")", f.num(s.minRemnant), Ui.NUMBER);
        guillotine = Ui.check(form, "Guillotine cuts only (edge-to-edge; always on for glass)", s.guillotine);
        rotation = Ui.check(form, "Allow 90° rotation of parts", s.allowRotation);
        preferRem = Ui.check(form, "Use remnants before new stock", s.preferRemnants);
        timeS = Ui.field(form, "Time limit (seconds)", Units.num(s.timeLimitMs / 1000.0), Ui.NUMBER);
        setupW = Ui.field(form, "Setup weight per pattern change", Units.num(s.setupWeight), Ui.NUMBER);
        wMat = Ui.field(form, "Balanced: material weight", Units.num(s.balancedMaterialWeight), Ui.NUMBER);
        wOps = Ui.field(form, "Balanced: operations weight", Units.num(s.balancedOperationsWeight), Ui.NUMBER);
        costCut = Ui.field(form, "Cost per cut (empty = unknown)", s.costPerCut == null ? "" : Units.num(s.costPerCut), Ui.NUMBER);
        method.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, android.view.View view, int position, long id) {
                String m = METHODS.get(position);
                boolean glass = SolverSettings.GLASS.equals(m), cnc = SolverSettings.CNC.equals(m);
                guillotine.setEnabled(!glass);
                if (glass) guillotine.setChecked(true);
                // contour cutting has no edge-to-edge restriction; the kerf is the tool width / spacing between outlines
                guillotine.setVisibility(cnc ? android.view.View.GONE : android.view.View.VISIBLE);
                setFieldLabel(kerf, (cnc ? "Tool width / spacing (" : "Kerf / blade width (") + fmt().unit + ")");
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });
        form.addView(Ui.buttonRow(c, Ui.outlined(c, "Save settings", v -> {
            try {
                saveSettings(true);
            } catch (RuntimeException e) {
                Ui.error(c, e);
            }
        }), Ui.outlined(c, "Make default for new projects", v -> {
            try {
                com.smartcut.data.AppSettings as = repo().getAppSettings();
                as.defaultSolver = readSettings(fmt());
                repo().saveAppSettings(as);
                Ui.toast(c, "New projects will start with these settings.");
            } catch (RuntimeException e) {
                Ui.error(c, e);
            }
        })));
        page.addView(Ui.card(c, form));

        issuesBox = Ui.vbox(c, 0);
        issuesBox.setTag(BaseFragment.STANDALONE);
        page.addView(issuesBox);

        LinearLayout run = Ui.vbox(c, 12);
        optimizeBtn = Ui.green(c, "OPTIMIZE", v -> startRun());
        optimizeBtn.setTextSize(18);
        optimizeBtn.setMinHeight(Ui.dp(c, 60));
        run.addView(optimizeBtn);
        progress = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);
        run.addView(progress);
        progressText = Ui.small(c, "");
        run.addView(progressText);
        cancelBtn = Ui.outlined(c, "Cancel (keep best plans so far)", v -> app().runner().cancel());
        run.addView(cancelBtn);
        page.addView(Ui.card(c, run));
        showRunning(app().runner().isRunning());
        ProgressInfo last = app().runner().lastProgress();
        if (app().runner().isRunning() && last != null) onProgress(last);
    }

    /** Changes the floating label of a field built by Ui.field. */
    private static void setFieldLabel(EditText e, String label) {
        android.view.ViewParent p = e.getParent();
        while (p != null && !(p instanceof com.google.android.material.textfield.TextInputLayout)) p = p.getParent();
        if (p != null) ((com.google.android.material.textfield.TextInputLayout) p).setHint(label);
        else e.setHint(label);
    }

    private SolverSettings readSettings(Fmt f) {
        SolverSettings s = project().settings.copy();
        s.cuttingMethod = METHODS.get(method.getSelectedItemPosition());
        s.kerf = f.toMm(Ui.req(kerf, "Kerf"));
        s.scoringAllowance = f.toMm(Ui.req(scoring, "Scoring allowance"));
        s.trim = f.toMm(Ui.req(trim, "Edge trim"));
        s.minRemnant = f.toMm(Ui.req(minRem, "Minimum remnant"));
        s.guillotine = guillotine.isChecked() || SolverSettings.GLASS.equals(s.cuttingMethod);
        s.allowRotation = rotation.isChecked();
        s.preferRemnants = preferRem.isChecked();
        s.timeLimitMs = Ui.req(timeS, "Time limit") * 1000;
        s.setupWeight = Ui.req(setupW, "Setup weight");
        s.balancedMaterialWeight = Ui.req(wMat, "Material weight");
        s.balancedOperationsWeight = Ui.req(wOps, "Operations weight");
        s.costPerCut = Ui.num(costCut, "Cost per cut");
        if (s.timeLimitMs > 600000) throw new com.smartcut.data.UserError("Time limit: at most 600 seconds.");
        if (s.setupWeight < 0 || s.balancedMaterialWeight < 0 || s.balancedOperationsWeight < 0)
            throw new com.smartcut.data.UserError("Weights must be zero or positive.");
        return s;
    }

    /** Saves the form when it differs from the stored settings (which bumps the project revision). */
    private void saveSettings(boolean announce) {
        ProjectRec p = project();
        SolverSettings s = readSettings(fmt());
        String now = CoreJson.settingsToJson(s).toString(), before = CoreJson.settingsToJson(p.settings).toString();
        if (!now.equals(before)) {
            repo().saveProjectSettings(p.id, s);
            if (announce) Ui.toast(getContext(), "Settings saved (new revision " + (p.revision + 1) + ").");
        } else if (announce) Ui.toast(getContext(), "No changes.");
        if (getActivity() instanceof MainActivity) ((MainActivity) getActivity()).updateSubtitle();
    }

    private void startRun() {
        Context c = getContext();
        try {
            saveSettings(false);
            ProjectRec p = project();
            Problem problem = repo().buildProblem(p.id);
            List<InputIssue> issues = Validate.validateProblem(problem);
            showIssues(issues);
            for (InputIssue i : issues)
                if (i.isError()) {
                    Ui.toast(c, "Fix the input errors shown above before optimizing.");
                    return;
                }
            if (app().runner().start(p.id, problem)) showRunning(true);
        } catch (RuntimeException e) {
            Ui.error(c, e);
        }
    }

    private void showIssues(List<InputIssue> issues) {
        issuesBox.removeAllViews();
        if (issues.isEmpty()) return;
        Context c = getContext();
        LinearLayout box = Ui.vbox(c, 12);
        box.addView(Ui.title(c, "Input check"));
        for (InputIssue i : issues)
            box.addView(Ui.colored(c, (i.isError() ? "✖ Error: " : "⚠ Warning: ") + i.message, i.isError() ? Ui.ERROR : Ui.WARN));
        issuesBox.addView(Ui.card(c, box));
    }

    private void showRunning(boolean running) {
        if (optimizeBtn == null) return;
        optimizeBtn.setEnabled(!running);
        cancelBtn.setVisibility(running ? android.view.View.VISIBLE : android.view.View.GONE);
        progress.setVisibility(running ? android.view.View.VISIBLE : android.view.View.GONE);
        if (!running) progressText.setText("");
    }

    @Override
    public void onProgress(ProgressInfo info) {
        if (progress == null) return;
        progress.setProgress((int) Math.round(info.fraction * 1000));
        progressText.setText(info.phase + " · " + info.candidates + " candidates"
                + (info.bestUtilization != null ? " · best utilization " + Fmt.pct(info.bestUtilization) : ""));
    }

    @Override
    public void onFinished(OptimizationRunner.Outcome out) {
        if (getContext() == null) return;
        showRunning(false);
        if (out.error != null) {
            Ui.message(getContext(), "Optimization failed", out.error);
            return;
        }
        if (out.result != null && out.result.hasErrors()) {
            showIssues(out.result.issues);
            return;
        }
        if (out.saved.isEmpty()) {
            Ui.message(getContext(), "No plan", out.result == null ? "No result." : Units.join(out.result.notes, "\n"));
            return;
        }
        app().setSelectedSolution(out.saved.get(0).id);
        Ui.toast(getContext(), out.saved.size() + " alternative(s) in " + (out.result.elapsedMs / 100) / 10.0 + " s"
                + (out.result.cancelled ? " (cancelled, best so far kept)" : ""));
        if (getActivity() instanceof MainActivity) ((MainActivity) getActivity()).selectTab(R.id.nav_results);
    }
}
