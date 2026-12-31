package com.torchv.documentintelligence.infrastructure.ocr;

import ai.rapidocr.lite.OcrOptions;
import ai.rapidocr.lite.RapidOcr;
import ai.rapidocr.lite.TextLine;
import com.torchv.documentintelligence.config.OcrProperties;
import com.torchv.documentintelligence.domain.model.BoundingBox;
import jakarta.annotation.PreDestroy;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

@Service
public final class OcrService {
    public record Span(String text, BoundingBox box) {}
    private static final Logger LOG = LoggerFactory.getLogger(OcrService.class);
    private final OcrProperties properties;
    private final ReentrantLock lock = new ReentrantLock(true);
    private final List<Path> modelFiles = new ArrayList<>();
    private Path modelDir;
    private RapidOcr engine;

    public OcrService(OcrProperties properties) {
        this.properties = properties;
    }

    public List<Span> image(byte[] bytes) throws IOException {
        return recognize(() -> Raster.decode(bytes, properties.maxEdge()));
    }

    public List<Span> page(PDDocument pdf, int index) throws IOException {
        return recognize(() -> Raster.render(pdf, index, properties));
    }

    @FunctionalInterface
    private interface PageSource {
        Raster load() throws IOException;
    }

    // Acquire the slot before allocating decoded pixels, not just before JNI inference.
    private List<Span> recognize(PageSource source) throws IOException {
        try {
            if (!lock.tryLock(10, TimeUnit.SECONDS)) throw new Unavailable("OCR is busy. Retry later.");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new Unavailable("OCR request interrupted");
        }
        try {
            Raster page = source.load();
            BufferedImage input = page.image();
            if (Math.min(input.getWidth(), input.getHeight()) < 8) return List.of();
            List<TextLine> lines = infer(input);
            // Enlarging short table cells can introduce stray symbols. Retry dense, small print only.
            if (properties.upscaleSmallText() && Math.max(input.getWidth(), input.getHeight()) * 2 <= properties.maxEdge()
                    && lines.stream().filter(l -> l.bboxH() < 20 && l.text().length() >= 24).count() >= 2) {
                var enlarged = Raster.resize(input, 2);
                var retry = infer(enlarged);
                if (characters(retry) >= characters(lines)) {
                    lines = retry;
                    input = enlarged;
                }
            }
            float sx = page.width() / input.getWidth(), sy = page.height() / input.getHeight();
            List<Span> result = new ArrayList<>();
            for (var line : lines) {
                if (!line.text().isBlank()) {
                    var box = new BoundingBox(Math.max(0, line.bboxX() * sx), Math.max(0, line.bboxY() * sy),
                            Math.min(page.width(), (line.bboxX() + line.bboxW()) * sx),
                            Math.min(page.height(), (line.bboxY() + line.bboxH()) * sy));
                    result.add(new Span(line.text().strip(), box));
                }
            }
            return result;
        } finally {
            lock.unlock();
        }
    }

    private int characters(List<TextLine> lines) {
        return lines.stream().mapToInt(l -> l.text().length()).sum();
    }

    private List<TextLine> infer(BufferedImage image) {
        try {
            if (engine == null) {
                modelDir = Files.createTempDirectory("document-ocr-");
                var options = OcrOptions.builder().backend(OcrOptions.Backend.CPU)
                        .detLimitSideLen(960).useCls(false).build();
                try {
                    engine = RapidOcr.forPPOCR(model("PP-OCRv6_det_small.onnx"), model("PP-OCRv6_rec_small.onnx"),
                            model("ppocrv6_dict.txt"), options);
                } finally {
                    // The native engine reads the weights at construction time.
                    cleanModels();
                }
                LOG.info("PP-OCRv6 Small initialized on {}", RapidOcr.cpuInfo());
            }
            return engine.recognize(image);
        } catch (IOException | RuntimeException | LinkageError ex) {
            LOG.error("Local OCR failed", ex);
            throw new Unavailable("Local OCR unavailable");
        }
    }

    private String model(String name) throws IOException {
        Path destination = modelDir.resolve(name);
        modelFiles.add(destination);
        try (var stream = new ClassPathResource("ocr/" + name).getInputStream()) {
            Files.copy(stream, destination);
        }
        return destination.toString();
    }

    @PreDestroy
    public void close() {
        lock.lock();
        try {
            if (engine != null) engine.close();
        } finally {
            engine = null;
            cleanModels();
            lock.unlock();
        }
    }

    private void cleanModels() {
        if (modelDir == null) return;
        modelFiles.add(modelDir);
        for (Path path : modelFiles) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException ex) {
                LOG.warn("Could not remove temporary OCR resource {}", path, ex);
            }
        }
        modelFiles.clear();
        modelDir = null;
    }

    public static final class Unavailable extends RuntimeException {
        public Unavailable(String message) {
            super(message);
        }
    }
}
