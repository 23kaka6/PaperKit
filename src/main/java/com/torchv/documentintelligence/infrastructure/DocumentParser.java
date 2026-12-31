package com.torchv.documentintelligence.infrastructure;

import com.torchv.documentintelligence.config.OcrProperties;
import com.torchv.documentintelligence.config.OcrProperties.Mode;
import com.torchv.documentintelligence.domain.DocumentBuilder;
import com.torchv.documentintelligence.domain.model.BlockType;
import com.torchv.documentintelligence.domain.model.ParsedDocument;
import com.torchv.documentintelligence.infrastructure.office.OfficeParser;
import com.torchv.documentintelligence.infrastructure.ocr.OcrService;
import com.torchv.documentintelligence.infrastructure.pdf.OcrLayout;
import com.torchv.documentintelligence.infrastructure.pdf.PdfDocumentParser;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.apache.poi.poifs.filesystem.FileMagic;
import org.springframework.stereotype.Service;

@Service
public class DocumentParser {
    private final OcrProperties settings;
    private final OcrService ocr;

    public DocumentParser(OcrProperties settings, OcrService ocr) {
        this.settings = settings;
        this.ocr = ocr;
    }

    public ParsedDocument parse(byte[] bytes, String name, String mimeType) throws IOException {
        return parse(bytes, name, mimeType, null);
    }

    public ParsedDocument parse(byte[] bytes, String name, String mimeType, Mode requested) throws IOException {
        Mode mode = settings.resolve(requested);
        FileMagic magic = FileMagic.valueOf(bytes);
        boolean jpeg = bytes.length >= 3 && bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xd8 && bytes[2] == (byte) 0xff;
        if (magic == FileMagic.PNG || jpeg) {
            if (mode == Mode.OFF) throw new OcrDisabled();
            DocumentBuilder out = new DocumentBuilder(magic == FileMagic.PNG ? "png" : "jpeg");
            out.nextPage();
            OcrLayout.write(out, ocr.image(bytes));
            return out.build();
        }
        if (magic == FileMagic.OLE2 || magic == FileMagic.OOXML) {
            return OfficeParser.parse(bytes, magic);
        }
        String filename = name == null ? "" : name.toLowerCase(Locale.ROOT);
        boolean plainText = filename.endsWith(".txt") || filename.endsWith(".md") || filename.endsWith(".markdown") || (!filename.contains(".")
                && mimeType != null && mimeType.split(";", 2)[0].equalsIgnoreCase("text/plain"));
        if (magic == FileMagic.PDF || !plainText && new String(bytes, 0, Math.min(1024, bytes.length),
                StandardCharsets.ISO_8859_1).contains("%PDF-")) {
            if (mode == Mode.OFF) return PdfDocumentParser.parse(bytes);
            return PdfDocumentParser.parse(bytes, mode == Mode.FORCE, settings.minTextChars(), ocr::page);
        }
        if (plainText) {
            return parseText(bytes);
        }
        throw new UnsupportedFormat();
    }

    private static ParsedDocument parseText(byte[] bytes) throws CharacterCodingException {
        String text;
        if (bytes.length >= 2 && (bytes[0] == -1 && bytes[1] == -2 || bytes[0] == -2 && bytes[1] == -1)) {
            text = StandardCharsets.UTF_16.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } else {
            try {
                text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            } catch (CharacterCodingException ex) {
                text = Charset.forName("GB18030").newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            }
        }
        if (text.chars().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t' && c != '\f')) {
            throw new UnsupportedFormat();
        }
        DocumentBuilder out = new DocumentBuilder("txt");
        out.nextPage();
        StringBuilder paragraph = new StringBuilder();
        text.replaceFirst("^\uFEFF", "").lines().forEach(line -> {
            if (line.isBlank()) {
                out.add(BlockType.TEXT, paragraph.toString());
                paragraph.setLength(0);
            } else {
                if (!paragraph.isEmpty()) {
                    paragraph.append('\n');
                }
                paragraph.append(line);
            }
        });
        out.add(BlockType.TEXT, paragraph.toString());
        return out.build();
    }

    public static final class UnsupportedFormat extends RuntimeException {}
    public static final class OcrDisabled extends RuntimeException {}
}
