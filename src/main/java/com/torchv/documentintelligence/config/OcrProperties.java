package com.torchv.documentintelligence.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("document.ocr")
public record OcrProperties(
        @NotNull Mode mode,
        @Min(72) @Max(300) int renderDpi,
        @Min(640) @Max(4096) int maxEdge,
        @Min(1) @Max(500) int minTextChars,
        boolean upscaleSmallText) {
    public enum Mode { AUTO, FORCE, OFF }

    public Mode resolve(Mode request) {
        return mode == Mode.OFF || request == null ? mode : request;
    }
}
