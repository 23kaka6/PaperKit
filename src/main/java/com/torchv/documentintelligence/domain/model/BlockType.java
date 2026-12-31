package com.torchv.documentintelligence.domain.model;

import com.fasterxml.jackson.annotation.JsonValue;

public enum BlockType {
    TEXT,
    HEADING,
    TABLE,
    CAPTION;

    @JsonValue
    public String jsonValue() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
