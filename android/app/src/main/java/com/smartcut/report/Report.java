package com.smartcut.report;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Format-neutral report content: a title, key/value blocks and tables. All lengths in mm. */
public final class Report {
    public String title;
    public final List<String[]> header = new ArrayList<>();       // project id/code, revision, date, units
    public final List<String[]> assumptions = new ArrayList<>();  // kerf, trim, method, rotation, solver version
    public final List<String[]> summary = new ArrayList<>();      // metrics
    public final List<String> notes = new ArrayList<>();
    public final List<Table> tables = new ArrayList<>();
    /** One diagram per pattern (PNG), filled in by the Android renderer; may be empty in tests. */
    public final List<Image> images = new ArrayList<>();

    public static final class Table {
        public final String title;
        public final String sheetName;
        public final List<String> headers;
        public final List<List<Object>> rows = new ArrayList<>();

        public Table(String title, String sheetName, String... headers) {
            this.title = title;
            this.sheetName = sheetName;
            this.headers = Arrays.asList(headers);
        }

        public Table row(Object... cells) {
            rows.add(Arrays.asList(cells));
            return this;
        }
    }

    public static final class Image {
        public final String caption;
        public final byte[] png;
        public final int widthPx, heightPx;

        public Image(String caption, byte[] png, int widthPx, int heightPx) {
            this.caption = caption;
            this.png = png;
            this.widthPx = widthPx;
            this.heightPx = heightPx;
        }
    }

    public Table table(String sheetName) {
        for (Table t : tables) if (t.sheetName.equals(sheetName)) return t;
        return null;
    }
}
