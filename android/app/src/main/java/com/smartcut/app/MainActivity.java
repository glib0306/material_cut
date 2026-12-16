package com.smartcut.app;

import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.fragment.app.Fragment;

import com.smartcut.data.Records.ProjectRec;

/**
 * Main screen laid out like the desktop app: navy top bar with the SmartCut brand and the current-project chip,
 * a row of tab pills (Projects · Optimize · Materials · Parts · Results · Remnants · Settings), and white cards below.
 */
public class MainActivity extends AppCompatActivity {
    private static final int CONTAINER_ID = 0x5c01;
    private static final int[] TAB_IDS = {R.id.nav_projects, R.id.nav_optimize, R.id.nav_materials, R.id.nav_parts, R.id.nav_results,
            R.id.nav_remnants, R.id.nav_settings};
    private static final String[] TAB_LABELS = {"Projects", "Optimize", "Materials", "Parts", "Results", "Remnants", "Settings"};
    private static final int[] TAB_ICONS = {R.drawable.ic_projects, R.drawable.ic_optimize, R.drawable.ic_materials, R.drawable.ic_parts,
            R.drawable.ic_results, R.drawable.ic_remnants, R.drawable.ic_settings};

    private int current = R.id.nav_optimize;
    private LinearLayout tabRow;
    private HorizontalScrollView tabScroll;
    private LinearLayout chip;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        chip = new LinearLayout(this);
        chip.setOrientation(LinearLayout.VERTICAL);
        chip.setPadding(Ui.dp(this, 10), Ui.dp(this, 5), Ui.dp(this, 10), Ui.dp(this, 5));
        chip.setBackground(Ui.rounded(this, 0x1AFFFFFF, 0x33FFFFFF, 10));
        chip.setOnClickListener(v -> startActivity(new Intent(this, ProjectsActivity.class)));
        root.addView(Ui.brandHeader(this, chip));

        tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabRow = Ui.hbox(this);
        tabRow.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 6));
        tabScroll.addView(tabRow);
        root.addView(tabScroll);

        FrameLayout container = new FrameLayout(this);
        container.setId(CONTAINER_ID);
        root.addView(container, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
        if (savedInstanceState != null) current = savedInstanceState.getInt("tab", R.id.nav_optimize);
        if (savedInstanceState == null) show(current);
        else buildTabs();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", current);
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateSubtitle();
    }

    /** Refreshes the project chip (code, name, status badge), like the desktop's top-right chip. */
    void updateSubtitle() {
        chip.removeAllViews();
        String pid = SmartCutApp.of(this).currentProjectId();
        ProjectRec p = pid == null ? null : SmartCutApp.of(this).repo().findProject(pid);
        LinearLayout top = Ui.hbox(this);
        TextView code = new TextView(this);
        code.setTextColor(0xFFFFFFFF);
        code.setTypeface(Typeface.DEFAULT_BOLD);
        code.setTextSize(13);
        code.setText(p == null ? "No project" : p.code);
        top.addView(code);
        if (p != null) {
            String st = p.status == null ? "draft" : p.status;
            int bg = "approved".equals(st) ? 0xFF16A34A : "produced".equals(st) ? 0xFF7C3AED : "optimized".equals(st) ? 0xFF1E88E5 : 0x33FFFFFF;
            TextView b = Ui.badge(this, st.toUpperCase(java.util.Locale.US), bg, 0xFFFFFFFF);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(Ui.dp(this, 6), 0, 0, 0);
            top.addView(b, lp);
        }
        chip.addView(top);
        TextView name = new TextView(this);
        name.setTextColor(0xD9FFFFFF);
        name.setTextSize(11);
        name.setMaxWidth(Ui.dp(this, 150));
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setText(p == null ? "Tap to open" : p.name);
        chip.addView(name);
    }

    public void selectTab(int id) {
        show(id);
    }

    private void buildTabs() {
        tabRow.removeAllViews();
        for (int i = 0; i < TAB_IDS.length; i++) {
            final int id = TAB_IDS[i];
            boolean active = id == current;
            TextView pill = Ui.tabPill(this, TAB_LABELS[i], active, v -> show(id));
            Drawable icon = ContextCompat.getDrawable(this, TAB_ICONS[i]);
            if (icon != null) {
                icon = DrawableCompat.wrap(icon.mutate());
                DrawableCompat.setTint(icon, active ? 0xFFFFFFFF : 0xFFDBE7FF);
                int sz = Ui.dp(this, 17);
                icon.setBounds(0, 0, sz, sz);
                pill.setCompoundDrawables(icon, null, null, null);
                pill.setCompoundDrawablePadding(Ui.dp(this, 7));
            }
            pill.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, Ui.dp(this, 6), 0);
            tabRow.addView(pill, lp);
            if (active) {
                final TextView a = pill;
                tabScroll.post(() -> tabScroll.smoothScrollTo(Math.max(0, a.getLeft() - Ui.dp(this, 40)), 0));
            }
        }
    }

    private void show(int id) {
        if (id == R.id.nav_projects) {
            startActivity(new Intent(this, ProjectsActivity.class));
            return;
        }
        current = id;
        Fragment f;
        if (id == R.id.nav_materials) f = new MaterialsFragment();
        else if (id == R.id.nav_parts) f = new PartsFragment();
        else if (id == R.id.nav_results) f = new ResultsFragment();
        else if (id == R.id.nav_remnants) f = MaterialsFragment.remnantsOnly();
        else if (id == R.id.nav_settings) f = new SettingsFragment();
        else f = new OptimizeFragment();
        getSupportFragmentManager().beginTransaction().replace(CONTAINER_ID, f).commit();
        buildTabs();
        updateSubtitle();
    }
}
