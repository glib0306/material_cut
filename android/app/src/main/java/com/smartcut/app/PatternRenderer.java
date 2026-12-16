package com.smartcut.app;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

import com.smartcut.core.Cut;
import com.smartcut.core.PartDemand;
import com.smartcut.core.Shapes;
import com.smartcut.core.Pattern;
import com.smartcut.core.Placement;
import com.smartcut.core.Remnant;
import com.smartcut.core.Units;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;

/**
 * Draws one cutting pattern scaled into a box: stock outline with trim, parts labelled with code and size (↻ when
 * rotated), remnants hatched (green = reusable, grey = scrap) and labelled, and numbered cuts when a sequence exists.
 * Shaped 2D parts are drawn as their true outline (with the rectangular blank dashed), mitred bar parts as
 * quadrilaterals, and angled bar cuts from the top-edge position (x1) to the bottom-edge position (x2).
 */
public final class PatternRenderer {
    private final float density;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hatch = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cut = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint seq = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** Manual edit: index of the selected placement (-1 none) and placements to show as invalid. */
    /** Desktop Diagram.tsx PALETTE: part colours by position in the project's part list. */
    public static final int[] PALETTE = {0xFF8B5CF6, 0xFF1E88E5, 0xFF10B981, 0xFFF59E0B, 0xFFEF4444, 0xFF06B6D4, 0xFFEC4899, 0xFF84CC16,
            0xFF6366F1, 0xFFF97316, 0xFF14B8A6, 0xFFA855F7, 0xFF0EA5E9, 0xFF22C55E, 0xFFEAB308, 0xFFD946EF, 0xFF64748B, 0xFFFB7185,
            0xFF2DD4BF, 0xFFA3E635};
    private final Paint dashed = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Map<String, Integer> colors;
    /** Parts by id (for outlines) and the material's profile height (1D mitres); null = draw boxes only. */
    private Map<String, PartDemand> parts;
    private Double profileHeight;
    private int selected = -1;
    private java.util.Set<Integer> invalid = java.util.Collections.emptySet();
    // geometry of the last draw, for hit testing
    private float lastX0, lastY0, lastScale, lastBarH;
    private boolean lastIs1d;

    public PatternRenderer(float density) {
        this.density = density;
        stroke.setStyle(Paint.Style.STROKE);
        hatch.setStyle(Paint.Style.STROKE);
        hatch.setStrokeWidth(Math.max(1, density * 0.8f));
        cut.setStyle(Paint.Style.STROKE);
        cut.setColor(0xFFD32F2F);
        cut.setStrokeWidth(Math.max(1, density * 1.2f));
        cut.setPathEffect(new DashPathEffect(new float[]{6 * density, 4 * density}, 0));
        dashed.setStyle(Paint.Style.STROKE);
        dashed.setStrokeWidth(Math.max(1, density));
        dashed.setColor(0xFF64748B);
        dashed.setPathEffect(new DashPathEffect(new float[]{4 * density, 3 * density}, 0));
        text.setColor(0xFF0D2B52);
        seq.setColor(Color.WHITE);
        seq.setTextAlign(Paint.Align.CENTER);
        seq.setFakeBoldText(true);
    }

    /** Draws into the rectangle (x0, y0, w, h) keeping the aspect ratio (1D bars get a fixed visual height). */
    public void draw(Canvas c, Pattern p, boolean is1d, double trim, Map<String, String> codes, float x0, float y0, float w, float h) {
        double L = p.stockLength;
        double W = is1d ? 0 : p.stockWidth;
        final float s;
        final float barH;
        if (is1d) {
            s = (float) (w / L);
            barH = Math.min(h, 90 * density);
        } else {
            s = (float) Math.min(w / L, h / W);
            barH = (float) (W * s);
        }
        float drawnW = (float) (L * s);
        lastX0 = x0;
        lastY0 = y0;
        lastScale = s;
        lastBarH = barH;
        lastIs1d = is1d;
        RectF stock = new RectF(x0, y0, x0 + drawnW, y0 + barH);
        fill.setColor(0xFFFFF8E1);
        c.drawRect(stock, fill);
        if (trim > 0) {
            // trim zone shown darker
            fill.setColor(0xFFE0D7C0);
            float t = (float) (trim * s);
            if (is1d) {
                c.drawRect(stock.left, stock.top, stock.left + t, stock.bottom, fill);
                c.drawRect(stock.right - t, stock.top, stock.right, stock.bottom, fill);
            } else {
                c.drawRect(stock.left, stock.top, stock.right, stock.top + t, fill);
                c.drawRect(stock.left, stock.bottom - t, stock.right, stock.bottom, fill);
                c.drawRect(stock.left, stock.top, stock.left + t, stock.bottom, fill);
                c.drawRect(stock.right - t, stock.top, stock.right, stock.bottom, fill);
            }
        }
        for (Remnant r : p.remnants) {
            RectF rr = is1d ? new RectF(x0 + (float) (r.x * s), y0, x0 + (float) ((r.x + r.len) * s), y0 + barH)
                    : new RectF(x0 + (float) (r.x * s), y0 + (float) (r.y * s), x0 + (float) ((r.x + r.len) * s), y0 + (float) ((r.y + r.wid) * s));
            fill.setColor(r.reusable ? 0xFFC8E6C9 : 0xFFE0E0E0);
            c.drawRect(rr, fill);
            hatch.setColor(r.reusable ? 0xFF2E7D32 : 0xFF9E9E9E);
            drawHatch(c, rr, 8 * density);
            String lbl = (r.reusable ? "R " : "scrap ") + (is1d ? Units.num(r.len) : Units.num(r.len) + "×" + Units.num(r.wid));
            text.setFakeBoldText(false);
            text.clearShadowLayer();
            text.setColor(r.reusable ? 0xFF1B5E20 : 0xFF616161);
            label(c, rr, lbl, null);
        }
        for (int k = 0; k < p.placements.size(); k++) {
            Placement pl = p.placements.get(k);
            boolean bad = invalid.contains(k), sel = k == selected;
            RectF pr = is1d ? new RectF(x0 + (float) (pl.x * s), y0, x0 + (float) ((pl.x + pl.len) * s), y0 + barH)
                    : new RectF(x0 + (float) (pl.x * s), y0 + (float) (pl.y * s), x0 + (float) ((pl.x + pl.len) * s), y0 + (float) ((pl.y + pl.wid) * s));
            Integer pc = colors != null ? colors.get(pl.partId) : null;
            int col = pc != null ? pc : 0xFF1E88E5;
            Path outline = outline(pl, is1d, x0, y0, s, barH);
            if (outline != null && !is1d) c.drawRect(pr, dashed); // the rectangular blank (or bounding box)
            fill.setColor(col);
            if (outline != null) c.drawPath(outline, fill);
            else c.drawRect(pr, fill);
            if (bad) {
                fill.setColor(0x66DC2626);
                if (outline != null) c.drawPath(outline, fill);
                else c.drawRect(pr, fill);
            }
            stroke.setColor(bad ? 0xFFDC2626 : sel ? 0xFF0F172A : darker(col));
            stroke.setStrokeWidth(Math.max(1, (sel || bad ? 3 : 1) * density));
            if (outline != null) c.drawPath(outline, stroke);
            else c.drawRect(pr, stroke);
            String code = codes != null && codes.get(pl.partId) != null ? codes.get(pl.partId) : pl.partId;
            String dims = is1d ? Units.num(pl.len) : Units.num(pl.len) + "×" + Units.num(pl.wid);
            text.setColor(0xFFFFFFFF);
            text.setFakeBoldText(true);
            text.setShadowLayer(1.5f * density, 0, 0.5f * density, 0x55000000);
            int ang = Shapes.normAngle(pl.angle, pl.rotated);
            String turn = pl.flip ? " ⇅" : ang == 90 ? " ↻" : ang == 180 ? " ↻180" : ang == 270 ? " ↻270" : "";
            label(c, pr, code + turn, dims);
        }
        stroke.setColor(0xFF37474F);
        stroke.setStrokeWidth(Math.max(1, 1.5f * density));
        c.drawRect(stock, stroke);
        float rad = 8 * density;
        seq.setTextSize(9 * density);
        for (Cut ct : p.cuts) {
            float ax = x0 + (float) (ct.x1 * s), bx = x0 + (float) (ct.x2 * s);
            float ay = is1d ? y0 : y0 + (float) (ct.y1 * s), by = is1d ? y0 + barH : y0 + (float) (ct.y2 * s);
            c.drawLine(ax, ay, bx, by, cut);
            float mx = (ax + bx) / 2, my = (ay + by) / 2;
            fill.setColor(0xFFD32F2F);
            c.drawCircle(mx, my, rad, fill);
            c.drawText(String.valueOf(ct.seq), mx, my + 3 * density, seq);
        }
    }

    public void setColors(Map<String, Integer> colors) {
        this.colors = colors;
    }

    /** Parts of the plan (for true outlines and mitred ends) and the material's profile height (1D). */
    public void setParts(Map<String, PartDemand> parts, Double profileHeight) {
        this.parts = parts;
        this.profileHeight = profileHeight;
    }

    /** True outline of a shaped placement in view coordinates, or null for a plain rectangle. */
    private Path outline(Placement pl, boolean is1d, float x0, float y0, float s, float barH) {
        PartDemand part = parts == null ? null : parts.get(pl.partId);
        if (part == null || Shapes.isRectShape(part.shape)) return null;
        Path path = new Path();
        if (is1d) {
            if (profileHeight == null || !(profileHeight > 0)) return null;
            Shapes.MiterGeo g = Shapes.miterGeometry(part, profileHeight, pl.flip);
            float top = y0, bot = y0 + barH;
            path.moveTo(x0 + (float) ((pl.x + g.topStart) * s), top);
            path.lineTo(x0 + (float) ((pl.x + g.topEnd) * s), top);
            path.lineTo(x0 + (float) ((pl.x + g.botEnd) * s), bot);
            path.lineTo(x0 + (float) ((pl.x + g.botStart) * s), bot);
            path.close();
            return path;
        }
        List<double[]> pts = Shapes.placedPolygon(part, pl.x, pl.y, Shapes.normAngle(pl.angle, pl.rotated));
        for (int i = 0; i < pts.size(); i++) {
            float px = x0 + (float) (pts.get(i)[0] * s), py = y0 + (float) (pts.get(i)[1] * s);
            if (i == 0) path.moveTo(px, py);
            else path.lineTo(px, py);
        }
        path.close();
        return path;
    }

    /** Part id → colour, in part-list order (same mapping as the desktop colorOf). */
    public static Map<String, Integer> colorsFor(List<String> partIds) {
        Map<String, Integer> m = new java.util.HashMap<>();
        for (int i = 0; i < partIds.size(); i++) m.put(partIds.get(i), PALETTE[i % PALETTE.length]);
        return m;
    }

    private static int darker(int c) {
        return 0xFF000000 | ((int) (((c >> 16) & 0xFF) * 0.7) << 16) | ((int) (((c >> 8) & 0xFF) * 0.7) << 8) | (int) ((c & 0xFF) * 0.7);
    }

    public void setSelection(int selected, java.util.Set<Integer> invalid) {
        this.selected = selected;
        this.invalid = invalid == null ? java.util.Collections.<Integer>emptySet() : invalid;
    }

    /** Index of the placement under (x, y) in the coordinates of the last draw call, or -1. */
    public int hit(Pattern p, float x, float y) {
        if (p == null || lastScale <= 0) return -1;
        for (int k = p.placements.size() - 1; k >= 0; k--) {
            Placement pl = p.placements.get(k);
            float l = lastX0 + (float) (pl.x * lastScale), r = lastX0 + (float) ((pl.x + pl.len) * lastScale);
            float t = lastIs1d ? lastY0 : lastY0 + (float) (pl.y * lastScale);
            float b = lastIs1d ? lastY0 + lastBarH : lastY0 + (float) ((pl.y + pl.wid) * lastScale);
            if (x >= l && x <= r && y >= t && y <= b) return k;
        }
        return -1;
    }

    private void drawHatch(Canvas c, RectF r, float step) {
        c.save();
        c.clipRect(r);
        for (float d = -r.height(); d < r.width(); d += step) c.drawLine(r.left + d, r.bottom, r.left + d + r.height(), r.top, hatch);
        c.restore();
    }

    /** Centered one- or two-line label, shrunk to fit; skipped when the box is too small to read. */
    private void label(Canvas c, RectF r, String line1, String line2) {
        float size = Math.min(13 * density, r.height() / (line2 == null ? 1.6f : 2.8f));
        text.setTextSize(size);
        float tw = Math.max(text.measureText(line1), line2 == null ? 0 : text.measureText(line2));
        if (tw > r.width() * 0.92f) {
            size *= r.width() * 0.92f / tw;
            text.setTextSize(size);
        }
        if (size < 5 * density) return;
        text.setTextAlign(Paint.Align.CENTER);
        float cx = r.centerX(), cy = r.centerY();
        if (line2 == null) c.drawText(line1, cx, cy + size / 3, text);
        else {
            c.drawText(line1, cx, cy - size * 0.15f, text);
            c.drawText(line2, cx, cy + size * 1.0f, text);
        }
    }

    /** Renders a pattern into a PNG for reports (white background, margins). Returns {png, width, height}. */
    public static Object[] renderPng(Pattern p, boolean is1d, double trim, Map<String, String> codes, int widthPx) {
        return renderPng(p, is1d, trim, codes, null, widthPx);
    }

    public static Object[] renderPng(Pattern p, boolean is1d, double trim, Map<String, String> codes, Map<String, Integer> colors, int widthPx) {
        return renderPng(p, is1d, trim, codes, colors, null, null, widthPx);
    }

    public static Object[] renderPng(Pattern p, boolean is1d, double trim, Map<String, String> codes, Map<String, Integer> colors,
                                     Map<String, PartDemand> parts, Double profileHeight, int widthPx) {
        float margin = 16;
        float drawW = widthPx - 2 * margin;
        int h = is1d ? (int) (90 + 2 * margin) : (int) Math.ceil(drawW * p.stockWidth / p.stockLength + 2 * margin);
        h = Math.max(60, Math.min(h, widthPx * 3));
        Bitmap bmp = Bitmap.createBitmap(widthPx, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(Color.WHITE);
        PatternRenderer r = new PatternRenderer(1.6f);
        r.setColors(colors);
        r.setParts(parts, profileHeight);
        r.draw(c, p, is1d, trim, codes, margin, margin, drawW, h - 2 * margin);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.PNG, 100, bo);
        bmp.recycle();
        return new Object[]{bo.toByteArray(), widthPx, h};
    }
}
