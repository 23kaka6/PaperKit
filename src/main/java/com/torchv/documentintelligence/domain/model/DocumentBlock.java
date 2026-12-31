package com.torchv.documentintelligence.domain.model;

public record DocumentBlock(
        String id,
        BlockType type,
        int page,
        int order,
        String text,
        BoundingBox bbox) {}
