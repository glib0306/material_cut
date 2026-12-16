package com.smartcut.core;

/** A material type. Materials with different thickness never mix. */
public final class Material {
    public String id;
    public String name;
    /** "1d" or "2d". */
    public String kind;
    /** Thickness in mm (2D) or profile code (1D); null when not set. */
    public Double thickness;
    public boolean hasGrain;
    /** 1D only: profile height (mm) across which mitre cuts run; needed for parts with mitre ends. null = not set. */
    public Double profileHeight;

    public Material() {}

    public Material(String id, String name, String kind) {
        this.id = id;
        this.name = name;
        this.kind = kind;
    }
}
