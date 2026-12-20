package com.noonomyen.qrcodekeeper.ocr;

public final class TextHit {
    public final float left;
    public final float top;
    public final float right;
    public final float bottom;

    public TextHit(float left, float top, float right, float bottom) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
    }
}
