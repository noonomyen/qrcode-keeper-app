package com.noonomyen.qrcodekeeper.qr;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

public final class QrView extends View {

    private final Paint paint = new Paint();
    private QrMatrix matrix;

    public QrView(Context context, AttributeSet attrs) {
        super(context, attrs);
        paint.setColor(Color.BLACK);
        paint.setStyle(Paint.Style.FILL);
        paint.setAntiAlias(false);
    }

    public void setMatrix(QrMatrix matrix) {
        this.matrix = matrix;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(Color.WHITE);
        if (matrix == null) {
            return;
        }
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }

        int quiet = QrMatrix.QUIET_ZONE;
        int dimension = matrix.dimension;
        int total = dimension + quiet * 2;
        int shortSide = Math.min(width, height);
        int scale = shortSide / total;

        if (scale >= 1) {
            int span = scale * total;
            int left = (width - span) / 2;
            int top = (height - span) / 2;
            int offset = quiet * scale;
            int originX = left + offset;
            int originY = top + offset;

            for (int y = 0; y < dimension; y++) {
                int rowTop = originY + y * scale;
                int rowBottom = rowTop + scale;
                int x = 0;
                while (x < dimension) {
                    if (!matrix.isDark(x, y)) {
                        x++;
                        continue;
                    }
                    int start = x;
                    while (x < dimension && matrix.isDark(x, y)) {
                        x++;
                    }
                    canvas.drawRect(originX + start * scale, rowTop, originX + x * scale, rowBottom, paint);
                }
            }
            return;
        }

        float fscale = shortSide / (float) total;
        int span = Math.round(fscale * total);
        int left = (width - span) / 2;
        int top = (height - span) / 2;
        float originX = left + quiet * fscale;
        float originY = top + quiet * fscale;
        for (int y = 0; y < dimension; y++) {
            float rowTop = originY + y * fscale;
            for (int x = 0; x < dimension; x++) {
                if (matrix.isDark(x, y)) {
                    canvas.drawRect(
                            originX + x * fscale,
                            rowTop,
                            originX + (x + 1) * fscale,
                            rowTop + fscale + 0.5f,
                            paint);
                }
            }
        }
    }
}
