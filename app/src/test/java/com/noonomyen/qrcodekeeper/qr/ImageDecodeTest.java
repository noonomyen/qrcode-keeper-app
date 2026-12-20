package com.noonomyen.qrcodekeeper.qr;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import org.junit.Test;

import java.io.DataInputStream;
import java.io.InputStream;
import java.util.zip.GZIPInputStream;

public class ImageDecodeTest {

    @Test
    public void decodesCleanDigitalQrImages() throws Exception {
        QrData v1 = decodeFixture("v1_l");
        assertEquals("HELLO", v1.text);
        assertEquals(1, v1.version);
        assertEquals(ErrorCorrectionLevel.L.getBits(), v1.ecLevelBits);
        assertEquals(2, v1.mask);

        QrData v5 = decodeFixture("v5_h");
        assertEquals("ACCESS-1970-01-01", v5.text);
        assertEquals(5, v5.version);
        assertEquals(ErrorCorrectionLevel.H.getBits(), v5.ecLevelBits);
        assertEquals(3, v5.mask);

        QrData v8 = decodeFixture("url_v8_q");
        assertEquals("https://example.com/access?token=abcdef123&date=19700101", v8.text);
        assertEquals(8, v8.version);
        assertEquals(ErrorCorrectionLevel.Q.getBits(), v8.ecLevelBits);
        assertEquals(2, v8.mask);

        QrData v9 = decodeFixture("gate_v9_m");
        assertEquals("Access 01 Jan 1970 / Gate 5", v9.text);
        assertEquals(9, v9.version);
        assertEquals(ErrorCorrectionLevel.M.getBits(), v9.ecLevelBits);

        QrData utf8 = decodeFixture("unicode_v9_m");
        assertEquals("Access 01 Jan 1970 / ทางเข้า 5", utf8.text);
        assertEquals(9, utf8.version);
        assertEquals(ErrorCorrectionLevel.M.getBits(), utf8.ecLevelBits);
    }

    @Test
    public void decodesLargeSymbolThatFoolsTheFinderPatternDetector() throws Exception {
        QrData v12 = decodeFixture("pass_v12_h");

        assertNotNull(v12);
        assertEquals("BUILDING-A / FLOOR-64 / TEMP-PASS-1337 / VALID 01 JAN 1970", v12.text);
        assertEquals(12, v12.version);
        assertEquals(ErrorCorrectionLevel.H.getBits(), v12.ecLevelBits);

        GrayImage source = loadFixture("pass_v12_h");
        QrMatrix rebuilt = QrCodec.buildMatrix(v12);
        int dimension = rebuilt.dimension;
        int moduleSize = source.width / (dimension + 8);
        int mismatches = 0;
        for (int y = 0; y < dimension; y++) {
            for (int x = 0; x < dimension; x++) {
                int px = (x + 4) * moduleSize + moduleSize / 2;
                int py = (y + 4) * moduleSize + moduleSize / 2;
                boolean dark = (source.pixels[py * source.width + px] & 0xFF) < 128;
                if (dark != rebuilt.isDark(x, y)) {
                    mismatches++;
                }
            }
        }
        assertEquals(0, mismatches);
    }

    @Test
    public void fallsBackToDetectorForQrInsideALargerPhoto() throws Exception {
        GrayImage clean = loadFixture("v5_h");
        GrayImage ticket = loadFixture("photo_ticket");
        QrData expected = QrCodec.decodeArgb(clean.pixels, clean.width, clean.height);
        QrData actual = QrCodec.decodeArgb(ticket.pixels, ticket.width, ticket.height);

        assertNotNull(expected);
        assertNotNull(actual);
        assertEquals("ACCESS-1970-01-01", actual.text);
        assertEquals(expected.version, actual.version);
        assertEquals(expected.ecLevelBits, actual.ecLevelBits);
        assertEquals(expected.mask, actual.mask);
        assertArrayEquals(expected.codewords, actual.codewords);
    }

    @Test
    public void decodesLandscapeCameraFramesInAnyRotation() throws Exception {
        GrayImage qr = loadFixture("v5_h");
        int frameWidth = 1280;
        int frameHeight = 720;
        for (int rotation = 0; rotation < 360; rotation += 90) {
            byte[] y = embedRotated(qr, frameWidth, frameHeight, rotation, 200);
            QrData data = QrCodec.decodeLuminance(y, frameWidth, frameHeight);
            assertNotNull("rotation " + rotation, data);
            assertEquals("ACCESS-1970-01-01", data.text);
            assertEquals(5, data.version);
            assertEquals(3, data.mask);
        }
    }

    @Test
    public void decodesSmallerQrInCameraFrame() throws Exception {
        GrayImage qr = loadFixture("v1_l");
        int frameWidth = 1280;
        int frameHeight = 720;
        float scale = 0.5f;
        byte[] y = embedRotated(qr, frameWidth, frameHeight, 90, 150, scale);
        QrData data = QrCodec.decodeLuminance(y, frameWidth, frameHeight);
        assertNotNull(data);
        assertEquals("HELLO", data.text);
        assertEquals(1, data.version);
        assertEquals(2, data.mask);
    }

    @Test
    public void ignoresFrameWithoutQr() {
        byte[] y = new byte[1280 * 720];
        java.util.Arrays.fill(y, (byte) 128);
        assertNull(QrCodec.decodeLuminance(y, 1280, 720));
    }

    private static byte[] embedRotated(GrayImage qr, int frameWidth, int frameHeight,
                                       int rotation, int background) {
        return embedRotated(qr, frameWidth, frameHeight, rotation, background, 1.0f);
    }

    private static byte[] embedRotated(GrayImage qr, int frameWidth, int frameHeight,
                                       int rotation, int background, float scale) {
        byte[] y = new byte[frameWidth * frameHeight];
        java.util.Arrays.fill(y, (byte) background);

        int source = qr.width;
        int side = Math.max(1, Math.round(source * scale));
        int left = (frameWidth - side) / 2;
        int top = (frameHeight - side) / 2;

        for (int v = 0; v < side; v++) {
            for (int u = 0; u < side; u++) {
                int x;
                int z;
                if (rotation == 0) {
                    x = u;
                    z = v;
                } else if (rotation == 90) {
                    x = v;
                    z = side - 1 - u;
                } else if (rotation == 180) {
                    x = side - 1 - u;
                    z = side - 1 - v;
                } else {
                    x = side - 1 - v;
                    z = u;
                }
                int sx = Math.min(source - 1, (int) (x / scale));
                int sy = Math.min(source - 1, (int) (z / scale));
                y[(top + v) * frameWidth + (left + u)] = (byte) (qr.pixels[sy * qr.width + sx] & 0xFF);
            }
        }
        return y;
    }

    @Test
    public void compositesTransparentBackgroundOverWhite() throws Exception {
        GrayImage image = loadFixture("v5_h");
        for (int i = 0; i < image.pixels.length; i++) {
            int luminance = image.pixels[i] & 0xFF;

            image.pixels[i] = luminance > 128 ? 0x00000000 : 0xFF000000;
        }

        QrData data = QrCodec.decodeArgb(image.pixels, image.width, image.height);

        assertNotNull(data);
        assertEquals("ACCESS-1970-01-01", data.text);
        assertEquals(5, data.version);
    }

    @Test
    public void decodesInvertedScreenshots() throws Exception {
        GrayImage image = loadFixture("v5_h");
        for (int i = 0; i < image.pixels.length; i++) {
            image.pixels[i] = image.pixels[i] ^ 0x00FFFFFF;
        }

        QrData data = QrCodec.decodeArgb(image.pixels, image.width, image.height);

        assertNotNull(data);
        assertEquals("ACCESS-1970-01-01", data.text);
        assertEquals(5, data.version);
    }

    private static QrData decodeFixture(String name) throws Exception {
        GrayImage image = loadFixture(name);
        return QrCodec.decodeArgb(image.pixels, image.width, image.height);
    }

    private static GrayImage loadFixture(String name) throws Exception {
        try (InputStream raw = ImageDecodeTest.class.getResourceAsStream("/qr/" + name + ".gray.gz")) {
            assertNotNull("Missing fixture " + name, raw);
            try (DataInputStream in = new DataInputStream(new GZIPInputStream(raw))) {
                int width = in.readInt();
                int height = in.readInt();
                byte[] gray = new byte[width * height];
                in.readFully(gray);
                int[] pixels = new int[gray.length];
                for (int i = 0; i < gray.length; i++) {
                    int value = gray[i] & 0xFF;
                    pixels[i] = 0xFF000000 | (value * 0x00010101);
                }
                return new GrayImage(width, height, pixels);
            }
        }
    }

    private static final class GrayImage {
        final int width;
        final int height;
        final int[] pixels;

        GrayImage(int width, int height, int[] pixels) {
            this.width = width;
            this.height = height;
            this.pixels = pixels;
        }
    }
}
