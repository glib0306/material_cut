package com.smartcut.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import com.smartcut.core.Engine;
import com.smartcut.core.PartDemand;
import com.smartcut.core.Shape;
import com.smartcut.core.Shapes;
import com.smartcut.core.Units;
import com.smartcut.data.UserError;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Shape picker inside the part dialog, mirroring desktop ShapeEditor.tsx: outline type and parameters for sheet parts
 * (2D), end-cut presets and angles for bar parts (1D), a small preview and the validation hints. Values are shown in
 * the display unit; the shape itself is kept in mm.
 */
final class ShapeEditor {
    private static final String[][] PRESETS_1D = {{"Square ends", "90", "90"}, {"Frame 45° / 45°", "45", "45"},
            {"45° / square", "45", "90"}, {"Parallel 45°", "45", "135"}};

    private final Context c;
    private final Fmt f;
    private final LinearLayout root;
    private final EditText lenE, widE;
    private String kind;
    private Double profileHeight;
    private Shape s;

    private final LinearLayout params;
    private final Preview preview;
    private final TextView info;
    private Spinner typeSpinner;
    private EditText fA, fB, fPoints;
    private boolean building;

    private final TextWatcher watcher = new TextWatcher() {
        @Override
        public void beforeTextChanged(CharSequence s, int a, int b, int c) {
        }

        @Override
        public void onTextChanged(CharSequence s, int a, int b, int c) {
        }

        @Override
        public void afterTextChanged(Editable e) {
            if (!building) refresh();
        }
    };

    ShapeEditor(LinearLayout parent, Fmt f, Shape initial, String kind, Double profileHeight, EditText len, EditText wid) {
        this.c = parent.getContext();
        this.f = f;
        this.lenE = len;
        this.widE = wid;
        this.kind = kind;
        this.profileHeight = profileHeight;
        this.s = initial == null ? Shape.rect() : initial.copy();
        root = Ui.vbox(c, 0);
        parent.addView(root);
        params = Ui.vbox(c, 0);
        preview = new Preview(c);
        info = Ui.small(c, "");
        len.addTextChangedListener(watcher);
        wid.addTextChangedListener(watcher);
        rebuild();
    }

    /** The material changed: bar parts keep only square or mitre ends, sheet parts only outlines. */
    void setKind(String kind, Double profileHeight) {
        boolean changed = !kind.equals(this.kind) || (profileHeight == null ? this.profileHeight != null : !profileHeight.equals(this.profileHeight));
        if (!changed) return;
        collect(false);
        this.kind = kind;
        this.profileHeight = profileHeight;
        if (is1d() ? !(s.is(Shape.RECT) || s.is(Shape.MITER)) : s.is(Shape.MITER)) s = Shape.rect();
        rebuild();
    }

    /** The shape to save (null for a plain rectangle). Throws a user error for numbers that do not parse. */
    Shape shape() {
        collect(true);
        return Shapes.isRectShape(s) ? null : s.copy();
    }

    private boolean is1d() {
        return Engine.KIND_1D.equals(kind);
    }

    private double L() {
        Double v = lenient(lenE);
        return v == null ? 0 : f.toMm(v);
    }

    private double W() {
        Double v = lenient(widE);
        return v == null ? 0 : f.toMm(v);
    }

    private static Double lenient(EditText e) {
        try {
            return Ui.num(e, "");
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static double r1(double v) {
        return Math.round(v * 10) / 10.0;
    }

    /** Starting parameters for a newly picked type, as on desktop. */
    private static Shape defaultShape(String t, double L, double W) {
        if (L <= 0) L = 1000;
        if (W <= 0) W = 600;
        switch (t) {
            case Shape.TRIANGLE: return Shape.triangle(0.5);
            case Shape.TRAPEZOID: return Shape.trapezoid(r1(L / 2), r1(L / 4));
            case Shape.PARALLELOGRAM: return Shape.parallelogram(r1(L / 4));
            case Shape.POLYGON: return Shape.polygon(6);
            case Shape.ARCH: return Shape.arch(r1(Math.min(L / 2, W)));
            case Shape.LSHAPE: return Shape.lshape(r1(L / 2), r1(W / 2));
            case Shape.CUSTOM: return Shape.custom(new ArrayList<>(Arrays.asList(new double[]{0, 0}, new double[]{L, 0}, new double[]{L, W}, new double[]{0, W})));
            default: return new Shape(t);
        }
    }

    private String n(double mm) {
        return Double.isNaN(mm) ? "" : f.num(mm);
    }

    private EditText lenField(String label, double mm) {
        EditText e = Ui.field(params, label + " (" + f.unit + ")", n(mm), Ui.NUMBER);
        e.addTextChangedListener(watcher);
        return e;
    }

    private EditText plainField(String label, double v) {
        EditText e = Ui.field(params, label, Double.isNaN(v) ? "" : Units.num(v), Ui.NUMBER);
        e.addTextChangedListener(watcher);
        return e;
    }

    private void hint(String text) {
        params.addView(Ui.small(c, text));
    }

    private void rebuild() {
        building = true;
        root.removeAllViews();
        root.addView(Ui.small(c, is1d() ? "End cuts" : "Part shape"));
        typeSpinner = null;
        if (is1d()) {
            List<View> chips = new ArrayList<>();
            for (final String[] p : PRESETS_1D)
                chips.add(Ui.outlined(c, p[0], v -> {
                    double l = Double.parseDouble(p[1]), r = Double.parseDouble(p[2]);
                    s = l == 90 && r == 90 ? Shape.rect() : Shape.miter(l, r);
                    rebuild();
                }));
            root.addView(Ui.buttonRow(c, chips.get(0), chips.get(1)));
            root.addView(Ui.buttonRow(c, chips.get(2), chips.get(3)));
        } else {
            List<String> labels = new ArrayList<>();
            int sel = 0;
            for (int i = 0; i < Shapes.SHAPES_2D.length; i++) {
                labels.add(Shapes.label(Shapes.SHAPES_2D[i]));
                if (Shapes.SHAPES_2D[i].equals(s.type)) sel = i;
            }
            typeSpinner = Ui.spinner(c, labels, sel);
            typeSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                    String t = Shapes.SHAPES_2D[position];
                    if (t.equals(s.type)) return;
                    s = defaultShape(t, L(), W());
                    rebuildParams();
                    refresh();
                }

                @Override
                public void onNothingSelected(AdapterView<?> parent) {
                }
            });
            root.addView(typeSpinner);
        }
        root.addView(params);
        int hPx = Ui.dp(c, 120);
        root.addView(preview, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, hPx));
        root.addView(info);
        rebuildParams();
        building = false;
        refresh();
    }

    private void rebuildParams() {
        boolean was = building;
        building = true;
        params.removeAllViews();
        fA = fB = fPoints = null;
        final double L = L(), W = W();
        if (is1d()) {
            double l = s.is(Shape.MITER) ? s.left : 90, r = s.is(Shape.MITER) ? s.right : 90;
            fA = plainField("Left end angle (°)", l);
            hint("90° = square. Below 90° the top edge is longer at this end, above 90° the bottom edge.");
            fB = plainField("Right end angle (°)", r);
            if (profileHeight == null || !(profileHeight > 0))
                params.addView(Ui.colored(c, "Set the material's profile height (Materials tab) so mitres can be laid out.", Ui.WARN));
        } else {
            switch (s.type) {
                case Shape.TRIANGLE:
                    fA = lenField("Apex from left edge", L > 0 ? s.apex * L : Double.NaN);
                    hint("Base along the bottom. 0 or the full length = right triangle.");
                    params.addView(Ui.buttonRow(c,
                            Ui.outlined(c, "Right angle left", v -> setParam(Shape.TRIANGLE, 0)),
                            Ui.outlined(c, "Isosceles", v -> setParam(Shape.TRIANGLE, 0.5)),
                            Ui.outlined(c, "Right angle right", v -> setParam(Shape.TRIANGLE, 1))));
                    break;
                case Shape.TRAPEZOID:
                    fA = lenField("Top edge length", s.top);
                    hint("Bottom edge = part length.");
                    fB = lenField("Top edge starts at", s.offset);
                    params.addView(Ui.buttonRow(c, Ui.outlined(c, "Centre the top edge", v -> {
                        collect(false);
                        setParam(Shape.TRAPEZOID, r1((L() - s.top) / 2));
                    })));
                    break;
                case Shape.PARALLELOGRAM:
                    fA = lenField("Slant offset", s.offset);
                    hint("Horizontal shift of the top edge.");
                    break;
                case Shape.POLYGON:
                    fA = plainField("Number of sides", s.sides);
                    break;
                case Shape.ARCH:
                    fA = lenField("Arch height (rise)", s.rise);
                    hint("Half the length = semicircular top.");
                    params.addView(Ui.buttonRow(c, Ui.outlined(c, "Semicircle", v -> setParam(Shape.ARCH, Math.min(L() / 2, W())))));
                    break;
                case Shape.LSHAPE:
                    fA = lenField("Notch length", s.cutLength);
                    hint("The notch is cut from the top-right corner.");
                    fB = lenField("Notch width", s.cutWidth);
                    break;
                case Shape.CIRCLE:
                    hint("Diameter = length; set the width to the same value.");
                    break;
                case Shape.ELLIPSE:
                    hint("The ellipse fills the length × width box.");
                    break;
                case Shape.CUSTOM: {
                    StringBuilder sb = new StringBuilder();
                    for (double[] p : s.points) sb.append(sb.length() == 0 ? "" : "\n").append(f.num(p[0])).append(", ").append(f.num(p[1]));
                    fPoints = Ui.field(params, "Outline points (x, y in " + f.unit + ", one per line)", sb.toString(),
                            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
                    fPoints.setMinLines(5);
                    fPoints.addTextChangedListener(watcher);
                    hint("Y is measured downwards from the top edge. The outline is fitted to the length × width.");
                    params.addView(Ui.buttonRow(c, Ui.outlined(c, "Set size from points", v -> {
                        collect(true);
                        if (s.points.size() < 3) return;
                        double[] b = Shapes.bounds(s.points);
                        lenE.setText(f.num(r1(b[2])));
                        widE.setText(f.num(r1(b[3])));
                    })));
                    break;
                }
                default:
                    break;
            }
        }
        building = was;
    }

    /** A preset button: set the type's main parameter and show it. */
    private void setParam(String type, double v) {
        if (!s.is(type)) return;
        switch (type) {
            case Shape.TRIANGLE: s.apex = v; break;
            case Shape.TRAPEZOID: s.offset = v; break;
            case Shape.ARCH: s.rise = v; break;
            default: break;
        }
        rebuildParams();
        refresh();
    }

    private Double read(EditText e, String what, boolean strict) {
        if (e == null) return null;
        return strict ? Ui.num(e, what) : lenient(e);
    }

    private double mm(EditText e, String what, boolean strict) {
        Double v = read(e, what, strict);
        return v == null ? Double.NaN : f.toMm(v);
    }

    private double raw(EditText e, String what, boolean strict) {
        Double v = read(e, what, strict);
        return v == null ? Double.NaN : v;
    }

    /** Copies the field values into the shape (mm). strict = throw for text that is not a number. */
    private void collect(boolean strict) {
        if (is1d()) {
            if (fA == null) return;
            double l = raw(fA, "Left end angle", strict), r = raw(fB, "Right end angle", strict);
            s = l == 90 && r == 90 ? Shape.rect() : Shape.miter(l, r);
            return;
        }
        switch (s.type) {
            case Shape.TRIANGLE: {
                double ax = mm(fA, "Apex from left edge", strict), L = L();
                if (!Double.isNaN(ax)) s.apex = L > 0 ? Math.max(0, Math.min(1, ax / L)) : 0.5;
                break;
            }
            case Shape.TRAPEZOID:
                s.top = mm(fA, "Top edge length", strict);
                s.offset = mm(fB, "Top edge starts at", strict);
                break;
            case Shape.PARALLELOGRAM:
                s.offset = mm(fA, "Slant offset", strict);
                break;
            case Shape.POLYGON: {
                double v = raw(fA, "Number of sides", strict);
                s.sides = Double.isNaN(v) ? v : Math.round(v);
                break;
            }
            case Shape.ARCH:
                s.rise = mm(fA, "Arch height", strict);
                break;
            case Shape.LSHAPE:
                s.cutLength = mm(fA, "Notch length", strict);
                s.cutWidth = mm(fB, "Notch width", strict);
                break;
            case Shape.CUSTOM:
                if (fPoints != null) s.points = parsePoints(Ui.str(fPoints), strict);
                break;
            default:
                break;
        }
    }

    private List<double[]> parsePoints(String text, boolean strict) {
        List<double[]> out = new ArrayList<>();
        String[] lines = text.split("\r?\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) continue;
            String[] p = line.split("[,;\\s]+");
            try {
                if (p.length < 2) throw new NumberFormatException();
                out.add(new double[]{f.toMm(Double.parseDouble(p[0])), f.toMm(Double.parseDouble(p[1]))});
            } catch (NumberFormatException e) {
                if (strict) throw new UserError("Outline point line " + (i + 1) + ": \"" + line + "\" is not \"x, y\".");
            }
        }
        return out;
    }

    private void refresh() {
        collect(false);
        double L = L(), W = W();
        String text;
        if (is1d()) {
            text = "";
            if (s.is(Shape.MITER) && profileHeight != null && profileHeight > 0 && L > 0) {
                List<String> probs = Shapes.shapeProblems(s, kind, L, 0);
                if (!probs.isEmpty()) text = probs.get(0) + ".";
                else {
                    Shapes.MiterGeo g = Shapes.miterGeometry(part(L, 0), profileHeight, false);
                    text = "Length is the long point. Short edge " + f.len(Math.min(g.topEnd - g.topStart, g.botEnd - g.botStart))
                            + "; takes " + f.len(g.extent) + " of the bar before nesting.";
                }
            }
        } else if (Shapes.isRectShape(s) || L <= 0 || W <= 0) {
            text = "";
        } else {
            List<String> probs = Shapes.shapeProblems(s, kind, L, W);
            if (!probs.isEmpty()) text = Units.join(probs, ".\n") + ".";
            else {
                double area = Shapes.shapeArea(s, L, W);
                text = Shapes.describeShape(s, L, W) + " · area " + Fmt.area(area) + " (" + Math.round(area / (L * W) * 100) + "% of its box). "
                        + "Saw and glass cut it from a rectangular blank; choose CNC on the Optimize tab to nest true outlines.";
            }
        }
        info.setText(text);
        info.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
        preview.invalidate();
    }

    private PartDemand part(double L, double W) {
        PartDemand p = new PartDemand();
        p.id = "preview";
        p.name = "preview";
        p.kind = kind;
        p.length = L;
        p.width = W;
        p.quantity = 1;
        p.shape = s;
        return p;
    }

    /** Outline to draw, in mm (y down), or null when the size is not known yet. */
    private List<double[]> outline() {
        double L = L(), W = W();
        if (is1d()) {
            double h = profileHeight != null && profileHeight > 0 ? profileHeight : 40;
            if (!(s.is(Shape.RECT) || (s.left >= 15 && s.left <= 165 && s.right >= 15 && s.right <= 165))) return null;
            Shapes.MiterGeo g0 = Shapes.miterGeometry(part(Math.max(L, 1), 0), h, false);
            // ends true to angle; long bars are shortened so the ends stay visible
            double need = Math.abs(g0.dL) + Math.abs(g0.dR) + 3 * h;
            double len = L > 0 ? Math.min(L, Math.max(10 * h, need)) : Math.max(10 * h, need);
            Shapes.MiterGeo g = Shapes.miterGeometry(part(len, 0), h, false);
            return Arrays.asList(new double[]{g.topStart, 0}, new double[]{g.topEnd, 0}, new double[]{g.botEnd, h}, new double[]{g.botStart, h});
        }
        if (L <= 0 || W <= 0) {
            L = 1000;
            W = 600;
        }
        try {
            if (!Shapes.shapeProblems(s, kind, L, W).isEmpty() && !s.is(Shape.CUSTOM)) return null;
            if (s.is(Shape.CUSTOM) && s.points.size() < 3) return null;
            return Shapes.shapePolygon(s, L, W);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Small drawing of the outline (2D) or the bar ends (1D). */
    private final class Preview extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG),
                box = new Paint(Paint.ANTI_ALIAS_FLAG);

        Preview(Context c) {
            super(c);
            fill.setColor(0xFFBFDBFE);
            stroke.setColor(0xFF1E3A8A);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(Ui.dp(c, 1.5f));
            box.setColor(Ui.MUTED);
            box.setStyle(Paint.Style.STROKE);
            box.setStrokeWidth(Ui.dp(c, 1));
            box.setPathEffect(new android.graphics.DashPathEffect(new float[]{Ui.dp(c, 4), Ui.dp(c, 3)}, 0));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawColor(Color.WHITE);
            List<double[]> pts = outline();
            if (pts == null || pts.size() < 3) return;
            double[] b = Shapes.bounds(pts);
            double minX = Math.min(0, b[0]), minY = Math.min(0, b[1]);
            double maxX = b[0] + b[2], maxY = b[1] + b[3];
            if (!is1d()) {
                maxX = Math.max(maxX, L() > 0 ? L() : maxX);
                maxY = Math.max(maxY, W() > 0 ? W() : maxY);
            }
            double w = maxX - minX, h = maxY - minY;
            if (!(w > 0 && h > 0)) return;
            float pad = Ui.dp(getContext(), 8);
            double k = Math.min((getWidth() - 2 * pad) / w, (getHeight() - 2 * pad) / h);
            float ox = (float) ((getWidth() - w * k) / 2), oy = (float) ((getHeight() - h * k) / 2);
            if (!is1d() && !Shapes.isRectShape(s))
                canvas.drawRect(ox, oy, (float) (ox + w * k), (float) (oy + h * k), box);
            Path path = new Path();
            for (int i = 0; i < pts.size(); i++) {
                float x = (float) (ox + (pts.get(i)[0] - minX) * k), y = (float) (oy + (pts.get(i)[1] - minY) * k);
                if (i == 0) path.moveTo(x, y);
                else path.lineTo(x, y);
            }
            path.close();
            canvas.drawPath(path, fill);
            canvas.drawPath(path, stroke);
        }
    }
}
