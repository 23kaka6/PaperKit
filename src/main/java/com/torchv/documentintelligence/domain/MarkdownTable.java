package com.torchv.documentintelligence.domain;

import com.torchv.documentintelligence.domain.model.BoundingBox;
import com.torchv.documentintelligence.domain.model.BlockType;
import java.util.function.IntFunction;

public final class MarkdownTable {
    private final int columns;
    private final StringBuilder text = new StringBuilder();

    public MarkdownTable(int columns) {
        this.columns = columns;
    }

    public void row(IntFunction<String> valueAt) {
        if (columns == 0) {
            return;
        }
        boolean first = text.isEmpty();
        text.append('|');
        for (int col = 0; col < columns; col++) {
            String cell = valueAt.apply(col);
            text.append(' ').append(cell == null ? "" : cell.strip().replace("\\", "\\\\")
                    .replace("|", "\\|").replace("\r\n", "\n").replace('\r', '\n')
                    .replace("\n", "<br>")).append(" |");
            if (text.length() > 16_000_000) {
                throw new DocumentBuilder.LimitExceeded();
            }
        }
        text.append('\n');
        if (first) {
            text.append('|').append(" --- |".repeat(columns)).append('\n');
        }
    }

    public void writeTo(DocumentBuilder out) {
        writeTo(out, null);
    }

    public void writeTo(DocumentBuilder out, BoundingBox box) {
        out.add(BlockType.TABLE, text.toString(), box);
    }
}
