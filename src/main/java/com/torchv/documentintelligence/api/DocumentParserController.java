package com.torchv.documentintelligence.api;

import com.torchv.documentintelligence.config.OcrProperties.Mode;
import com.torchv.documentintelligence.domain.DocumentBuilder;
import com.torchv.documentintelligence.domain.model.ParsedDocument;
import com.torchv.documentintelligence.infrastructure.DocumentParser;
import com.torchv.documentintelligence.infrastructure.ocr.OcrService;
import java.io.IOException;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class DocumentParserController {
    private final DocumentParser parser;

    public DocumentParserController(DocumentParser parser) {
        this.parser = parser;
    }

    @PostMapping(value = {"/api/v1/documents/parse", "/api/v1/papers/parse"},
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ParsedDocument parse(@RequestPart("file") MultipartFile file,
                                @RequestParam(name = "ocr", required = false) String ocr) {
        if (file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Document must not be empty");
        }
        if (file.getSize() > 10L * 1024 * 1024) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Document must not exceed 10 MB");
        }
        Mode mode;
        try {
            mode = ocr == null ? null : Mode.valueOf(ocr.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ocr must be auto, off or force", ex);
        }
        try {
            return parser.parse(file.getBytes(), file.getOriginalFilename(), file.getContentType(), mode);
        } catch (DocumentParser.OcrDisabled ex) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Image input requires OCR", ex);
        } catch (OcrService.Unavailable ex) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage(), ex);
        } catch (DocumentParser.UnsupportedFormat ex) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    "Supported formats: PDF, DOC, DOCX, XLS, XLSX, PPT, PPTX, TXT, PNG, JPG, JPEG", ex);
        } catch (DocumentBuilder.LimitExceeded ex) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Document content is too large", ex);
        } catch (IOException | IllegalArgumentException | IllegalStateException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid, encrypted or unreadable document", ex);
        }
    }
}
