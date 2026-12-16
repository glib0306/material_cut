package com.smartcut.core;

/** One piece cut from a stock item. 1D: x = offset along the bar, len = part length. */
public final class Placement {
    public String partId;
    public double x, y;
    /** Size along X as placed. */
    public double len;
    /** Size along Y as placed (2D). */
    public double wid;
    public boolean rotated;
    /** Turn clockwise in degrees (0/90/180/270). null = 90 if rotated, else 0. */
    public Integer angle;
    /** 1D: the part is turned over (mitre ends swapped). */
    public boolean flip;
    /** 2D straight-cut methods: id of the rectangular blank the shaped part is cut from (shared by a pair). */
    public String blank;

    public Placement() {}

    public Placement(String partId, double x, double y, double len, double wid, boolean rotated) {
        this.partId = partId;
        this.x = x;
        this.y = y;
        this.len = len;
        this.wid = wid;
        this.rotated = rotated;
    }

    public Placement copy() {
        Placement p = new Placement(partId, x, y, len, wid, rotated);
        p.angle = angle;
        p.flip = flip;
        p.blank = blank;
        return p;
    }
}
