package com.smartcut.app;

import android.app.Activity;
import android.content.Context;
import android.text.InputType;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;

import androidx.recyclerview.widget.RecyclerView;

import com.smartcut.data.Records.MaterialRec;
import com.smartcut.data.Records.PartRec;
import com.smartcut.data.Records.ProjectRec;
import com.smartcut.data.UserError;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Parts of the current project: list, edit dialog and CSV bulk entry. Every change bumps the project revision. */
public class PartsFragment extends BaseFragment {

    @Override
    protected void build(LinearLayout page) {
        final Context c = getContext();
        final ProjectRec p = project();
        if (p == null) {
            noProject(page);
            return;
        }
        final Fmt f = fmt();
        final Map<String, MaterialRec> mats = new HashMap<>();
        for (MaterialRec m : repo().listMaterials()) mats.put(m.id, m);
        List<PartRec> parts = repo().listParts(p.id);
        int pieces = 0;
        for (PartRec x : parts) pieces += x.quantity;
        page.addView(Ui.title(c, "Parts · " + p.code));
        page.addView(Ui.small(c, parts.size() + " part types, " + pieces + " pieces · revision " + p.revision + " · lengths in " + f.unit));
        page.addView(Ui.buttonRow(c, Ui.button(c, "+ Add part", v -> editPart(null)), Ui.outlined(c, "Paste CSV", v -> bulk())));
        if (mats.isEmpty()) page.addView(Ui.colored(c, "Add a material (Materials tab) before adding parts.", Ui.WARN));
        RecyclerView rv = new FullList(c);
        ListAdapter<PartRec> a = new ListAdapter<>((parent, x, pos) -> {
            LinearLayout row = Ui.vbox(c, 12);
            MaterialRec m = mats.get(x.materialId);
            row.addView(Ui.text(c, x.code + (x.name.equals(x.code) ? "" : " · " + x.name) + "   × " + x.quantity));
            row.addView(Ui.small(c, f.dims(x.length, "2d".equals(x.kind) ? x.width : null) + " · " + (m == null ? "?" : m.name)
                    + ("fixed".equals(x.rotation) ? " · no rotation" : "") + (x.followGrain ? " · follows grain" : "")));
            if (!com.smartcut.core.Shapes.isRectShape(x.shape))
                row.addView(Ui.small(c, com.smartcut.core.Shapes.describeShape(x.shape, x.length, x.width)));
            View card = Ui.card(c, row);
            card.setOnClickListener(v -> editPart(x));
            return card;
        });
        rv.setAdapter(a);
        a.set(parts);
        page.addView(rv);
    }

    private List<MaterialRec> materials() {
        List<MaterialRec> mats = repo().listMaterials();
        if (mats.isEmpty()) throw new UserError("Add a material (Materials tab) before adding parts.");
        return mats;
    }

    private void editPart(final PartRec x) {
        final Activity a = getActivity();
        final Fmt f = fmt();
        final List<MaterialRec> mats;
        try {
            mats = materials();
        } catch (UserError e) {
            Ui.error(a, e);
            return;
        }
        List<String> names = new ArrayList<>();
        int sel = 0;
        for (int i = 0; i < mats.size(); i++) {
            names.add(mats.get(i).describe());
            if (x != null && mats.get(i).id.equals(x.materialId)) sel = i;
        }
        LinearLayout form = Ui.vbox(a, 16);
        final EditText code = Ui.field(form, "Part ID / code", x == null ? "" : x.code, InputType.TYPE_CLASS_TEXT);
        final EditText name = Ui.field(form, "Name", x == null ? "" : x.name, Ui.TEXT);
        final Spinner mat = Ui.labeledSpinner(form, "Material", names, sel);
        final EditText len = Ui.field(form, "Length (" + f.unit + ")", x == null ? "" : f.num(x.length), Ui.NUMBER);
        final EditText wid = Ui.field(form, "Width (" + f.unit + ", sheets only)", x == null || x.width == null ? "" : f.num(x.width), Ui.NUMBER);
        final EditText qty = Ui.field(form, "Quantity (whole number ≥ 1)", x == null ? "1" : String.valueOf(x.quantity), Ui.INTEGER);
        final CheckBox fixed = Ui.check(form, "Rotation fixed (do not rotate 90°)", x != null && "fixed".equals(x.rotation));
        final CheckBox grain = Ui.check(form, "Follow material grain", x != null && x.followGrain);
        final MaterialRec m0 = mats.get(sel);
        final ShapeEditor shape = new ShapeEditor(form, f, x == null ? null : x.shape, m0.kind, m0.profileHeight, len, wid);
        Ui.fieldBox(wid).setVisibility("2d".equals(m0.kind) ? View.VISIBLE : View.GONE);
        mat.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                MaterialRec m = mats.get(position);
                Ui.fieldBox(wid).setVisibility("2d".equals(m.kind) ? View.VISIBLE : View.GONE);
                shape.setKind(m.kind, m.profileHeight);
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });
        if (x != null)
            form.addView(Ui.outlined(a, "Delete part", v -> Ui.confirm(a, "Delete part", "Delete part " + x.code + "?", "Delete", () -> {
                repo().deleteParts(project().id, Collections.singletonList(x.id));
                refresh();
            })));
        Ui.form(a, x == null ? "New part" : "Edit part " + x.code, form, "Save", () -> {
            PartRec r = new PartRec();
            r.id = x == null ? null : x.id;
            r.sort = x == null ? 0 : x.sort;
            r.code = Ui.str(code);
            r.name = Ui.str(name);
            MaterialRec m = mats.get(mat.getSelectedItemPosition());
            r.materialId = m.id;
            r.length = f.toMm(Ui.req(len, "Length"));
            r.width = "2d".equals(m.kind) ? f.toMm(Ui.num(wid, "Width")) : null;
            double q = Ui.req(qty, "Quantity");
            if (q != Math.floor(q) || q < 1) throw new UserError("Part " + r.code + ": quantity must be a whole number of 1 or more.");
            r.quantity = (int) q;
            r.rotation = fixed.isChecked() ? "fixed" : "allowed";
            r.followGrain = grain.isChecked();
            r.shape = shape.shape();
            r.note = x == null ? null : x.note;
            repo().savePart(project().id, r);
            refresh();
            return true;
        });
    }

    /** Paste lines "code,name,length,width,quantity" (width empty for bars). All-or-nothing. */
    private void bulk() {
        final Activity a = getActivity();
        final Fmt f = fmt();
        final List<MaterialRec> mats;
        try {
            mats = materials();
        } catch (UserError e) {
            Ui.error(a, e);
            return;
        }
        List<String> names = new ArrayList<>();
        for (MaterialRec m : mats) names.add(m.describe());
        LinearLayout form = Ui.vbox(a, 16);
        form.addView(Ui.small(a, "One part per line: code,name,length,width,quantity[,shape,shape parameters]\nWidth stays empty for bars (1D). Lengths in "
                + f.unit + ". Semicolons or tabs also work. A header line is skipped.\nOptional shape, e.g. \"right triangle\", \"circle\", \"hexagon\", "
                + "\"trapezoid,top=600;offset=300\", \"mitre,45/45\" (shape parameters in mm)."));
        final Spinner mat = Ui.labeledSpinner(form, "Material for all lines", names, 0);
        final EditText text = Ui.field(form, "A,Window A,1500,1200,80", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        text.setMinLines(6);
        Ui.form(a, "Bulk entry (CSV)", form, "Add parts", () -> {
            MaterialRec m = mats.get(mat.getSelectedItemPosition());
            List<PartRec> rows = parseCsv(Ui.str(text), m, f);
            if (rows.isEmpty()) throw new UserError("No part lines found.");
            int n = repo().addParts(project().id, rows);
            Ui.toast(a, n + " part(s) added.");
            refresh();
            return true;
        });
    }

    static List<PartRec> parseCsv(String text, MaterialRec m, Fmt f) {
        List<PartRec> out = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        String[] lines = text.split("\r?\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) continue;
            String[] c = line.split("[,;\t]", -1);
            if (i == 0 && c.length > 2 && !looksNumeric(c[2])) continue; // header
            if (c.length < 5) {
                errors.add("Line " + (i + 1) + ": expected 5 fields (code,name,length,width,quantity), got " + c.length + ".");
                continue;
            }
            try {
                PartRec r = new PartRec();
                r.code = c[0].trim();
                r.name = c[1].trim();
                r.materialId = m.id;
                r.length = f.toMm(parse(c[2], "length", i));
                String w = c[3].trim();
                if ("2d".equals(m.kind)) {
                    if (w.isEmpty()) throw new UserError("Line " + (i + 1) + ": width is required for sheet material " + m.name + ".");
                    r.width = f.toMm(parse(w, "width", i));
                } else if (!w.isEmpty()) throw new UserError("Line " + (i + 1) + ": leave width empty for bar material " + m.name + ".");
                double q = parse(c[4], "quantity", i);
                if (q != Math.floor(q) || q < 1) throw new UserError("Line " + (i + 1) + ": quantity must be a whole number of 1 or more.");
                r.quantity = (int) q;
                if (c.length > 5 && !c[5].trim().isEmpty()) {
                    String params = c.length > 6 ? line.substring(nthDelimiter(line, 6) + 1) : "";
                    try {
                        r.shape = com.smartcut.core.Shapes.parseShapeText(c[5], params, r.length, r.width == null ? 0 : r.width);
                    } catch (IllegalArgumentException e) {
                        throw new UserError("Line " + (i + 1) + ": " + e.getMessage() + ".");
                    }
                }
                out.add(r);
            } catch (UserError e) {
                errors.add(e.getMessage());
            }
        }
        if (!errors.isEmpty()) throw new UserError(com.smartcut.core.Units.join(errors.subList(0, Math.min(15, errors.size())), "\n"));
        return out;
    }

    /** Index of the n-th field separator in a CSV line (1-based). */
    private static int nthDelimiter(String line, int n) {
        int seen = 0;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if ((ch == ',' || ch == ';' || ch == '\t') && ++seen == n) return i;
        }
        return line.length() - 1;
    }

    private static boolean looksNumeric(String s) {
        try {
            Double.parseDouble(s.trim().replace(',', '.'));
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static double parse(String s, String what, int line) {
        try {
            return Double.parseDouble(s.trim());
        } catch (NumberFormatException e) {
            throw new UserError("Line " + (line + 1) + ": " + what + " \"" + s.trim() + "\" is not a number.");
        }
    }
}
