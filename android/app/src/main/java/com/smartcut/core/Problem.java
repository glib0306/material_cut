package com.smartcut.core;

import java.util.ArrayList;
import java.util.List;

public final class Problem {
    public String kind;
    public List<Material> materials = new ArrayList<>();
    public List<StockItem> stock = new ArrayList<>();
    public List<PartDemand> parts = new ArrayList<>();
    public SolverSettings settings = new SolverSettings();

    public Material material(String id) {
        for (Material m : materials) if (m.id.equals(id)) return m;
        return null;
    }
}
