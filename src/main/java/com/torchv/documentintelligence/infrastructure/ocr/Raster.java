package com.torchv.documentintelligence.infrastructure.ocr;

import com.torchv.documentintelligence.config.OcrProperties;
import com.torchv.documentintelligence.domain.DocumentBuilder;
import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;

/** width and height are the source coordinate space, in PDF points or original image pixels. */
record Raster(BufferedImage image, float width, float height) {
    static Raster render(PDDocument pdf, int index, OcrProperties properties) throws IOException {
        var page = pdf.getPage(index);
        var crop = page.getCropBox();
        boolean sideways = page.getRotation() % 180 != 0;
        float width = sideways ? crop.getHeight() : crop.getWidth();
        float height = sideways ? crop.getWidth() : crop.getHeight();
        if (!(width > 0 && height > 0 && Float.isFinite(width) && Float.isFinite(height))) {
            throw new IOException("Invalid page dimensions");
        }
        float scale = Math.min(properties.renderDpi() / 72f, properties.maxEdge() / Math.max(width, height));
        var renderer = new PDFRenderer(pdf);
        renderer.setSubsamplingAllowed(true);
        return new Raster(renderer.renderImage(index, scale), width, height);
    }

    static Raster decode(byte[] bytes, int maxEdge) throws IOException {
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw new IOException("Invalid image");
            var reader = readers.next();
            try {
                reader.setInput(stream, true, true);
                int w = reader.getWidth(0), h = reader.getHeight(0);
                if (w <= 0 || h <= 0 || (long) w * h > 50_000_000L || Math.max(w, h) > 32768) {
                    throw new DocumentBuilder.LimitExceeded();
                }
                int step = Math.max(1, Math.max(w, h) / maxEdge);
                var params = reader.getDefaultReadParam();
                params.setSourceSubsampling(step, step, 0, 0);
                var image = reader.read(0, params);
                double scale = Math.min(1, (double) maxEdge / Math.max(image.getWidth(), image.getHeight()));
                if (scale < 1 || image.getType() != BufferedImage.TYPE_INT_RGB) {
                    image = resize(image, scale);
                }
                return new Raster(image, w, h);
            } finally {
                reader.dispose();
            }
        }
    }

    static BufferedImage resize(BufferedImage source, double scale) {
        int w = Math.max(1, (int) Math.round(source.getWidth() * scale));
        int h = Math.max(1, (int) Math.round(source.getHeight() * scale));
        var result = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        var g = result.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(source, 0, 0, w, h, Color.WHITE, null);
        } finally {
            g.dispose();
        }
        return result;
    }
}
