package com.smartcut.core;

public final class Remnant {
    public double x, y, len, wid;
    /** true = at least minRemnant on its short side / length; kept in inventory. */
    public boolean reusable;

    public Remnant() {}

    public Remnant(double x, double y, double len, double wid, boolean reusable) {
        this.x = x;
        this.y = y;
        this.len = len;
        this.wid = wid;
        this.reusable = reusable;
    }
}
