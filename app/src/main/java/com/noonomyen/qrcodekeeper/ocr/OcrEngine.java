package com.noonomyen.qrcodekeeper.ocr;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.widget.Toast;

import com.noonomyen.qrcodekeeper.PerfSettings;
import com.noonomyen.qrcodekeeper.R;
import com.noonomyen.qrcodekeeper.qr.QrBounds;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

public final class OcrEngine {

    public interface RebuildCallback {
        void onComplete(boolean success);
    }

    public interface PrepareCallback {

        void onCompileStarted();

        void onComplete(boolean success);
    }

    private static final String TAG = "OcrEngine";
    private static final String CACHE_SCHEMA = "6";
    private static final int DET_MAX_SIDE = 2048;
    private static final int MAX_BOX_TEXT = 60;

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(
            new ThreadFactory() {
                @Override
                public Thread newThread(Runnable runnable) {
                    Thread thread = new Thread(runnable, "ocr-worker");
                    thread.setDaemon(true);
                    return thread;
                }
            });

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static OcrEngine shared;
    private static volatile String expectedFingerprint;
    private static volatile String expectedFingerprintKey;
    private static volatile boolean fallbackToastShown;

    private final Context context;
    private OcrBackend backend;
    private String activeEngineId;
    private String activeModelVersionId;
    private volatile String actualEngineId;
    private volatile long readyMs;
    private volatile String backendInfo = "not ready";

    private OcrEngine(Context context) {
        this.context = context.getApplicationContext();
    }

    public static synchronized OcrEngine shared(Context context) {
        if (shared == null) {
            shared = new OcrEngine(context.getApplicationContext());
        }
        return shared;
    }

    private static boolean needsShaderCompileForSelection(Context context) {
        String engineId = selectedEngineId(context);
        OcrEngineCatalog.EngineOption option = OcrEngineCatalog.resolve(engineId);
        if (!option.requiresShaderCache) {
            return false;
        }
        OcrModelCatalog.ModelVersion model = selectedModelVersion(context);
        Map<String, String> meta = readMetadata(context, engineId, model.id);
        if (meta == null) {
            return true;
        }
        PackageVersion version = packageVersion(context.getApplicationContext());
        if (!CACHE_SCHEMA.equals(meta.get("schema"))
                || !String.valueOf(version.code).equals(meta.get("appVersionCode"))
                || !version.name.equals(meta.get("appVersionName"))
                || !engineId.equals(meta.get("engine"))
                || !model.id.equals(meta.get("model"))) {
            return true;
        }
        String mode = meta.get("cache");
        if ("cpu".equals(mode)) {
            return false;
        }
        if ("gpu".equals(mode)) {
            File cache = cacheFile(context, engineId, model.id);
            return !(cache.isFile() && cache.length() > 0L);
        }
        return true;
    }

    public static void prepareAsync(Context context, PrepareCallback callback) {
        final Context app = context.getApplicationContext();
        try {
            WORKER.execute(() -> {
                boolean valid = false;
                String engineId = selectedEngineId(app);
                OcrModelCatalog.ModelVersion model = selectedModelVersion(app);
                OcrEngineCatalog.EngineOption option = OcrEngineCatalog.resolve(engineId);
                try {
                    String fingerprint = expectedFingerprint(app);
                    valid = fingerprint != null
                            && isCacheValid(app, fingerprint, option.id, model.id);
                } catch (Throwable t) {
                    Log.e(TAG, "cache validation failed", t);
                }
                if (!valid && option.requiresShaderCache && callback != null) {
                    mainHandler().post(callback::onCompileStarted);
                }
                boolean ok = false;
                try {
                    ok = shared(app).prewarm();
                } catch (Throwable t) {
                    Log.e(TAG, "prewarm failed", t);
                }
                final boolean result = ok;
                if (callback != null) {
                    mainHandler().post(() -> callback.onComplete(result));
                }
            });
        } catch (RuntimeException t) {
            Log.e(TAG, "prewarm rejected", t);
            if (callback != null) {
                mainHandler().post(() -> callback.onComplete(false));
            }
        }
    }

    public static void recompileShadersAsync(Context context, RebuildCallback callback) {
        final Context app = context.getApplicationContext();
        try {
            WORKER.execute(() -> {
                boolean ok = false;
                try {
                    OcrEngine engine;
                    synchronized (OcrEngine.class) {
                        if (shared == null) {
                            shared = new OcrEngine(app);
                        }
                        engine = shared;
                    }
                    synchronized (engine) {
                        engine.closeInternal();
                        deleteAllCacheFiles(app);
                        ok = engine.prewarm();
                    }
                } catch (Throwable t) {
                    Log.e(TAG, "shader recompile failed", t);
                }
                final boolean result = ok;
                if (callback != null) {
                    mainHandler().post(() -> callback.onComplete(result));
                }
            });
        } catch (RuntimeException t) {
            Log.e(TAG, "shader recompile rejected", t);
            if (callback != null) {
                mainHandler().post(() -> callback.onComplete(false));
            }
        }
    }

    private static Handler mainHandler() {
        return MAIN_HANDLER;
    }

    private static String safeEngineId(String engineId) {
        StringBuilder out = new StringBuilder(engineId.length());
        for (int i = 0; i < engineId.length(); i++) {
            char c = engineId.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '_' || c == '-') {
                out.append(c);
            } else {
                out.append('_');
            }
        }
        return out.toString();
    }

    private static File cacheFile(Context context, String engineId, String modelId) {
        return new File(context.getApplicationContext().getFilesDir(),
                "ppocr_pipeline_cache_" + safeEngineId(engineId) + "_"
                        + safeEngineId(modelId) + ".bin");
    }

    private static File metaFile(Context context, String engineId, String modelId) {
        return new File(context.getApplicationContext().getFilesDir(),
                "ppocr_pipeline_cache_" + safeEngineId(engineId) + "_"
                        + safeEngineId(modelId) + ".meta");
    }

    private static void deleteCacheFiles(Context context, String engineId, String modelId) {
        File cache = cacheFile(context, engineId, modelId);
        if (cache.exists()) {
            cache.delete();
        }
        File temp = new File(cache.getPath() + ".tmp");
        if (temp.exists()) {
            temp.delete();
        }
        File meta = metaFile(context, engineId, modelId);
        if (meta.exists()) {
            meta.delete();
        }
        File metaTemp = new File(meta.getPath() + ".tmp");
        if (metaTemp.exists()) {
            metaTemp.delete();
        }
    }

    private static void deleteAllCacheFiles(Context context) {
        File dir = context.getApplicationContext().getFilesDir();
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            String name = file.getName();
            if (name.startsWith("ppocr_pipeline_cache")) {
                file.delete();
            }
        }
    }

    private static String selectedEngineId(Context context) {
        return OcrEngineCatalog.resolve(PerfSettings.getEngineId(context)).id;
    }

    private static OcrModelCatalog.ModelVersion selectedModelVersion(Context context) {
        return OcrModelCatalog.resolve(PerfSettings.getModelVersionId(context));
    }

    private static String expectedFingerprint(Context context) {
        Context app = context.getApplicationContext();
        String engineId = selectedEngineId(app);
        OcrModelCatalog.ModelVersion model = selectedModelVersion(app);
        String modelId = model.id;
        PackageVersion version = packageVersion(app);
        String key = CACHE_SCHEMA + "|" + version.code + "|" + version.name
                + "|" + engineId + "|" + modelId;
        String cached = expectedFingerprint;
        if (cached != null && key.equals(expectedFingerprintKey)) {
            return cached;
        }
        synchronized (OcrEngine.class) {
            cached = expectedFingerprint;
            if (cached != null && key.equals(expectedFingerprintKey)) {
                return cached;
            }
            try {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                updateDigest(digest, "schema=" + CACHE_SCHEMA + "\n");
                updateDigest(digest, "appVersionCode=" + version.code + "\n");
                updateDigest(digest, "appVersionName=" + version.name + "\n");
                updateDigest(digest, "engine=" + engineId + "\n");
                updateDigest(digest, "model=" + modelId + "\n");
                AssetManager assets = app.getAssets();
                byte[] buffer = new byte[16 * 1024];
                for (String asset : OcrModelCatalog.assetPaths(model)) {
                    updateDigest(digest, asset + ":");
                    try (InputStream in = assets.open(asset)) {
                        int read;
                        while ((read = in.read(buffer)) != -1) {
                            digest.update(buffer, 0, read);
                        }
                    }
                    updateDigest(digest, "\n");
                }
                byte[] hash = digest.digest();
                StringBuilder hex = new StringBuilder(hash.length * 2);
                for (byte b : hash) {
                    hex.append(String.format(Locale.US, "%02x", b & 0xFF));
                }
                cached = hex.toString();
                expectedFingerprintKey = key;
                expectedFingerprint = cached;
                return cached;
            } catch (Exception e) {
                Log.e(TAG, "fingerprint failed", e);
                return null;
            }
        }
    }

    private static void updateDigest(MessageDigest digest, String value) {
        digest.update(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String cachedMode(Context context, String fingerprint,
                                     String engineId, String modelId) {
        Map<String, String> meta = readMetadata(context, engineId, modelId);
        if (meta == null) {
            return null;
        }
        PackageVersion version = packageVersion(context.getApplicationContext());
        if (!CACHE_SCHEMA.equals(meta.get("schema"))
                || !String.valueOf(version.code).equals(meta.get("appVersionCode"))
                || !version.name.equals(meta.get("appVersionName"))
                || !engineId.equals(meta.get("engine"))
                || !modelId.equals(meta.get("model"))
                || !fingerprint.equals(meta.get("fingerprint"))) {
            return null;
        }
        String mode = meta.get("cache");
        if ("gpu".equals(mode)) {
            File cache = cacheFile(context, engineId, modelId);
            return cache.isFile() && cache.length() > 0L ? mode : null;
        }
        return "cpu".equals(mode) ? mode : null;
    }

    private static boolean isCacheValid(Context context, String fingerprint,
                                        String engineId, String modelId) {
        return cachedMode(context, fingerprint, engineId, modelId) != null;
    }

    private static void writeMetadataIfPossible(Context context, String fingerprint,
                                                String backendInfo, String engineId,
                                                String modelId) {
        if (fingerprint == null) {
            return;
        }
        boolean gpu = backendInfo != null && backendInfo.startsWith("vulkan");
        String cacheMode;
        if (gpu) {
            File cache = cacheFile(context, engineId, modelId);
            if (!cache.isFile() || cache.length() <= 0L) {
                Log.w(TAG, "pipeline cache missing; metadata not written");
                return;
            }
            cacheMode = "gpu";
        } else {
            cacheMode = "cpu";
        }
        PackageVersion version = packageVersion(context.getApplicationContext());
        String content = "schema=" + CACHE_SCHEMA + "\n"
                + "appVersionCode=" + version.code + "\n"
                + "appVersionName=" + version.name + "\n"
                + "engine=" + engineId + "\n"
                + "model=" + modelId + "\n"
                + "fingerprint=" + fingerprint + "\n"
                + "cache=" + cacheMode + "\n"
                + "compiledAt=" + System.currentTimeMillis() + "\n";
        File meta = metaFile(context, engineId, modelId);
        File temp = new File(meta.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(temp)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
            out.flush();
            out.getFD().sync();
        } catch (IOException e) {
            Log.w(TAG, "cannot write pipeline cache metadata", e);
            if (temp.exists()) {
                temp.delete();
            }
            return;
        }
        if (!temp.renameTo(meta)) {
            if (meta.exists()) {
                meta.delete();
            }
            if (!temp.renameTo(meta)) {
                Log.w(TAG, "cannot store pipeline cache metadata");
                if (temp.exists()) {
                    temp.delete();
                }
            }
        }
    }

    private static Map<String, String> readMetadata(Context context, String engineId,
                                                    String modelId) {
        File meta = metaFile(context, engineId, modelId);
        if (!meta.isFile() || meta.length() <= 0L || meta.length() > 4096L) {
            return null;
        }
        String raw;
        try (FileInputStream in = new FileInputStream(meta);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[512];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            raw = new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
        Map<String, String> values = new HashMap<>();
        for (String line : raw.split("\n")) {
            int eq = line.indexOf('=');
            if (eq > 0) {
                values.put(line.substring(0, eq), line.substring(eq + 1));
            }
        }
        return values;
    }

    private static final class PackageVersion {
        final long code;
        final String name;

        PackageVersion(long code, String name) {
            this.code = code;
            this.name = name == null ? "" : name.replace("\n", " ").replace("\r", " ");
        }
    }

    private static PackageVersion packageVersion(Context context) {
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            long code = Build.VERSION.SDK_INT >= 28
                    ? info.getLongVersionCode()
                    : info.versionCode;
            return new PackageVersion(code, info.versionName);
        } catch (PackageManager.NameNotFoundException e) {
            return new PackageVersion(0L, "");
        }
    }

    public synchronized boolean prewarm() {
        return ensureReady();
    }

    public void applyModelSelectionAsync() {
        applyModelSelectionAsync(null, null);
    }

    public void applyModelSelectionAsync(Runnable onLoading, Runnable onComplete) {
        try {
            WORKER.execute(() -> {
                try {
                    if (onLoading != null && needsShaderCompileForSelection(context)) {
                        mainHandler().post(onLoading);
                    }
                    applyModelSelection();
                } catch (Throwable t) {
                    Log.e(TAG, "model selection failed", t);
                }
                if (onComplete != null) {
                    mainHandler().post(onComplete);
                }
            });
        } catch (RuntimeException t) {
            Log.e(TAG, "model selection rejected", t);
            if (onComplete != null) {
                mainHandler().post(onComplete);
            }
        }
    }

    public synchronized void applyModelSelection() {
        if (backend == null) {
            prewarm();
            return;
        }
        String engineId = selectedEngineId(context);
        String modelId = selectedModelVersion(context).id;
        if (!engineId.equals(activeEngineId) || !modelId.equals(activeModelVersionId)) {
            closeInternal();
            prewarm();
        }
    }

    public String getBackendInfo() {
        return backendInfo;
    }

    public long getReadyTimeMs() {
        return readyMs;
    }

    public String getActiveEngineId() {
        return actualEngineId != null ? actualEngineId : selectedEngineId(context);
    }

    public synchronized List<TextHit> detectBoxes(Bitmap source, QrBounds qrBounds, int maxSide) {
        return detectInternal(source, clampSide(maxSide), qrBounds);
    }

    private static int clampSide(int side) {
        return Math.max(160, Math.min(DET_MAX_SIDE, side));
    }

    private synchronized List<TextHit> detectInternal(Bitmap source, int maxSide,
                                                      QrBounds qrBounds) {
        if (source == null || !ensureReady()) {
            return Collections.emptyList();
        }
        float[] raw;
        try {
            raw = backend.detectRaw(source, maxSide);
        } catch (Throwable t) {
            Log.e(TAG, "detect failed", t);
            return Collections.emptyList();
        }
        return filterQrBoxes(parseHits(raw, source.getWidth(), source.getHeight()), source, qrBounds);
    }

    private static List<TextHit> parseHits(float[] raw, int imageWidth, int imageHeight) {
        if (raw == null || raw.length < 5) {
            return Collections.emptyList();
        }
        List<TextHit> hits = new ArrayList<>(raw.length / 5);
        for (int i = 0; i + 4 < raw.length; i += 5) {
            float left = clamp(raw[i]);
            float top = clamp(raw[i + 1]);
            float right = clamp(raw[i + 2]);
            float bottom = clamp(raw[i + 3]);
            int confidence = Math.round(clamp(raw[i + 4]) * 100f);
            if (confidence < 55) {
                continue;
            }
            float normW = right - left;
            float normH = bottom - top;
            if (normW < 0.004f || normH < 0.003f) {
                continue;
            }
            float area = normW * normH;
            if (area < 0.00012f || area > 0.22f) {
                continue;
            }
            float pixelW = normW * Math.max(1, imageWidth);
            float pixelH = normH * Math.max(1, imageHeight);
            if (pixelW < 8f || pixelH < 6f) {
                continue;
            }
            float aspect = pixelW / Math.max(1f, pixelH);
            if (aspect < 0.2f || aspect > 32f) {
                continue;
            }
            hits.add(new TextHit(left, top, right, bottom));
        }
        return hits;
    }

    public synchronized String recognizeBox(Bitmap source, TextHit box) {
        if (source == null || box == null) {
            return "";
        }
        Bitmap crop = cropBox(source, box);
        if (crop == null) {
            return "";
        }
        try {
            return recognizeCrop(crop);
        } finally {
            if (crop != source) {
                crop.recycle();
            }
        }
    }

    private synchronized String recognizeCrop(Bitmap crop) {
        if (crop == null || !ensureReady()) {
            return "";
        }
        try {
            return cleanText(backend.recognizeRaw(crop));
        } catch (Throwable t) {
            Log.e(TAG, "recognize failed", t);
            return "";
        }
    }

    private void closeInternal() {
        if (backend != null) {
            backend.close();
            backend = null;
        }
        activeEngineId = null;
        activeModelVersionId = null;
        actualEngineId = null;
        backendInfo = "not ready";
        readyMs = 0L;
    }

    private static boolean isVulkanBackend(String info) {
        return info != null && info.startsWith("vulkan");
    }

    private static void notifyVulkanFallback(Context context) {
        if (fallbackToastShown) {
            return;
        }
        fallbackToastShown = true;
        mainHandler().post(() -> Toast.makeText(
                context.getApplicationContext(),
                R.string.engine_vulkan_fallback,
                Toast.LENGTH_LONG).show());
    }

    private boolean ensureReady() {
        String engineId = selectedEngineId(context);
        OcrModelCatalog.ModelVersion model = selectedModelVersion(context);
        if (backend != null) {
            if (!engineId.equals(activeEngineId)
                    || !model.id.equals(activeModelVersionId)) {
                closeInternal();
            } else {
                return true;
            }
        }
        File cache = cacheFile(context, engineId, model.id);
        File parent = cache.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        String fingerprint = expectedFingerprint(context);
        String storedMode = fingerprint == null ? null
                : cachedMode(context, fingerprint, engineId, model.id);
        boolean cacheValid = storedMode != null;
        if (!cacheValid) {
            deleteCacheFiles(context, engineId, model.id);
        }
        OcrEngineCatalog.EngineOption option = OcrEngineCatalog.resolve(engineId);
        long readyStart = SystemClock.elapsedRealtime();
        OcrBackend created = null;
        boolean opened = false;
        boolean fallback = false;
        boolean reusedCpuFallback = option.fallbackEngineId != null && "cpu".equals(storedMode);

        if (reusedCpuFallback) {
            OcrEngineCatalog.EngineOption fallbackOption =
                    OcrEngineCatalog.find(option.fallbackEngineId);
            if (fallbackOption != null) {
                try {
                    created = fallbackOption.createBackend();
                    opened = created != null && created.open(
                            context, model, cache.getAbsolutePath());
                } catch (Throwable t) {
                    Log.e(TAG, "CPU fallback open failed", t);
                    opened = false;
                }
            }
            fallback = opened;
        } else {
            try {
                created = option.createBackend();
                opened = created != null && created.open(
                        context, model, cache.getAbsolutePath());
            } catch (Throwable t) {
                Log.e(TAG, "backend open failed", t);
                opened = false;
            }
            if (!opened && "gpu".equals(storedMode)) {
                if (created != null) {
                    try {
                        created.close();
                    } catch (Throwable ignored) {
                    }
                    created = null;
                }
                deleteCacheFiles(context, engineId, model.id);
                cacheValid = false;
                try {
                    created = option.createBackend();
                    opened = created != null && created.open(
                            context, model, cache.getAbsolutePath());
                } catch (Throwable t) {
                    Log.e(TAG, "backend retry failed", t);
                    opened = false;
                }
            }
            if (option.fallbackEngineId != null) {
                boolean backendCpu = opened && created != null
                        && !isVulkanBackend(created.getBackendInfo());
                if (!opened || backendCpu) {
                    if (!opened) {
                        if (created != null) {
                            try {
                                created.close();
                            } catch (Throwable ignored) {
                            }
                            created = null;
                        }
                        OcrEngineCatalog.EngineOption fallbackOption =
                                OcrEngineCatalog.find(option.fallbackEngineId);
                        if (fallbackOption != null) {
                            try {
                                created = fallbackOption.createBackend();
                                opened = created != null && created.open(
                                        context, model, cache.getAbsolutePath());
                            } catch (Throwable t) {
                                Log.e(TAG, "CPU fallback open failed", t);
                                opened = false;
                            }
                        }
                    }
                    if (opened) {
                        fallback = true;
                    }
                }
            }
        }
        if (!opened) {
            if (created != null) {
                try {
                    created.close();
                } catch (Throwable ignored) {
                }
            }
            backendInfo = "init failed";
            return false;
        }
        backend = created;
        activeEngineId = option.id;
        activeModelVersionId = model.id;
        String info = created.getBackendInfo();
        backendInfo = info;
        boolean cpuActual = !isVulkanBackend(info);
        boolean cpuFallback = option.fallbackEngineId != null && (fallback || cpuActual);
        actualEngineId = cpuFallback ? option.fallbackEngineId : option.id;
        long backendReady = created.getReadyTimeMs();
        readyMs = backendReady > 0L
                ? backendReady
                : SystemClock.elapsedRealtime() - readyStart;
        if (cpuFallback) {
            if (!reusedCpuFallback) {
                deleteCacheFiles(context, engineId, model.id);
                writeMetadataIfPossible(context, fingerprint, backendInfo,
                        engineId, model.id);
            }
            notifyVulkanFallback(context);
        } else if (!cacheValid) {
            writeMetadataIfPossible(context, fingerprint, backendInfo,
                    engineId, model.id);
        }
        Log.i(TAG, "backend engine=" + option.id + " actual=" + actualEngineId
                + " model=" + model.id
                + " readyMs=" + readyMs + " " + backendInfo);
        return true;
    }

    private static List<TextHit> filterQrBoxes(List<TextHit> hits, Bitmap source, QrBounds qrBounds) {
        if (hits.isEmpty() || source == null || qrBounds == null) {
            return hits;
        }
        int width = source.getWidth();
        int height = source.getHeight();
        if (width <= 0 || height <= 0) {
            return hits;
        }
        QrBounds qr = qrBounds.clamp(width, height);
        if (qr.width() <= 0 || qr.height() <= 0) {
            return hits;
        }
        float margin = Math.max(2f, Math.max(qr.width(), qr.height()) * 0.06f);
        float qrLeft = (qr.left - margin) / width;
        float qrTop = (qr.top - margin) / height;
        float qrRight = (qr.right + margin) / width;
        float qrBottom = (qr.bottom + margin) / height;
        List<TextHit> filtered = new ArrayList<>(hits.size());
        for (TextHit hit : hits) {
            float overlapWidth = Math.min(hit.right, qrRight) - Math.max(hit.left, qrLeft);
            float overlapHeight = Math.min(hit.bottom, qrBottom) - Math.max(hit.top, qrTop);
            if (overlapWidth > 0f && overlapHeight > 0f) {
                float boxArea = Math.max(1e-6f, (hit.right - hit.left) * (hit.bottom - hit.top));
                if ((overlapWidth * overlapHeight) / boxArea >= 0.15f) {
                    continue;
                }
            }
            filtered.add(hit);
        }
        return filtered;
    }

    private static Bitmap cropBox(Bitmap source, TextHit box) {
        int width = source.getWidth();
        int height = source.getHeight();
        if (width <= 0 || height <= 0) {
            return null;
        }
        int left = Math.round(clamp(box.left) * width);
        int top = Math.round(clamp(box.top) * height);
        int right = Math.round(clamp(box.right) * width);
        int bottom = Math.round(clamp(box.bottom) * height);
        left = Math.max(0, Math.min(width - 1, left));
        top = Math.max(0, Math.min(height - 1, top));
        right = Math.max(left + 1, Math.min(width, right));
        bottom = Math.max(top + 1, Math.min(height, bottom));
        int padX = Math.max(2, Math.round((right - left) * 0.03f));
        int padY = Math.max(2, Math.round((bottom - top) * 0.05f));
        left = Math.max(0, left - padX);
        top = Math.max(0, top - padY);
        right = Math.min(width, right + padX);
        bottom = Math.min(height, bottom + padY);
        if (right <= left || bottom <= top) {
            return null;
        }
        try {
            return Bitmap.createBitmap(source, left, top, right - left, bottom - top);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String cleanText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(raw.length());
        boolean pendingSpace = false;
        for (int i = 0; i < raw.length(); ) {
            int cp = raw.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) {
                pendingSpace = out.length() > 0;
                continue;
            }
            if (Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT) {
                continue;
            }
            if (pendingSpace) {
                out.append(' ');
                pendingSpace = false;
            }
            out.appendCodePoint(cp);
        }
        String text = out.toString().trim();
        if (text.codePointCount(0, text.length()) > MAX_BOX_TEXT) {
            int end = text.offsetByCodePoints(0, MAX_BOX_TEXT);
            text = text.substring(0, end).trim();
        }
        return text;
    }

    private static float clamp(float value) {
        return Math.max(0f, Math.min(1f, value));
    }
}
