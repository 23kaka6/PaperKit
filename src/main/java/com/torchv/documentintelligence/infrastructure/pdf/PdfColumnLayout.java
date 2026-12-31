package com.torchv.documentintelligence.infrastructure.pdf;

import com.torchv.documentintelligence.infrastructure.pdf.PdfDocumentParser.RawText;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Document layout: stable center gutter, spanning lines, then left/right lanes. */
final class PdfColumnLayout {

    private static final float FRAGMENT_GAP_PT = 2.5f;
    private static final float GUTTER_MIN_PT = 12f;
    private static final float GUTTER_MAX_PT = 180f;

    private PdfColumnLayout() {
    }

    static List<Line> layout(List<List<RawText>> clusters) {
        List<List<Fragment>> rows = toFragmentRows(clusters);
        Float gutter = estimateGutter(rows);
        return gutter == null ? emitVisualRows(rows) : emitColumns(rows, gutter);
    }

    private static List<List<Fragment>> toFragmentRows(List<List<RawText>> clusters) {
        List<List<Fragment>> rows = new ArrayList<>();
        for (List<RawText> cluster : clusters) {
            if (cluster == null || cluster.isEmpty()) {
                continue;
            }
            List<RawText> sorted = new ArrayList<>(cluster);
            sorted.sort(Comparator.comparingDouble(RawText::x).thenComparingDouble(RawText::y));
            List<Fragment> fragments = splitFragments(sorted, FRAGMENT_GAP_PT);
            if (!fragments.isEmpty()) {
                rows.add(fragments);
            }
        }
        return rows;
    }

    static List<RawText> cells(List<RawText> row) {
        row.sort(Comparator.comparingDouble(RawText::x));
        return splitFragments(row, 10f).stream()
                .map(f -> new RawText(f.y, f.x, f.xEnd, f.text, f.height)).toList();
    }

    private static List<Fragment> splitFragments(List<RawText> sorted, float gapLimit) {
        List<Fragment> out = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        float y = 0;
        float x0 = 0;
        float height = 1;
        float lastEnd = Float.NEGATIVE_INFINITY;
        int count = 0;
        for (RawText piece : sorted) {
            if (piece.text() == null || piece.text().isEmpty()) {
                continue;
            }
            float gap = piece.x() - lastEnd;
            if (count > 0 && gap > gapLimit) {
                out.add(new Fragment(y / count, x0, lastEnd, height, text.toString()));
                text.setLength(0);
                count = 0;
                height = 1;
            }
            if (count == 0) {
                x0 = piece.x();
                y = 0;
            } else if (PdfGlyphNormalizer.needsLatinSpace(text, piece.text(), gap)) {
                text.append(' ');
            }
            text.append(piece.text());
            y += piece.y();
            height = Math.max(height, piece.height());
            lastEnd = Math.max(lastEnd, piece.xEnd());
            count++;
        }
        if (count > 0) {
            out.add(new Fragment(y / count, x0, lastEnd, height, text.toString()));
        }
        return out;
    }

    private static Float estimateGutter(List<List<Fragment>> rows) {
        if (rows.size() < 6) {
            return null;
        }
        float pageRight = 0;
        float pageLeft = Float.MAX_VALUE;
        for (List<Fragment> row : rows) {
            for (Fragment fragment : row) {
                pageLeft = Math.min(pageLeft, fragment.x());
                pageRight = Math.max(pageRight, fragment.xEnd());
            }
        }
        if (pageRight - pageLeft < 350) {
            return null;
        }
        float center = (pageLeft + pageRight) / 2f;
        List<Float> candidates = new ArrayList<>();
        for (List<Fragment> row : rows) {
            Gap gap = nearestCenterGap(row, center, pageRight - pageLeft);
            if (gap != null) {
                candidates.add(gap.mid());
            }
        }
        if (candidates.size() < 6) {
            return estimateFromSeparatedRows(rows, center);
        }
        float gutter = clusterCenter(candidates);
        int leftRows = 0;
        int rightRows = 0;
        int leftLetters = 0;
        int rightLetters = 0;
        for (List<Fragment> row : rows) {
            for (Fragment fragment : row) {
                if (fragment.x() < gutter - 16 && fragment.xEnd() > gutter + 16) {
                    continue;
                }
                if (fragment.xMid() < gutter) {
                    leftLetters += letterCount(fragment.text());
                } else {
                    rightLetters += letterCount(fragment.text());
                }
            }
            if (row.stream().anyMatch(fragment -> fragment.xMid() < gutter)) {
                leftRows++;
            }
            if (row.stream().anyMatch(fragment -> fragment.xMid() >= gutter)) {
                rightRows++;
            }
        }
        return leftRows >= 6 && rightRows >= 6 && leftLetters >= 40 && rightLetters >= 40 ? gutter : null;
    }

    private static Float estimateFromSeparatedRows(List<List<Fragment>> rows, float center) {
        int left = 0;
        int right = 0;
        int leftLetters = 0;
        int rightLetters = 0;
        for (List<Fragment> row : rows) {
            float x0 = row.stream().map(Fragment::x).min(Float::compare).orElse(center);
            float x1 = row.stream().map(Fragment::xEnd).max(Float::compare).orElse(center);
            String text = row.stream().map(Fragment::text).reduce("", String::concat);
            if (x1 < center + 20) {
                left++;
                leftLetters += letterCount(text);
            } else if (x0 > center - 20) {
                right++;
                rightLetters += letterCount(text);
            }
        }
        return left >= 6 && right >= 6 && leftLetters >= 40 && rightLetters >= 40 ? center : null;
    }

    private static Gap nearestCenterGap(List<Fragment> row, float center, float pageWidth) {
        if (row.size() < 2) {
            return null;
        }
        List<Fragment> sorted = new ArrayList<>(row);
        sorted.sort(Comparator.comparingDouble(Fragment::x));
        Gap best = null;
        for (int i = 1; i < sorted.size(); i++) {
            float width = sorted.get(i).x() - sorted.get(i - 1).xEnd();
            float mid = (sorted.get(i).x() + sorted.get(i - 1).xEnd()) / 2f;
            if (width >= GUTTER_MIN_PT && width <= GUTTER_MAX_PT
                    && Math.abs(mid - center) <= pageWidth * 0.28
                    && (best == null || width > best.width() + 1f
                            || (Math.abs(width - best.width()) <= 1f
                                    && Math.abs(mid - center) < Math.abs(best.mid() - center)))) {
                best = new Gap(width, mid);
            }
        }
        return best;
    }

    private static float clusterCenter(List<Float> values) {
        List<Float> sorted = new ArrayList<>(values);
        sorted.sort(Float::compare);
        List<Float> best = new ArrayList<>();
        for (Float value : sorted) {
            List<Float> cluster = sorted.stream()
                    .filter(candidate -> Math.abs(candidate - value) <= 18f)
                    .toList();
            if (cluster.size() > best.size()) {
                best = new ArrayList<>(cluster);
            }
        }
        return (float) best.stream().mapToDouble(Float::doubleValue).average().orElseThrow();
    }

    private static List<Line> emitVisualRows(List<List<Fragment>> rows) {
        List<Line> lines = new ArrayList<>();
        for (List<Fragment> row : rows) {
            addJoined(lines, row);
        }
        return lines;
    }

    private static List<Line> emitColumns(List<List<Fragment>> rows, float gutter) {
        List<Line> spanning = new ArrayList<>();
        List<Line> left = new ArrayList<>();
        List<Line> right = new ArrayList<>();
        for (List<Fragment> row : rows) {
            boolean spans = row.stream().anyMatch(fragment -> fragment.x() < gutter - 16
                    && fragment.xEnd() > gutter + 16);
            if (spans) {
                addJoined(spanning, row);
                continue;
            }
            addJoined(left, row.stream().filter(fragment -> fragment.xMid() < gutter).toList());
            addJoined(right, row.stream().filter(fragment -> fragment.xMid() >= gutter).toList());
        }
        float firstColumnY = rows.stream().flatMap(List::stream)
                .filter(fragment -> !(fragment.x() < gutter - 16 && fragment.xEnd() > gutter + 16))
                .map(Fragment::y).min(Float::compare).orElse(0f);
        List<Line> out = new ArrayList<>();
        spanning.stream().filter(line -> line.y() < firstColumnY).forEach(out::add);
        out.addAll(left);
        out.addAll(right);
        spanning.stream().filter(line -> line.y() >= firstColumnY).forEach(out::add);
        return out;
    }

    private static void addJoined(List<Line> sink, List<Fragment> source) {
        if (source == null || source.isEmpty()) {
            return;
        }
        List<Fragment> fragments = new ArrayList<>(source);
        fragments.sort(Comparator.comparingDouble(Fragment::x));
        StringBuilder text = new StringBuilder();
        float y = 0;
        float height = 1;
        float x0 = fragments.get(0).x();
        float x1 = x0;
        float lastEnd = Float.NEGATIVE_INFINITY;
        for (Fragment fragment : fragments) {
            float gap = fragment.x() - lastEnd;
            if (text.length() > 0
                    && (gap > FRAGMENT_GAP_PT || PdfGlyphNormalizer.needsLatinSpace(text, fragment.text(), gap))
                    && !Character.isWhitespace(text.charAt(text.length() - 1))) {
                text.append(' ');
            }
            text.append(fragment.text());
            y += fragment.y();
            height = Math.max(height, fragment.height());
            x1 = Math.max(x1, fragment.xEnd());
            lastEnd = Math.max(lastEnd, fragment.xEnd());
        }
        String value = text.toString().replaceAll("[ \\t]{2,}", " ").strip();
        if (!value.isEmpty()) {
            sink.add(new Line(y / fragments.size(), x0, x1, height, value));
        }
    }

    private static int letterCount(String text) {
        return (int) text.codePoints().filter(Character::isLetter).count();
    }

    record Fragment(float y, float x, float xEnd, float height, String text) {
        float xMid() {
            return (x + xEnd) / 2f;
        }
    }

    record Line(float y, float x, float xEnd, float height, String text) {
    }

    private record Gap(float width, float mid) {
    }
}
