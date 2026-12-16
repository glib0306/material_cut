package com.smartcut.core;

public final class Shortage {
    public String partId;
    public String name;
    public int required, produced, missing;

    public Shortage() {}

    public Shortage(String partId, String name, int required, int produced, int missing) {
        this.partId = partId;
        this.name = name;
        this.required = required;
        this.produced = produced;
        this.missing = missing;
    }
}
