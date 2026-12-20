package com.noonomyen.qrcodekeeper.qr;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import com.google.zxing.DecodeHintType;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.google.zxing.qrcode.decoder.ExactQrDecoder;
import com.google.zxing.qrcode.encoder.ByteMatrix;
import com.google.zxing.qrcode.encoder.Encoder;
import com.google.zxing.qrcode.encoder.ExactQrEncoder;
import com.google.zxing.qrcode.encoder.QRCode;

import org.junit.Test;

import java.util.EnumMap;
import java.util.Map;

public class ExactQrCodecTest {

    @Test
    public void rebuildsIdenticalMatrixAcrossVersionsLevelsMasksAndPayloads() throws Exception {
        Object[][] cases = {
                {"HELLO", 1, ErrorCorrectionLevel.L},
                {"ACCESS-1970-01-01", 4, ErrorCorrectionLevel.M},
                {"https://example.com/access?token=abcdef123&date=19700101", 8, ErrorCorrectionLevel.H},
                {"00012345678901234567890123456789012345", 6, ErrorCorrectionLevel.Q},
                {"Access 01 Jan 1970 / ทางเข้า 5", 9, ErrorCorrectionLevel.M},
                {"BUILDING-A / FLOOR-64 / TEMP-PASS-1337", 12, ErrorCorrectionLevel.Q},
        };

        for (Object[] testCase : cases) {
            String content = (String) testCase[0];
            int version = (Integer) testCase[1];
            ErrorCorrectionLevel ecLevel = (ErrorCorrectionLevel) testCase[2];
            for (int mask = 0; mask < 8; mask++) {
                assertExactRebuild(content, version, ecLevel, mask);
            }
        }
    }

    @Test
    public void preservesRequestedVersionInsteadOfShrinking() throws Exception {
        QRCode original = encode("HELLO", 5, ErrorCorrectionLevel.H, 2, null);
        ExactQrDecoder.Result decoded = ExactQrDecoder.decode(toBitMatrix(original.getMatrix()), emptyHints());

        assertEquals(5, decoded.getVersion());
        assertEquals(ErrorCorrectionLevel.H, decoded.getEcLevel());
        assertEquals(2, decoded.getMaskPattern());
        assertArrayEquals(toModules(original.getMatrix()), rebuild(decoded));
    }

    @Test
    public void correctsDamagedModulesBeforeRebuildingCanonicalMatrix() throws Exception {
        QRCode original = encode("https://example.com/access?token=abcdef123&date=19700101", 8,
                ErrorCorrectionLevel.H, 5, null);
        BitMatrix damaged = toBitMatrix(original.getMatrix());
        int dimension = damaged.getHeight();
        damaged.flip(dimension - 1, dimension - 1);
        damaged.flip(dimension - 2, dimension - 1);
        damaged.flip(dimension - 1, dimension - 2);

        ExactQrDecoder.Result decoded = ExactQrDecoder.decode(damaged, emptyHints());

        assertEquals(8, decoded.getVersion());
        assertEquals(ErrorCorrectionLevel.H, decoded.getEcLevel());
        assertEquals(5, decoded.getMaskPattern());
        assertArrayEquals(toModules(original.getMatrix()), rebuild(decoded));
        assertEquals("https://example.com/access?token=abcdef123&date=19700101", decoded.getText());
    }

    @Test
    public void decodesStoredTextFromCanonicalCodewords() throws Exception {
        QRCode original = encode("HELLO", 5, ErrorCorrectionLevel.H, 2, null);
        ExactQrDecoder.Result decoded = ExactQrDecoder.decode(toBitMatrix(original.getMatrix()), emptyHints());

        String text = ExactQrDecoder.decodeStoredText(
                decoded.getVersion(), decoded.getEcLevel().getBits(), decoded.getCodewords());

        assertEquals("HELLO", text);
    }

    private static void assertExactRebuild(String content, int version,
                                           ErrorCorrectionLevel ecLevel, int mask) throws Exception {
        String charset = content.chars().anyMatch(c -> c > 127) ? "UTF-8" : null;
        QRCode original = encode(content, version, ecLevel, mask, charset);
        ExactQrDecoder.Result decoded = ExactQrDecoder.decode(toBitMatrix(original.getMatrix()), emptyHints());

        assertEquals(content, decoded.getText());
        assertEquals(version, decoded.getVersion());
        assertEquals(ecLevel, decoded.getEcLevel());
        assertEquals(mask, decoded.getMaskPattern());
        assertArrayEquals(toModules(original.getMatrix()), rebuild(decoded));
    }

    private static QRCode encode(String content, int version, ErrorCorrectionLevel ecLevel,
                                 int mask, String charset) throws Exception {
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.QR_VERSION, version);
        hints.put(EncodeHintType.QR_MASK_PATTERN, mask);
        if (charset != null) {
            hints.put(EncodeHintType.CHARACTER_SET, charset);
        }
        return Encoder.encode(content, ecLevel, hints);
    }

    private static boolean[] rebuild(ExactQrDecoder.Result decoded) throws Exception {
        return ExactQrEncoder.buildModules(
                decoded.getVersion(), decoded.getEcLevel(), decoded.getMaskPattern(), decoded.getCodewords());
    }

    private static Map<DecodeHintType, Object> emptyHints() {
        return new EnumMap<>(DecodeHintType.class);
    }

    private static BitMatrix toBitMatrix(ByteMatrix matrix) {
        BitMatrix bits = new BitMatrix(matrix.getWidth(), matrix.getHeight());
        for (int y = 0; y < matrix.getHeight(); y++) {
            for (int x = 0; x < matrix.getWidth(); x++) {
                if (matrix.get(x, y) == 1) {
                    bits.set(x, y);
                }
            }
        }
        return bits;
    }

    private static boolean[] toModules(ByteMatrix matrix) {
        boolean[] modules = new boolean[matrix.getWidth() * matrix.getHeight()];
        for (int y = 0; y < matrix.getHeight(); y++) {
            for (int x = 0; x < matrix.getWidth(); x++) {
                modules[y * matrix.getWidth() + x] = matrix.get(x, y) == 1;
            }
        }
        return modules;
    }
}
