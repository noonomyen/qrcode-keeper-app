package com.noonomyen.qrcodekeeper.qr;

import android.graphics.Bitmap;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.ChecksumException;
import com.google.zxing.DecodeHintType;
import com.google.zxing.FormatException;
import com.google.zxing.LuminanceSource;
import com.google.zxing.NotFoundException;
import com.google.zxing.ResultPoint;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.DetectorResult;
import com.google.zxing.common.GlobalHistogramBinarizer;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.google.zxing.qrcode.decoder.ExactQrDecoder;
import com.google.zxing.qrcode.detector.Detector;
import com.google.zxing.qrcode.encoder.ExactQrEncoder;

import java.util.EnumMap;
import java.util.Map;

public final class QrCodec {

    public static final String ENGINE_LABEL = "zxing";

    private static final Map<DecodeHintType, Object> HINTS = createHints();

    private QrCodec() {
    }

    private static Map<DecodeHintType, Object> createHints() {
        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        return hints;
    }

    public static QrData decodeLuminance(byte[] luminance, int width, int height) {
        DecodeResult result = decodeLuminanceDetailed(luminance, width, height);
        return result == null ? null : result.data;
    }

    public static DecodeResult decodeLuminanceDetailed(byte[] luminance, int width, int height) {
        if (width <= 0 || height <= 0) {
            return null;
        }
        long countLong = (long) width * height;
        if (countLong <= 0 || countLong > Integer.MAX_VALUE
                || luminance == null || luminance.length < countLong) {
            return null;
        }
        LuminanceSource source = new PlanarYUVLuminanceSource(
                luminance, width, height, 0, 0, width, height, false);
        DecodeResult result = tryDetectDetailed(
                new BinaryBitmap(new HybridBinarizer(source)), width, height);
        if (result != null) {
            return result;
        }
        return tryDetectDetailed(
                new BinaryBitmap(new GlobalHistogramBinarizer(source)), width, height);
    }

    public static final class DecodeResult {
        public final QrData data;
        public final QrBounds bounds;

        public DecodeResult(QrData data, QrBounds bounds) {
            this.data = data;
            this.bounds = bounds;
        }
    }

    public static DecodeResult decodeImageDetailed(Bitmap bitmap) {
        if (bitmap == null) {
            return null;
        }
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        long countLong = (long) width * height;
        if (width <= 0 || height <= 0 || countLong <= 0 || countLong > Integer.MAX_VALUE) {
            return null;
        }
        int[] pixels = new int[(int) countLong];
        try {
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
        } catch (RuntimeException e) {
            return null;
        }
        return decodeArgbDetailed(pixels, width, height, true);
    }

    static QrData decodeArgb(int[] pixels, int width, int height) {
        DecodeResult result = decodeArgbDetailed(pixels, width, height, false);
        return result == null ? null : result.data;
    }

    private static DecodeResult decodeArgbDetailed(int[] pixels, int width, int height,
                                                   boolean canMutate) {
        if (width <= 0 || height <= 0) {
            return null;
        }
        long countLong = (long) width * height;
        if (countLong <= 0 || countLong > Integer.MAX_VALUE
                || pixels == null || pixels.length < countLong) {
            return null;
        }
        // Transparent pixels store RGB 0; composite over white so alpha behaves like paper.
        int count = (int) countLong;
        int[] opaque = pixels;
        for (int i = 0; i < count; i++) {
            int pixel = pixels[i];
            int alpha = pixel >>> 24;
            if (alpha == 255) {
                continue;
            }
            if (opaque == pixels && !canMutate) {
                opaque = pixels.clone();
            }
            int inverse = 255 - alpha;
            int red = (((pixel >> 16) & 0xFF) * alpha + 255 * inverse + 127) / 255;
            int green = (((pixel >> 8) & 0xFF) * alpha + 255 * inverse + 127) / 255;
            int blue = ((pixel & 0xFF) * alpha + 255 * inverse + 127) / 255;
            opaque[i] = 0xFF000000 | (red << 16) | (green << 8) | blue;
        }

        LuminanceSource source = new RGBLuminanceSource(width, height, opaque);
        DecodeResult result = tryDecodeDetailed(
                new BinaryBitmap(new HybridBinarizer(source)), width, height);
        if (result != null) {
            return result;
        }
        result = tryDecodeDetailed(
                new BinaryBitmap(new GlobalHistogramBinarizer(source)), width, height);
        if (result != null) {
            return result;
        }

        LuminanceSource inverted = source.invert();
        result = tryDecodeDetailed(
                new BinaryBitmap(new HybridBinarizer(inverted)), width, height);
        if (result != null) {
            return result;
        }
        return tryDecodeDetailed(
                new BinaryBitmap(new GlobalHistogramBinarizer(inverted)), width, height);
    }

    private static DecodeResult tryDecodeDetailed(BinaryBitmap bitmap, int width, int height) {
        try {
            PureBits direct = extractPureBits(bitmap.getBlackMatrix());
            return new DecodeResult(decodeBits(direct.bits), direct.bounds);
        } catch (Exception ignored) {
        }
        return tryDetectDetailed(bitmap, width, height);
    }

    private static DecodeResult tryDetectDetailed(BinaryBitmap bitmap, int width, int height) {
        try {
            BitMatrix luminance = bitmap.getBlackMatrix();
            DetectorResult detected = new Detector(luminance).detect(HINTS);
            QrData data = decodeBits(detected.getBits());
            return new DecodeResult(data, detectorBounds(detected, data, width, height));
        } catch (Exception e) {
            return null;
        }
    }

    private static QrBounds detectorBounds(DetectorResult detected, QrData data,
                                           int imageWidth, int imageHeight) {
        ResultPoint[] points = detected.getPoints();
        if (points == null || points.length < 2) {
            return null;
        }
        float minX = Float.MAX_VALUE;
        float minY = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE;
        float maxY = -Float.MAX_VALUE;
        ResultPoint[] finders = new ResultPoint[3];
        int finderCount = 0;
        for (ResultPoint point : points) {
            if (point == null) {
                continue;
            }
            if (finderCount < 3) {
                finders[finderCount++] = point;
            }
            minX = Math.min(minX, point.getX());
            maxX = Math.max(maxX, point.getX());
            minY = Math.min(minY, point.getY());
            maxY = Math.max(maxY, point.getY());
        }
        if (finderCount == 3) {
            ResultPoint a = finders[0];
            ResultPoint b = finders[1];
            ResultPoint c = finders[2];
            float ab = squaredDistance(a, b);
            float ac = squaredDistance(a, c);
            float bc = squaredDistance(b, c);
            ResultPoint opposite;
            ResultPoint first;
            ResultPoint second;
            if (ab >= ac && ab >= bc) {
                opposite = c;
                first = a;
                second = b;
            } else if (ac >= ab && ac >= bc) {
                opposite = b;
                first = a;
                second = c;
            } else {
                opposite = a;
                first = b;
                second = c;
            }
            float fourthX = first.getX() + second.getX() - opposite.getX();
            float fourthY = first.getY() + second.getY() - opposite.getY();
            minX = Math.min(minX, fourthX);
            maxX = Math.max(maxX, fourthX);
            minY = Math.min(minY, fourthY);
            maxY = Math.max(maxY, fourthY);
        }
        if (minX > maxX || minY > maxY) {
            return null;
        }
        int dimension = 17 + 4 * data.version;
        float span = Math.max(maxX - minX, maxY - minY);
        float module = span / Math.max(1, dimension - 7);
        float margin = Math.max(module * 6.0f, 4.0f);
        int left = Math.max(0, (int) Math.floor(minX - margin));
        int top = Math.max(0, (int) Math.floor(minY - margin));
        int right = Math.min(imageWidth, (int) Math.ceil(maxX + margin));
        int bottom = Math.min(imageHeight, (int) Math.ceil(maxY + margin));
        return new QrBounds(left, top, right, bottom);
    }

    private static float squaredDistance(ResultPoint a, ResultPoint b) {
        float dx = a.getX() - b.getX();
        float dy = a.getY() - b.getY();
        return dx * dx + dy * dy;
    }

    private static QrData decodeBits(BitMatrix bits) throws FormatException, ChecksumException {
        ExactQrDecoder.Result result = ExactQrDecoder.decode(bits, HINTS);
        return new QrData(
                result.getVersion(),
                result.getEcLevel().getBits(),
                result.getMaskPattern(),
                result.getCodewords(),
                result.getText());
    }

    private static final class PureBits {
        final BitMatrix bits;
        final QrBounds bounds;

        PureBits(BitMatrix bits, QrBounds bounds) {
            this.bits = bits;
            this.bounds = bounds;
        }
    }

    private static PureBits extractPureBits(BitMatrix image) throws NotFoundException {
        int[] leftTopBlack = image.getTopLeftOnBit();
        int[] rightBottomBlack = image.getBottomRightOnBit();
        if (leftTopBlack == null || rightBottomBlack == null) {
            throw NotFoundException.getNotFoundInstance();
        }
        QrBounds bounds = new QrBounds(
                leftTopBlack[0],
                leftTopBlack[1],
                Math.min(image.getWidth(), rightBottomBlack[0] + 1),
                Math.min(image.getHeight(), rightBottomBlack[1] + 1));

        float moduleSize = pureModuleSize(leftTopBlack, image);
        int top = leftTopBlack[1];
        int bottom = rightBottomBlack[1];
        int left = leftTopBlack[0];
        int right = rightBottomBlack[0];
        if (left >= right || top >= bottom) {
            throw NotFoundException.getNotFoundInstance();
        }
        if (bottom - top != right - left) {
            right = left + (bottom - top);
            if (right >= image.getWidth()) {
                throw NotFoundException.getNotFoundInstance();
            }
        }

        int matrixWidth = Math.round((right - left + 1) / moduleSize);
        int matrixHeight = Math.round((bottom - top + 1) / moduleSize);
        if (matrixWidth < 21 || matrixHeight != matrixWidth
                || matrixWidth > image.getWidth() || matrixHeight > image.getHeight()) {
            throw NotFoundException.getNotFoundInstance();
        }

        int nudge = (int) (moduleSize / 2.0f);
        top += nudge;
        left += nudge;

        int tooFarRight = left + (int) ((matrixWidth - 1) * moduleSize) - right;
        if (tooFarRight > 0) {
            if (tooFarRight > nudge) {
                throw NotFoundException.getNotFoundInstance();
            }
            left -= tooFarRight;
        }
        int tooFarDown = top + (int) ((matrixHeight - 1) * moduleSize) - bottom;
        if (tooFarDown > 0) {
            if (tooFarDown > nudge) {
                throw NotFoundException.getNotFoundInstance();
            }
            top -= tooFarDown;
        }

        BitMatrix bits = new BitMatrix(matrixWidth, matrixHeight);
        for (int y = 0; y < matrixHeight; y++) {
            int sourceY = top + (int) (y * moduleSize);
            for (int x = 0; x < matrixWidth; x++) {
                if (image.get(left + (int) (x * moduleSize), sourceY)) {
                    bits.set(x, y);
                }
            }
        }
        return new PureBits(bits, bounds);
    }

    private static float pureModuleSize(int[] leftTopBlack, BitMatrix image) throws NotFoundException {
        int width = image.getWidth();
        int height = image.getHeight();
        int x = leftTopBlack[0];
        int y = leftTopBlack[1];
        boolean inBlack = true;
        int transitions = 0;
        while (x < width && y < height) {
            if (inBlack != image.get(x, y)) {
                transitions++;
                if (transitions == 5) {
                    break;
                }
                inBlack = !inBlack;
            }
            x++;
            y++;
        }
        if (x == width || y == height) {
            throw NotFoundException.getNotFoundInstance();
        }
        return (x - leftTopBlack[0]) / 7.0f;
    }

    public static QrMatrix buildMatrix(QrData data) {
        try {
            ErrorCorrectionLevel ecLevel = ErrorCorrectionLevel.forBits(data.ecLevelBits);
            boolean[] modules = ExactQrEncoder.buildModules(
                    data.version, ecLevel, data.mask, data.codewords);
            return new QrMatrix(data.version, modules);
        } catch (Exception e) {
            throw new IllegalArgumentException("Stored QR data is invalid", e);
        }
    }
}
