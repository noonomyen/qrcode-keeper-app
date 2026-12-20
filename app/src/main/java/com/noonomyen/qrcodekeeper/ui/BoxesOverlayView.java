package com.noonomyen.qrcodekeeper.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import com.noonomyen.qrcodekeeper.ocr.TextHit;

import java.util.ArrayList;
import java.util.List;

public final class BoxesOverlayView extends View {

    public interface Listener {
        void onBoxSelected(TextHit hit);
    }

    private final Paint textOuterPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textInnerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint selectedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<TextHit> hits = new ArrayList<>();
    private final RectF drawBox = new RectF();
    private final RectF imageBounds = new RectF();
    private int imageWidth = 1;
    private int imageHeight = 1;
    private Listener listener;
    private TextHit selectedHit;
    private boolean cropToFill = true;
    private boolean touchable = true;

    public BoxesOverlayView(Context context, AttributeSet attrs) {
        super(context, attrs);
        textOuterPaint.setStyle(Paint.Style.STROKE);
        textOuterPaint.setStrokeWidth(dp(4f));
        textOuterPaint.setStrokeJoin(Paint.Join.ROUND);
        textOuterPaint.setStrokeCap(Paint.Cap.ROUND);
        textInnerPaint.setStyle(Paint.Style.STROKE);
        textInnerPaint.setStrokeWidth(dp(2f));
        textInnerPaint.setStrokeJoin(Paint.Join.ROUND);
        textInnerPaint.setStrokeCap(Paint.Cap.ROUND);
        selectedPaint.setStyle(Paint.Style.STROKE);
        selectedPaint.setStrokeWidth(dp(4f));
        selectedPaint.setStrokeJoin(Paint.Join.ROUND);
        selectedPaint.setStrokeCap(Paint.Cap.ROUND);
        setBorderColor(BoxBorderStyle.getColor(context));
    }

    public void setBorderColor(int color) {
        textInnerPaint.setColor(color);
        selectedPaint.setColor(color);
        double luminance = Color.red(color) * 0.299 + Color.green(color) * 0.587
                + Color.blue(color) * 0.114;
        textOuterPaint.setColor(luminance > 170.0 ? 0xCC111110 : 0xCCFFFFFF);
        invalidate();
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setSelected(TextHit hit) {
        selectedHit = hit;
        invalidate();
    }

    public void setCropToFill(boolean cropToFill) {
        this.cropToFill = cropToFill;
        invalidate();
    }

    public void setTouchable(boolean touchable) {
        this.touchable = touchable;
    }

    public void setHits(List<TextHit> hits, int imageWidth, int imageHeight) {
        this.hits.clear();
        if (hits != null) {
            for (TextHit hit : hits) {
                if (hit != null) {
                    this.hits.add(hit);
                }
            }
        }
        this.imageWidth = Math.max(1, imageWidth);
        this.imageHeight = Math.max(1, imageHeight);
        selectedHit = null;
        invalidate();
    }

    public void clearHits() {
        selectedHit = null;
        if (!hits.isEmpty()) {
            hits.clear();
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (hits.isEmpty()) {
            return;
        }
        imageRect(imageBounds);
        float textRadius = dp(6f);
        for (TextHit hit : hits) {
            viewRect(hit, imageBounds, drawBox);
            canvas.drawRoundRect(drawBox, textRadius, textRadius, textOuterPaint);
            canvas.drawRoundRect(drawBox, textRadius, textRadius,
                    hit == selectedHit ? selectedPaint : textInnerPaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (!touchable || hits.isEmpty()) {
            return false;
        }
        if (action == MotionEvent.ACTION_DOWN) {
            return true;
        }
        if (action != MotionEvent.ACTION_UP) {
            return true;
        }
        imageRect(imageBounds);
        float x = event.getX();
        float y = event.getY();
        float padding = dp(10f);
        TextHit best = null;
        float bestArea = Float.MAX_VALUE;
        for (int i = hits.size() - 1; i >= 0; i--) {
            TextHit hit = hits.get(i);
            viewRect(hit, imageBounds, drawBox);
            drawBox.inset(-padding, -padding);
            if (drawBox.contains(x, y)) {
                float area = Math.max(0f, drawBox.width()) * Math.max(0f, drawBox.height());
                if (area < bestArea) {
                    bestArea = area;
                    best = hit;
                }
            }
        }
        if (best != null) {
            performClick();
            if (listener != null) {
                listener.onBoxSelected(best);
            }
            return true;
        }
        return false;
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private void imageRect(RectF out) {
        float width = Math.max(1, getWidth());
        float height = Math.max(1, getHeight());
        float scale = cropToFill
                ? Math.max(width / imageWidth, height / imageHeight)
                : Math.min(width / imageWidth, height / imageHeight);
        float displayWidth = imageWidth * scale;
        float displayHeight = imageHeight * scale;
        float left = (width - displayWidth) / 2f;
        float top = (height - displayHeight) / 2f;
        out.set(left, top, left + displayWidth, top + displayHeight);
    }

    private static void viewRect(TextHit hit, RectF imageRect, RectF out) {
        out.set(
                imageRect.left + hit.left * imageRect.width(),
                imageRect.top + hit.top * imageRect.height(),
                imageRect.left + hit.right * imageRect.width(),
                imageRect.top + hit.bottom * imageRect.height());
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
