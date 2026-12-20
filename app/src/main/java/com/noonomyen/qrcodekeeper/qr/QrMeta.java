package com.noonomyen.qrcodekeeper.qr;

import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.google.zxing.qrcode.decoder.Version;

public final class QrMeta {

    public static final class Info {
        public final int version;
        public final int dimension;
        public final String ecLabel;
        public final int mask;
        public final int totalCodewords;
        public final int dataCodewords;
        public final int ecCodewords;
        public final int blocks;

        Info(int version, int dimension, String ecLabel, int mask,
             int totalCodewords, int dataCodewords, int ecCodewords, int blocks) {
            this.version = version;
            this.dimension = dimension;
            this.ecLabel = ecLabel;
            this.mask = mask;
            this.totalCodewords = totalCodewords;
            this.dataCodewords = dataCodewords;
            this.ecCodewords = ecCodewords;
            this.blocks = blocks;
        }
    }

    private QrMeta() {
    }

    public static Info inspect(QrData qr) {
        Version version = Version.getVersionForNumber(qr.version);
        ErrorCorrectionLevel level = ErrorCorrectionLevel.forBits(qr.ecLevelBits);
        Version.ECBlocks ecBlocks = version.getECBlocksForLevel(level);
        int ecCodewords = ecBlocks.getTotalECCodewords();
        int totalCodewords = version.getTotalCodewords();
        return new Info(
                version.getVersionNumber(),
                version.getDimensionForVersion(),
                level.name(),
                qr.mask,
                totalCodewords,
                totalCodewords - ecCodewords,
                ecCodewords,
                ecBlocks.getNumBlocks());
    }
}
