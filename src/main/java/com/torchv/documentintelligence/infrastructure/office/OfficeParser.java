package com.torchv.documentintelligence.infrastructure.office;

import com.torchv.documentintelligence.domain.DocumentBuilder;
import com.torchv.documentintelligence.domain.MarkdownTable;
import com.torchv.documentintelligence.domain.model.BlockType;
import com.torchv.documentintelligence.domain.model.ParsedDocument;
import com.torchv.documentintelligence.infrastructure.DocumentParser.UnsupportedFormat;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import org.apache.poi.hslf.usermodel.HSLFSlideShow;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.poifs.filesystem.FileMagic;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.apache.poi.sl.usermodel.GroupShape;
import org.apache.poi.sl.usermodel.Shape;
import org.apache.poi.sl.usermodel.SlideShow;
import org.apache.poi.sl.usermodel.TableShape;
import org.apache.poi.sl.usermodel.TextShape;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;

public final class OfficeParser {
    private static final String OOXML = "application/vnd.openxmlformats-officedocument.";

    private OfficeParser() {}

    public static ParsedDocument parse(byte[] bytes, FileMagic magic) throws IOException {
        try (var input = new ByteArrayInputStream(bytes)) {
            if (magic == FileMagic.OLE2) {
                return parseBinary(input);
            }
            try (OPCPackage pkg = OPCPackage.open(input)) {
                if (!pkg.getPartsByContentType(OOXML + "wordprocessingml.document.main+xml").isEmpty()) {
                    try (var doc = new XWPFDocument(pkg)) {
                        return WordParser.parse(doc);
                    }
                }
                if (!pkg.getPartsByContentType(OOXML + "spreadsheetml.sheet.main+xml").isEmpty()) {
                    try (var workbook = new XSSFWorkbook(pkg)) {
                        return spreadsheet(workbook, "xlsx");
                    }
                }
                if (!pkg.getPartsByContentType(OOXML + "presentationml.presentation.main+xml").isEmpty()) {
                    try (var slides = new XMLSlideShow(pkg)) {
                        return presentation(slides, "pptx");
                    }
                }
                throw new UnsupportedFormat();
            }
        } catch (UnsupportedFormat | DocumentBuilder.LimitExceeded ex) {
            throw ex;
        } catch (InvalidFormatException | RuntimeException ex) {
            // POI uses both checked and unchecked exceptions for malformed and encrypted inputs.
            throw new IOException("Cannot read Office document", ex);
        }
    }

    private static ParsedDocument parseBinary(ByteArrayInputStream input) throws IOException {
        try (var fs = new POIFSFileSystem(input)) {
            var root = fs.getRoot();
            if (root.hasEntry("EncryptedPackage")) {
                throw new IOException("Encrypted Office document");
            }
            if (root.hasEntry("WordDocument")) {
                try (var doc = new HWPFDocument(fs)) {
                    return WordParser.parse(doc);
                }
            }
            if (root.hasEntry("Workbook") || root.hasEntry("Book")) {
                try (var book = new HSSFWorkbook(fs)) {
                    return spreadsheet(book, "xls");
                }
            }
            if (root.hasEntry("PowerPoint Document")) {
                try (var slides = new HSLFSlideShow(fs)) {
                    return presentation(slides, "ppt");
                }
            }
            throw new UnsupportedFormat();
        }
    }

    private static ParsedDocument spreadsheet(Workbook workbook, String format) {
        DocumentBuilder out = new DocumentBuilder(format);
        DataFormatter formatter = new DataFormatter(Locale.ROOT);
        formatter.setUseCachedValuesForFormulaCells(true);
        for (Sheet sheet : workbook) {
            out.nextPage();
            out.add(BlockType.HEADING, sheet.getSheetName());
            int width = 0;
            for (Row row : sheet) {
                width = Math.max(width, row.getLastCellNum());
            }
            MarkdownTable table = new MarkdownTable(width);
            for (Row row : sheet) {
                if (row.getPhysicalNumberOfCells() > 0) {
                    table.row(column -> {
                        Cell cell = row.getCell(column);
                        return cell == null ? "" : formatter.formatCellValue(cell);
                    });
                }
            }
            table.writeTo(out);
        }
        return out.build();
    }

    private static ParsedDocument presentation(SlideShow<?, ?> slides, String format) {
        DocumentBuilder out = new DocumentBuilder(format);
        for (var slide : slides.getSlides()) {
            out.nextPage();
            shapes(out, slide.getShapes(), slide.getTitle());
        }
        return out.build();
    }

    private static void shapes(DocumentBuilder out, List<? extends Shape<?, ?>> shapes, String title) {
        for (var shape : shapes) {
            if (shape instanceof TableShape<?, ?> table) {
                MarkdownTable markdown = new MarkdownTable(table.getNumberOfColumns());
                for (int row = 0; row < table.getNumberOfRows(); row++) {
                    int index = row;
                    markdown.row(column -> {
                        var cell = table.getCell(index, column);
                        return cell == null ? "" : cell.getText();
                    });
                }
                markdown.writeTo(out);
            } else if (shape instanceof GroupShape<?, ?> group) {
                shapes(out, group.getShapes(), title);
            } else if (shape instanceof TextShape<?, ?> text) {
                String value = text.getText();
                out.add(value.equals(title) ? BlockType.HEADING : BlockType.TEXT, value);
            }
        }
    }
}
