package com.smartcut.app;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Menu;
import android.view.MenuItem;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.smartcut.data.Json;
import com.smartcut.data.ProjectTransfer;
import com.smartcut.data.Records.ProjectRec;
import com.smartcut.data.Repository;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** Project list: open, create, edit, duplicate, archive/reopen, delete, export and import (.smartcut.json). */
public class ProjectsActivity extends AppCompatActivity {
    private static final int REQ_EXPORT = 61, REQ_IMPORT = 62;
    private ListAdapter<ProjectRec> adapter;
    private String search = "";
    private CheckBox archived;
    private String exportId;

    private Repository repo() {
        return SmartCutApp.of(this).repo();
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.vbox(this, 0);
        root.addView(Ui.backHeader(this, "Projects"));
        LinearLayout controls = Ui.vbox(this, 14);
        controls.addView(Ui.button(this, "+ New project", v -> edit(null)));
        EditText s = Ui.field(controls, "Search name, code or customer", "", Ui.TEXT);
        s.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence x, int a, int b2, int c) {
            }

            @Override
            public void onTextChanged(CharSequence x, int a, int b2, int c) {
            }

            @Override
            public void afterTextChanged(Editable e) {
                search = e.toString().trim();
                reload();
            }
        });
        archived = Ui.check(controls, "Show archived projects", false);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMargins(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
        root.addView(Ui.card(this, controls), clp);
        archived.setOnCheckedChangeListener((v, on) -> reload());
        RecyclerView rv = new RecyclerView(this);
        rv.setLayoutManager(new LinearLayoutManager(this));
        final String current = SmartCutApp.of(this).currentProjectId();
        adapter = new ListAdapter<>((parent, p, pos) -> {
            LinearLayout row = Ui.vbox(this, 14);
            LinearLayout head = Ui.hbox(this);
            android.widget.TextView code = Ui.text(this, p.code);
            code.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            code.setTextColor(Ui.NAVY_800);
            head.addView(code);
            android.widget.TextView nm = Ui.text(this, "  " + p.name);
            nm.setSingleLine(true);
            nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
            head.addView(nm, Ui.weight(1));
            String st = p.status == null ? "draft" : p.status;
            head.addView(Ui.badge(this, (p.id.equals(current) ? "OPEN · " : "") + st.toUpperCase(java.util.Locale.US),
                    "approved".equals(st) ? 0xFFDCFCE7 : "produced".equals(st) ? 0xFFEDE9FE : Ui.BLUE_100,
                    "approved".equals(st) ? Ui.GREEN_700 : "produced".equals(st) ? 0xFF6D28D9 : Ui.PRIMARY));
            row.addView(head);
            row.addView(Ui.small(this, p.status + " · rev " + p.revision + " · " + p.partCount + " part types / " + p.pieceCount + " pieces · "
                    + p.solutionCount + " plan(s)" + (p.customer != null ? " · " + p.customer : "") + "\nUpdated " + p.updatedAt.replace('T', ' ').substring(0, 16) + " UTC"));
            LinearLayout btns = Ui.buttonRow(this, Ui.button(this, "Open", v -> open(p)), Ui.outlined(this, "More…", v -> more(p)));
            row.addView(btns);
            return Ui.card(this, row);
        });
        rv.setAdapter(adapter);
        rv.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), Ui.dp(this, 12));
        rv.setClipToPadding(false);
        root.addView(rv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        reload();
    }

    private void reload() {
        adapter.set(repo().listProjects(search, archived != null && archived.isChecked()));
    }

    private void open(ProjectRec p) {
        SmartCutApp.of(this).setCurrentProject(p.id);
        SmartCutApp.of(this).setSelectedSolution(null);
        finish();
    }

    private void more(final ProjectRec p) {
        final List<String> labels = new ArrayList<>();
        labels.add("Edit name / customer / note");
        labels.add("Duplicate");
        labels.add("archived".equals(p.status) ? "Reopen" : "Archive");
        labels.add("Export (.smartcut.json)");
        labels.add("Delete");
        new AlertDialog.Builder(this).setTitle(p.code + " " + p.name).setItems(labels.toArray(new String[0]), (d, which) -> {
            try {
                switch (which) {
                    case 0: edit(p); break;
                    case 1: {
                        ProjectRec n = repo().duplicateProject(p.id);
                        Ui.toast(this, "Created " + n.code);
                        reload();
                        break;
                    }
                    case 2:
                        repo().setProjectStatus(p.id, "archived".equals(p.status) ? "draft" : "archived");
                        reload();
                        break;
                    case 3:
                        exportId = p.id;
                        startActivityForResult(Exporter.createDocumentIntent(p.code + ".smartcut.json", "application/json"), REQ_EXPORT);
                        break;
                    default:
                        Ui.confirm(this, "Delete project", "Delete " + p.code + " with its parts and plans? This cannot be undone.", "Delete", () -> {
                            try {
                                repo().deleteProject(p.id);
                                if (p.id.equals(SmartCutApp.of(this).currentProjectId())) SmartCutApp.of(this).setCurrentProject(null);
                                reload();
                            } catch (RuntimeException e) {
                                Ui.error(this, e);
                            }
                        });
                }
            } catch (RuntimeException e) {
                Ui.error(this, e);
            }
        }).show();
    }

    private void edit(final ProjectRec p) {
        LinearLayout form = Ui.vbox(this, 16);
        final EditText name = Ui.field(form, "Project name", p == null ? "" : p.name, Ui.TEXT);
        final EditText customer = Ui.field(form, "Customer (optional)", p == null ? "" : p.customer, Ui.TEXT);
        final EditText note = Ui.field(form, "Note (optional)", p == null ? "" : p.note, Ui.TEXT);
        if (p != null) form.addView(Ui.small(this, p.code + " · created " + p.createdAt.substring(0, 10) + " · revision " + p.revision));
        Ui.form(this, p == null ? "New project" : "Edit project", form, "Save", () -> {
            if (p == null) {
                ProjectRec n = repo().createProject(Ui.str(name), Ui.str(customer), Ui.str(note), null);
                SmartCutApp.of(this).setCurrentProject(n.id);
                Ui.toast(this, "Created " + n.code + ". Add parts next.");
            } else repo().updateProject(p.id, Ui.str(name), Ui.str(customer), Ui.str(note));
            reload();
            return true;
        });
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, 1, 0, "Import project").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == 1) {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_IMPORT);
            return true;
        }
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        try {
            if (requestCode == REQ_EXPORT && exportId != null) {
                String json = new ProjectTransfer(repo()).exportProject(exportId, "SmartCut Android 1.0.0").toString(2);
                try (OutputStream os = getContentResolver().openOutputStream(uri, "w")) {
                    if (os == null) throw new java.io.IOException("Cannot open the chosen location.");
                    os.write(json.getBytes("UTF-8"));
                }
                Ui.toast(this, "Project exported.");
            } else if (requestCode == REQ_IMPORT) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new java.io.IOException("Cannot read the file.");
                    Exporter.copy(in, bo);
                }
                final String text = new String(bo.toByteArray(), "UTF-8");
                new AlertDialog.Builder(this).setTitle("Import project")
                        .setMessage("Also add the file's stock records to this device's inventory? Inventory counts normally belong to each device.")
                        .setPositiveButton("Import with stock", (d, w) -> doImport(text, true))
                        .setNegativeButton("Project only", (d, w) -> doImport(text, false)).show();
            }
        } catch (Exception e) {
            Ui.error(this, e);
        }
    }

    private void doImport(String text, boolean mergeStock) {
        try {
            ProjectRec p = new ProjectTransfer(repo()).importProject(Json.obj(text), mergeStock);
            Ui.message(this, "Imported", "Imported as " + p.code + " – " + p.name + ". Plans from the file are kept as candidates; approve again before production.");
            reload();
        } catch (RuntimeException e) {
            Ui.error(this, e);
        }
    }
}
