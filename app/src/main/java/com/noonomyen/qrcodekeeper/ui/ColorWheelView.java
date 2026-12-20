package com.noonomyen.qrcodekeeper.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;

public final class ColorWheelView extends View {

    public interface Listener {
        void onColorChanged(int color);
    }

    private static final int WHEEL_BITMAP_SIZE = 384;
    private static Bitmap cachedWheelBitmap;

    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF destRect = new RectF();
    private final float[] hsv = {0f, 0f, 1f};
    private final Bitmap wheelBitmap;
    private Listener listener;
    private float centerX;
    private float centerY;
    private float radius;

    public ColorWheelView(Context context, AttributeSet attrs) {
        super(context, attrs);
        wheelBitmap = sharedWheelBitmap();
        fillPaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setColor(Color.WHITE);
        markerPaint.setStyle(Paint.Style.STROKE);
        markerPaint.setColor(0x66000000);
        setClickable(true);
        setFocusable(true);
    }

    private static synchronized Bitmap sharedWheelBitmap() {
        if (cachedWheelBitmap == null || cachedWheelBitmap.isRecycled()) {
            cachedWheelBitmap = buildWheelBitmap();
        }
        return cachedWheelBitmap;
    }

    private static Bitmap buildWheelBitmap() {
        int size = WHEEL_BITMAP_SIZE;
        int[] pixels = new int[size * size];
        float[] hsv = new float[3];
        float c = (size - 1) / 2f;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                float dx = x - c;
                float dy = y - c;
                float distance = (float) Math.sqrt(dx * dx + dy * dy);
                if (distance > c) {
                    continue;
                }
                hsv[0] = (float) Math.toDegrees(Math.atan2(dy, dx));
                if (hsv[0] < 0f) {
                    hsv[0] += 360f;
                }
                hsv[1] = Math.min(1f, distance / c);
                hsv[2] = 1f;
                pixels[y * size + x] = Color.HSVToColor(hsv);
            }
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setColor(int color) {
        Color.colorToHSV(color, hsv);
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = resolveSize(getSuggestedMinimumWidth(), widthMeasureSpec);
        int height = resolveSize(getSuggestedMinimumHeight(), heightMeasureSpec);
        int size = Math.min(width, height);
        setMeasuredDimension(size, size);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        int size = Math.min(w, h);
        float left = (w - size) / 2f;
        float top = (h - size) / 2f;
        destRect.set(left, top, left + size, top + size);
        centerX = left + size / 2f;
        centerY = top + size / 2f;
        radius = size / 2f;
        float density = getResources().getDisplayMetrics().density;
        strokePaint.setStrokeWidth(Math.max(2f, 3f * density));
        markerPaint.setStrokeWidth(Math.max(1f, 1f * density));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (wheelBitmap == null || radius <= 0f) {
            return;
        }
        canvas.drawBitmap(wheelBitmap, null, destRect, bitmapPaint);
        double angle = Math.toRadians(hsv[0]);
        float x = centerX + (float) Math.cos(angle) * hsv[1] * radius;
        float y = centerY + (float) Math.sin(angle) * hsv[1] * radius;
        float markerRadius = Math.max(8f * getResources().getDisplayMetrics().density, radius * 0.045f);
        int color = Color.HSVToColor(hsv);
        canvas.drawCircle(x, y, markerRadius + markerPaint.getStrokeWidth(), strokePaint);
        fillPaint.setColor(color);
        canvas.drawCircle(x, y, markerRadius, fillPaint);
        canvas.drawCircle(x, y, markerRadius, markerPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        ViewParent parent = getParent();
        if (action == MotionEvent.ACTION_DOWN && parent != null) {
            parent.requestDisallowInterceptTouchEvent(true);
        }
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
            if (radius <= 0f) {
                return true;
            }
            float dx = event.getX() - centerX;
            float dy = event.getY() - centerY;
            float distance = (float) Math.sqrt(dx * dx + dy * dy);
            hsv[1] = Math.min(1f, distance / radius);
            hsv[2] = 1f;
            float hue = (float) Math.toDegrees(Math.atan2(dy, dx));
            if (hue < 0f) {
                hue += 360f;
            }
            hsv[0] = hue;
            invalidate();
            if (listener != null) {
                listener.onColorChanged(Color.HSVToColor(hsv));
            }
            return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (parent != null) {
                parent.requestDisallowInterceptTouchEvent(false);
            }
            if (action == MotionEvent.ACTION_UP) {
                performClick();
            }
            return true;
        }
        return super.onTouchEvent(event);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}
