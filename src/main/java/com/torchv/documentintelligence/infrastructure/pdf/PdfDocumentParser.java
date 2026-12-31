package com.torchv.documentintelligence.infrastructure.pdf;

import com.torchv.documentintelligence.domain.DocumentBuilder;
import com.torchv.documentintelligence.domain.model.BlockType;
import com.torchv.documentintelligence.domain.model.BoundingBox;
import com.torchv.documentintelligence.domain.model.ParsedDocument;
import com.torchv.documentintelligence.infrastructure.ocr.OcrService.Span;
import com.torchv.documentintelligence.infrastructure.pdf.PdfColumnLayout.Line;
import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

public final class PdfDocumentParser {
    private static final float LINE_Y_TOLERANCE_PT = 5f;
    private static final Pattern CAPTION = Pattern.compile(
            "(?iu)^(?:figure|fig\\.?|table|图|表)\\s*[A-Z]?\\d+[a-z]?(?:[\\s.:：|．].*)?$");
    private static final Pattern HEADING = Pattern.compile(
            "(?iu)^(?:(?:abstract|introduction|background|methods?|materials and methods|results?|discussion|"
                    + "conclusions?|references|acknowledg(?:e)?ments?|keywords?|summary|overview|contents|"
                    + "摘要|目录|前言|概述|结论|参考文献|附录)\\s*[:：.]?|"
                    + "第[一二三四五六七八九十百零〇\\d]+[章节篇部].{0,70}|"
                    + "(?:[一二三四五六七八九十]+、|\\d+(?:\\.\\d+)*[.)]?\\s+)\\S.{0,100})$");

    private PdfDocumentParser() {}

    @FunctionalInterface
    public interface PageOcr {
        List<Span> read(PDDocument document, int pageIndex) throws IOException;
    }

    public static ParsedDocument parse(byte[] bytes) throws IOException {
        return parse(bytes, false, 0, (doc, index) -> List.of());
    }

    public static ParsedDocument parse(byte[] bytes, boolean force, int minChars, PageOcr ocr) throws IOException {
        DocumentBuilder out = new DocumentBuilder("pdf");
        try (PDDocument document = PdfDocumentLoader.open(bytes, "")) {
            if (force) {
                for (int i = 0; i < document.getNumberOfPages(); i++) {
                    out.nextPage();
                    if (document.getPage(i).hasContents()) OcrLayout.write(out, ocr.read(document, i));
                }
            } else {
                extractPages(document, out, minChars, ocr);
            }
        }
        return out.build();
    }

    static void writePage(DocumentBuilder out, List<Line> lines, boolean scanned) {
        StringBuilder text = new StringBuilder();
        BoundingBox bounds = null;
        Line previous = null;
        BlockType type = null;
        for (Line line : lines) {
            String value = PdfGlyphNormalizer.stripPdfArtifacts(line.text()).strip();
            if (value.isBlank()) {
                continue;
            }
            BlockType next = scanned && previous == null && value.matches("《[^》]{1,60}》")
                    ? BlockType.HEADING : classify(value);
            boolean join = type == next && (type == BlockType.TABLE ||
                    (type == BlockType.TEXT && continues(previous, line, scanned)));
            if (!join && !text.isEmpty()) {
                out.add(type, text.toString(), bounds);
                text.setLength(0);
                bounds = null;
            }
            if (join) {
                if (type == BlockType.TABLE) {
                    text.append('\n');
                } else {
                    DocumentBuilder.appendSeparator(text, value);
                }
            }
            text.append(value);
            BoundingBox box = new BoundingBox(line.x(), line.y(), line.xEnd(), line.y() + line.height());
            bounds = bounds == null ? box : bounds.union(box);
            previous = line;
            type = next;
        }
        if (!text.isEmpty()) {
            out.add(type, text.toString(), bounds);
        }
    }

    private static BlockType classify(String text) {
        if (text.startsWith("|") && text.endsWith("|")) {
            return BlockType.TABLE;
        }
        if (CAPTION.matcher(text).matches()) {
            return BlockType.CAPTION;
        }
        return HEADING.matcher(text).matches() ? BlockType.HEADING : BlockType.TEXT;
    }

    private static boolean continues(Line previous, Line next, boolean scanned) {
        if (next.text().matches("^[-*+•]\\s+.*")) return false;
        float gap = next.y() - previous.y() - previous.height();
        if (scanned) {
            float height = Math.max(previous.height(), next.height());
            float width = previous.xEnd() - previous.x();
            boolean rightAlignedNote = next.x() > previous.x() + width / 2
                    && next.xEnd() - next.x() < width / 2 && gap > height / 2;
            if (rightAlignedNote || gap > height || next.text().matches("^[^：:]{1,12}[：:].+")) {
                return false;
            }
        }
        if (previous.height() > next.height() * 1.4f || next.height() > previous.height() * 1.4f
                || next.y() < previous.y() - 4f || gap > Math.max(24f, previous.height() * 2.2f)) {
            return false;
        }
        return !(previous.text().matches(".*[.!?。！？]$") && next.x() > previous.x() + 14f && gap > 1f);
    }

    private static void extractPages(PDDocument document, DocumentBuilder out, int minChars, PageOcr ocr)
            throws IOException {
        List<RawText> raw = new ArrayList<>();
        class PageStripper extends PDFTextStripper {
            private int processed;
            private double paintedImageArea;

            @Override
            protected void processOperator(Operator operator, List<COSBase> arguments) throws IOException {
                // A printed page number or watermark alone should not hide a scan.
                if (minChars > 0 && ("BI".equals(operator.getName())
                        || ("Do".equals(operator.getName()) && !arguments.isEmpty()
                        && arguments.get(0) instanceof COSName id && getResources() != null
                        && getResources().isImageXObject(id)))) {
                    var m = getGraphicsState().getCurrentTransformationMatrix();
                    paintedImageArea += Math.abs(m.getScaleX() * m.getScaleY() - m.getShearX() * m.getShearY());
                }
                super.processOperator(operator, arguments);
            }

            // PDFBox skips callbacks for pages without a content stream.
            void advanceTo(int pageNumber) {
                while (processed < pageNumber) {
                    out.nextPage();
                    processed++;
                }
            }

            @Override
            protected void endPage(PDPage page) throws IOException {
                advanceTo(getCurrentPageNo());
                var box = page.getCropBox();
                boolean scan = paintedImageArea >= box.getWidth() * box.getHeight() * .25;
                long chars = minChars == 0 ? 0 : raw.stream().flatMapToInt(t -> t.text().codePoints())
                        .filter(Character::isLetterOrDigit).limit(minChars).count();
                List<Span> spans = List.of();
                if (minChars > 0 && (chars == 0 || (scan && chars < minChars))) {
                    spans = ocr.read(document, getCurrentPageNo() - 1);
                }
                if (spans.isEmpty()) {
                    OcrLayout.writeNative(out, clusterRawText(raw));
                } else {
                    OcrLayout.write(out, spans);
                }
                paintedImageArea = 0;
                raw.clear();
                super.endPage(page);
            }

            @Override
            protected void writeString(String text, List<TextPosition> textPositions) {
                if (textPositions == null || textPositions.isEmpty()) {
                    return;
                }
                for (int i = 0; i < textPositions.size(); i++) {
                    TextPosition tp = textPositions.get(i);
                    String prev = i > 0 ? textPositions.get(i - 1).getUnicode() : "";
                    String next = i + 1 < textPositions.size() ? textPositions.get(i + 1).getUnicode() : "";
                    int code = tp.getCharacterCodes() != null && tp.getCharacterCodes().length > 0
                            ? tp.getCharacterCodes()[0]
                            : -1;
                    String unicode = PdfGlyphNormalizer.normalize(
                            tp.getUnicode(), prev, next, code, tp.getWidthDirAdj(), tp.getWidthOfSpace());
                    if (unicode.isEmpty()) {
                        continue;
                    }
                    float x = tp.getXDirAdj();
                    float width = tp.getWidthDirAdj();
                    if (width < 0.1f) {
                        width = tp.getWidth();
                    }
                    float height = Math.max(1f, tp.getHeightDir());
                    raw.add(new RawText(
                            tp.getYDirAdj(), x, x + Math.max(width, 0.1f), unicode, height));
                }
            }
        }
        PageStripper stripper = new PageStripper();
        stripper.setSortByPosition(true);
        stripper.writeText(document, Writer.nullWriter());
        stripper.advanceTo(document.getNumberOfPages());
    }

    private static List<List<RawText>> clusterRawText(List<RawText> raw) {
        raw.sort(Comparator.comparingDouble(RawText::y).thenComparingDouble(RawText::x));
        List<List<RawText>> clusters = new ArrayList<>();
        List<RawText> current = new ArrayList<>();
        double sumY = 0.0;
        for (RawText piece : raw) {
            if (current.isEmpty()) {
                current.add(piece);
                sumY = piece.y();
                continue;
            }
            double meanY = sumY / current.size();
            if (Math.abs(piece.y() - meanY) > LINE_Y_TOLERANCE_PT) {
                clusters.add(current);
                current = new ArrayList<>();
                current.add(piece);
                sumY = piece.y();
            } else {
                current.add(piece);
                sumY += piece.y();
            }
        }
        if (!current.isEmpty()) {
            clusters.add(current);
        }
        return clusters;
    }

    record RawText(float y, float x, float xEnd, String text, float height) {}
}
