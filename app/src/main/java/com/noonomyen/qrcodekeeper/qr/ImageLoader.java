package com.noonomyen.qrcodekeeper.qr;

import android.annotation.TargetApi;
import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.util.Size;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;

public final class ImageLoader {

    private static final int MAX_SIDE = 4096;
    private static final long MAX_PIXELS = 16_000_000L;

    private ImageLoader() {
    }

    public static Bitmap load(Context context, Uri uri) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                Bitmap decoded = decodeUriImageDecoder(context, uri);
                if (decoded != null) {
                    return decoded;
                }
            } catch (OutOfMemoryError e) {
                return null;
            } catch (IOException | RuntimeException ignored) {
            }
        }
        return loadBitmapFactory(context, uri);
    }

    public static Bitmap decodeJpeg(byte[] jpeg) {
        if (jpeg == null || jpeg.length == 0) {
            return null;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                Bitmap decoded = decodeByteImageDecoder(jpeg);
                if (decoded != null) {
                    return decoded;
                }
            } catch (OutOfMemoryError e) {
                return null;
            } catch (IOException | RuntimeException ignored) {
            }
        }
        return decodeJpegBitmapFactory(jpeg);
    }

    private static Bitmap decodeJpegBitmapFactory(byte[] jpeg) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }
        int longSide = Math.max(bounds.outWidth, bounds.outHeight);
        int sampleSize = 1;
        while (longSide / sampleSize > MAX_SIDE
                || (long) (bounds.outWidth / sampleSize)
                * (bounds.outHeight / sampleSize) > MAX_PIXELS) {
            sampleSize *= 2;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sampleSize;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        try {
            Bitmap decoded = BitmapFactory.decodeByteArray(
                    jpeg, 0, jpeg.length, options);
            if (decoded == null) {
                return null;
            }
            return applyExifOrientation(ensureArgb8888(decoded), readExifOrientation(jpeg));
        } catch (RuntimeException | OutOfMemoryError e) {
            return null;
        }
    }

    @TargetApi(Build.VERSION_CODES.P)
    private static Bitmap decodeUriImageDecoder(Context context, Uri uri) throws IOException {
        ImageDecoder.Source source = ImageDecoder.createSource(
                context.getContentResolver(), uri);
        return decodeSource(source);
    }

    @TargetApi(Build.VERSION_CODES.P)
    private static Bitmap decodeByteImageDecoder(byte[] jpeg) throws IOException {
        ImageDecoder.Source source = ImageDecoder.createSource(ByteBuffer.wrap(jpeg));
        return decodeSource(source);
    }

    @TargetApi(Build.VERSION_CODES.P)
    private static Bitmap decodeSource(ImageDecoder.Source source) throws IOException {
        Bitmap decoded = ImageDecoder.decodeBitmap(source, (decoder, info, src) -> {
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            Size size = info.getSize();
            int width = size.getWidth();
            int height = size.getHeight();
            if (width <= 0 || height <= 0) {
                return;
            }
            double scale = Math.min(
                    (double) MAX_SIDE / Math.max(width, height),
                    Math.sqrt((double) MAX_PIXELS / ((double) width * height)));
            if (scale < 1.0) {
                int targetWidth = Math.max(1, (int) Math.round(width * scale));
                int targetHeight = Math.max(1, (int) Math.round(height * scale));
                decoder.setTargetSize(targetWidth, targetHeight);
            }
        });
        return ensureArgb8888(decoded);
    }

    public static Bitmap ensureArgb8888(Bitmap bitmap) {
        if (bitmap == null || bitmap.getConfig() == Bitmap.Config.ARGB_8888) {
            return bitmap;
        }
        Bitmap converted = bitmap.copy(Bitmap.Config.ARGB_8888, false);
        if (converted != null) {
            bitmap.recycle();
            return converted;
        }
        return bitmap;
    }

    private static Bitmap loadBitmapFactory(Context context, Uri uri) {
        ContentResolver resolver = context.getContentResolver();
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = resolver.openInputStream(uri)) {
            if (in == null) {
                return null;
            }
            BitmapFactory.decodeStream(in, null, bounds);
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }

        int longSide = Math.max(bounds.outWidth, bounds.outHeight);
        int sampleSize = 1;
        while (longSide / sampleSize > MAX_SIDE
                || (long) (bounds.outWidth / sampleSize) * (bounds.outHeight / sampleSize) > MAX_PIXELS) {
            sampleSize *= 2;
        }

        int orientation = ExifInterface.ORIENTATION_NORMAL;
        try (InputStream in = resolver.openInputStream(uri)) {
            if (in != null) {
                ExifInterface exif = new ExifInterface(in);
                orientation = exif.getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            }
        } catch (Exception | OutOfMemoryError ignored) {
        }

        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sampleSize;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap decoded;
        try (InputStream in = resolver.openInputStream(uri)) {
            if (in == null) {
                return null;
            }
            decoded = BitmapFactory.decodeStream(in, null, options);
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
        return applyExifOrientation(ensureArgb8888(decoded), orientation);
    }

    public static Bitmap applyExifOrientation(Bitmap bitmap, int orientation) {
        if (bitmap == null) {
            return null;
        }
        Matrix matrix = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                matrix.setScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_180:
                matrix.setRotate(180f);
                break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                matrix.setRotate(180f);
                matrix.postScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_TRANSPOSE:
                matrix.setRotate(90f);
                matrix.postScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_90:
                matrix.setRotate(90f);
                break;
            case ExifInterface.ORIENTATION_TRANSVERSE:
                matrix.setRotate(-90f);
                matrix.postScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_270:
                matrix.setRotate(-90f);
                break;
            default:
                return bitmap;
        }
        try {
            Bitmap oriented = Bitmap.createBitmap(
                    bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
            if (oriented != bitmap) {
                bitmap.recycle();
            }
            return oriented;
        } catch (RuntimeException | OutOfMemoryError e) {
            if (!bitmap.isRecycled()) {
                bitmap.recycle();
            }
            return null;
        }
    }

    private static int readExifOrientation(byte[] jpeg) {
        try (ByteArrayInputStream in = new ByteArrayInputStream(jpeg)) {
            return new ExifInterface(in).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (IOException | RuntimeException e) {
            return ExifInterface.ORIENTATION_NORMAL;
        }
    }
}
