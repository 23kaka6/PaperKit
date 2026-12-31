package com.torchv.documentintelligence.infrastructure.pdf;

import com.torchv.documentintelligence.domain.DocumentBuilder;
import com.torchv.documentintelligence.domain.MarkdownTable;
import com.torchv.documentintelligence.domain.model.BoundingBox;
import com.torchv.documentintelligence.infrastructure.ocr.OcrService.Span;
import com.torchv.documentintelligence.infrastructure.pdf.PdfDocumentParser.RawText;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Shared reading order for scanned pages and standalone images. */
public final class OcrLayout {
    private OcrLayout() {}

    public static void write(DocumentBuilder out, List<Span> spans) {
        var rows = rows(spans);
        writeRows(out, rows, rows, true);
    }

    static void writeNative(DocumentBuilder out, List<List<RawText>> glyphs) {
        var cells = glyphs.stream().map(PdfColumnLayout::cells).toList();
        writeRows(out, glyphs, cells, false);
    }

    private static void writeRows(DocumentBuilder out, List<List<RawText>> original,
                                  List<List<RawText>> rows, boolean scanned) {
        int start = 0;
        for (int i = 0; i < rows.size();) {
            List<RawText> first = rows.get(i);
            int end = i + 1;
            if (first.size() >= 3) {
                while (end < rows.size() && aligned(first, rows.get(end - 1), rows.get(end))) end++;
            }
            if (end - i < 3) {
                i++;
                continue;
            }
            writeText(out, original.subList(start, i), scanned);
            MarkdownTable table = new MarkdownTable(first.size());
            BoundingBox bounds = null;
            for (var row : rows.subList(i, end)) {
                table.row(col -> row.get(col).text());
                for (RawText cell : row) {
                    var box = new BoundingBox(cell.x(), cell.y(), cell.xEnd(), cell.y() + cell.height());
                    bounds = bounds == null ? box : bounds.union(box);
                }
            }
            table.writeTo(out, bounds);
            start = end;
            i = end;
        }
        writeText(out, original.subList(start, rows.size()), scanned);
    }

    private static void writeText(DocumentBuilder out, List<List<RawText>> rows, boolean scanned) {
        if (!rows.isEmpty()) PdfDocumentParser.writePage(out, PdfColumnLayout.layout(rows), scanned);
    }

    private static List<List<RawText>> rows(List<Span> spans) {
        List<List<RawText>> rows = new ArrayList<>();
        float center = 0;
        for (Span span : spans.stream().sorted(Comparator.comparingDouble(s -> centerY(s.box()))).toList()) {
            BoundingBox box = span.box();
            float h = Math.max(1, box.y1() - box.y0());
            float y = centerY(box);
            if (rows.isEmpty() || y - center > h * .55f) {
                rows.add(new ArrayList<>());
                center = y;
            }
            var row = rows.get(rows.size() - 1);
            row.add(new RawText(box.y0(), box.x0(), box.x1(), span.text(), h));
            center += (y - center) / row.size();
        }
        rows.forEach(row -> row.sort(Comparator.comparingDouble(RawText::x)));
        return rows;
    }

    private static float centerY(BoundingBox box) {
        return (box.y0() + box.y1()) * .5f;
    }

    // Repeated left, right or center alignment. Leave ambiguous layouts as plain text.
    private static boolean aligned(List<RawText> first, List<RawText> previous, List<RawText> next) {
        if (first.size() != next.size()) return false;
        for (int i = 0; i < first.size(); i++) {
            RawText a = first.get(i), b = next.get(i);
            float unit = Math.max(a.height(), b.height());
            float left = a.x() - b.x(), right = a.xEnd() - b.xEnd();
            if (b.y() - previous.get(i).y() > 5 * unit
                    || Math.min(Math.min(Math.abs(left), Math.abs(right)), Math.abs(left + right) / 2) > unit) {
                return false;
            }
        }
        return true;
    }
}
