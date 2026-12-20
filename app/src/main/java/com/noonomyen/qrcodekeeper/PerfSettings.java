package com.noonomyen.qrcodekeeper;

import android.content.Context;
import android.content.SharedPreferences;

import com.noonomyen.qrcodekeeper.ocr.OcrEngineCatalog;
import com.noonomyen.qrcodekeeper.ocr.OcrModelCatalog;

public final class PerfSettings {

    private static final String PREFS = "settings";
    private static final String KEY_OCR_ENABLED = "ocr_enabled";
    private static final String KEY_USE_VULKAN = "use_vulkan_compute";
    private static final String KEY_MODEL_VERSION = "model_version";
    private static final String KEY_OCR_ENGINE = "ocr_engine";
    private static final String KEY_DEBUG_HUD = "debug_hud";

    private PerfSettings() {
    }

    public static boolean isOcrEnabled(Context context) {
        return prefs(context).getBoolean(KEY_OCR_ENABLED, true);
    }

    public static void setOcrEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_OCR_ENABLED, enabled).apply();
    }

    public static boolean isVulkanComputeEnabled(Context context) {
        SharedPreferences p = prefs(context);
        if (p.contains(KEY_USE_VULKAN)) {
            return p.getBoolean(KEY_USE_VULKAN, true);
        }
        String legacy = p.getString(KEY_OCR_ENGINE, OcrEngineCatalog.DEFAULT_ENGINE_ID);
        return !"ncnn_cpu".equals(OcrEngineCatalog.resolve(legacy).id);
    }

    public static void setVulkanComputeEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_USE_VULKAN, enabled).apply();
    }

    public static String getEngineId(Context context) {
        return isVulkanComputeEnabled(context)
                ? "ncnn_vulkan" : "ncnn_cpu";
    }

    public static String getModelVersionId(Context context) {
        String id = prefs(context).getString(
                KEY_MODEL_VERSION, OcrModelCatalog.DEFAULT_MODEL_VERSION_ID);
        return OcrModelCatalog.resolve(id).id;
    }

    public static void setModelVersionId(Context context, String id) {
        prefs(context).edit().putString(
                KEY_MODEL_VERSION, OcrModelCatalog.resolve(id).id).apply();
    }

    public static boolean isDebugHudEnabled(Context context) {
        return prefs(context).getBoolean(KEY_DEBUG_HUD, false);
    }

    public static void setDebugHudEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_DEBUG_HUD, enabled).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
