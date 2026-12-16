package com.smartcut.app;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;

import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.tabs.TabLayout;
import com.smartcut.core.Units;
import com.smartcut.data.Records.MaterialRec;
import com.smartcut.data.Records.RemnantRec;
import com.smartcut.data.Records.StockRec;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Global material library, stock inventory and remnant inventory (shared by all projects). */
public class MaterialsFragment extends BaseFragment {
    private static int section = 0;
    private static int remMaterial = 0, remStatus = 1;
    private static final List<String> STATUSES = Arrays.asList("all", "available", "used", "scrapped");

    /** Desktop has a separate Remnants tab: this fragment shows only the remnant inventory. */
    public static MaterialsFragment remnantsOnly() {
        MaterialsFragment f = new MaterialsFragment();
        Bundle b = new Bundle();
        b.putBoolean("remnants", true);
        f.setArguments(b);
        return f;
    }

    @Override
    protected void build(LinearLayout page) {
        final Context c = getContext();
        if (getArguments() != null && getArguments().getBoolean("remnants")) {
            remnants(page);
            return;
        }
        if (section > 1) section = 0;
        TabLayout tabs = new TabLayout(c);
        for (String t : new String[]{"Materials", "Stock"}) tabs.addTab(tabs.newTab().setText(t));
        tabs.setBackground(Ui.rounded(c, 0x14FFFFFF, 0x1FFFFFFF, 10));
        tabs.setTabTextColors(0xFFDBE7FF, 0xFFFFFFFF);
        tabs.setSelectedTabIndicatorColor(0xFF7CC0FF);
        tabs.setSelectedTabIndicatorHeight(Ui.dp(c, 3));
        tabs.getTabAt(section).select();
        tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                section = tab.getPosition();
                refresh();
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {
            }

            @Override
            public void onTabReselected(TabLayout.Tab tab) {
            }
        });
        page.addView(tabs);
        if (section == 0) materials(page);
        else stock(page);
    }

    private RecyclerView list(LinearLayout page) {
        RecyclerView rv = new FullList(getContext());
        page.addView(rv);
        return rv;
    }

    private Map<String, MaterialRec> materialMap() {
        Map<String, MaterialRec> m = new HashMap<>();
        for (MaterialRec x : repo().listMaterials()) m.put(x.id, x);
        return m;
    }

    // ---------- materials ----------
    private void materials(LinearLayout page) {
        final Context c = getContext();
        page.addView(Ui.button(c, "+ Add material", v -> editMaterial(null)));
        List<MaterialRec> mats = repo().listMaterials();
        if (mats.isEmpty()) page.addView(Ui.small(c, "No materials yet. Add a bar (1D) or sheet (2D) material, then its stock."));
        ListAdapter<MaterialRec> a = new ListAdapter<>((parent, m, pos) -> {
            LinearLayout row = Ui.vbox(c, 12);
            row.addView(Ui.text(c, m.name));
            row.addView(Ui.small(c, m.describe()));
            View card = Ui.card(c, row);
            card.setOnClickListener(v -> editMaterial(m));
            return card;
        });
        list(page).setAdapter(a);
        a.set(mats);
    }

    private void editMaterial(final MaterialRec m) {
        final Activity a = getActivity();
        final Fmt f = fmt();
        LinearLayout form = Ui.vbox(a, 16);
        final EditText name = Ui.field(form, "Name", m == null ? "" : m.name, Ui.TEXT);
        final Spinner kind = Ui.labeledSpinner(form, "Type", Arrays.asList("Bar / profile (1D)", "Sheet / panel (2D)"), m != null && "2d".equals(m.kind) ? 1 : 0);
        final EditText th = Ui.field(form, "Thickness (" + f.unit + ", optional)", m == null || m.thickness == null ? "" : f.num(m.thickness), Ui.NUMBER);
        final CheckBox grain = Ui.check(form, "Has grain / texture direction", m != null && m.hasGrain);
        final EditText ph = Ui.field(form, "Profile height (" + f.unit + ", bars with mitre ends)", m == null || m.profileHeight == null ? "" : f.num(m.profileHeight), Ui.NUMBER);
        final android.widget.TextView phHint = Ui.small(a, "Height of the bar in the plane of mitre cuts. Needed for parts with angled ends.");
        form.addView(phHint);
        kind.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                int vis = position == 0 ? View.VISIBLE : View.GONE;
                Ui.fieldBox(ph).setVisibility(vis);
                phHint.setVisibility(vis);
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });
        if (m != null)
            form.addView(Ui.outlined(a, "Delete material", v -> Ui.confirm(a, "Delete material", "Delete \"" + m.name + "\"?", "Delete", () -> {
                try {
                    repo().deleteMaterial(m.id);
                    refresh();
                } catch (RuntimeException e) {
                    Ui.error(a, e);
                }
            })));
        Ui.form(a, m == null ? "New material" : "Edit material", form, "Save", () -> {
            MaterialRec r = new MaterialRec();
            r.id = m == null ? null : m.id;
            r.name = Ui.str(name);
            r.kind = kind.getSelectedItemPosition() == 1 ? "2d" : "1d";
            r.thickness = f.toMm(Ui.num(th, "Thickness"));
            r.hasGrain = grain.isChecked();
            r.profileHeight = "1d".equals(r.kind) ? f.toMm(Ui.num(ph, "Profile height")) : null;
            r.note = m == null ? null : m.note;
            repo().saveMaterial(r);
            refresh();
            return true;
        });
    }

    // ---------- stock ----------
    private void stock(LinearLayout page) {
        final Context c = getContext();
        final Fmt f = fmt();
        final Map<String, MaterialRec> mats = materialMap();
        page.addView(Ui.button(c, "+ Add stock item", v -> editStock(null)));
        List<StockRec> stock = repo().listStock(null);
        if (mats.isEmpty()) page.addView(Ui.small(c, "Add a material first."));
        else if (stock.isEmpty()) page.addView(Ui.small(c, "No stock yet."));
        ListAdapter<StockRec> a = new ListAdapter<>((parent, s, pos) -> {
            LinearLayout row = Ui.vbox(c, 12);
            MaterialRec m = mats.get(s.materialId);
            row.addView(Ui.text(c, (s.label != null ? s.label + " · " : "") + f.dims(s.length, "2d".equals(s.kind) ? s.width : null)));
            row.addView(Ui.small(c, (m == null ? "?" : m.name) + " · quantity " + s.quantity + " · "
                    + (s.unitPrice == null ? "price unknown" : Units.formatNumber(s.unitPrice, 2) + " " + (s.currency == null ? "" : s.currency) + " each")));
            View card = Ui.card(c, row);
            card.setOnClickListener(v -> editStock(s));
            return card;
        });
        list(page).setAdapter(a);
        a.set(stock);
    }

    private void editStock(final StockRec s) {
        final Activity a = getActivity();
        final Fmt f = fmt();
        final List<MaterialRec> mats = repo().listMaterials();
        if (mats.isEmpty()) {
            Ui.message(a, "No materials", "Add a material before adding stock.");
            return;
        }
        List<String> names = new ArrayList<>();
        int sel = 0;
        for (int i = 0; i < mats.size(); i++) {
            names.add(mats.get(i).describe());
            if (s != null && mats.get(i).id.equals(s.materialId)) sel = i;
        }
        LinearLayout form = Ui.vbox(a, 16);
        final Spinner mat = Ui.labeledSpinner(form, "Material", names, sel);
        final EditText label = Ui.field(form, "Label (optional)", s == null ? "" : s.label, Ui.TEXT);
        final EditText len = Ui.field(form, "Length (" + f.unit + ")", s == null ? "" : f.num(s.length), Ui.NUMBER);
        final EditText wid = Ui.field(form, "Width (" + f.unit + ", sheets only)", s == null || s.width == null ? "" : f.num(s.width), Ui.NUMBER);
        final EditText qty = Ui.field(form, "Quantity (whole number)", s == null ? "" : String.valueOf(s.quantity), Ui.INTEGER);
        final EditText price = Ui.field(form, "Unit price (empty = unknown)", s == null || s.unitPrice == null ? "" : Units.num(s.unitPrice), Ui.NUMBER);
        final EditText cur = Ui.field(form, "Currency (e.g. USD)", s == null || s.currency == null ? "" : s.currency, Ui.TEXT);
        if (s != null)
            form.addView(Ui.outlined(a, "Delete stock item", v -> Ui.confirm(a, "Delete stock", "Delete this stock item?", "Delete", () -> {
                repo().deleteStock(s.id);
                refresh();
            })));
        Ui.form(a, s == null ? "New stock item" : "Edit stock item", form, "Save", () -> {
            StockRec r = new StockRec();
            r.id = s == null ? null : s.id;
            MaterialRec m = mats.get(mat.getSelectedItemPosition());
            r.materialId = m.id;
            r.label = Ui.str(label);
            r.length = f.toMm(Ui.req(len, "Length"));
            r.width = "2d".equals(m.kind) ? f.toMm(Ui.num(wid, "Width")) : null;
            double q = Ui.req(qty, "Quantity");
            if (q != Math.floor(q) || q < 0) throw new com.smartcut.data.UserError("Quantity must be a whole number of 0 or more.");
            r.quantity = (int) q;
            r.unitPrice = Ui.num(price, "Unit price");
            r.currency = Ui.str(cur).toUpperCase(java.util.Locale.US);
            r.note = s == null ? null : s.note;
            repo().saveStock(r);
            refresh();
            return true;
        });
    }

    // ---------- remnants ----------
    private void remnants(LinearLayout page) {
        final Context c = getContext();
        final Fmt f = fmt();
        final List<MaterialRec> mats = repo().listMaterials();
        final Map<String, MaterialRec> byId = materialMap();
        List<String> matNames = new ArrayList<>();
        matNames.add("All materials");
        for (MaterialRec m : mats) matNames.add(m.name);
        if (remMaterial >= matNames.size()) remMaterial = 0;
        LinearLayout filters = Ui.hbox(c);
        Spinner ms = Ui.spinner(c, matNames, remMaterial);
        Spinner ss = Ui.spinner(c, STATUSES, remStatus);
        filters.addView(ms, Ui.weight(1));
        filters.addView(ss, Ui.weight(1));
        page.addView(filters);
        android.widget.AdapterView.OnItemSelectedListener l = new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
                if (ms.getSelectedItemPosition() != remMaterial || ss.getSelectedItemPosition() != remStatus) {
                    remMaterial = ms.getSelectedItemPosition();
                    remStatus = ss.getSelectedItemPosition();
                    refresh();
                }
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> p) {
            }
        };
        ms.setOnItemSelectedListener(l);
        ss.setOnItemSelectedListener(l);
        String matId = remMaterial == 0 ? null : mats.get(remMaterial - 1).id;
        String status = remStatus == 0 ? null : STATUSES.get(remStatus);
        List<RemnantRec> rems = repo().listRemnants(matId, status);
        page.addView(Ui.small(c, rems.size() + " remnant record(s). Confirmed production adds reusable off-cuts here; available ones are offered to the optimizer."));
        page.addView(Ui.outlined(c, "+ Add remnant manually", v -> addRemnant(mats)));
        ListAdapter<RemnantRec> a = new ListAdapter<>((parent, r, pos) -> {
            LinearLayout row = Ui.vbox(c, 12);
            MaterialRec m = byId.get(r.materialId);
            row.addView(Ui.text(c, f.dims(r.length, "2d".equals(r.kind) ? r.width : null) + " × " + r.quantity));
            row.addView(Ui.small(c, (m == null ? "?" : m.name) + " · " + r.status + " · " + (r.createdAt == null ? "" : r.createdAt.substring(0, 10))
                    + (r.sourceSolutionId != null ? " · from production" : "")));
            if ("available".equals(r.status)) {
                MaterialButton scrap = Ui.outlined(c, "Mark scrapped", v -> Ui.confirm(c, "Scrap remnant", "Mark this remnant as scrapped? It will no longer be offered to the optimizer.",
                        "Scrap", () -> {
                            repo().setRemnantStatus(r.id, "scrapped");
                            refresh();
                        }));
                row.addView(scrap);
            }
            return Ui.card(c, row);
        });
        list(page).setAdapter(a);
        a.set(rems);
    }

    private void addRemnant(final List<MaterialRec> mats) {
        final Activity a = getActivity();
        final Fmt f = fmt();
        if (mats.isEmpty()) return;
        List<String> names = new ArrayList<>();
        for (MaterialRec m : mats) names.add(m.describe());
        LinearLayout form = Ui.vbox(a, 16);
        final Spinner mat = Ui.labeledSpinner(form, "Material", names, 0);
        final EditText len = Ui.field(form, "Length (" + f.unit + ")", "", Ui.NUMBER);
        final EditText wid = Ui.field(form, "Width (" + f.unit + ", sheets only)", "", Ui.NUMBER);
        final EditText qty = Ui.field(form, "Quantity", "1", Ui.INTEGER);
        Ui.form(a, "New remnant", form, "Save", () -> {
            RemnantRec r = new RemnantRec();
            MaterialRec m = mats.get(mat.getSelectedItemPosition());
            r.materialId = m.id;
            r.length = f.toMm(Ui.req(len, "Length"));
            r.width = "2d".equals(m.kind) ? f.toMm(Ui.num(wid, "Width")) : null;
            double q = Ui.req(qty, "Quantity");
            if (q != Math.floor(q) || q < 0) throw new com.smartcut.data.UserError("Quantity must be a whole number.");
            r.quantity = (int) q;
            r.status = "available";
            repo().saveRemnant(r);
            refresh();
            return true;
        });
    }
}
