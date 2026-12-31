package com.torchv.documentintelligence.domain.model;

/**
 * Top-left origin. PDF positions use points, uploaded image positions use original pixels.
 */
public record BoundingBox(float x0, float y0, float x1, float y1) {

    public BoundingBox {
        x0 = finite(x0);
        y0 = finite(y0);
        x1 = finite(x1);
        y1 = finite(y1);
        if (x1 < x0) {
            float swap = x0;
            x0 = x1;
            x1 = swap;
        }
        if (y1 < y0) {
            float swap = y0;
            y0 = y1;
            y1 = swap;
        }
    }

    private static float finite(float value) {
        return Float.isFinite(value) ? Math.round(value * 100f) / 100f : 0f;
    }

    public BoundingBox union(BoundingBox other) {
        if (other == null) {
            return this;
        }
        return new BoundingBox(
                Math.min(x0, other.x0),
                Math.min(y0, other.y0),
                Math.max(x1, other.x1),
                Math.max(y1, other.y1));
    }
}
