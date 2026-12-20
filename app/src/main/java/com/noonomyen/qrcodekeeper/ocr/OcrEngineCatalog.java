package com.noonomyen.qrcodekeeper.ocr;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class OcrEngineCatalog {

    public interface BackendFactory {
        OcrBackend create();
    }

    public static final class EngineOption {
        public final String id;
        public final String label;
        public final boolean requiresShaderCache;
        public final String fallbackEngineId;
        private final BackendFactory factory;

        EngineOption(String id, String label, boolean requiresShaderCache,
                     String fallbackEngineId, BackendFactory factory) {
            this.id = id;
            this.label = label;
            this.requiresShaderCache = requiresShaderCache;
            this.fallbackEngineId = fallbackEngineId;
            this.factory = factory;
        }

        public OcrBackend createBackend() {
            return factory.create();
        }
    }

    public static final String DEFAULT_ENGINE_ID = "ncnn_vulkan";

    private static final List<EngineOption> ENGINES = Collections.unmodifiableList(
            Arrays.asList(
                    new EngineOption("ncnn_vulkan", "ncnn vulkan", true, "ncnn_cpu",
                            () -> new NcnnOcrBackend(true)),
                    new EngineOption("ncnn_cpu", "ncnn cpu", false, null,
                            () -> new NcnnOcrBackend(false))
            ));

    private OcrEngineCatalog() {
    }

    public static EngineOption find(String id) {
        for (EngineOption option : ENGINES) {
            if (option.id.equals(id)) {
                return option;
            }
        }
        return null;
    }

    public static EngineOption resolve(String id) {
        EngineOption option = find(id);
        if (option != null) {
            return option;
        }
        for (EngineOption candidate : ENGINES) {
            if (candidate.id.equals(DEFAULT_ENGINE_ID)) {
                return candidate;
            }
        }
        return ENGINES.get(0);
    }
}
