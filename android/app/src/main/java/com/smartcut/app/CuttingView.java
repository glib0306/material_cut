package com.smartcut.app;

import android.content.Context;
import android.graphics.Canvas;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import com.smartcut.core.Pattern;

import java.util.Map;

/** Custom view drawing one pattern with pinch-zoom, pan and double-tap to reset. */
public final class CuttingView extends View {
    private final PatternRenderer renderer;
    private final ScaleGestureDetector scaleDetector;
    private final GestureDetector gestures;
    private Pattern pattern;
    private boolean is1d;
    private double trim;
    private Map<String, String> codes;
    private float zoom = 1f, panX = 0f, panY = 0f;
    private OnPartTap onPartTap;

    /** Called with the tapped placement index, or -1 for a tap outside any part. */
    public interface OnPartTap {
        void onPartTap(int index);
    }

    public CuttingView(Context c) {
        super(c);
        renderer = new PatternRenderer(c.getResources().getDisplayMetrics().density);
        scaleDetector = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                float old = zoom;
                zoom = Math.max(1f, Math.min(zoom * d.getScaleFactor(), 12f));
                float f = zoom / old;
                // keep the focus point steady
                panX = d.getFocusX() - (d.getFocusX() - panX) * f;
                panY = d.getFocusY() - (d.getFocusY() - panY) * f;
                invalidate();
                return true;
            }
        });
        gestures = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                panX -= dx;
                panY -= dy;
                invalidate();
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                if (onPartTap == null || pattern == null) return false;
                onPartTap.onPartTap(renderer.hit(pattern, (e.getX() - panX) / zoom, (e.getY() - panY) / zoom));
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                resetZoom();
                return true;
            }
        });
        setBackgroundColor(0xFFFFFFFF);
    }

    public void setPattern(Pattern p, boolean is1d, double trim, Map<String, String> codes) {
        this.pattern = p;
        this.is1d = is1d;
        this.trim = trim;
        this.codes = codes;
        renderer.setSelection(-1, null);
        resetZoom();
        requestLayout();
    }

    public void setColors(Map<String, Integer> colors) {
        renderer.setColors(colors);
    }

    /** Parts and profile height so shaped parts are drawn with their true outline (see PatternRenderer). */
    public void setParts(Map<String, com.smartcut.core.PartDemand> parts, Double profileHeight) {
        renderer.setParts(parts, profileHeight);
        invalidate();
    }

    public void setOnPartTap(OnPartTap l) {
        onPartTap = l;
    }

    /** Updates the pattern and highlight without resetting zoom (used while editing). */
    public void update(Pattern p, int selected, java.util.Set<Integer> invalid) {
        this.pattern = p;
        renderer.setSelection(selected, invalid);
        invalidate();
    }

    public void resetZoom() {
        zoom = 1f;
        panX = 0f;
        panY = 0f;
        invalidate();
    }

    private boolean interactive = true;
    private int maxHeight = 0;

    /**
     * Measure to fit the sheet: as tall as the sheet needs at full width, at most {@code px}. 0 (the default) keeps
     * the size the parent gives.
     */
    public void setMaxHeight(int px) {
        maxHeight = px;
        requestLayout();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        if (maxHeight <= 0) {
            super.onMeasure(widthSpec, heightSpec);
            return;
        }
        int w = MeasureSpec.getSize(widthSpec);
        int h = maxHeight;
        if (pattern != null && !is1d && pattern.stockLength > 0 && pattern.stockWidth > 0) {
            float m = 12 * getResources().getDisplayMetrics().density;
            int fit = (int) Math.ceil((w - 2 * m) * pattern.stockWidth / pattern.stockLength + 2 * m);
            h = Math.min(maxHeight, Math.max((int) (160 * getResources().getDisplayMetrics().density), fit));
        }
        if (pattern != null && is1d) // bars are drawn at most 90 dp tall (PatternRenderer), plus the margins
            h = Math.min(maxHeight, (int) ((90 + 24) * getResources().getDisplayMetrics().density));
        setMeasuredDimension(w, h);
    }

    /** A non-interactive view (preview in a scrolling page) leaves touches to its parent. */
    public void setInteractive(boolean on) {
        interactive = on;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!interactive) return super.onTouchEvent(e);
        // Pan and zoom belong to the drawing, not to a scrolling parent.
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN && getParent() != null)
            getParent().requestDisallowInterceptTouchEvent(true);
        scaleDetector.onTouchEvent(e);
        gestures.onTouchEvent(e);
        return true;
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (pattern == null) return;
        float m = 12 * getResources().getDisplayMetrics().density;
        c.save();
        c.translate(panX, panY);
        c.scale(zoom, zoom);
        renderer.draw(c, pattern, is1d, trim, codes, m, m, getWidth() - 2 * m, getHeight() - 2 * m);
        c.restore();
    }
}
