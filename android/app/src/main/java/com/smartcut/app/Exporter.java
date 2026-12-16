package com.smartcut.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.core.content.FileProvider;

import com.smartcut.core.PartDemand;
import com.smartcut.core.Pattern;
import com.smartcut.core.Plan;
import com.smartcut.data.Records.PartRec;
import com.smartcut.data.Records.ProjectRec;
import com.smartcut.data.Records.SolutionRec;
import com.smartcut.report.DocxWriter;
import com.smartcut.report.HtmlReport;
import com.smartcut.report.Report;
import com.smartcut.report.ReportBuilder;
import com.smartcut.report.XlsxWriter;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Builds reports for an alternative and writes XLSX / DOCX files, shares them and prints via PrintManager. */
public final class Exporter {
    public static final String MIME_XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    public static final String MIME_DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String AUTHORITY = "com.smartcut.app.fileprovider";

    private Exporter() {}

    /** Part id -> part code (current parts first, else the snapshot name, which starts with the code). */
    public static Map<String, String> partCodes(Context c, SolutionRec sol) {
        Map<String, String> m = new HashMap<>();
        for (PartDemand p : sol.inputSnapshot.parts) m.put(p.id, p.name);
        try {
            for (PartRec p : SmartCutApp.of(c).repo().listParts(sol.projectId)) m.put(p.id, p.code);
        } catch (RuntimeException ignored) {
        }
        return m;
    }

    /** Part colours in the order of the solution's part list (same as desktop). */
    public static Map<String, Integer> partColors(SolutionRec sol) {
        List<String> ids = new ArrayList<>();
        for (PartDemand p : sol.inputSnapshot.parts) ids.add(p.id);
        return PatternRenderer.colorsFor(ids);
    }

    /** Parts of the solution's input by id (outlines for the diagrams). */
    public static Map<String, PartDemand> partMap(SolutionRec sol) {
        Map<String, PartDemand> m = new HashMap<>();
        if (sol.inputSnapshot != null) for (PartDemand p : sol.inputSnapshot.parts) m.put(p.id, p);
        return m;
    }

    /** Profile height of a plan's material (1D mitres), or null. */
    public static Double profileHeight(SolutionRec sol, String materialId) {
        com.smartcut.core.Material m = sol.inputSnapshot == null ? null : sol.inputSnapshot.material(materialId);
        return m == null ? null : m.profileHeight;
    }

    public static Report buildReport(Context c, SolutionRec sol, boolean withImages) {
        ProjectRec project = SmartCutApp.of(c).repo().getProject(sol.projectId);
        String now = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date());
        Report r = ReportBuilder.build(project, sol, now, SmartCutApp.of(c).settings().companyName);
        if (withImages) {
            Map<String, String> codes = partCodes(c, sol);
            Map<String, Integer> colors = partColors(sol);
            int total = 0;
            for (Plan p : sol.plans) total += p.patterns.size();
            int n = 0;
            for (Plan p : sol.plans)
                for (Pattern pt : p.patterns) {
                    n++;
                    Object[] png = PatternRenderer.renderPng(pt, "1d".equals(p.kind), sol.settings.trim, codes, colors, partMap(sol),
                            profileHeight(sol, p.materialId), 1400);
                    String caption = "Pattern " + n + " of " + total + " – ×" + pt.repeat + " · " + ReportBuilder.materialName(sol, p.materialId)
                            + " · stock " + ReportBuilder.stockLabel(sol, pt.stockId) + " · cuts " + (pt.cutCountEstimated ? "≈" : "") + pt.cutCount;
                    r.images.add(new Report.Image(caption, (byte[]) png[0], (Integer) png[1], (Integer) png[2]));
                }
        }
        return r;
    }

    public static String fileName(Context c, SolutionRec sol, String ext) {
        ProjectRec p = SmartCutApp.of(c).repo().getProject(sol.projectId);
        return (p.code + "_" + sol.objective + "_rev" + sol.inputRevision).replaceAll("[^A-Za-z0-9_.-]", "_") + "." + ext;
    }

    /** Writes the report into cache/exports and returns the file (run on a background thread). */
    public static File writeFile(Context c, SolutionRec sol, String ext) throws IOException {
        File dir = new File(c.getCacheDir(), "exports");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create " + dir);
        File f = new File(dir, fileName(c, sol, ext));
        try (OutputStream os = new FileOutputStream(f)) {
            if ("xlsx".equals(ext)) XlsxWriter.write(os, XlsxWriter.sheetsFor(buildReport(c, sol, false)));
            else DocxWriter.write(os, buildReport(c, sol, true));
        }
        return f;
    }

    public static Intent createDocumentIntent(String name, String mime) {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(mime);
        i.putExtra(Intent.EXTRA_TITLE, name);
        return i;
    }

    public static void copyToUri(Context c, File f, Uri uri) throws IOException {
        try (InputStream in = new FileInputStream(f); OutputStream out = c.getContentResolver().openOutputStream(uri, "w")) {
            if (out == null) throw new IOException("Cannot open the chosen location.");
            copy(in, out);
        }
    }

    public static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    public static void share(Activity a, File f, String mime) {
        Uri uri = FileProvider.getUriForFile(a, AUTHORITY, f);
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType(mime);
        i.putExtra(Intent.EXTRA_STREAM, uri);
        i.setClipData(ClipData.newRawUri(f.getName(), uri));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        a.startActivity(Intent.createChooser(i, "Share " + f.getName()));
    }

    public static Uri cacheUri(Context c, File f) {
        return FileProvider.getUriForFile(c, AUTHORITY, f);
    }

    /** Prints the HTML report (with inline diagrams) through the Android print framework. */
    public static void print(final Activity a, SolutionRec sol) {
        final String html = HtmlReport.render(buildReport(a, sol, true));
        final String job = fileName(a, sol, "pdf").replace(".pdf", "");
        final WebView wv = new WebView(a);
        wv.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                PrintManager pm = (PrintManager) a.getSystemService(Context.PRINT_SERVICE);
                PrintDocumentAdapter adapter = view.createPrintDocumentAdapter(job);
                pm.print(job, adapter, new PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).build());
            }
        });
        wv.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null);
        printHolder = wv; // keep a reference until printing starts
    }

    @SuppressWarnings("unused")
    private static WebView printHolder;
}
