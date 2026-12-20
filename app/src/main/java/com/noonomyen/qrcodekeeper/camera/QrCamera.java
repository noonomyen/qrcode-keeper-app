package com.noonomyen.qrcodekeeper.camera;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Size;
import android.view.Display;
import android.view.Surface;
import android.view.TextureView;
import android.view.WindowManager;

import com.noonomyen.qrcodekeeper.R;
import com.noonomyen.qrcodekeeper.qr.ImageLoader;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

public final class QrCamera implements TextureView.SurfaceTextureListener {

    public interface Listener {
        void onCameraError(int messageRes);

        default void onTorchSupported(boolean supported) {
        }
    }

    public interface StillCallback {
        void onCaptured(Bitmap bitmap);

        void onFailed();
    }

    public static final class LiveFrame {
        public byte[] luma;
        public int width;
        public int height;
        public int rotationDegrees;
        public long sequence;
    }

    private static final class PendingStill {
        final StillCallback callback;

        PendingStill(StillCallback callback) {
            this.callback = callback;
        }
    }

    private static final int TARGET_WIDTH = 1920;
    private static final int TARGET_HEIGHT = 1080;

    private static Handler sharedHandler;

    private final Context context;
    private final TextureView textureView;
    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Object lock = new Object();

    private volatile boolean running;
    private volatile int generation;
    private volatile int sensorOrientation;
    private volatile int sensorFacing = CameraCharacteristics.LENS_FACING_BACK;
    private int activeAfMode = -1;
    private Size previewSize;
    private boolean opening;

    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private Surface previewSurface;
    private ImageReader stillReader;
    private ImageReader liveReader;
    private CaptureRequest.Builder previewRequestBuilder;
    private final Object liveLock = new Object();
    private Image pendingLiveImage;
    private int liveWidth;
    private int liveHeight;
    private int liveRotation;
    private long liveSequence;
    private boolean liveAvailable;
    private volatile int previewRotationDegrees;
    private volatile SurfaceTexture previewSurfaceTexture;
    private PendingStill pendingStill;
    private volatile boolean torchEnabled;
    private volatile boolean torchSupported;

    public QrCamera(Context context, TextureView textureView, Listener listener) {
        this.context = context.getApplicationContext();
        this.textureView = textureView;
        this.listener = listener;
    }

    private static synchronized Handler cameraHandler() {
        if (sharedHandler == null) {
            HandlerThread thread = new HandlerThread("qr-camera");
            thread.start();
            sharedHandler = new Handler(thread.getLooper());
        }
        return sharedHandler;
    }

    public void start() {
        final int gen;
        synchronized (lock) {
            if (running && (cameraDevice != null || opening)) {
                return;
            }
            running = true;
            gen = ++generation;
        }
        cameraHandler();
        textureView.setSurfaceTextureListener(this);
        if (textureView.isAvailable()) {
            previewSurfaceTexture = textureView.getSurfaceTexture();
            cameraHandler().post(() -> openCamera(gen));
        }
    }

    public void stop() {
        synchronized (lock) {
            running = false;
        }
        torchEnabled = false;
        torchSupported = false;
        previewSurfaceTexture = null;
        textureView.setSurfaceTextureListener(null);
        closeCamera();
    }

    public boolean isRunning() {
        return running;
    }

    public boolean isTorchSupported() {
        return torchSupported;
    }

    public void setTorchEnabled(boolean enabled) {
        torchEnabled = enabled && torchSupported;
        cameraHandler().post(this::applyTorch);
    }

    private void applyTorch() {
        CaptureRequest.Builder builder;
        CameraCaptureSession session;
        synchronized (lock) {
            builder = previewRequestBuilder;
            session = captureSession;
        }
        if (builder == null || session == null) {
            return;
        }
        try {
            builder.set(CaptureRequest.FLASH_MODE,
                    torchEnabled ? CaptureRequest.FLASH_MODE_TORCH
                            : CaptureRequest.FLASH_MODE_OFF);
            session.setRepeatingRequest(builder.build(), null, cameraHandler());
        } catch (CameraAccessException | IllegalStateException | IllegalArgumentException e) {
            torchEnabled = false;
        }
    }

    public boolean hasLiveReader() {
        synchronized (lock) {
            return liveReader != null;
        }
    }

    public Size getPreviewSize() {
        synchronized (lock) {
            return previewSize;
        }
    }

    public int getPreviewRotationDegrees() {
        return previewRotationDegrees;
    }

    public boolean captureLiveFrame(LiveFrame out) {
        if (out == null) {
            return false;
        }
        synchronized (liveLock) {
            if (!liveAvailable || pendingLiveImage == null) {
                return false;
            }
            Image image = pendingLiveImage;
            pendingLiveImage = null;
            liveAvailable = false;
            int width = liveWidth;
            int height = liveHeight;
            int rotation = liveRotation;
            long sequence = liveSequence;
            try {
                Image.Plane plane = image.getPlanes()[0];
                if (plane.getPixelStride() != 1 || width <= 0 || height <= 0) {
                    return false;
                }
                ByteBuffer buffer = plane.getBuffer();
                int rowStride = plane.getRowStride();
                if (buffer.remaining() < (height - 1) * rowStride + width) {
                    return false;
                }
                int count = width * height;
                if (out.luma == null || out.luma.length < count) {
                    out.luma = new byte[count];
                }
                if (rowStride == width) {
                    buffer.position(0);
                    buffer.get(out.luma, 0, count);
                } else {
                    for (int y = 0; y < height; y++) {
                        buffer.position(y * rowStride);
                        buffer.get(out.luma, y * width, width);
                    }
                }
                out.width = width;
                out.height = height;
                out.rotationDegrees = rotation;
                out.sequence = sequence;
                return true;
            } catch (Throwable t) {
                return false;
            } finally {
                image.close();
            }
        }
    }

    private void onLiveImageAvailable(ImageReader reader) {
        Image image;
        try {
            image = reader.acquireLatestImage();
        } catch (Throwable t) {
            return;
        }
        if (image == null) {
            return;
        }
        Image old = null;
        try {
            Image.Plane plane = image.getPlanes()[0];
            if (plane.getPixelStride() != 1) {
                image.close();
                return;
            }
            synchronized (liveLock) {
                old = pendingLiveImage;
                pendingLiveImage = image;
                liveWidth = image.getWidth();
                liveHeight = image.getHeight();
                liveRotation = previewRotationDegrees;
                liveSequence++;
                liveAvailable = true;
            }
        } catch (Throwable t) {
            image.close();
            return;
        }
        if (old != null) {
            old.close();
        }
    }

    private void discardPendingLiveImage() {
        Image stale;
        synchronized (liveLock) {
            stale = pendingLiveImage;
            pendingLiveImage = null;
            liveAvailable = false;
        }
        if (stale != null) {
            stale.close();
        }
    }

    private void updatePreviewRotation() {
        Display display = textureView.getDisplay();
        if (display == null) {
            WindowManager windowManager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
            if (windowManager != null) {
                display = windowManager.getDefaultDisplay();
            }
        }
        int rotation = display == null ? Surface.ROTATION_0 : display.getRotation();
        int degrees;
        if (rotation == Surface.ROTATION_90) {
            degrees = 90;
        } else if (rotation == Surface.ROTATION_180) {
            degrees = 180;
        } else if (rotation == Surface.ROTATION_270) {
            degrees = 270;
        } else {
            degrees = 0;
        }
        if (sensorFacing == CameraCharacteristics.LENS_FACING_FRONT) {
            previewRotationDegrees = (sensorOrientation + degrees) % 360;
        } else {
            previewRotationDegrees = (sensorOrientation - degrees + 360) % 360;
        }
    }

    public void captureStill(StillCallback callback) {
        if (callback == null) {
            return;
        }
        updatePreviewRotation();
        final int jpegRotation = previewRotationDegrees;
        cameraHandler().post(() -> {
            CameraDevice device;
            CameraCaptureSession session;
            ImageReader reader;
            boolean busy;
            int afMode;
            synchronized (lock) {
                device = cameraDevice;
                session = captureSession;
                reader = stillReader;
                afMode = activeAfMode;
                busy = pendingStill != null;
                if (!busy) {
                    pendingStill = new PendingStill(callback);
                }
            }
            if (busy) {
                postStillFailed(callback);
                return;
            }
            if (device == null || session == null || reader == null) {
                clearPendingStill();
                postStillFailed(callback);
                return;
            }
            try {
                CaptureRequest.Builder still = device.createCaptureRequest(
                        CameraDevice.TEMPLATE_STILL_CAPTURE);
                still.addTarget(reader.getSurface());
                still.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
                if (afMode >= 0) {
                    still.set(CaptureRequest.CONTROL_AF_MODE, afMode);
                }
                still.set(CaptureRequest.JPEG_ORIENTATION, jpegRotation);
                still.set(CaptureRequest.FLASH_MODE,
                        torchEnabled ? CaptureRequest.FLASH_MODE_TORCH
                                : CaptureRequest.FLASH_MODE_OFF);
                session.capture(still.build(), null, cameraHandler());
            } catch (CameraAccessException | IllegalStateException | IllegalArgumentException e) {
                clearPendingStill();
                postStillFailed(callback);
            }
        });
    }

    private void onStillImageAvailable(ImageReader reader) {
        Bitmap bitmap = null;
        try (Image image = reader.acquireLatestImage()) {
            if (image == null) {
                return;
            }
            Image.Plane plane = image.getPlanes()[0];
            ByteBuffer buffer = plane.getBuffer();
            byte[] data = new byte[buffer.remaining()];
            buffer.get(data);
            bitmap = ImageLoader.decodeJpeg(data);
        } catch (Throwable t) {
            bitmap = null;
        }
        PendingStill pending;
        synchronized (lock) {
            pending = pendingStill;
            pendingStill = null;
        }
        if (pending == null) {
            if (bitmap != null) {
                bitmap.recycle();
            }
            return;
        }
        final Bitmap result = bitmap;
        final StillCallback callback = pending.callback;
        mainHandler.post(() -> {
            if (result == null) {
                callback.onFailed();
            } else {
                callback.onCaptured(result);
            }
        });
    }

    private void clearPendingStill() {
        synchronized (lock) {
            pendingStill = null;
        }
    }

    private void postStillFailed(StillCallback callback) {
        if (callback != null) {
            mainHandler.post(callback::onFailed);
        }
    }

    public void refreshTransform() {
        if (running) {
            textureView.post(() -> {
                if (running) {
                    configureTransform();
                }
            });
        }
    }

    private void openCamera(int gen) {
        synchronized (lock) {
            if (!running || gen != generation || opening || cameraDevice != null) {
                return;
            }
            opening = true;
        }

        CameraManager manager = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
        if (manager == null) {
            failOpen(gen, R.string.camera_unavailable);
            return;
        }

        try {
            String cameraId = findCamera(manager);
            if (cameraId == null) {
                failOpen(gen, R.string.camera_unavailable);
                return;
            }
            CameraCharacteristics characteristics = manager.getCameraCharacteristics(cameraId);
            Integer orientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION);
            final int sessionSensorOrientation = orientation != null ? orientation : 90;
            Integer facing = characteristics.get(CameraCharacteristics.LENS_FACING);
            final int sessionFacing = facing != null
                    ? facing : CameraCharacteristics.LENS_FACING_BACK;
            final int sessionAfMode = chooseAfMode(characteristics);
            final boolean sessionTorchSupported = Boolean.TRUE.equals(
                    characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE));
            synchronized (lock) {
                torchSupported = sessionTorchSupported;
            }
            mainHandler.post(() -> {
                if (running && gen == generation) {
                    if (!sessionTorchSupported) {
                        torchEnabled = false;
                    }
                    listener.onTorchSupported(sessionTorchSupported);
                }
            });

            StreamConfigurationMap map = characteristics.get(
                    CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) {
                failOpen(gen, R.string.camera_open_failed);
                return;
            }
            Size chosenStill = chooseStillSize(map.getOutputSizes(ImageFormat.JPEG));
            Size chosenPreview = choosePreviewSize(
                    map.getOutputSizes(SurfaceTexture.class),
                    chosenStill, TARGET_WIDTH, TARGET_HEIGHT);
            if (chosenPreview == null) {
                failOpen(gen, R.string.camera_open_failed);
                return;
            }
            if (chosenStill == null) {
                chosenStill = chosenPreview;
            }

            SurfaceTexture surfaceTexture = previewSurfaceTexture;
            if (surfaceTexture == null || surfaceTexture.isReleased()) {
                clearOpening(gen);
                return;
            }
            synchronized (lock) {
                if (!running || gen != generation) {
                    opening = false;
                    return;
                }
                sensorOrientation = sessionSensorOrientation;
                sensorFacing = sessionFacing;
                activeAfMode = sessionAfMode;
                previewSize = chosenPreview;
            }
            mainHandler.post(this::configureTransform);
            if (surfaceTexture.isReleased()) {
                clearOpening(gen);
                return;
            }
            Surface surface;
            try {
                surfaceTexture.setDefaultBufferSize(
                        chosenPreview.getWidth(), chosenPreview.getHeight());
                surface = new Surface(surfaceTexture);
            } catch (RuntimeException e) {
                clearOpening(gen);
                return;
            }

            Size chosenLive = chooseLiveSize(
                    map.getOutputSizes(ImageFormat.YUV_420_888), chosenPreview);
            Handler handler = cameraHandler();
            ImageReader reader = null;
            try {
                reader = ImageReader.newInstance(
                        chosenStill.getWidth(), chosenStill.getHeight(), ImageFormat.JPEG, 2);
                reader.setOnImageAvailableListener(this::onStillImageAvailable, handler);
            } catch (RuntimeException e) {
                if (reader != null) {
                    reader.close();
                    reader = null;
                }
            }
            ImageReader live = null;
            if (chosenLive != null) {
                try {
                    live = ImageReader.newInstance(
                            chosenLive.getWidth(), chosenLive.getHeight(),
                            ImageFormat.YUV_420_888, 2);
                    live.setOnImageAvailableListener(this::onLiveImageAvailable, handler);
                } catch (RuntimeException e) {
                    if (live != null) {
                        live.close();
                        live = null;
                    }
                }
            }
            synchronized (lock) {
                if (!running || gen != generation) {
                    opening = false;
                    surface.release();
                    if (reader != null) {
                        reader.close();
                    }
                    if (live != null) {
                        live.close();
                    }
                    return;
                }
                previewSurface = surface;
                stillReader = reader;
                liveReader = live;
            }
            discardPendingLiveImage();

            manager.openCamera(cameraId, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice camera) {
                    synchronized (lock) {
                        if (!running || gen != generation) {
                            camera.close();
                            return;
                        }
                        opening = false;
                        cameraDevice = camera;
                    }
                    createSession(gen, camera, handler, sessionAfMode, true);
                }

                @Override
                public void onDisconnected(CameraDevice camera) {
                    handleDeviceLoss(gen, camera);
                }

                @Override
                public void onError(CameraDevice camera, int error) {
                    handleDeviceLoss(gen, camera);
                }
            }, handler);
        } catch (CameraAccessException | SecurityException | IllegalArgumentException e) {
            failOpen(gen, R.string.camera_open_failed);
        }
    }

    private void handleDeviceLoss(int gen, CameraDevice camera) {
        boolean current;
        synchronized (lock) {
            current = gen == generation;
            if (current) {
                opening = false;
                if (cameraDevice == camera) {
                    cameraDevice = null;
                }
            }
        }
        camera.close();
        if (current) {
            closeCameraForFailure(gen, R.string.camera_open_failed);
        }
    }

    private void failOpen(int gen, int messageRes) {
        closeCameraForFailure(gen, messageRes);
    }

    private void clearOpening(int gen) {
        synchronized (lock) {
            if (gen == generation) {
                opening = false;
            }
        }
    }

    @SuppressWarnings("deprecation")
    private void createSession(int gen, CameraDevice camera, Handler handler, int afMode,
                               boolean allowLive) {
        final Surface preview;
        final ImageReader reader;
        final ImageReader live;
        synchronized (lock) {
            if (!running || gen != generation || previewSurface == null) {
                return;
            }
            preview = previewSurface;
            reader = stillReader;
            live = allowLive ? liveReader : null;
        }
        List<Surface> targets = new ArrayList<>();
        targets.add(preview);
        if (reader != null) {
            targets.add(reader.getSurface());
        }
        if (live != null) {
            targets.add(live.getSurface());
        }

        try {
            camera.createCaptureSession(targets,
                    new CameraCaptureSession.StateCallback() {
                        @Override
                        public void onConfigured(CameraCaptureSession session) {
                            synchronized (lock) {
                                if (!running || gen != generation) {
                                    session.close();
                                    return;
                                }
                                captureSession = session;
                            }
                            try {
                                CaptureRequest.Builder request =
                                        camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                                request.addTarget(preview);
                                if (live != null) {
                                    request.addTarget(live.getSurface());
                                }
                                if (afMode >= 0) {
                                    request.set(CaptureRequest.CONTROL_AF_MODE, afMode);
                                }
                                request.set(CaptureRequest.CONTROL_AE_MODE,
                                        CaptureRequest.CONTROL_AE_MODE_ON);
                                request.set(CaptureRequest.FLASH_MODE,
                                        torchEnabled ? CaptureRequest.FLASH_MODE_TORCH
                                                : CaptureRequest.FLASH_MODE_OFF);
                                synchronized (lock) {
                                    previewRequestBuilder = request;
                                }
                                session.setRepeatingRequest(request.build(), null, handler);
                            } catch (CameraAccessException | IllegalStateException | IllegalArgumentException e) {
                                failSession(gen);
                            }
                        }

                        @Override
                        public void onConfigureFailed(CameraCaptureSession session) {
                            try {
                                session.close();
                            } catch (RuntimeException ignored) {
                            }
                            if (live != null && dropLiveReader(gen)) {
                                createSession(gen, camera, handler, afMode, false);
                            } else {
                                failSession(gen);
                            }
                        }
                    },
                    handler);
        } catch (CameraAccessException | IllegalStateException e) {
            if (live != null && dropLiveReader(gen)) {
                createSession(gen, camera, handler, afMode, false);
            } else {
                failSession(gen);
            }
        }
    }

    private boolean dropLiveReader(int gen) {
        ImageReader old;
        synchronized (lock) {
            if (!running || gen != generation || liveReader == null) {
                return false;
            }
            old = liveReader;
            liveReader = null;
        }
        discardPendingLiveImage();
        old.setOnImageAvailableListener(null, null);
        old.close();
        return true;
    }

    private void failSession(int gen) {
        closeCameraForFailure(gen, R.string.camera_open_failed);
    }

    private void closeCameraForFailure(int expectedGen, int messageRes) {
        CameraCaptureSession session;
        CameraDevice device;
        ImageReader reader;
        ImageReader live;
        Surface surface;
        PendingStill pending;
        int failedGeneration;
        synchronized (lock) {
            if (expectedGen != generation) {
                return;
            }
            generation++;
            failedGeneration = generation;
            running = false;
            opening = false;
            session = captureSession;
            captureSession = null;
            device = cameraDevice;
            cameraDevice = null;
            reader = stillReader;
            stillReader = null;
            live = liveReader;
            liveReader = null;
            surface = previewSurface;
            previewSurface = null;
            previewRequestBuilder = null;
            pending = pendingStill;
            pendingStill = null;
            torchEnabled = false;
            torchSupported = false;
        }
        cameraHandler().post(() -> {
            discardPendingLiveImage();
            releaseResources(session, device, reader, live, surface);
        });
        if (pending != null) {
            postStillFailed(pending.callback);
        }
        notifyError(failedGeneration, messageRes);
    }

    private void configureTransform() {
        if (previewSize == null || textureView.getWidth() == 0 || textureView.getHeight() == 0) {
            return;
        }
        updatePreviewRotation();
        Display display = textureView.getDisplay();
        if (display == null) {
            WindowManager windowManager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
            if (windowManager == null) {
                return;
            }
            display = windowManager.getDefaultDisplay();
        }
        int rotation = display.getRotation();
        boolean rotated = rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270;
        boolean sensorRotated = sensorOrientation == 90 || sensorOrientation == 270;

        float previewWidth = previewSize.getWidth();
        float previewHeight = previewSize.getHeight();
        float naturalWidth = sensorRotated ? previewHeight : previewWidth;
        float naturalHeight = sensorRotated ? previewWidth : previewHeight;
        float visibleWidth = rotated ? naturalHeight : naturalWidth;
        float visibleHeight = rotated ? naturalWidth : naturalHeight;

        float viewWidth = textureView.getWidth();
        float viewHeight = textureView.getHeight();
        float centerX = viewWidth / 2f;
        float centerY = viewHeight / 2f;
        float scale = Math.max(viewWidth / visibleWidth, viewHeight / visibleHeight);

        RectF viewRect = new RectF(0, 0, viewWidth, viewHeight);
        RectF naturalRect = new RectF(
                centerX - naturalWidth / 2f,
                centerY - naturalHeight / 2f,
                centerX + naturalWidth / 2f,
                centerY + naturalHeight / 2f);

        Matrix matrix = new Matrix();
        matrix.setRectToRect(viewRect, naturalRect, Matrix.ScaleToFit.FILL);
        matrix.postScale(scale, scale, centerX, centerY);
        if (rotated) {
            matrix.postRotate(rotation == Surface.ROTATION_90 ? -90f : 90f, centerX, centerY);
        } else if (rotation == Surface.ROTATION_180) {
            matrix.postRotate(180f, centerX, centerY);
        }
        textureView.setTransform(matrix);
    }

    private void closeCamera() {
        CameraCaptureSession session;
        CameraDevice device;
        ImageReader reader;
        ImageReader live;
        Surface surface;
        PendingStill pending;
        synchronized (lock) {
            generation++;
            opening = false;
            session = captureSession;
            captureSession = null;
            device = cameraDevice;
            cameraDevice = null;
            reader = stillReader;
            stillReader = null;
            live = liveReader;
            liveReader = null;
            surface = previewSurface;
            previewSurface = null;
            previewRequestBuilder = null;
            pending = pendingStill;
            pendingStill = null;
        }
        cameraHandler().post(() -> {
            discardPendingLiveImage();
            releaseResources(session, device, reader, live, surface);
        });
        if (pending != null) {
            postStillFailed(pending.callback);
        }
    }

    private static void releaseResources(CameraCaptureSession session, CameraDevice device,
                                         ImageReader reader, ImageReader live, Surface surface) {
        if (session != null) {
            try {
                session.close();
            } catch (RuntimeException ignored) {
            }
        }
        if (device != null) {
            device.close();
        }
        if (reader != null) {
            reader.close();
        }
        if (live != null) {
            live.close();
        }
        if (surface != null) {
            surface.release();
        }
    }

    private void notifyError(int failedGeneration, int messageRes) {
        mainHandler.post(() -> {
            if (failedGeneration == generation) {
                listener.onCameraError(messageRes);
            }
        });
    }

    private static String findCamera(CameraManager manager) throws CameraAccessException {
        String fallback = null;
        for (String id : manager.getCameraIdList()) {
            CameraCharacteristics characteristics = manager.getCameraCharacteristics(id);
            Integer facing = characteristics.get(CameraCharacteristics.LENS_FACING);
            if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                return id;
            }
            if (fallback == null) {
                fallback = id;
            }
        }
        return fallback;
    }

    private static int chooseAfMode(CameraCharacteristics characteristics) {
        int[] modes = characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
        if (modes == null) {
            return -1;
        }
        int video = -1;
        for (int mode : modes) {
            if (mode == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) {
                return mode;
            }
            if (mode == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO) {
                video = mode;
            }
        }
        return video;
    }

    private static Size chooseStillSize(Size[] sizes) {
        if (sizes == null || sizes.length == 0) {
            return null;
        }
        Size best = null;
        long bestArea = -1;
        Size largest = null;
        long largestArea = -1;
        for (Size size : sizes) {
            if (size == null || size.getWidth() <= 0 || size.getHeight() <= 0) {
                continue;
            }
            long area = (long) size.getWidth() * size.getHeight();
            long longSide = Math.max(size.getWidth(), size.getHeight());
            if (area > largestArea) {
                largestArea = area;
                largest = size;
            }
            if (longSide > 4096 || area > 16000000L) {
                continue;
            }
            if (area > bestArea) {
                bestArea = area;
                best = size;
            }
        }
        return best != null ? best : largest;
    }

    private static Size chooseLiveSize(Size[] sizes, Size preview) {
        if (sizes == null || sizes.length == 0) {
            return null;
        }
        double previewAspect = aspectRatio(preview);
        Size bestMatch = null;
        double bestMatchScore = Double.MAX_VALUE;
        Size fallback = null;
        double fallbackScore = Double.MAX_VALUE;
        for (Size size : sizes) {
            if (size == null || size.getWidth() <= 0 || size.getHeight() <= 0) {
                continue;
            }
            long longSide = Math.max(size.getWidth(), size.getHeight());
            double targetScore = Math.abs(Math.log(longSide / 1280.0));
            double aspectScore = Math.abs(Math.log(aspectRatio(size) / previewAspect));
            if (aspectScore <= 0.02 && targetScore < bestMatchScore) {
                bestMatchScore = targetScore;
                bestMatch = size;
            }
            double score = targetScore + aspectScore * 2.0;
            if (score < fallbackScore) {
                fallbackScore = score;
                fallback = size;
            }
        }
        return bestMatch != null ? bestMatch : fallback;
    }

    private static Size choosePreviewSize(Size[] sizes, Size still,
                                          int targetWidth, int targetHeight) {
        if (sizes == null || sizes.length == 0) {
            return null;
        }
        if (still == null) {
            return chooseSize(sizes, targetWidth, targetHeight);
        }
        double stillAspect = aspectRatio(still);
        Size best = null;
        double bestScore = Double.MAX_VALUE;
        long targetLong = Math.max(targetWidth, targetHeight);
        for (Size size : sizes) {
            if (size == null || size.getWidth() <= 0 || size.getHeight() <= 0) {
                continue;
            }
            double aspect = aspectRatio(size);
            if (Math.abs(aspect - stillAspect) / stillAspect > 0.02) {
                continue;
            }
            long longSide = Math.max(size.getWidth(), size.getHeight());
            double score = Math.abs(Math.log(longSide / (double) targetLong));
            if (score < bestScore) {
                bestScore = score;
                best = size;
            }
        }
        return best != null ? best : chooseSize(sizes, targetWidth, targetHeight);
    }

    private static double aspectRatio(Size size) {
        int longSide = Math.max(size.getWidth(), size.getHeight());
        int shortSide = Math.min(size.getWidth(), size.getHeight());
        return longSide / (double) Math.max(1, shortSide);
    }

    private static Size chooseSize(Size[] sizes, int targetWidth, int targetHeight) {
        if (sizes == null || sizes.length == 0) {
            return null;
        }
        Size best = null;
        double bestScore = Double.MAX_VALUE;
        for (Size size : sizes) {
            if (size == null || size.getWidth() <= 0 || size.getHeight() <= 0) {
                continue;
            }
            double score = Math.abs(Math.log(size.getWidth() / (double) targetWidth))
                    + Math.abs(Math.log(size.getHeight() / (double) targetHeight));
            if (score < bestScore) {
                bestScore = score;
                best = size;
            }
        }
        return best;
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
        previewSurfaceTexture = surface;
        if (running) {
            cameraHandler().post(() -> openCamera(generation));
        }
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
        if (running) {
            configureTransform();
        }
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
        previewSurfaceTexture = null;
        if (running) {
            closeCamera();
        }
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture surface) {
    }
}
