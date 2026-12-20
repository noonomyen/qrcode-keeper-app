package com.noonomyen.qrcodekeeper.qr;

public final class QrBounds {
    public final int left;
    public final int top;
    public final int right;
    public final int bottom;

    public QrBounds(int left, int top, int right, int bottom) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
    }

    public int width() {
        return Math.max(0, right - left);
    }

    public int height() {
        return Math.max(0, bottom - top);
    }

    public QrBounds clamp(int imageWidth, int imageHeight) {
        return new QrBounds(
                Math.max(0, Math.min(left, imageWidth)),
                Math.max(0, Math.min(top, imageHeight)),
                Math.max(0, Math.min(right, imageWidth)),
                Math.max(0, Math.min(bottom, imageHeight)));
    }
}
