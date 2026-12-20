package com.noonomyen.qrcodekeeper.qr;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

public final class QrRenderer {

    private QrRenderer() {
    }

    public static Bitmap toBitmap(QrMatrix matrix, int sizePx) {
        int size = Math.max(16, sizePx);
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(Color.WHITE);

        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint();
        paint.setColor(Color.BLACK);
        paint.setStyle(Paint.Style.FILL);
        paint.setAntiAlias(false);

        int quiet = QrMatrix.QUIET_ZONE;
        int dimension = matrix.dimension;
        int total = dimension + quiet * 2;
        int[] edges = new int[total + 1];
        for (int i = 0; i <= total; i++) {
            edges[i] = Math.round(i * (float) size / total);
        }

        for (int y = 0; y < dimension; y++) {
            int top = edges[y + quiet];
            int bottom = edges[y + quiet + 1];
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
                canvas.drawRect(edges[start + quiet], top, edges[x + quiet], bottom, paint);
            }
        }
        return bitmap;
    }
}
