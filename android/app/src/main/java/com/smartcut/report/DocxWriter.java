package com.smartcut.report;

import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import java.util.zip.ZipOutputStream;

/**
 * Minimal valid DOCX (WordprocessingML) package written by hand: document, relationships, a small styles part and one
 * PNG per pattern diagram embedded inline with EMU sizes.
 */
public final class DocxWriter {
    private static final long EMU_PER_PX = 9525L;           // 96 dpi
    private static final long MAX_WIDTH_EMU = 5943600L;      // 6.5 in text width (Letter/A4 with 1 in margins)
    private static final long MAX_HEIGHT_EMU = 7315200L;     // 8 in

    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";

    private DocxWriter() {}

    public static void write(OutputStream os, Report r) throws IOException {
        ZipOutputStream z = new ZipOutputStream(os);
        XlsxWriter.put(z, "[Content_Types].xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Default Extension=\"png\" ContentType=\"image/png\"/>"
                + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"
                + "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>"
                + "</Types>");
        XlsxWriter.put(z, "_rels/.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>"
                + "</Relationships>");
        StringBuilder rels = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rIdStyles\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>");
        for (int i = 1; i <= r.images.size(); i++)
            rels.append("<Relationship Id=\"rIdImg").append(i)
                    .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"media/image").append(i).append(".png\"/>");
        rels.append("</Relationships>");
        XlsxWriter.put(z, "word/_rels/document.xml.rels", rels.toString());
        XlsxWriter.put(z, "word/styles.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<w:styles xmlns:w=\"" + W + "\">"
                + "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:cs=\"Calibri\"/><w:sz w:val=\"20\"/></w:rPr></w:rPrDefault>"
                + "<w:pPrDefault><w:pPr><w:spacing w:after=\"80\"/></w:pPr></w:pPrDefault></w:docDefaults>"
                + "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/></w:style>"
                + "<w:style w:type=\"paragraph\" w:styleId=\"Title\"><w:name w:val=\"Title\"/><w:basedOn w:val=\"Normal\"/><w:pPr><w:spacing w:after=\"200\"/></w:pPr>"
                + "<w:rPr><w:b/><w:color w:val=\"1565C0\"/><w:sz w:val=\"36\"/></w:rPr></w:style>"
                + "<w:style w:type=\"paragraph\" w:styleId=\"Heading1\"><w:name w:val=\"heading 1\"/><w:basedOn w:val=\"Normal\"/><w:pPr><w:keepNext/><w:spacing w:before=\"240\" w:after=\"120\"/><w:outlineLvl w:val=\"0\"/></w:pPr>"
                + "<w:rPr><w:b/><w:color w:val=\"1565C0\"/><w:sz w:val=\"28\"/></w:rPr></w:style>"
                + "<w:style w:type=\"table\" w:styleId=\"Grid\"><w:name w:val=\"Grid\"/><w:tblPr><w:tblBorders>"
                + "<w:top w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"999999\"/><w:left w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"999999\"/>"
                + "<w:bottom w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"999999\"/><w:right w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"999999\"/>"
                + "<w:insideH w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"999999\"/><w:insideV w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"999999\"/>"
                + "</w:tblBorders><w:tblCellMar><w:left w:w=\"60\" w:type=\"dxa\"/><w:right w:w=\"60\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr></w:style>"
                + "</w:styles>");
        for (int i = 1; i <= r.images.size(); i++) XlsxWriter.put(z, "word/media/image" + i + ".png", r.images.get(i - 1).png);
        XlsxWriter.put(z, "word/document.xml", documentXml(r));
        z.finish();
    }

    static String documentXml(Report r) {
        StringBuilder b = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<w:document xmlns:w=\"" + W + "\" "
                + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" "
                + "xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\" "
                + "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" "
                + "xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><w:body>");
        para(b, "Title", r.title, false);
        kvTable(b, r.header);
        para(b, "Heading1", "Assumptions", false);
        kvTable(b, r.assumptions);
        para(b, "Heading1", "Summary", false);
        kvTable(b, r.summary);
        if (!r.notes.isEmpty()) {
            para(b, "Heading1", "Notes", false);
            for (String n : r.notes) para(b, null, "• " + n, false);
        }
        for (Report.Table t : r.tables) {
            para(b, "Heading1", t.title, false);
            table(b, t.headers, t.rows);
        }
        if (!r.images.isEmpty()) {
            para(b, "Heading1", "Cutting diagrams", false);
            for (int i = 0; i < r.images.size(); i++) {
                Report.Image img = r.images.get(i);
                para(b, null, img.caption, true);
                image(b, img, i + 1);
            }
        }
        b.append("<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1134\" "
                + "w:header=\"567\" w:footer=\"567\" w:gutter=\"0\"/></w:sectPr></w:body></w:document>");
        return b.toString();
    }

    private static void para(StringBuilder b, String style, String text, boolean bold) {
        b.append("<w:p>");
        if (style != null) b.append("<w:pPr><w:pStyle w:val=\"").append(style).append("\"/></w:pPr>");
        run(b, text, bold);
        b.append("</w:p>");
    }

    private static void run(StringBuilder b, String text, boolean bold) {
        b.append("<w:r>");
        if (bold) b.append("<w:rPr><w:b/></w:rPr>");
        b.append("<w:t xml:space=\"preserve\">").append(Xml.esc(text)).append("</w:t></w:r>");
    }

    private static void kvTable(StringBuilder b, List<String[]> rows) {
        b.append("<w:tbl><w:tblPr><w:tblStyle w:val=\"Grid\"/><w:tblW w:w=\"0\" w:type=\"auto\"/></w:tblPr>");
        b.append("<w:tblGrid><w:gridCol w:w=\"3200\"/><w:gridCol w:w=\"6400\"/></w:tblGrid>");
        for (String[] kv : rows) {
            b.append("<w:tr>");
            cell(b, kv[0], true);
            cell(b, kv.length > 1 ? kv[1] : "", false);
            b.append("</w:tr>");
        }
        b.append("</w:tbl>");
    }

    private static void table(StringBuilder b, List<String> headers, List<List<Object>> rows) {
        b.append("<w:tbl><w:tblPr><w:tblStyle w:val=\"Grid\"/><w:tblW w:w=\"0\" w:type=\"auto\"/></w:tblPr><w:tblGrid>");
        int colW = Math.max(600, 9600 / Math.max(1, headers.size()));
        for (int i = 0; i < headers.size(); i++) b.append("<w:gridCol w:w=\"").append(colW).append("\"/>");
        b.append("</w:tblGrid><w:tr><w:trPr><w:tblHeader/></w:trPr>");
        for (String h : headers) cell(b, h, true);
        b.append("</w:tr>");
        for (List<Object> row : rows) {
            b.append("<w:tr>");
            for (int i = 0; i < headers.size(); i++) cell(b, i < row.size() ? fmtCell(row.get(i)) : "", false);
            b.append("</w:tr>");
        }
        b.append("</w:tbl>");
    }

    public static String fmtCell(Object v) {
        if (v == null) return "";
        if (v instanceof Double) return com.smartcut.core.Units.num((Double) v);
        return String.valueOf(v);
    }

    private static void cell(StringBuilder b, String text, boolean bold) {
        b.append("<w:tc><w:p>");
        run(b, text, bold);
        b.append("</w:p></w:tc>");
    }

    private static void image(StringBuilder b, Report.Image img, int n) {
        long cx = img.widthPx * EMU_PER_PX, cy = img.heightPx * EMU_PER_PX;
        if (cx > MAX_WIDTH_EMU) {
            cy = cy * MAX_WIDTH_EMU / cx;
            cx = MAX_WIDTH_EMU;
        }
        if (cy > MAX_HEIGHT_EMU) {
            cx = cx * MAX_HEIGHT_EMU / cy;
            cy = MAX_HEIGHT_EMU;
        }
        b.append("<w:p><w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">")
                .append("<wp:extent cx=\"").append(cx).append("\" cy=\"").append(cy).append("\"/>")
                .append("<wp:docPr id=\"").append(n).append("\" name=\"Pattern ").append(n).append("\"/>")
                .append("<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">")
                .append("<pic:pic><pic:nvPicPr><pic:cNvPr id=\"").append(n).append("\" name=\"image").append(n).append(".png\"/><pic:cNvPicPr/></pic:nvPicPr>")
                .append("<pic:blipFill><a:blip r:embed=\"rIdImg").append(n).append("\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>")
                .append("<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"").append(cx).append("\" cy=\"").append(cy).append("\"/></a:xfrm>")
                .append("<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr></pic:pic>")
                .append("</a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>");
    }
}
