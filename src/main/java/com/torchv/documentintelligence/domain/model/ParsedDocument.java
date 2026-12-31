package com.torchv.documentintelligence.domain.model;

import java.util.List;

public record ParsedDocument(
        String format, String markdown, int pageCount, List<DocumentBlock> blocks, int layoutVersion) {}
