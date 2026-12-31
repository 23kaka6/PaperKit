package com.torchv.documentintelligence.infrastructure.office;

import com.torchv.documentintelligence.domain.DocumentBuilder;
import com.torchv.documentintelligence.domain.MarkdownTable;
import com.torchv.documentintelligence.domain.model.BlockType;
import com.torchv.documentintelligence.domain.model.ParsedDocument;
import java.util.stream.Collectors;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.hwpf.usermodel.Range;
import org.apache.poi.hwpf.usermodel.Table;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;

final class WordParser {
    private WordParser() {}

    static ParsedDocument parse(XWPFDocument doc) {
        DocumentBuilder out = new DocumentBuilder("docx");
        out.nextPage();
        for (var element : doc.getBodyElements()) {
            if (element instanceof XWPFParagraph paragraph) {
                String style = paragraph.getStyle();
                if (style != null && doc.getStyles() != null && doc.getStyles().getStyle(style) != null) {
                    style = doc.getStyles().getStyle(style).getName();
                }
                String text = paragraph.getRuns().stream().map(XWPFRun::text).collect(Collectors.joining());
                out.add(type(style), text);
            } else if (element instanceof XWPFTable table) {
                int width = table.getRows().stream().mapToInt(row -> row.getTableCells().size()).max().orElse(0);
                MarkdownTable markdown = new MarkdownTable(width);
                for (var row : table.getRows()) {
                    var cells = row.getTableCells();
                    markdown.row(col -> col < cells.size() ? cells.get(col).getText() : "");
                }
                markdown.writeTo(out);
            }
        }
        return out.build();
    }

    static ParsedDocument parse(HWPFDocument doc) {
        DocumentBuilder out = new DocumentBuilder("doc");
        out.nextPage();
        Range range = doc.getRange();
        for (int i = 0; i < range.numParagraphs();) {
            var paragraph = range.getParagraph(i);
            if (paragraph.isInTable()) {
                Table table = range.getTable(paragraph);
                int width = 0;
                for (int r = 0; r < table.numRows(); r++) {
                    width = Math.max(width, table.getRow(r).numCells());
                }
                MarkdownTable markdown = new MarkdownTable(width);
                for (int r = 0; r < table.numRows(); r++) {
                    var row = table.getRow(r);
                    markdown.row(col -> col < row.numCells() ? clean(row.getCell(col).text()) : "");
                }
                markdown.writeTo(out);
                i += Math.max(1, table.numParagraphs());
            } else {
                var style = doc.getStyleSheet().getStyleDescription(paragraph.getStyleIndex());
                out.add(type(style == null ? null : style.getName()), clean(paragraph.text()));
                i++;
            }
        }
        return out.build();
    }

    private static String clean(String text) {
        return Range.stripFields(text).replaceAll("[\\x00-\\x08\\x0E-\\x1F]", "").replace('\r', '\n').strip();
    }

    private static BlockType type(String style) {
        return style != null && style.matches("(?iu)(?:heading|title|标题)\\s*\\d*")
                ? BlockType.HEADING : BlockType.TEXT;
    }
}
