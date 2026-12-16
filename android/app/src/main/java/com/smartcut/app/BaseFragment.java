package com.smartcut.app;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.smartcut.data.Records.ProjectRec;
import com.smartcut.data.Repository;

/** Common base: a scrollable vertical page rebuilt by {@link #build(LinearLayout)} on every refresh. */
public abstract class BaseFragment extends Fragment {
    protected LinearLayout page;

    protected SmartCutApp app() {
        return SmartCutApp.of(requireContext());
    }

    protected Repository repo() {
        return app().repo();
    }

    protected Fmt fmt() {
        return Fmt.current();
    }

    protected ProjectRec project() {
        String id = app().currentProjectId();
        return id == null ? null : repo().findProject(id);
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        ScrollView sv = new ScrollView(requireContext());
        sv.setFillViewport(true);
        page = Ui.vbox(requireContext(), 6);
        page.setPadding(Ui.dp(requireContext(), 8), 0, Ui.dp(requireContext(), 8), Ui.dp(requireContext(), 16));
        sv.addView(page);
        return sv;
    }

    @Override
    public void onResume() {
        super.onResume();
        refresh();
    }

    public void refresh() {
        if (page == null || getContext() == null) return;
        page.removeAllViews();
        try {
            build(page);
        } catch (RuntimeException e) {
            page.addView(Ui.colored(requireContext(), "Error: " + e.getMessage(), Ui.ERROR));
        }
        groupLoose(requireContext(), page);
        if (getActivity() instanceof MainActivity) ((MainActivity) getActivity()).updateSubtitle();
    }

    protected abstract void build(LinearLayout page);

    /** Tag for views that sit directly on the navy background (not wrapped into a card). */
    public static final String STANDALONE = "smartcut.standalone";

    private static boolean standalone(View v) {
        return v instanceof com.google.android.material.card.MaterialCardView || v instanceof androidx.recyclerview.widget.RecyclerView
                || v instanceof com.google.android.material.tabs.TabLayout || STANDALONE.equals(v.getTag());
    }

    /**
     * Desktop look: every run of loose views (texts, buttons, tables) on a page becomes one white card; a section
     * title that stands alone before a list or cards is shown in white on the navy background.
     */
    static void groupLoose(android.content.Context c, LinearLayout page) {
        java.util.List<View> kids = new java.util.ArrayList<>();
        for (int i = 0; i < page.getChildCount(); i++) kids.add(page.getChildAt(i));
        page.removeAllViews();
        java.util.List<View> run = new java.util.ArrayList<>();
        for (View v : kids) {
            if (standalone(v)) {
                flush(c, page, run);
                page.addView(v);
            } else run.add(v);
        }
        flush(c, page, run);
    }

    private static void flush(android.content.Context c, LinearLayout page, java.util.List<View> run) {
        if (run.isEmpty()) return;
        if (run.size() == 1 && Ui.TITLE_TAG.equals(run.get(0).getTag())) {
            android.widget.TextView t = (android.widget.TextView) run.get(0);
            Ui.onDark(t).setPadding(Ui.dp(c, 8), Ui.dp(c, 10), Ui.dp(c, 8), Ui.dp(c, 2));
            page.addView(t);
        } else {
            LinearLayout box = Ui.vbox(c, 16);
            for (View v : run) box.addView(v);
            page.addView(Ui.card(c, box));
        }
        run.clear();
    }

    /** Shown when a tab needs a project. */
    protected void noProject(LinearLayout page) {
        page.addView(Ui.title(getContext(), "No project selected"));
        page.addView(Ui.text(getContext(), "Create or open a project first."));
        page.addView(Ui.button(getContext(), "Open projects", v -> startActivity(new android.content.Intent(getContext(), ProjectsActivity.class))));
    }
}
