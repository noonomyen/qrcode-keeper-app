package com.noonomyen.qrcodekeeper.ocr;

import android.content.Context;
import android.graphics.Bitmap;

public interface OcrBackend {

    boolean open(Context context, OcrModelCatalog.ModelVersion model, String cachePath);

    float[] detectRaw(Bitmap source, int maxSide);

    String recognizeRaw(Bitmap crop);

    String getBackendInfo();

    long getReadyTimeMs();

    void close();
}
