package com.google.zxing.qrcode.encoder;

import com.google.zxing.WriterException;
import com.google.zxing.common.BitArray;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.google.zxing.qrcode.decoder.Version;

// Lives in ZXing's package to use its package-private matrix builder without reflection.
public final class ExactQrEncoder {

    private ExactQrEncoder() {
    }

    public static boolean[] buildModules(int versionNumber,
                                         ErrorCorrectionLevel ecLevel,
                                         int maskPattern,
                                         byte[] codewords) throws WriterException {
        Version version = Version.getVersionForNumber(versionNumber);
        if (codewords == null || codewords.length != version.getTotalCodewords()) {
            throw new WriterException("Codeword count does not match QR version");
        }
        if (!QRCode.isValidMaskPattern(maskPattern)) {
            throw new WriterException("Invalid mask pattern");
        }

        BitArray bits = new BitArray();
        for (byte codeword : codewords) {
            bits.appendBits(codeword & 0xFF, 8);
        }

        int dimension = version.getDimensionForVersion();
        ByteMatrix matrix = new ByteMatrix(dimension, dimension);
        MatrixUtil.buildMatrix(bits, ecLevel, version, maskPattern, matrix);

        boolean[] modules = new boolean[dimension * dimension];
        for (int y = 0; y < dimension; y++) {
            for (int x = 0; x < dimension; x++) {
                byte value = matrix.get(x, y);
                if (value < 0) {
                    throw new WriterException("Incomplete QR matrix");
                }
                modules[y * dimension + x] = value == 1;
            }
        }
        return modules;
    }
}
