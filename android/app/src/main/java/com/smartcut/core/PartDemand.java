package com.smartcut.core;

/** One required part type. */
public final class PartDemand {
    public String id;
    public String name;
    public String materialId;
    public String kind;
    public double length;
    /** 2D only. */
    public Double width;
    /** Whole number of 1 or more; kept as double so the validator can reject fractions. */
    public double quantity;
    /** "allowed" or "fixed" ("fixed" forbids 90 degree rotation). */
    public String rotation = "allowed";
    /** Part must follow the material grain (implies no rotation when the material has grain). */
    public boolean followGrain;
    /** Outline (2D) or end cuts (1D). null = rectangle / square ends. length × width is the bounding box. */
    public Shape shape;

    public PartDemand() {}

    public PartDemand(String id, String name, String materialId, String kind, double length, Double width, double quantity) {
        this.id = id;
        this.name = name;
        this.materialId = materialId;
        this.kind = kind;
        this.length = length;
        this.width = width;
        this.quantity = quantity;
    }

    /** Copy with the same fields (the shape object is shared). */
    public PartDemand copy() {
        PartDemand p = new PartDemand(id, name, materialId, kind, length, width, quantity);
        p.rotation = rotation;
        p.followGrain = followGrain;
        p.shape = shape;
        return p;
    }

    public int qty() {
        return (int) quantity;
    }
}
