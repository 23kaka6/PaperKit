package com.torchv.documentintelligence.domain;

import com.torchv.documentintelligence.domain.model.BlockType;
import com.torchv.documentintelligence.domain.model.BoundingBox;
import com.torchv.documentintelligence.domain.model.DocumentBlock;
import com.torchv.documentintelligence.domain.model.ParsedDocument;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Per-request output with optional source geometry. */
public final class DocumentBuilder {
    private static final int LAYOUT_VERSION = 3;
    private final String format;
    private final List<DocumentBlock> blocks = new ArrayList<>();
    private final StringBuilder markdown = new StringBuilder();
    private int page;
    private int pageBlock;

    public DocumentBuilder(String format) {
        this.format = format;
    }

    public void nextPage() {
        page++;
        pageBlock = 0;
    }

    public void add(BlockType type, String text) {
        add(type, text, null);
    }

    public void add(BlockType type, String text, BoundingBox bbox) {
        if (text == null || text.isBlank()) {
            return;
        }
        text = text.strip();
        if (blocks.size() >= 100_000 || markdown.length() + text.length() > 16_000_000) {
            throw new LimitExceeded();
        }
        if (!blocks.isEmpty()) {
            DocumentBlock last = blocks.get(blocks.size() - 1);
            if (bbox != null && last.type() == BlockType.TEXT && type == BlockType.TEXT
                    && last.page() + 1 == page && continues(last.text(), text)) {
                appendSeparator(markdown, text);
            } else {
                markdown.append("\n\n");
            }
        }
        if (type == BlockType.HEADING) {
            markdown.append("## ");
        }
        markdown.append(text);
        String id = String.format(Locale.ROOT, "p%03d-b%03d", page, ++pageBlock);
        blocks.add(new DocumentBlock(id, type, page, blocks.size() + 1, text, bbox));
    }

    private static boolean continues(String previous, String next) {
        int end = previous.codePointBefore(previous.length());
        int start = next.codePointAt(0);
        return ".!?。！？:：;；".indexOf(end) < 0 &&
                (end == '-' || Character.isLowerCase(start) || Character.isDigit(start) || isHan(end) && isHan(start));
    }

    public static void appendSeparator(StringBuilder left, String right) {
        int end = left.codePointBefore(left.length());
        int start = right.codePointAt(0);
        if (end == '-' && left.length() > 1 && Character.isLetter(left.charAt(left.length() - 2))
                && start >= 'a' && start <= 'z') {
            left.setLength(left.length() - 1);
        } else if (",.;:!?%)]，。；：！？、）】".indexOf(start) < 0
                && !(isHan(start) && (isHan(end) || "，。；：！？、（【".indexOf(end) >= 0))) {
            left.append(' ');
        }
    }

    private static boolean isHan(int codePoint) {
        return Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN;
    }

    public ParsedDocument build() {
        if (!markdown.isEmpty()) {
            markdown.append('\n');
        }
        return new ParsedDocument(format, markdown.toString(), page, List.copyOf(blocks), LAYOUT_VERSION);
    }

    public static final class LimitExceeded extends RuntimeException {}
}
