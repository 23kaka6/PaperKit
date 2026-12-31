package com.torchv.documentintelligence.infrastructure.pdf;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;

/**
 * Opens PDF bytes. Some export pipelines concatenate complete PDFs; in that case the last
 * complete document is selected to match common PDF preview behavior.
 */
public final class PdfDocumentLoader {

    private static final byte[] PDF_HEADER = new byte[] {'%', 'P', 'D', 'F'};
    private static final byte[] EOF_MARKER = new byte[] {'%', '%', 'E', 'O', 'F'};

    private PdfDocumentLoader() {}

    public static PDDocument open(Path path, String password) throws IOException {
        return open(Files.readAllBytes(path), password);
    }

    public static PDDocument open(byte[] raw, String password) throws IOException {
        return Loader.loadPDF(lastCompleteDocument(raw), password);
    }

    static byte[] lastCompleteDocument(byte[] raw) {
        if (raw == null || raw.length < 8) {
            return raw;
        }
        int header = indexOf(raw, PDF_HEADER, 0);
        if (header < 0) {
            return raw;
        }
        int lastHeader = header;
        int search = header + PDF_HEADER.length;
        while (search < raw.length) {
            int next = indexOf(raw, PDF_HEADER, search);
            if (next < 0) {
                break;
            }
            int eof = indexOf(raw, EOF_MARKER, lastHeader);
            if (eof >= 0 && eof < next) {
                lastHeader = next;
            }
            search = next + PDF_HEADER.length;
        }
        if (lastHeader == header) {
            return raw;
        }
        return Arrays.copyOfRange(raw, lastHeader, raw.length);
    }

    private static int indexOf(byte[] haystack, byte[] needle, int from) {
        if (from < 0) {
            from = 0;
        }
        outer:
        for (int i = from; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }
}
