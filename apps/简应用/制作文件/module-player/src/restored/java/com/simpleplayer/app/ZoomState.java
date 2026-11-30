package com.simpleplayer.app;

/** Scale plus translation only: no rotation or skew can be produced. */
public final class ZoomState {
    public float scale = 1f, x, y;
    public void update(float ratio, float previousX, float previousY, float focusX, float focusY) {
        float next = Math.max(.5f, Math.min(4f, scale * ratio));
        float actualRatio = next / scale;
        x = focusX - (previousX - x) * actualRatio;
        y = focusY - (previousY - y) * actualRatio;
        scale = next;
    }
    public void clamp(float videoWidth, float videoHeight, float viewportWidth, float viewportHeight) {
        float limitX = Math.max(0, (videoWidth * scale - viewportWidth) / 2);
        float limitY = Math.max(0, (videoHeight * scale - viewportHeight) / 2);
        x = Math.max(-limitX, Math.min(limitX, x));
        y = Math.max(-limitY, Math.min(limitY, y));
    }
    public boolean isTransformed() { return Math.abs(scale - 1f) > .01f || Math.abs(x) > 1f || Math.abs(y) > 1f; }
    public void reset() { scale = 1; x = 0; y = 0; }
}

