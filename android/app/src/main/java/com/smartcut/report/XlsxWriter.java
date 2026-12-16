package com.smartcut.report;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Minimal valid XLSX (SpreadsheetML) package written by hand with java.util.zip; strings as inlineStr. */
public final class XlsxWriter {
    private static final Charset UTF8 = Charset.forName("UTF-8");

    public static final class Sheet {
        public final String name;
        public final List<List<Object>> rows = new ArrayList<>();
        /** Row indexes (0-based) shown bold (header rows). */
        public final List<Integer> boldRows = new ArrayList<>();

        public Sheet(String name) {
            this.name = name.length() > 31 ? name.substring(0, 31) : name;
        }

        public Sheet header(List<String> cells) {
            boldRows.add(rows.size());
            rows.add(new ArrayList<Object>(cells));
            return this;
        }

        public Sheet row(List<Object> cells) {
            rows.add(cells);
            return this;
        }
    }

    private XlsxWriter() {}

    /** Sheets of a report: Summary, Parts, Patterns, Placements, Stock, Remnants (+ Shortages when present). */
    public static List<Sheet> sheetsFor(Report r) {
        List<Sheet> out = new ArrayList<>();
        Sheet sum = new Sheet("Summary");
        sum.header(java.util.Arrays.asList(r.title, ""));
        for (String[] kv : r.header) sum.row(java.util.Arrays.<Object>asList(kv[0], kv[1]));
        sum.row(new ArrayList<Object>());
        sum.header(java.util.Arrays.asList("Assumptions", ""));
        for (String[] kv : r.assumptions) sum.row(java.util.Arrays.<Object>asList(kv[0], kv[1]));
        sum.row(new ArrayList<Object>());
        sum.header(java.util.Arrays.asList("Summary metrics", ""));
        for (String[] kv : r.summary) sum.row(java.util.Arrays.<Object>asList(kv[0], kv[1]));
        if (!r.notes.isEmpty()) {
            sum.row(new ArrayList<Object>());
            sum.header(java.util.Arrays.asList("Notes", ""));
            for (String n : r.notes) sum.row(java.util.Arrays.<Object>asList(n));
        }
        out.add(sum);
        for (Report.Table t : r.tables) {
            Sheet s = new Sheet(t.sheetName);
            s.header(t.headers);
            for (List<Object> row : t.rows) s.row(row);
            out.add(s);
        }
        return out;
    }

    public static void write(OutputStream os, List<Sheet> sheets) throws IOException {
        ZipOutputStream z = new ZipOutputStream(os);
        StringBuilder ct = new StringBuilder();
        ct.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
                .append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
                .append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
                .append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
                .append("<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>")
                .append("<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>");
        for (int i = 1; i <= sheets.size(); i++)
            ct.append("<Override PartName=\"/xl/worksheets/sheet").append(i)
                    .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
        ct.append("</Types>");
        put(z, "[Content_Types].xml", ct.toString());
        put(z, "_rels/.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
                + "</Relationships>");
        StringBuilder wb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
                + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>");
        StringBuilder rels = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
        for (int i = 1; i <= sheets.size(); i++) {
            wb.append("<sheet name=\"").append(Xml.esc(sheets.get(i - 1).name)).append("\" sheetId=\"").append(i).append("\" r:id=\"rId").append(i).append("\"/>");
            rels.append("<Relationship Id=\"rId").append(i)
                    .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet").append(i).append(".xml\"/>");
        }
        int st = sheets.size() + 1;
        rels.append("<Relationship Id=\"rId").append(st)
                .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>");
        wb.append("</sheets></workbook>");
        rels.append("</Relationships>");
        put(z, "xl/workbook.xml", wb.toString());
        put(z, "xl/_rels/workbook.xml.rels", rels.toString());
        put(z, "xl/styles.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                + "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>"
                + "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills>"
                + "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>"
                + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                + "<cellXfs count=\"2\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>"
                + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/></cellXfs>"
                + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>"
                + "</styleSheet>");
        for (int i = 1; i <= sheets.size(); i++) put(z, "xl/worksheets/sheet" + i + ".xml", sheetXml(sheets.get(i - 1)));
        z.finish();
    }

    static String col(int c) {
        StringBuilder sb = new StringBuilder();
        c++;
        while (c > 0) {
            int m = (c - 1) % 26;
            sb.insert(0, (char) ('A' + m));
            c = (c - 1) / 26;
        }
        return sb.toString();
    }

    private static String sheetXml(Sheet s) {
        StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">");
        int cols = 1;
        for (List<Object> r : s.rows) cols = Math.max(cols, r.size());
        sb.append("<cols><col min=\"1\" max=\"").append(cols).append("\" width=\"20\" customWidth=\"1\"/></cols><sheetData>");
        for (int r = 0; r < s.rows.size(); r++) {
            boolean bold = s.boldRows.contains(r);
            sb.append("<row r=\"").append(r + 1).append("\">");
            List<Object> row = s.rows.get(r);
            for (int c = 0; c < row.size(); c++) {
                Object v = row.get(c);
                if (v == null || "".equals(v)) continue;
                String ref = col(c) + (r + 1);
                String style = bold ? " s=\"1\"" : "";
                if (v instanceof Number && !Double.isNaN(((Number) v).doubleValue()) && !Double.isInfinite(((Number) v).doubleValue())) {
                    double d = ((Number) v).doubleValue();
                    String num = d == Math.rint(d) && Math.abs(d) < 1e15 ? Long.toString((long) d) : String.format(Locale.US, "%s", d);
                    sb.append("<c r=\"").append(ref).append("\"").append(style).append("><v>").append(num).append("</v></c>");
                } else {
                    sb.append("<c r=\"").append(ref).append("\" t=\"inlineStr\"").append(style).append("><is><t xml:space=\"preserve\">")
                            .append(Xml.esc(String.valueOf(v))).append("</t></is></c>");
                }
            }
            sb.append("</row>");
        }
        sb.append("</sheetData></worksheet>");
        return sb.toString();
    }

    static void put(ZipOutputStream z, String name, String content) throws IOException {
        put(z, name, content.getBytes(UTF8));
    }

    static void put(ZipOutputStream z, String name, byte[] content) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(content);
        z.closeEntry();
    }
}
