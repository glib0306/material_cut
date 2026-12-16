package com.smartcut.core;

/** Stock available for cutting (new bars/sheets or remnants). Unknown price stays null, never 0. */
public final class StockItem {
    public String id;
    public String materialId;
    public String kind;
    /** Length (1D bar length or 2D sheet length along X), mm. */
    public double length;
    /** 2D only: sheet width along Y, mm. */
    public Double width;
    /** Integer quantity; kept as double so the validator can reject fractions read from input. */
    public double quantity;
    public Double unitPrice;
    public String currency;
    public boolean isRemnant;
    public String label;

    public StockItem() {}

    public StockItem(String id, String materialId, String kind, double length, Double width, double quantity) {
        this.id = id;
        this.materialId = materialId;
        this.kind = kind;
        this.length = length;
        this.width = width;
        this.quantity = quantity;
    }

    public int qty() {
        return (int) quantity;
    }

    public StockItem copy() {
        StockItem s = new StockItem(id, materialId, kind, length, width, quantity);
        s.unitPrice = unitPrice;
        s.currency = currency;
        s.isRemnant = isRemnant;
        s.label = label;
        return s;
    }
}
