package com.smartcut.app;

import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/** RecyclerView adapter whose rows are built by a binder (programmatic UI, no XML layouts). */
public final class ListAdapter<T> extends RecyclerView.Adapter<ListAdapter.Holder> {
    public interface Binder<T> {
        View bind(ViewGroup parent, T item, int position);
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final FrameLayout box;

        Holder(FrameLayout box) {
            super(box);
            this.box = box;
        }
    }

    private final List<T> items = new ArrayList<>();
    private final Binder<T> binder;

    public ListAdapter(Binder<T> binder) {
        this.binder = binder;
    }

    public void set(List<T> list) {
        items.clear();
        items.addAll(list);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        FrameLayout f = new FrameLayout(parent.getContext());
        f.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return new Holder(f);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder h, int position) {
        h.box.removeAllViews();
        h.box.addView(binder.bind(h.box, items.get(position), position));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }
}
