package com.smartcut.report;

import com.smartcut.license.Base64Url;

import java.util.List;

/** Printable HTML version of a {@link Report} with inline PNG diagrams (used with Android PrintManager/WebView). */
public final class HtmlReport {
    private HtmlReport() {}

    public static String render(Report r) {
        StringBuilder b = new StringBuilder("<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>")
                .append(Xml.esc(r.title)).append("</title><style>")
                .append("body{font-family:sans-serif;font-size:10pt;color:#222}h1{color:#1565C0;font-size:16pt}h2{color:#1565C0;font-size:12pt;margin-top:16px}")
                .append("table{border-collapse:collapse;margin:4px 0}td,th{border:1px solid #999;padding:2px 6px;text-align:left}th{background:#E3F2FD}")
                .append("img{max-width:100%;page-break-inside:avoid}.fig{page-break-inside:avoid;margin:8px 0}")
                .append("</style></head><body>");
        b.append("<h1>").append(Xml.esc(r.title)).append("</h1>");
        kv(b, r.header);
        b.append("<h2>Assumptions</h2>");
        kv(b, r.assumptions);
        b.append("<h2>Summary</h2>");
        kv(b, r.summary);
        if (!r.notes.isEmpty()) {
            b.append("<h2>Notes</h2><ul>");
            for (String n : r.notes) b.append("<li>").append(Xml.esc(n)).append("</li>");
            b.append("</ul>");
        }
        for (Report.Table t : r.tables) {
            b.append("<h2>").append(Xml.esc(t.title)).append("</h2><table><tr>");
            for (String h : t.headers) b.append("<th>").append(Xml.esc(h)).append("</th>");
            b.append("</tr>");
            for (List<Object> row : t.rows) {
                b.append("<tr>");
                for (Object c : row) b.append("<td>").append(Xml.esc(DocxWriter.fmtCell(c))).append("</td>");
                b.append("</tr>");
            }
            b.append("</table>");
        }
        if (!r.images.isEmpty()) {
            b.append("<h2>Cutting diagrams</h2>");
            for (Report.Image img : r.images)
                b.append("<div class=\"fig\"><b>").append(Xml.esc(img.caption)).append("</b><br><img src=\"data:image/png;base64,")
                        .append(Base64Url.encode(img.png)).append("\"></div>");
        }
        b.append("</body></html>");
        return b.toString();
    }

    private static void kv(StringBuilder b, List<String[]> rows) {
        b.append("<table>");
        for (String[] kv : rows)
            b.append("<tr><th>").append(Xml.esc(kv[0])).append("</th><td>").append(Xml.esc(kv.length > 1 ? kv[1] : "")).append("</td></tr>");
        b.append("</table>");
    }
}
