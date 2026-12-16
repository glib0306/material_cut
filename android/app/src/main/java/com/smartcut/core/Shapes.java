package com.smartcut.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;

/**
 * Part shapes (any outline), shared by solvers, verifier, diagrams and reports (port of shapes.ts).
 *
 * A 2D part keeps length × width as its bounding box (X × Y); the shape describes the outline inside it.
 * Local coordinates: origin at the top-left of the bounding box, X to the right, Y downwards (as in diagrams).
 * Curves are approximated by polygons that CONTAIN the true curve (circumscribed), so a clearance check on the
 * polygon is never weaker than on the real outline. Areas are exact. Points are double[]{x, y}.
 *
 * A 1D part (bar/profile) may have angled ("mitre") end cuts; see miterGeometry().
 */
public final class Shapes {
    private Shapes() {}

    public static final String[] SHAPES_2D = {Shape.RECT, Shape.TRIANGLE, Shape.TRAPEZOID, Shape.PARALLELOGRAM, Shape.CIRCLE, Shape.ELLIPSE,
            Shape.POLYGON, Shape.ARCH, Shape.LSHAPE, Shape.CUSTOM};

    public static String label(String type) {
        switch (type) {
            case Shape.RECT: return "Rectangle";
            case Shape.TRIANGLE: return "Triangle";
            case Shape.TRAPEZOID: return "Trapezoid";
            case Shape.PARALLELOGRAM: return "Parallelogram";
            case Shape.CIRCLE: return "Circle";
            case Shape.ELLIPSE: return "Ellipse / oval";
            case Shape.POLYGON: return "Regular polygon";
            case Shape.ARCH: return "Arched (window)";
            case Shape.LSHAPE: return "L-shape";
            case Shape.CUSTOM: return "Custom outline";
            case Shape.MITER: return "Mitre ends";
            default: return type;
        }
    }

    public static Shape shapeOf(PartDemand p) {
        return p.shape != null ? p.shape : Shape.rect();
    }

    public static boolean isRectShape(Shape s) {
        return s == null || Shape.RECT.equals(s.type) || (Shape.MITER.equals(s.type) && s.left == 90 && s.right == 90);
    }

    private static final int CURVE_SEGMENTS = 48;

    static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /** Circumscribed polygon of an ellipse centred in the L × W box (edges touch the box at the 4 axis points). */
    private static List<double[]> ellipsePoly(double L, double W, int n) {
        double k = 1 / Math.cos(Math.PI / n);
        List<double[]> pts = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            double a = ((i + 0.5) * 2 * Math.PI) / n;
            pts.add(new double[]{clamp(L / 2 + (L / 2) * k * Math.cos(a), 0, L), clamp(W / 2 + (W / 2) * k * Math.sin(a), 0, W)});
        }
        return pts;
    }

    /** Arch circle radius for chord L and rise h (the centre is at (L/2, R) so the top of the arc is y = 0). */
    private static double archRadius(double L, double h) {
        return (L * L) / 4 / (2 * h) + h / 2;
    }

    private static List<double[]> box(double L, double W) {
        List<double[]> p = new ArrayList<>();
        p.add(new double[]{0, 0});
        p.add(new double[]{L, 0});
        p.add(new double[]{L, W});
        p.add(new double[]{0, W});
        return p;
    }

    private static double[] pt(double x, double y) {
        return new double[]{x, y};
    }

    /** Outline polygon in local coordinates (angle 0), no repeated last point. */
    public static List<double[]> shapePolygon(Shape shape, double L, double W) {
        List<double[]> out = new ArrayList<>();
        switch (shape.type) {
            case Shape.TRIANGLE: {
                double ax = clamp(shape.apex, 0, 1) * L;
                out.add(pt(ax, 0));
                out.add(pt(L, W));
                out.add(pt(0, W));
                return out;
            }
            case Shape.TRAPEZOID: {
                double o = clamp(shape.offset, 0, L), t = clamp(shape.top, 0, L - o);
                out.add(pt(o, 0));
                if (t > 0) out.add(pt(o + t, 0));
                out.add(pt(L, W));
                out.add(pt(0, W));
                return out;
            }
            case Shape.PARALLELOGRAM: {
                double o = clamp(shape.offset, 0, L);
                out.add(pt(o, 0));
                out.add(pt(L, 0));
                out.add(pt(L - o, W));
                out.add(pt(0, W));
                return out;
            }
            case Shape.CIRCLE:
            case Shape.ELLIPSE:
                return ellipsePoly(L, W, CURVE_SEGMENTS);
            case Shape.POLYGON: {
                int n = (int) Math.max(3, Math.min(64, Units.jsRound(shape.sides)));
                // regular polygon with a flat bottom edge, scaled to fill the box exactly
                List<double[]> raw = new ArrayList<>();
                for (int i = 0; i < n; i++) {
                    double a = Math.PI / 2 + Math.PI / n + (2 * Math.PI * i) / n;
                    raw.add(pt(Math.cos(a), Math.sin(a)));
                }
                return fitToBox(raw, L, W);
            }
            case Shape.ARCH: {
                double h = clamp(shape.rise, 0, Math.min(L / 2, W));
                if (!(h > 0)) return box(L, W);
                double R = archRadius(L, h), cy = R;
                double half = Math.asin(clamp(L / 2 / R, -1, 1)); // half the arc angle
                int n = (int) Math.max(8, Units.jsRound((CURVE_SEGMENTS * half) / Math.PI));
                double k = 1 / Math.cos(half / n);
                out.add(pt(L, W));
                out.add(pt(0, W));
                out.add(pt(0, h));
                // arc from the left spring point to the right one, circumscribed between the end points
                for (int i = 0; i < n; i++) {
                    double a = -half + ((i + 0.5) * 2 * half) / n; // angle from the vertical
                    out.add(pt(clamp(L / 2 + R * k * Math.sin(a), 0, L), clamp(cy - R * k * Math.cos(a), 0, W)));
                }
                out.add(pt(L, h));
                return out;
            }
            case Shape.LSHAPE: {
                double cl = clamp(shape.cutLength, 0, L), cw = clamp(shape.cutWidth, 0, W);
                out.add(pt(0, 0));
                out.add(pt(L - cl, 0));
                out.add(pt(L - cl, cw));
                out.add(pt(L, cw));
                out.add(pt(L, W));
                out.add(pt(0, W));
                return out;
            }
            case Shape.CUSTOM: {
                List<double[]> cp = new ArrayList<>();
                for (double[] p : shape.points) cp.add(pt(p[0], p[1]));
                return fitToBox(cp, L, W);
            }
            default:
                return box(L, W);
        }
    }

    /** Translate (and for regular polygons scale) points so their extents are exactly [0,L] × [0,W]. */
    private static List<double[]> fitToBox(List<double[]> pts, double L, double W) {
        double[] b = bounds(pts);
        double sx = b[2] > 0 ? L / b[2] : 1, sy = b[3] > 0 ? W / b[3] : 1;
        List<double[]> out = new ArrayList<>();
        for (double[] p : pts) out.add(pt((p[0] - b[0]) * sx, (p[1] - b[1]) * sy));
        return out;
    }

    /** {x, y, w, h} of the points. */
    public static double[] bounds(List<double[]> pts) {
        double x0 = Double.POSITIVE_INFINITY, y0 = Double.POSITIVE_INFINITY, x1 = Double.NEGATIVE_INFINITY, y1 = Double.NEGATIVE_INFINITY;
        for (double[] p : pts) {
            if (p[0] < x0) x0 = p[0];
            if (p[1] < y0) y0 = p[1];
            if (p[0] > x1) x1 = p[0];
            if (p[1] > y1) y1 = p[1];
        }
        return new double[]{x0, y0, x1 - x0, y1 - y0};
    }

    public static double polygonArea(List<double[]> pts) {
        double a = 0;
        for (int i = 0; i < pts.size(); i++) {
            double[] p = pts.get(i), q = pts.get((i + 1) % pts.size());
            a += p[0] * q[1] - q[0] * p[1];
        }
        return Math.abs(a) / 2;
    }

    /** Exact area of a 2D part (mm²). */
    public static double shapeArea(Shape shape, double L, double W) {
        switch (shape.type) {
            case Shape.CIRCLE:
            case Shape.ELLIPSE:
                return (Math.PI * L * W) / 4;
            case Shape.ARCH: {
                double h = clamp(shape.rise, 0, Math.min(L / 2, W));
                if (!(h > 0)) return L * W;
                double R = archRadius(L, h);
                double theta = 2 * Math.asin(clamp(L / 2 / R, -1, 1));
                return L * (W - h) + (R * R * (theta - Math.sin(theta))) / 2;
            }
            case Shape.RECT:
            case Shape.MITER:
                return L * W;
            default:
                return polygonArea(shapePolygon(shape, L, W));
        }
    }

    public static double partArea(PartDemand p) {
        return shapeArea(shapeOf(p), p.length, Validate.w(p.width));
    }

    /** Bounding box size after turning by angle (clockwise, multiples of 90°). */
    public static double[] turnedSize(double L, double W, int angle) {
        return angle == 90 || angle == 270 ? new double[]{W, L} : new double[]{L, W};
    }

    /** Turn local points (box L × W) by angle clockwise; the result lies in the turned box at the origin. */
    public static List<double[]> turn(List<double[]> pts, double L, double W, int angle) {
        List<double[]> out = new ArrayList<>();
        for (double[] p : pts) {
            switch (angle) {
                case 90: out.add(pt(W - p[1], p[0])); break;
                case 180: out.add(pt(L - p[0], W - p[1])); break;
                case 270: out.add(pt(p[1], L - p[0])); break;
                default: out.add(pt(p[0], p[1])); break;
            }
        }
        return out;
    }

    public static int normAngle(Integer a, boolean rotated) {
        if (a == null) return rotated ? 90 : 0;
        double v = ((((Units.jsRound(a / 90.0) * 90) % 360) + 360) % 360);
        return (int) v;
    }

    /** Outline of a placed part in sheet coordinates. */
    public static List<double[]> placedPolygon(PartDemand part, double x, double y, int angle) {
        double L = part.length, W = Validate.w(part.width);
        List<double[]> out = turn(shapePolygon(shapeOf(part), L, W), L, W, angle);
        for (double[] p : out) {
            p[0] += x;
            p[1] += y;
        }
        return out;
    }

    // ---------------------------------------------------------------- geometry tests

    public static boolean pointInPolygon(double[] pt, List<double[]> poly) {
        boolean inside = false;
        for (int i = 0, j = poly.size() - 1; i < poly.size(); j = i++) {
            double[] a = poly.get(i), b = poly.get(j);
            if ((a[1] > pt[1]) != (b[1] > pt[1]) && pt[0] < ((b[0] - a[0]) * (pt[1] - a[1])) / (b[1] - a[1]) + a[0]) inside = !inside;
        }
        return inside;
    }

    private static double segDist2(double[] p, double[] q, double[] a, double[] b) {
        // squared distance between segments pq and ab
        if (segmentsIntersect(p, q, a, b)) return 0;
        return Math.min(Math.min(ptSegDist2(p, a, b), ptSegDist2(q, a, b)), Math.min(ptSegDist2(a, p, q), ptSegDist2(b, p, q)));
    }

    private static double ptSegDist2(double[] p, double[] a, double[] b) {
        double dx = b[0] - a[0], dy = b[1] - a[1];
        double l2 = dx * dx + dy * dy;
        double t = l2 > 0 ? ((p[0] - a[0]) * dx + (p[1] - a[1]) * dy) / l2 : 0;
        t = Math.max(0, Math.min(1, t));
        double ex = a[0] + t * dx - p[0], ey = a[1] + t * dy - p[1];
        return ex * ex + ey * ey;
    }

    private static double orient(double[] a, double[] b, double[] c) {
        return (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]);
    }

    static boolean segmentsIntersect(double[] p, double[] q, double[] a, double[] b) {
        double d1 = orient(a, b, p), d2 = orient(a, b, q), d3 = orient(p, q, a), d4 = orient(p, q, b);
        return ((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) && ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0));
    }

    /** An outline with its bounding box (sheet coordinates). */
    public static final class Shape2 {
        public final List<double[]> pts;
        public final double x0, y0, x1, y1;

        Shape2(List<double[]> pts, double x0, double y0, double x1, double y1) {
            this.pts = pts;
            this.x0 = x0;
            this.y0 = y0;
            this.x1 = x1;
            this.y1 = y1;
        }
    }

    public static Shape2 mkShape(List<double[]> pts) {
        double[] b = bounds(pts);
        return new Shape2(pts, b[0], b[1], b[0] + b[2], b[1] + b[3]);
    }

    public static boolean tooClose(Shape2 A, Shape2 B, double gap) {
        return tooClose(A, B, gap, 1e-6);
    }

    /** True when the two outlines overlap or are closer than gap (Euclidean clearance). */
    public static boolean tooClose(Shape2 A, Shape2 B, double gap, double eps) {
        if (A.x1 + gap <= B.x0 + eps || B.x1 + gap <= A.x0 + eps || A.y1 + gap <= B.y0 + eps || B.y1 + gap <= A.y0 + eps) return false;
        double gg = Math.max(0, gap - eps);
        double g2 = gg * gg;
        List<double[]> a = A.pts, b = B.pts;
        for (int i = 0; i < a.size(); i++) {
            double[] p = a.get(i), q = a.get((i + 1) % a.size());
            double sx0 = Math.min(p[0], q[0]) - gap, sx1 = Math.max(p[0], q[0]) + gap;
            double sy0 = Math.min(p[1], q[1]) - gap, sy1 = Math.max(p[1], q[1]) + gap;
            if (sx1 < B.x0 || sx0 > B.x1 || sy1 < B.y0 || sy0 > B.y1) continue;
            for (int j = 0; j < b.size(); j++) {
                double[] r = b.get(j), s = b.get((j + 1) % b.size());
                if (Math.max(r[0], s[0]) < sx0 || Math.min(r[0], s[0]) > sx1 || Math.max(r[1], s[1]) < sy0 || Math.min(r[1], s[1]) > sy1) continue;
                if (segDist2(p, q, r, s) < g2 || (gap <= eps && segmentsIntersect(p, q, r, s))) return true;
            }
        }
        // No edges cross or come too close: the outlines are disjoint unless one lies inside the other.
        return strictlyInside(a, b, eps) || strictlyInside(b, a, eps);
    }

    /** True when some vertex of a lies inside b and not on its border (touching is allowed). */
    private static boolean strictlyInside(List<double[]> a, List<double[]> b, double eps) {
        for (double[] v : a) {
            if (!pointInPolygon(v, b)) continue;
            double d = Double.POSITIVE_INFINITY;
            for (int j = 0; j < b.size() && d > eps * eps; j++) d = Math.min(d, ptSegDist2(v, b.get(j), b.get((j + 1) % b.size())));
            if (d > eps * eps) return true;
        }
        return false;
    }

    /** Simple-polygon check (no self-intersections, non-zero area). */
    public static boolean isSimplePolygon(List<double[]> pts) {
        int n = pts.size();
        if (n < 3 || polygonArea(pts) <= 1e-6) return false;
        for (int i = 0; i < n; i++)
            for (int j = i + 1; j < n; j++) {
                if (Math.abs(i - j) <= 1 || (i == 0 && j == n - 1)) continue;
                if (segmentsIntersect(pts.get(i), pts.get((i + 1) % n), pts.get(j), pts.get((j + 1) % n))) return false;
            }
        return true;
    }

    /** Problems with a shape for a part of size L × W (empty = valid). */
    public static List<String> shapeProblems(Shape shape, String kind, double L, double W) {
        List<String> out = new ArrayList<>();
        if (Engine.KIND_1D.equals(kind)) {
            if (shape.is(Shape.RECT)) return out;
            if (!shape.is(Shape.MITER)) {
                out.add("bars can only have square or mitre ends");
                return out;
            }
            for (double a : new double[]{shape.left, shape.right})
                if (!(a >= 15 && a <= 165)) out.add("mitre angles must be between 15° and 165°");
            return out;
        }
        switch (shape.type) {
            case Shape.RECT:
            case Shape.CIRCLE:
            case Shape.ELLIPSE:
                break;
            case Shape.MITER:
                out.add("mitre ends are for bars (1D) only");
                break;
            case Shape.TRIANGLE:
                if (!(shape.apex >= 0 && shape.apex <= 1)) out.add("apex position must be between 0 and 1");
                break;
            case Shape.TRAPEZOID:
                if (!(shape.offset >= 0 && shape.top >= 0 && shape.offset + shape.top <= L + 1e-6)) out.add("the top edge must lie within the length");
                break;
            case Shape.PARALLELOGRAM:
                if (!(shape.offset >= 0 && shape.offset < L)) out.add("the slant offset must be less than the length");
                break;
            case Shape.POLYGON:
                if (!(shape.sides >= 3 && shape.sides <= 64)) out.add("a regular polygon needs 3 to 64 sides");
                break;
            case Shape.ARCH:
                if (!(shape.rise > 0 && shape.rise <= Math.min(L / 2, W) + 1e-6))
                    out.add("arch rise must be > 0 and at most half the length and at most the width");
                break;
            case Shape.LSHAPE:
                if (!(shape.cutLength > 0 && shape.cutLength < L && shape.cutWidth > 0 && shape.cutWidth < W)) out.add("the notch must be smaller than the part");
                break;
            case Shape.CUSTOM: {
                List<double[]> pts = shape.points;
                if (pts == null || pts.size() < 3) {
                    out.add("a custom outline needs at least 3 points");
                    break;
                }
                if (!isSimplePolygon(pts)) out.add("the custom outline crosses itself or has no area");
                double[] b = bounds(pts);
                if (Math.abs(b[2] - L) > 0.1 || Math.abs(b[3] - W) > 0.1)
                    out.add("the outline measures " + Units.num(round1(b[2])) + " × " + Units.num(round1(b[3])) + " mm but the part is "
                            + Units.num(L) + " × " + Units.num(W) + " mm");
                break;
            }
            default:
                break;
        }
        return out;
    }

    static double round1(double v) {
        return Units.jsRound(v * 10) / 10;
    }

    private static String r1(double v) {
        return Units.num(round1(v));
    }

    public static String describeShape(Shape shape) {
        return describeShape(shape, null, null);
    }

    /** Short human description, e.g. "Circle Ø600", "Trapezoid (top 800)". */
    public static String describeShape(Shape shape, Double L, Double W) {
        Shape s = shape != null ? shape : Shape.rect();
        switch (s.type) {
            case Shape.RECT: return "Rectangle";
            case Shape.CIRCLE: return L != null ? "Circle Ø" + r1(L) : "Circle";
            case Shape.TRIANGLE: return s.apex == 0 || s.apex == 1 ? "Right triangle" : s.apex == 0.5 ? "Isosceles triangle" : "Triangle";
            case Shape.TRAPEZOID: return "Trapezoid (top " + r1(s.top) + ")";
            case Shape.PARALLELOGRAM: return "Parallelogram (offset " + r1(s.offset) + ")";
            case Shape.POLYGON: return Units.num(s.sides) + "-sided polygon";
            case Shape.ARCH: return L != null && Math.abs(s.rise - L / 2) < 0.05 ? "Arched, semicircular top" : "Arched (rise " + r1(s.rise) + ")";
            case Shape.LSHAPE: return "L-shape (notch " + r1(s.cutLength) + "×" + r1(s.cutWidth) + ")";
            case Shape.CUSTOM: return "Custom outline (" + s.points.size() + " points)";
            case Shape.MITER: return s.left == 90 && s.right == 90 ? "Square ends" : "Mitre " + r1(s.left) + "° / " + r1(s.right) + "°";
            case Shape.ELLIPSE: return "Ellipse";
            default: return "Rectangle";
        }
    }

    /**
     * Number of cuts needed to shape a part from its rectangular blank (straight-cut methods): one per outline edge
     * that does not lie on the blank's border; a curved outline counts as one contour cut.
     */
    public static int shapingCuts(Shape shape, double L, double W) {
        if (isRectShape(shape)) return 0;
        if (shape.is(Shape.CIRCLE) || shape.is(Shape.ELLIPSE) || shape.is(Shape.ARCH)) return 1;
        List<double[]> pts = shapePolygon(shape, L, W);
        int n = 0;
        for (int i = 0; i < pts.size(); i++) {
            double[] p = pts.get(i), q = pts.get((i + 1) % pts.size());
            boolean onBorder = (Math.abs(p[0] - q[0]) < 1e-6 && (Math.abs(p[0]) < 1e-6 || Math.abs(p[0] - L) < 1e-6))
                    || (Math.abs(p[1] - q[1]) < 1e-6 && (Math.abs(p[1]) < 1e-6 || Math.abs(p[1] - W) < 1e-6));
            if (!onBorder) n++;
        }
        return n;
    }

    // ---------------------------------------------------------------- pairing (straight-cut methods)

    /** Two identical pieces cut head-to-tail from one blank: member a at angle 0, member b at angle 180. */
    public static final class PairPlan {
        /** Blank size holding both pieces. */
        public double length, width;
        /** Member offsets along the blank length and their turn angles. */
        public double ax, bx;
        public int aAngle, bAngle;
        /** Length of the shared slanted cut. */
        public double diagonal;
    }

    /**
     * Two identical pieces with a slanted side can be cut head-to-tail from one rectangular blank, the second turned
     * 180°: right triangles make a rectangle, other triangles and trapezoids a shorter strip. The kerf gap is kept
     * across the shared slanted cut. Returns null when pairing does not save material.
     */
    public static PairPlan pairPlan(Shape shape, double L, double W, double gap) {
        double o, t; // top edge from o to o + t (bottom edge is 0..L)
        if (shape.is(Shape.TRIANGLE)) {
            o = clamp(shape.apex, 0, 1) * L;
            t = 0;
        } else if (shape.is(Shape.TRAPEZOID)) {
            o = shape.offset;
            t = shape.top;
        } else return null;
        // Option R: turned copy to the right, sharing the right side (o+t, 0)-(L, W).
        double sideR = Math.hypot(L - o - t, W);
        double widthR = o + t + L + (gap * sideR) / W;
        // Option L: turned copy to the left, sharing the left side (0, W)-(o, 0).
        double sideL = Math.hypot(o, W);
        double widthL = 2 * L - o + (gap * sideL) / W;
        double best = Math.min(widthR, widthL);
        if (best >= 2 * L + gap - 1e-6) return null;
        PairPlan p = new PairPlan();
        p.width = W;
        p.aAngle = 0;
        p.bAngle = 180;
        if (widthR <= widthL) {
            p.length = widthR;
            p.ax = 0;
            p.bx = widthR - L;
            p.diagonal = sideR;
        } else {
            p.length = widthL;
            p.ax = widthL - L;
            p.bx = 0;
            p.diagonal = sideL;
        }
        return p;
    }

    // ---------------------------------------------------------------- 1D mitre geometry

    public static final class MiterGeo {
        /** Signed offsets: bottom edge starts dL after the top edge and ends dR before it (mm). */
        public double dL, dR;
        /** Positions relative to the extent start. */
        public double topStart, topEnd, botStart, botEnd;
        /** Total extent along the bar. */
        public double extent;
        /** Area-equivalent length (average of the two edges). */
        public double netLength;
        /** Cut angles (deg, 0..90 measured from the bar axis) at the left and right ends. */
        public double leftAngle, rightAngle;

        /** Square-ended stand-in of the given length. */
        static MiterGeo square(double len) {
            MiterGeo g = new MiterGeo();
            g.topStart = 0;
            g.topEnd = len;
            g.botStart = 0;
            g.botEnd = len;
            g.extent = len;
            g.netLength = len;
            g.leftAngle = 90;
            g.rightAngle = 90;
            return g;
        }
    }

    private static double cot(double deg) {
        return Math.abs(deg - 90) < 1e-9 ? 0 : 1 / Math.tan((deg * Math.PI) / 180);
    }

    private static double ang(double h, double d) {
        return Math.abs(d) < 1e-9 ? 90 : (Math.atan(h / Math.abs(d)) * 180) / Math.PI;
    }

    /**
     * Geometry of a bar part with mitred ends. length is the long-point length (the longer edge). h = profile
     * height (the dimension across which the mitre runs). flip turns the part over (180° in the cut plane), which swaps
     * and mirrors the ends so neighbouring mitres can share one cut.
     */
    public static MiterGeo miterGeometry(PartDemand part, double h, boolean flip) {
        Shape s = shapeOf(part);
        double left = s.is(Shape.MITER) ? s.left : 90, right = s.is(Shape.MITER) ? s.right : 90;
        double dL = h * cot(left), dR = h * cot(right);
        if (flip) {
            double a = dL;
            dL = -dR;
            dR = -a;
        }
        double L = part.length;
        // top length Lt, bottom length Lb = Lt - dL - dR; the longer one equals L
        double Lt = dL + dR >= 0 ? L : L + dL + dR;
        double ts = 0, te = Lt, bs = dL, be = Lt - dR;
        double lo = Math.min(ts, bs), hi = Math.max(te, be);
        MiterGeo g = new MiterGeo();
        g.dL = dL;
        g.dR = dR;
        g.topStart = ts - lo;
        g.topEnd = te - lo;
        g.botStart = bs - lo;
        g.botEnd = be - lo;
        g.extent = hi - lo;
        g.netLength = (Lt + (Lt - dL - dR)) / 2;
        g.leftAngle = ang(h, dL);
        g.rightAngle = ang(h, dR);
        return g;
    }

    /** Kerf measured along the bar for a cut at angleDeg degrees to the bar axis. */
    public static double kerfAlong(double kerf, double angleDeg) {
        return kerf / Math.sin((Math.max(1, Math.min(90, angleDeg)) * Math.PI) / 180);
    }

    // ---------------------------------------------------------------- text form (CSV import)

    private static final Map<String, String> TYPE_ALIASES = new HashMap<>();

    static {
        String[][] a = {
                {"", "rect"}, {"rect", "rect"}, {"rectangle", "rect"}, {"square", "rect"}, {"box", "rect"},
                {"triangle", "triangle"}, {"right triangle", "triangle"}, {"right-triangle", "triangle"}, {"isosceles", "triangle"},
                {"trapezoid", "trapezoid"}, {"trapezium", "trapezoid"}, {"parallelogram", "parallelogram"},
                {"circle", "circle"}, {"disc", "circle"}, {"disk", "circle"}, {"round", "circle"}, {"ellipse", "ellipse"}, {"oval", "ellipse"},
                {"polygon", "polygon"}, {"hexagon", "polygon"}, {"octagon", "polygon"}, {"pentagon", "polygon"},
                {"arch", "arch"}, {"arched", "arch"}, {"l-shape", "lshape"}, {"lshape", "lshape"}, {"l", "lshape"},
                {"custom", "custom"}, {"outline", "custom"}, {"miter", "miter"}, {"mitre", "miter"},
        };
        for (String[] x : a) TYPE_ALIASES.put(x[0], x[1]);
    }

    private static final java.util.regex.Pattern KV = java.util.regex.Pattern.compile("([a-z_]+)\\s*[=:]\\s*(-?\\d+(?:\\.\\d+)?)",
            java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern NUM = java.util.regex.Pattern.compile("-?\\d+(?:\\.\\d+)?");
    private static final java.util.regex.Pattern RIGHT = java.util.regex.Pattern.compile("right\\s*=?\\s*(r|1)");

    /**
     * Shape from an import cell pair, e.g. ("trapezoid", "top=600; offset=300"), ("right triangle", ""), ("hexagon", ""),
     * ("mitre", "45/45"), ("custom", "0,0 500,0 250,400"). Returns null for a rectangle. Throws IllegalArgumentException
     * with a readable message when the text cannot be used.
     */
    public static Shape parseShapeText(String typeText, String paramText, double L, double W) {
        final String t = typeText.trim().toLowerCase(Locale.ROOT);
        String type = TYPE_ALIASES.get(t);
        if (type == null) throw new IllegalArgumentException("unknown shape \"" + typeText + "\"");
        String p = paramText == null ? "" : paramText.trim();
        final Map<String, Double> kv = new LinkedHashMap<>();
        Matcher m = KV.matcher(p);
        while (m.find()) kv.put(m.group(1).toLowerCase(Locale.ROOT), Double.parseDouble(m.group(2)));
        final List<Double> nums = new ArrayList<>();
        Matcher n = NUM.matcher(p);
        while (n.find()) nums.add(Double.parseDouble(n.group()));
        Need need = new Need(typeText, kv, nums);
        switch (type) {
            case "rect": return null;
            case "triangle": {
                if (t.contains("right")) {
                    Double ak = kv.get("apex");
                    return Shape.triangle((ak != null && ak == 1) || RIGHT.matcher(p).find() ? 1 : 0);
                }
                if (t.equals("isosceles")) return Shape.triangle(0.5);
                double ax = kv.containsKey("apex_x") ? kv.get("apex_x") / L : need.get("apex", 0, 0.5);
                return Shape.triangle(ax);
            }
            case "trapezoid": {
                double top = need.get("top", 0, null);
                return Shape.trapezoid(top, need.get("offset", 1, (L - need.get("top", 0, null)) / 2));
            }
            case "parallelogram": return Shape.parallelogram(need.get("offset", 0, null));
            case "circle": return new Shape(Shape.CIRCLE);
            case "ellipse": return new Shape(Shape.ELLIPSE);
            case "polygon": {
                double named = t.equals("hexagon") ? 6 : t.equals("octagon") ? 8 : t.equals("pentagon") ? 5 : 0;
                return Shape.polygon(named != 0 ? named : need.get("sides", 0, null));
            }
            case "arch": return Shape.arch(need.get("rise", 0, Math.min(L / 2, W)));
            case "lshape": return Shape.lshape(need.get("cut_length", 0, null), need.get("cut_width", 1, null));
            case "miter": {
                double left = need.get("left", 0, null);
                return Shape.miter(left, need.get("right", 1, need.get("left", 0, null)));
            }
            case "custom": {
                if (nums.size() < 6 || nums.size() % 2 != 0) throw new IllegalArgumentException("a custom outline needs x,y pairs for at least 3 points");
                List<double[]> pts = new ArrayList<>();
                for (int i = 0; i < nums.size(); i += 2) pts.add(pt(nums.get(i), nums.get(i + 1)));
                return Shape.custom(pts);
            }
            default:
                return null;
        }
    }

    private static final class Need {
        final String typeText;
        final Map<String, Double> kv;
        final List<Double> nums;

        Need(String typeText, Map<String, Double> kv, List<Double> nums) {
            this.typeText = typeText;
            this.kv = kv;
            this.nums = nums;
        }

        double get(String k, int i, Double dflt) {
            Double v = kv.containsKey(k) ? kv.get(k) : kv.isEmpty() && i < nums.size() ? nums.get(i) : dflt;
            if (v == null || v.isNaN() || v.isInfinite()) throw new IllegalArgumentException("shape \"" + typeText + "\" needs " + k);
            return v;
        }
    }
}
