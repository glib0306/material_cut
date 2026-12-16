package com.smartcut.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.smartcut.core.PartDemand;
import com.smartcut.core.Pattern;
import com.smartcut.core.Plan;
import com.smartcut.core.PlanMetrics;
import com.smartcut.core.Shortage;
import com.smartcut.data.Records.EventRec;
import com.smartcut.data.Records.ProductionInput;
import com.smartcut.data.Records.ProductionResult;
import com.smartcut.data.Records.ProjectRec;
import com.smartcut.data.Records.SolutionRec;
import com.smartcut.report.Report;
import com.smartcut.report.ReportBuilder;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Results tab: up to three alternatives side by side, notes, tables, approval, production, export and print. */
public class ResultsFragment extends BaseFragment {
    private static final int REQ_SAVE = 41;
    private static File pendingFile;

    @Override
    protected void build(LinearLayout page) {
        final Context c = getContext();
        final ProjectRec p = project();
        if (p == null) {
            noProject(page);
            return;
        }
        List<SolutionRec> sols = repo().listSolutions(p.id, false);
        if (sols.isEmpty()) {
            page.addView(Ui.title(c, "No results for this project yet"));
            page.addView(Ui.text(c, "Run the optimizer on the Optimize tab."));
            page.addView(Ui.green(c, "Go to Optimize", v -> ((MainActivity) getActivity()).selectTab(R.id.nav_optimize)));
            return;
        }
        SolutionRec sel = null;
        String selId = app().selectedSolutionId();
        for (SolutionRec s : sols) if (s.id.equals(selId)) sel = s;
        if (sel == null) sel = sols.get(0);
        final SolutionRec selected = sel;

        page.addView(Ui.title(c, "Optimization results"));
        for (int i = 0; i < sols.size(); i++) page.addView(altCard(sols.get(i), i, sols.get(i).id.equals(selected.id)));
        page.addView(utilizationPanel(selected));
        page.addView(layoutCard(selected));
        if (!selected.notes.isEmpty()) {
            LinearLayout notes = Ui.vbox(c, 16);
            for (String n : selected.notes) notes.addView(Ui.text(c, "• " + n));
            page.addView(Ui.titledCard(c, "Notes", notes));
        }
        page.addView(summaryCard(selected));
        page.addView(actions(selected));
        Report r = ReportBuilder.build(p, selected, "");
        for (Report.Table t : r.tables) {
            if ("Placements".equals(t.sheetName)) continue; // shown graphically in the viewer
            List<List<String>> rows = new ArrayList<>();
            for (List<Object> x : t.rows) {
                List<String> cells = new ArrayList<>();
                for (Object o : x) cells.add(com.smartcut.report.DocxWriter.fmtCell(o));
                rows.add(cells);
            }
            page.addView(Ui.titledCard(c, t.title + " (mm)", Ui.table(c, t.headers, rows)));
        }
        List<EventRec> events = repo().listEvents(p.id);
        if (!events.isEmpty()) {
            List<List<String>> rows = new ArrayList<>();
            for (EventRec e : events)
                rows.add(java.util.Arrays.asList(e.createdAt.replace('T', ' ').substring(0, 16), e.action, e.quantity == null ? "" : String.valueOf(e.quantity)));
            page.addView(Ui.titledCard(c, "Production history", Ui.table(c, java.util.Arrays.asList("When (UTC)", "Action", "Qty"), rows)));
        }
    }

    private static boolean all1d(SolutionRec s) {
        for (Plan p : s.plans) if (!"1d".equals(p.kind)) return false;
        return true;
    }

    /** Desktop "Option A / Minimum stock & waste / 84%" selector card. */
    private View altCard(final SolutionRec s, int index, boolean selected) {
        Context c = getContext();
        PlanMetrics m = s.metrics;
        LinearLayout row = Ui.hbox(c);
        row.setPadding(Ui.dp(c, 14), Ui.dp(c, 12), Ui.dp(c, 14), Ui.dp(c, 12));
        android.widget.TextView radio = new android.widget.TextView(c);
        radio.setText(selected ? "✓" : "");
        radio.setTextColor(0xFFFFFFFF);
        radio.setTextSize(13);
        radio.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        radio.setGravity(android.view.Gravity.CENTER);
        radio.setBackground(selected ? oval(c, Ui.PRIMARY, Ui.PRIMARY) : oval(c, 0xFFFFFFFF, 0xFF94A3B8));
        row.addView(radio, new LinearLayout.LayoutParams(Ui.dp(c, 24), Ui.dp(c, 24)));
        LinearLayout text = Ui.vbox(c, 0);
        text.setPadding(Ui.dp(c, 12), 0, Ui.dp(c, 8), 0);
        android.widget.TextView opt = Ui.text(c, "Option " + (char) ('A' + index));
        opt.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        opt.setTextSize(16);
        text.addView(opt);
        text.addView(Ui.small(c, s.label));
        LinearLayout badges = Ui.hbox(c);
        badges.setPadding(0, Ui.dp(c, 4), 0, 0);
        badges.addView(s.isComplete() ? Ui.badge(c, "complete", 0xFFDCFCE7, Ui.GREEN_700) : Ui.badge(c, "INCOMPLETE", 0xFFFEE2E2, Ui.ERROR));
        if (!"candidate".equals(s.approval)) {
            android.widget.TextView b = Ui.badge(c, s.approval.toUpperCase(java.util.Locale.US), "produced".equals(s.approval) ? 0xFFEDE9FE : Ui.BLUE_100,
                    "produced".equals(s.approval) ? 0xFF6D28D9 : Ui.PRIMARY);
            badges.addView(b, spaced(c));
        }
        if (s.manualEdit) badges.addView(Ui.badge(c, "manual", 0xFFFEF3C7, Ui.WARN), spaced(c));
        if (!s.current && !"produced".equals(s.approval)) badges.addView(Ui.badge(c, "outdated", 0xFFFEF3C7, Ui.WARN), spaced(c));
        text.addView(badges);
        row.addView(text, Ui.weight(1));
        // Desktop shows one utilization per material ("84% / 95%"); the overall figure is undefined for mixed kinds.
        StringBuilder u = new StringBuilder();
        for (double v : perMaterial(s).values()) u.append(u.length() > 0 ? " / " : "").append(Math.round(v)).append('%');
        android.widget.TextView util = Ui.text(c, u.length() > 0 ? u.toString() : Fmt.pct(m.utilization));
        util.setTextSize(17);
        util.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        util.setTextColor(Ui.NAVY_800);
        row.addView(util);
        MaterialCardView card = (MaterialCardView) Ui.card(c, row);
        card.setStrokeWidth(Ui.dp(c, 3));
        card.setStrokeColor(selected ? 0xFF7CC0FF : 0xFFFFFFFF);
        if (selected) card.setCardBackgroundColor(Ui.BLUE_50);
        card.setOnClickListener(v -> {
            app().setSelectedSolution(s.id);
            refresh();
        });
        return card;
    }

    private static LinearLayout.LayoutParams spaced(Context c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(Ui.dp(c, 6), 0, 0, 0);
        return lp;
    }

    private static android.graphics.drawable.GradientDrawable oval(Context c, int fill, int stroke) {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        d.setColor(fill);
        d.setStroke(Ui.dp(c, 2), stroke);
        return d;
    }

    /** Green "Material utilization" panel of the desktop sidebar. */
    private View utilizationPanel(SolutionRec s) {
        Context c = getContext();
        LinearLayout box = Ui.vbox(c, 16);
        android.widget.TextView t = Ui.text(c, "Material utilization");
        t.setTextColor(0xFFFFFFFF);
        t.setTextSize(16);
        box.addView(t);
        Map<String, Double> byMat = perMaterial(s);
        for (Map.Entry<String, Double> e : byMat.entrySet())
            box.addView(whiteRow(c, ReportBuilder.materialName(s, e.getKey()), Fmt.pct(e.getValue())));
        box.addView(whiteRow(c, "Stock pieces used", String.valueOf(s.metrics.stockPiecesUsed)));
        box.addView(whiteRow(c, "Waste", byMat.size() > 1 ? "per material" : Fmt.pct(s.metrics.wastePercent)));
        MaterialCardView card = (MaterialCardView) Ui.card(c, box);
        card.setCardBackgroundColor(0xFF15803D);
        return card;
    }

    private static String materialNames(SolutionRec s, java.util.Collection<String> ids) {
        StringBuilder b = new StringBuilder();
        for (String id : ids) b.append(b.length() > 0 ? ", " : "").append(ReportBuilder.materialName(s, id));
        return b.toString();
    }

    /** Utilization per material (finished / consumed), in plan order. */
    private static Map<String, Double> perMaterial(SolutionRec s) {
        Map<String, double[]> acc = new LinkedHashMap<>();
        for (Plan p : s.plans) {
            double[] a = acc.get(p.materialId);
            if (a == null) acc.put(p.materialId, a = new double[2]);
            a[0] += p.metrics.finished;
            a[1] += p.metrics.consumed;
        }
        Map<String, Double> out = new LinkedHashMap<>();
        for (Map.Entry<String, double[]> e : acc.entrySet()) out.put(e.getKey(), e.getValue()[1] > 0 ? e.getValue()[0] / e.getValue()[1] * 100 : 0);
        return out;
    }

    private static View whiteRow(Context c, String label, String value) {
        LinearLayout r = Ui.statRow(c, label, value, 0xFFFFFFFF);
        ((android.widget.TextView) r.getChildAt(0)).setTextColor(0xEEFFFFFF);
        LinearLayout wrap = Ui.vbox(c, 0);
        View line = new View(c);
        line.setBackgroundColor(0x33FFFFFF);
        wrap.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 1)));
        wrap.addView(r);
        return wrap;
    }

    /** "Cutting layout" card: preview of the most repeated pattern in part colours; tap or button opens the viewer. */
    private View layoutCard(final SolutionRec s) {
        final Context c = getContext();
        LinearLayout box = Ui.vbox(c, 14);
        Pattern first = null;
        Plan owner = null;
        int total = 0;
        for (Plan p : s.plans) {
            total += p.patterns.size();
            if (first == null && !p.patterns.isEmpty()) {
                first = p.patterns.get(0);
                owner = p;
            }
        }
        if (first != null) {
            boolean is1d = "1d".equals(owner.kind);
            box.addView(Ui.small(c, ReportBuilder.materialName(s, owner.materialId) + " · " + ReportBuilder.stockLabel(s, first.stockId)
                    + " · cut this pattern on " + first.repeat + (is1d ? " bar(s)" : " sheet(s)") + " · pattern 1 of " + total));
            CuttingView preview = new CuttingView(c);
            preview.setInteractive(false);
            preview.setColors(Exporter.partColors(s));
            preview.setPattern(first, is1d, s.settings.trim, Exporter.partCodes(c, s));
            preview.setParts(Exporter.partMap(s), Exporter.profileHeight(s, owner.materialId));
            int h = is1d ? 110 : 240;
            if (!is1d && first.stockLength > 0) h = (int) Math.max(140, Math.min(300, 300 * first.stockWidth / first.stockLength + 8));
            box.addView(preview, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, h)));
            preview.setOnClickListener(v -> openViewer(s));
        }
        box.addView(Ui.buttonRow(c, Ui.button(c, "All layouts", v -> openViewer(s)), Ui.outlined(c, "Edit layout", v -> openViewer(s))));
        return Ui.titledCard(c, "Cutting layout – " + s.label, box);
    }

    private void openViewer(SolutionRec s) {
        startActivity(new Intent(getActivity(), ViewerActivity.class).putExtra(ViewerActivity.EXTRA_SOLUTION, s.id));
    }

    /** Desktop "Overall summary" side panel. */
    private View summaryCard(SolutionRec s) {
        Context c = getContext();
        PlanMetrics m = s.metrics;
        boolean d1 = all1d(s);
        LinearLayout box = Ui.vbox(c, 16);
        box.setPadding(Ui.dp(c, 16), Ui.dp(c, 6), Ui.dp(c, 16), Ui.dp(c, 10));
        box.addView(Ui.statRow(c, "Stock pieces required", String.valueOf(m.stockPiecesUsed), Ui.INK));
        box.addView(Ui.statRow(c, "Total parts", m.partsProduced + " / " + m.partsRequired, m.partsProduced >= m.partsRequired ? Ui.INK : Ui.ERROR));
        if (Double.isNaN(m.utilization)) {
            // Mixed bar and sheet materials: no single total exists, so show one value per material (as desktop).
            StringBuilder util = new StringBuilder(), rem = new StringBuilder(), waste = new StringBuilder();
            Map<String, double[]> acc = new LinkedHashMap<>();
            Map<String, Boolean> kind1d = new LinkedHashMap<>();
            for (Plan p : s.plans) {
                double[] a = acc.get(p.materialId);
                if (a == null) acc.put(p.materialId, a = new double[3]);
                a[0] += p.metrics.finished;
                a[1] += p.metrics.consumed;
                a[2] += p.metrics.reusableRemnant;
                kind1d.put(p.materialId, "1d".equals(p.kind));
            }
            for (Map.Entry<String, double[]> e : acc.entrySet()) {
                double[] a = e.getValue();
                String sep = util.length() > 0 ? " / " : "";
                util.append(sep).append(Fmt.pct(a[1] > 0 ? a[0] / a[1] * 100 : 0));
                waste.append(sep).append(Fmt.pct(a[1] > 0 ? (a[1] - a[0] - a[2]) / a[1] * 100 : 0));
                rem.append(sep).append(kind1d.get(e.getKey()) ? Fmt.current().len(a[2]) : Fmt.area(a[2]));
            }
            box.addView(Ui.statRow(c, "Utilization", util.toString(), Ui.GREEN_700));
            box.addView(Ui.statRow(c, "Reusable remnant", rem.toString(), Ui.INK));
            box.addView(Ui.statRow(c, "Waste (scrap + kerf/trim)", waste.toString(), Ui.INK));
            box.addView(Ui.small(c, "Values per material, in this order: " + materialNames(s, acc.keySet()) + "."));
        } else {
            box.addView(Ui.statRow(c, "Utilization", Fmt.pct(m.utilization), Ui.GREEN_700));
            box.addView(Ui.statRow(c, "Reusable remnant", d1 ? Fmt.current().len(m.reusableRemnant) : Fmt.area(m.reusableRemnant), Ui.INK));
            box.addView(Ui.statRow(c, "Waste (scrap + kerf/trim)", Fmt.pct(m.wastePercent), Ui.INK));
        }
        box.addView(Ui.statRow(c, "Cuts", (m.cutCountEstimated ? "≈ " : "") + m.cutCount, Ui.INK));
        box.addView(Ui.statRow(c, "Distinct patterns", String.valueOf(m.distinctPatterns), Ui.INK));
        box.addView(Ui.statRow(c, "Estimated cost", m.totalCost == null ? "unknown" : ReportBuilder.money(m.totalCost, m.currency), Ui.INK));
        if (m.costNote != null && !m.costNote.isEmpty()) box.addView(Ui.small(c, m.costNote));
        for (Plan p : s.plans)
            for (Shortage sh : p.shortages) box.addView(Ui.colored(c, "Missing " + sh.missing + " × " + sh.name, Ui.ERROR));
        return Ui.titledCard(c, "Overall summary", box);
    }

    private View actions(final SolutionRec s) {
        final Activity a = getActivity();
        LinearLayout box = Ui.vbox(a, 16);
        box.addView(Ui.small(a, "Input revision " + s.inputRevision + " · " + s.solverVersion + " · created " + s.createdAt.replace('T', ' ').substring(0, 16) + " UTC"));
        if ("approved".equals(s.approval)) {
            box.addView(Ui.buttonRow(a, Ui.green(a, "Confirm production", v -> confirmProduction(s)),
                    Ui.outlined(a, "Withdraw approval", v -> run(() -> repo().unapproveSolution(s.id)))));
        } else if ("candidate".equals(s.approval)) {
            MaterialButton approve = Ui.button(a, "✓ Approve plan", v -> run(() -> {
                repo().approveSolution(s.id);
                Ui.toast(a, "Approved. Confirm production after cutting.");
            }));
            box.addView(approve);
            if (!s.isComplete()) box.addView(Ui.small(a, "Incomplete plans cannot be approved as complete."));
            if (!s.current) box.addView(Ui.colored(a, "Needs re-optimization: parts or settings changed after this plan was made.", Ui.WARN));
        } else if ("produced".equals(s.approval)) {
            box.addView(Ui.colored(a, "Production confirmed " + (s.producedAt == null ? "" : s.producedAt.substring(0, 10)) + ". Stock was deducted once.", Ui.PRIMARY));
        }
        boolean licensed = LicenseManager.allowed(a, "export");
        MaterialButton xlsx = Ui.outlined(a, "Export XLSX", v -> export(s, "xlsx", Exporter.MIME_XLSX));
        MaterialButton docx = Ui.outlined(a, "Export DOCX", v -> export(s, "docx", Exporter.MIME_DOCX));
        MaterialButton print = Ui.outlined(a, "Print", v -> {
            try {
                Exporter.print(a, s);
            } catch (RuntimeException e) {
                Ui.error(a, e);
            }
        });
        xlsx.setEnabled(licensed);
        docx.setEnabled(licensed);
        print.setEnabled(LicenseManager.allowed(a, "print"));
        box.addView(Ui.buttonRow(a, xlsx, docx, print));
        if (!licensed) box.addView(Ui.small(a, "Export and printing need a license (Settings → License). Everything else works without one."));
        return Ui.titledCard(a, "Approve, export & print", box);
    }

    private void run(Runnable r) {
        try {
            r.run();
            refresh();
        } catch (RuntimeException e) {
            Ui.error(getActivity(), e);
        }
    }

    private void confirmProduction(final SolutionRec s) {
        final Activity a = getActivity();
        LinearLayout form = Ui.vbox(a, 16);
        form.addView(Ui.text(a, "This deducts the stock and remnants used by the plan and adds the new reusable remnants, in one step. It can be done only once."));
        final EditText note = Ui.field(form, "Note (optional)", "", Ui.TEXT);
        form.addView(Ui.small(a, "Optional: extra damaged stock pieces"));
        final Map<String, EditText> damaged = new LinkedHashMap<>();
        for (Plan p : s.plans)
            for (Pattern pt : p.patterns)
                if (!damaged.containsKey(pt.stockId)) damaged.put(pt.stockId, Ui.field(form, "Damaged: " + ReportBuilder.stockLabel(s, pt.stockId), "", Ui.INTEGER));
        form.addView(Ui.small(a, "Optional: rejected parts (recorded for tracking)"));
        final Map<String, EditText> rejected = new LinkedHashMap<>();
        for (PartDemand pd : s.inputSnapshot.parts) rejected.put(pd.id, Ui.field(form, "Rejected: " + pd.name, "", Ui.INTEGER));
        Ui.form(a, "Confirm production", form, "Confirm", () -> {
            ProductionInput in = new ProductionInput();
            in.note = Ui.str(note);
            for (Map.Entry<String, EditText> e : damaged.entrySet()) {
                Double d = Ui.num(e.getValue(), "Damaged stock");
                if (d != null) in.damagedStock.put(e.getKey(), (int) Math.floor(d));
            }
            for (Map.Entry<String, EditText> e : rejected.entrySet()) {
                Double d = Ui.num(e.getValue(), "Rejected parts");
                if (d != null) in.rejectedParts.put(e.getKey(), (int) Math.floor(d));
            }
            ProductionResult res = repo().confirmProduction(s.id, in);
            Ui.message(a, "Production confirmed", "Stock updated. " + res.newRemnants + " reusable remnant piece(s) added to the remnant inventory.");
            refresh();
            return true;
        });
    }

    private void export(final SolutionRec s, final String ext, final String mime) {
        final Activity a = getActivity();
        if (!LicenseManager.allowed(a, "export")) {
            Ui.message(a, "License required", "Export needs an activated license (Settings → License).");
            return;
        }
        Ui.toast(a, "Preparing " + ext.toUpperCase() + "…");
        app().bg(() -> {
            try {
                final File f = Exporter.writeFile(a, s, ext);
                app().ui(() -> new androidx.appcompat.app.AlertDialog.Builder(a).setTitle(f.getName())
                        .setMessage("Report ready (" + (f.length() / 1024 + 1) + " KB). Save it to a folder of your choice or share it.")
                        .setPositiveButton("Save as…", (d, w) -> {
                            pendingFile = f;
                            startActivityForResult(Exporter.createDocumentIntent(f.getName(), mime), REQ_SAVE);
                        })
                        .setNeutralButton("Share", (d, w) -> Exporter.share(a, f, mime))
                        .setNegativeButton("Close", null).show());
            } catch (final Exception e) {
                app().ui(() -> Ui.error(a, e));
            }
        });
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_SAVE || resultCode != Activity.RESULT_OK || data == null || pendingFile == null) return;
        Uri uri = data.getData();
        try {
            Exporter.copyToUri(getActivity(), pendingFile, uri);
            Ui.toast(getActivity(), "Saved " + pendingFile.getName());
        } catch (Exception e) {
            Ui.error(getActivity(), e);
        }
    }
}
