package com.noonomyen.qrcodekeeper.ocr;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class OcrModelCatalog {

    public static final class ModelVersion {
        public final String id;
        public final String label;
        public final String detectorParamAsset;
        public final String detectorBinAsset;
        public final String recognitionParamAsset;
        public final String recognitionBinAsset;
        public final String keysAsset;

        ModelVersion(String id, String label,
                     String detectorParamAsset, String detectorBinAsset,
                     String recognitionParamAsset, String recognitionBinAsset,
                     String keysAsset) {
            this.id = id;
            this.label = label;
            this.detectorParamAsset = detectorParamAsset;
            this.detectorBinAsset = detectorBinAsset;
            this.recognitionParamAsset = recognitionParamAsset;
            this.recognitionBinAsset = recognitionBinAsset;
            this.keysAsset = keysAsset;
        }
    }

    public static final String DEFAULT_MODEL_VERSION_ID = "v5";

    private static final List<ModelVersion> VERSIONS = Collections.unmodifiableList(
            Arrays.asList(
                    new ModelVersion(
                            "v5", "v5",
                            "models/ppocr_det_v5.param",
                            "models/ppocr_det_v5.bin",
                            "models/ppocr_rec_v5.param",
                            "models/ppocr_rec_v5.bin",
                            "models/ppocr_keys_v5.txt"),
                    new ModelVersion(
                            "v6", "v6",
                            "models/ppocr_det_v6.param",
                            "models/ppocr_det_v6.bin",
                            "models/ppocr_rec_v6.param",
                            "models/ppocr_rec_v6.bin",
                            "models/ppocr_keys_v6.txt")));

    private OcrModelCatalog() {
    }

    public static List<ModelVersion> versions() {
        return VERSIONS;
    }

    public static ModelVersion find(String id) {
        for (ModelVersion version : VERSIONS) {
            if (version.id.equals(id)) {
                return version;
            }
        }
        return null;
    }

    public static ModelVersion resolve(String id) {
        ModelVersion version = find(id);
        if (version != null) {
            return version;
        }
        for (ModelVersion candidate : VERSIONS) {
            if (candidate.id.equals(DEFAULT_MODEL_VERSION_ID)) {
                return candidate;
            }
        }
        return VERSIONS.get(0);
    }

    public static List<String> assetPaths(ModelVersion version) {
        return Arrays.asList(
                version.detectorParamAsset,
                version.detectorBinAsset,
                version.recognitionParamAsset,
                version.recognitionBinAsset,
                version.keysAsset);
    }
}
