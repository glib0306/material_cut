package com.smartcut.core;

/** One straight cut. 1D: at position x. 2D: segment from (x1,y1) to (x2,y2). */
public final class Cut {
    public int seq;
    public double x1, y1, x2, y2;

    public Cut() {}

    public Cut(int seq, double x1, double y1, double x2, double y2) {
        this.seq = seq;
        this.x1 = x1;
        this.y1 = y1;
        this.x2 = x2;
        this.y2 = y2;
    }
}
