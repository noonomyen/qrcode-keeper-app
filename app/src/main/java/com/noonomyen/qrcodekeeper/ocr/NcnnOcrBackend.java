package com.noonomyen.qrcodekeeper.ocr;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.locks.ReentrantReadWriteLock;

public final class NcnnOcrBackend implements OcrBackend {

    private static final String TAG = "OcrNcnnBackend";

    static {
        System.loadLibrary("qrkeep_ocr");
    }

    private final boolean useVulkan;
    private final ReentrantReadWriteLock rwLock = new ReentrantReadWriteLock();
    private volatile long handle;
    private volatile long readyMs;
    private volatile String backendInfo = "not ready";

    public NcnnOcrBackend(boolean useVulkan) {
        this.useVulkan = useVulkan;
    }

    @Override
    public boolean open(Context context, OcrModelCatalog.ModelVersion model, String cachePath) {
        rwLock.writeLock().lock();
        try {
            closeInternalLocked();
            OcrModelCatalog.ModelVersion selected = OcrModelCatalog.resolve(model == null ? null : model.id);
            AssetManager assets = context.getAssets();
            String recKeys;
            try {
                recKeys = readAssetText(assets, selected.keysAsset);
            } catch (IOException e) {
                Log.e(TAG, "cannot read OCR model assets", e);
                return false;
            }
            long start = android.os.SystemClock.elapsedRealtime();
            long createdHandle;
            try {
                createdHandle = nativeCreate(
                        assets,
                        selected.detectorParamAsset,
                        selected.detectorBinAsset,
                        selected.id,
                        selected.recognitionParamAsset,
                        selected.recognitionBinAsset,
                        recKeys,
                        cachePath,
                        useVulkan);
            } catch (Throwable t) {
                Log.e(TAG, "ncnn OCR initialization failed", t);
                backendInfo = "init failed";
                return false;
            }
            if (createdHandle == 0) {
                Log.e(TAG, "ncnn OCR initialization failed");
                backendInfo = "init failed";
                return false;
            }
            handle = createdHandle;
            boolean warmed;
            try {
                warmed = nativeWarmup(handle);
            } catch (Throwable t) {
                Log.w(TAG, "warmup failed", t);
                warmed = false;
            }
            if (useVulkan && !warmed) {
                Log.w(TAG, "Vulkan warmup failed; falling back to CPU");
                closeInternalLocked();
                return false;
            }
            String info = nativeBackendInfo(handle);
            backendInfo = info == null ? "unknown" : info;
            readyMs = android.os.SystemClock.elapsedRealtime() - start;
            Log.i(TAG, "readyMs=" + readyMs + " engine="
                    + (useVulkan ? "ncnn_vulkan" : "ncnn_cpu")
                    + " model=" + selected.id
                    + " " + backendInfo);
            return true;
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    private static String readAssetText(AssetManager assets, String path) throws IOException {
        try (InputStream in = assets.open(path)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    @Override
    public float[] detectRaw(Bitmap source, int maxSide) {
        rwLock.readLock().lock();
        try {
            long current = handle;
            if (current == 0 || source == null) {
                return null;
            }
            return nativeDetect(current, source, maxSide);
        } catch (Throwable t) {
            Log.e(TAG, "native detect failed", t);
            return null;
        } finally {
            rwLock.readLock().unlock();
        }
    }

    @Override
    public String recognizeRaw(Bitmap crop) {
        rwLock.readLock().lock();
        try {
            long current = handle;
            if (current == 0 || crop == null) {
                return "";
            }
            String result = nativeRecognize(current, crop);
            return result == null ? "" : result;
        } catch (Throwable t) {
            Log.e(TAG, "native recognize failed", t);
            return "";
        } finally {
            rwLock.readLock().unlock();
        }
    }

    @Override
    public String getBackendInfo() {
        return backendInfo;
    }

    @Override
    public long getReadyTimeMs() {
        return readyMs;
    }

    @Override
    public void close() {
        rwLock.writeLock().lock();
        try {
            closeInternalLocked();
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    private void closeInternalLocked() {
        if (handle != 0) {
            try {
                nativeClose(handle);
            } catch (Throwable ignored) {
            }
            handle = 0;
        }
        backendInfo = "not ready";
        readyMs = 0L;
    }

    private static native long nativeCreate(
            AssetManager assets,
            String detParam,
            String detBin,
            String recId,
            String recParam,
            String recBin,
            String recKeys,
            String cachePath,
            boolean useVulkan);

    private static native boolean nativeWarmup(long handle);

    private static native float[] nativeDetect(long handle, Bitmap bitmap, int maxSide);

    private static native String nativeRecognize(long handle, Bitmap bitmap);

    private static native String nativeBackendInfo(long handle);

    private static native void nativeClose(long handle);
}
