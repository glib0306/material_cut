package com.smartcut.app;

import android.content.Context;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/**
 * A list shown inside a page's ScrollView. The ScrollView passes its own height as a hint, and RecyclerView then lays
 * out only the rows that fit in that height, so later rows could not be reached. Measuring with no height hint makes
 * it lay out every row; the page's ScrollView does the scrolling.
 */
final class FullList extends RecyclerView {
    FullList(Context c) {
        super(c);
        setLayoutManager(new LinearLayoutManager(c));
        setNestedScrollingEnabled(false);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
    }
}
