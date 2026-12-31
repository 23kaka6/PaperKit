package com.torchv.documentintelligence.infrastructure.pdf;

/**
 * 论文 PDF 常见的 ToUnicode 空洞：空格被丢掉、fi/fl/ffi 连字变成 U+0000。
 * 只在拉丁邻域做恢复，避免动中文表单的字距。
 */
final class PdfGlyphNormalizer {

    private PdfGlyphNormalizer() {}

    static String normalize(String unicode, String prev, String next, int charCode, float width, float spaceWidth) {
        if (unicode == null) {
            unicode = "";
        }
        if (unicode.isEmpty()) {
            return recoverEmptyGlyph(prev, next, charCode, width, spaceWidth);
        }
        // Some CJK fonts map a shared glyph to the Kangxi radical in ToUnicode.
        if (unicode.length() == 1 && unicode.charAt(0) >= 0x2F00 && unicode.charAt(0) <= 0x2FD5) {
            return java.text.Normalizer.normalize(unicode, java.text.Normalizer.Form.NFKC);
        }
        String expanded = expandLigatures(unicode);
        if (expanded.indexOf('\0') >= 0) {
            String recovered = recoverNul(lastChar(prev), firstChar(next), charCode, width, spaceWidth);
            expanded = expanded.replace("\0", recovered == null ? "" : recovered);
        }
        return expanded.replace('\u00A0', ' ').replace('\u2009', ' ');
    }

    private static String recoverEmptyGlyph(String prev, String next, int charCode, float width, float spaceWidth) {
        if (charCode == 32 || charCode == 160) {
            return " ";
        }
        if (spaceWidth > 0.5f
                && width >= spaceWidth * 0.35f
                && width <= spaceWidth * 1.6f
                && isLatinEdge(lastChar(prev))
                && isLatinEdge(firstChar(next))) {
            return " ";
        }
        return "";
    }

    static String expandLigatures(String unicode) {
        if (unicode == null || unicode.isEmpty()) {
            return "";
        }
        return unicode.replace("\uFB00", "ff")
                .replace("\uFB01", "fi")
                .replace("\uFB02", "fl")
                .replace("\uFB03", "ffi")
                .replace("\uFB04", "ffl");
    }

    static String recoverNul(char prev, char next, int charCode, float width, float spaceWidth) {
        if (isWideLigature(width, spaceWidth)) {
            return "ffi";
        }
        if (next == 0) {
            return "";
        }
        if (isFl(prev, next)) {
            return "fl";
        }
        if (Character.isLetter(prev)
                || Character.isLetter(next)
                || prev == ' '
                || next == ' '
                || prev == '-'
                || next == '"') {
            return "fi";
        }
        return "";
    }

    private static boolean isWideLigature(float width, float spaceWidth) {
        if (width >= 6.2f) {
            return true;
        }
        return spaceWidth > 0.5f && width / spaceWidth >= 3.0f;
    }

    private static boolean isFl(char prev, char next) {
        if (next == 'u' || next == 'o') {
            return true;
        }
        if (prev == 'e' && next == 'e') {
            return true;
        }
        if (prev == 'n' && (next == 'a' || next == 'i')) {
            return true;
        }
        return next == 'a' && (prev == ' ' || prev == 0 || prev == '\n');
    }

    static boolean needsLatinSpace(CharSequence left, String right, float gap) {
        if (gap <= 0.8f || left == null || left.isEmpty() || right == null || right.isEmpty()) {
            return false;
        }
        if (left.charAt(left.length() - 1) == ' ' || right.charAt(0) == ' ') {
            return false;
        }
        return isLatinEdge(left.charAt(left.length() - 1)) && isLatinEdge(right.charAt(0));
    }

    static boolean isLatinEdge(char ch) {
        if (ch <= 32) {
            return false;
        }
        return (ch >= 'A' && ch <= 'Z')
                || (ch >= 'a' && ch <= 'z')
                || (ch >= '0' && ch <= '9')
                || ch == ')'
                || ch == ']'
                || ch == '.'
                || ch == ','
                || ch == ';'
                || ch == ':'
                || ch == '-'
                || ch == '('
                || ch == '[';
    }

    static String stripPdfArtifacts(String raw) {
        if (raw == null || raw.isEmpty()) {
            return raw;
        }
        String s = raw.replace('\u00A0', ' ').replace('\u2009', ' ').replace("\0", "");
        s = s.replaceAll("(?i)</?link[^>]*>", "");
        return s.replaceAll(" {2,}", " ");
    }

    private static char lastChar(String s) {
        if (s == null || s.isEmpty()) {
            return 0;
        }
        for (int i = s.length() - 1; i >= 0; i--) {
            char ch = s.charAt(i);
            if (ch != '\0') {
                return ch;
            }
        }
        return 0;
    }

    private static char firstChar(String s) {
        if (s == null || s.isEmpty()) {
            return 0;
        }
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch != '\0') {
                return ch;
            }
        }
        return 0;
    }
}
