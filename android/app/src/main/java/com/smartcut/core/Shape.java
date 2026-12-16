package com.smartcut.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Part outline (2D) or end cuts (1D), port of ShapeSpec in shapes.ts. Only the fields of {@link #type} are used:
 * <ul>
 *   <li>rect, circle, ellipse: none</li>
 *   <li>triangle: apex (0..1)</li>
 *   <li>trapezoid: top, offset</li>
 *   <li>parallelogram: offset</li>
 *   <li>polygon: sides</li>
 *   <li>arch: rise</li>
 *   <li>lshape: cutLength, cutWidth</li>
 *   <li>custom: points</li>
 *   <li>miter (1D only): left, right (degrees)</li>
 * </ul>
 * Missing numeric fields are NaN (like undefined in the TypeScript engine, so validation rejects them).
 */
public final class Shape {
    public static final String RECT = "rect", TRIANGLE = "triangle", TRAPEZOID = "trapezoid", PARALLELOGRAM = "parallelogram",
            CIRCLE = "circle", ELLIPSE = "ellipse", POLYGON = "polygon", ARCH = "arch", LSHAPE = "lshape", CUSTOM = "custom",
            MITER = "miter";

    public String type = RECT;
    public double apex = Double.NaN, top = Double.NaN, offset = Double.NaN, sides = Double.NaN, rise = Double.NaN,
            cutLength = Double.NaN, cutWidth = Double.NaN, left = Double.NaN, right = Double.NaN;
    /** custom: outline points [x, y] in mm. */
    public List<double[]> points = new ArrayList<>();

    public Shape() {}

    public Shape(String type) {
        this.type = type;
    }

    public static Shape rect() {
        return new Shape(RECT);
    }

    public static Shape triangle(double apex) {
        Shape s = new Shape(TRIANGLE);
        s.apex = apex;
        return s;
    }

    public static Shape trapezoid(double top, double offset) {
        Shape s = new Shape(TRAPEZOID);
        s.top = top;
        s.offset = offset;
        return s;
    }

    public static Shape parallelogram(double offset) {
        Shape s = new Shape(PARALLELOGRAM);
        s.offset = offset;
        return s;
    }

    public static Shape polygon(double sides) {
        Shape s = new Shape(POLYGON);
        s.sides = sides;
        return s;
    }

    public static Shape arch(double rise) {
        Shape s = new Shape(ARCH);
        s.rise = rise;
        return s;
    }

    public static Shape lshape(double cutLength, double cutWidth) {
        Shape s = new Shape(LSHAPE);
        s.cutLength = cutLength;
        s.cutWidth = cutWidth;
        return s;
    }

    public static Shape miter(double left, double right) {
        Shape s = new Shape(MITER);
        s.left = left;
        s.right = right;
        return s;
    }

    public static Shape custom(List<double[]> points) {
        Shape s = new Shape(CUSTOM);
        for (double[] p : points) s.points.add(new double[]{p[0], p[1]});
        return s;
    }

    public boolean is(String t) {
        return t.equals(type);
    }

    public Shape copy() {
        Shape s = new Shape(type);
        s.apex = apex;
        s.top = top;
        s.offset = offset;
        s.sides = sides;
        s.rise = rise;
        s.cutLength = cutLength;
        s.cutWidth = cutWidth;
        s.left = left;
        s.right = right;
        for (double[] p : points) s.points.add(new double[]{p[0], p[1]});
        return s;
    }
}
