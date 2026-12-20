package com.noonomyen.qrcodekeeper;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Log;
import android.util.Size;
import android.view.TextureView;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import com.noonomyen.qrcodekeeper.camera.QrCamera;
import com.noonomyen.qrcodekeeper.data.QrStore;
import com.noonomyen.qrcodekeeper.ocr.OcrEngine;
import com.noonomyen.qrcodekeeper.ocr.OcrEngineCatalog;
import com.noonomyen.qrcodekeeper.ocr.OcrModelCatalog;
import com.noonomyen.qrcodekeeper.ocr.TextHit;
import com.noonomyen.qrcodekeeper.qr.ImageLoader;
import com.noonomyen.qrcodekeeper.qr.QrBounds;
import com.noonomyen.qrcodekeeper.qr.QrCodec;
import com.noonomyen.qrcodekeeper.qr.QrData;
import com.noonomyen.qrcodekeeper.qr.QrMatrix;
import com.noonomyen.qrcodekeeper.ui.BoxBorderStyle;
import com.noonomyen.qrcodekeeper.ui.BoxesOverlayView;
import com.noonomyen.qrcodekeeper.ui.Dialogs;
import com.noonomyen.qrcodekeeper.ui.SystemUi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

public final class ScannerActivity extends Activity implements QrCamera.Listener {

    private static final String TAG = "ScannerActivity";
    private static final int REQ_CAMERA = 101;
    private static final int REQ_PICK_IMAGE = 102;
    private static final long LOADING_DELAY_MS = 160;
    private static final long DEBUG_HUD_INTERVAL_MS = 500;
    private static final long DEBUG_LOG_INTERVAL_MS = 1000;
    private static final int SCAN_FPS = 15;
    private static final long QR_SCAN_INTERVAL_MS = Math.max(1L, Math.round(1000.0 / SCAN_FPS));
    private static final int PAPER_DETECT_MAX_SIDE = 2048;
    private static final long QR_FLASH_MS = 200L;
    private static final String STATE_PERMISSION_DENIED = "permission_denied";
    private static final String STATE_QR_VERSION = "dialog_qr_version";
    private static final String STATE_QR_EC_LEVEL = "dialog_qr_ec_level";
    private static final String STATE_QR_MASK = "dialog_qr_mask";
    private static final String STATE_QR_CODEWORDS = "dialog_qr_codewords";
    private static final String STATE_QR_TEXT = "dialog_qr_text";
    private static final String STATE_SUGGESTED_NAME = "dialog_suggested_name";

    private QrCamera camera;
    private TextureView previewView;
    private ImageView frozenView;
    private BoxesOverlayView boxesOverlay;
    private View frozenPanel;
    private TextView frozenStatus;
    private View scanActions;
    private TextView skipButton;
    private TextView retryQrButton;
    private TextView scanButton;
    private View photoButton;
    private ImageButton flashButton;
    private View frozenActions;
    private TextView retryCaptureButton;
    private TextView qrManualButton;
    private TextView debugHud;
    private View loadingView;
    private View permissionPanel;
    private TextView permissionAction;
    private ExecutorService imageExecutor;
    private ExecutorService qrExecutor;
    private ExecutorService debugExecutor;
    private Handler liveHandler;
    private OcrEngine ocrEngine;
    private Dialog nameDialog;
    private boolean hasCameraPermission;
    private boolean permissionDenied;
    private boolean resultSaved;
    private boolean imageLoading;
    private boolean resumed;
    private boolean frozen;
    private boolean paperStep;
    private boolean captureInFlight;
    private boolean selectionInFlight;
    private boolean torchOn;
    private boolean qrTickScheduled;
    private int qrInFlight;
    private int qrLaunchSeq;
    private int qrAppliedSeq;
    private long liveLastQrLaunchMs;
    private long lastQrDetectionStartMs;
    private int liveGeneration;
    private int selectionToken;
    private PickedImage pendingImage;
    private QrData activeDialogQr;
    private String activeDialogSuggested;
    private QrData restoredDialogQr;
    private String restoredDialogSuggested;
    private Bitmap frozenBitmap;
    private Bitmap fallbackQrFrame;
    private Bitmap fallbackRawQrFrame;
    private boolean fallbackRawOrientation;
    private QrData frozenQr;
    private QrData liveQr;
    private int freezeGeneration;
    private volatile boolean destroyed;
    private boolean frozenHasBoxes;
    private boolean frozenFromCamera;
    private List<TextHit> frozenRawHits = Collections.emptyList();
    private int frozenImageWidth;
    private int frozenImageHeight;
    private Runnable pendingOcrDisabledDialog;
    private OnBackInvokedCallback backCallback;
    private String debugModelLabel = "v5";
    private boolean debugHudEnabled;
    private boolean debugSampleInFlight;
    private final DebugMetrics debugMetrics = new DebugMetrics();
    private long debugDetectLastMs;
    private float debugDetectAvgMs;
    private long debugRecLastMs;
    private float debugRecAvgMs;
    private int debugBoxCount;
    private long debugHudLastLogMs;
    private long debugQrDecodeLastMs;
    private float debugQrDecodeAvgMs;
    private float debugQrFps;
    private final BitmapReclaimer bitmapReclaimer = new BitmapReclaimer();
    private final QrCamera.LiveFrame liveQrFrame = new QrCamera.LiveFrame();
    private long lastLiveFrameSeq;

    private final Runnable showLoading = () -> {
        if (!imageLoading) {
            return;
        }
        loadingView.setVisibility(View.VISIBLE);
    };

    private final Runnable liveQrTick = this::runLiveQrTick;
    private final Runnable debugHudTick = this::runDebugHudTick;
    private final Runnable hideQrFlash = () -> {
        if (!frozen && boxesOverlay != null) {
            boxesOverlay.clearHits();
            boxesOverlay.setVisibility(View.GONE);
        }
    };

    private static final class BitmapReclaimer {
        private final List<Bitmap> pending = new java.util.ArrayList<>();
        private int active;

        synchronized void acquire() {
            active++;
        }

        synchronized void release() {
            active = Math.max(0, active - 1);
            if (active == 0) {
                for (Bitmap bitmap : pending) {
                    if (!bitmap.isRecycled()) {
                        bitmap.recycle();
                    }
                }
                pending.clear();
            }
        }

        synchronized void recycleWhenIdle(Bitmap bitmap) {
            if (bitmap == null || bitmap.isRecycled()) {
                return;
            }
            if (active == 0) {
                bitmap.recycle();
            } else {
                pending.add(bitmap);
            }
        }
    }

    private static final class PickedImage {
        final Bitmap bitmap;
        final QrData qr;
        final QrBounds bounds;

        PickedImage(Bitmap bitmap, QrData qr, QrBounds bounds) {
            this.bitmap = bitmap;
            this.qr = qr;
            this.bounds = bounds;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_scanner);
        SystemUi.applyCameraWindow(this, findViewById(R.id.root),
                findViewById(R.id.top_bar), findViewById(R.id.frozen_panel),
                findViewById(R.id.debug_hud));

        previewView = findViewById(R.id.preview);
        frozenView = findViewById(R.id.frozen);
        boxesOverlay = findViewById(R.id.boxes_overlay);
        frozenPanel = findViewById(R.id.frozen_panel);
        frozenStatus = findViewById(R.id.frozen_status);
        scanActions = findViewById(R.id.scan_actions);
        skipButton = findViewById(R.id.skip_button);
        retryQrButton = findViewById(R.id.retry_qr_button);
        scanButton = findViewById(R.id.scan_button);
        photoButton = findViewById(R.id.photo_button);
        flashButton = findViewById(R.id.flash_button);
        frozenActions = findViewById(R.id.frozen_actions);
        retryCaptureButton = findViewById(R.id.retry_capture_button);
        loadingView = findViewById(R.id.loading);
        permissionPanel = findViewById(R.id.permission_panel);
        permissionAction = findViewById(R.id.permission_action);
        qrManualButton = findViewById(R.id.qr_found_manual);
        debugHud = findViewById(R.id.debug_hud);

        camera = new QrCamera(this, previewView, this);
        imageExecutor = Executors.newSingleThreadExecutor();
        qrExecutor = Executors.newSingleThreadExecutor();
        debugExecutor = Executors.newSingleThreadExecutor();
        liveHandler = new Handler(Looper.getMainLooper());
        ocrEngine = OcrEngine.shared(this);

        applyBorderStyle();
        boxesOverlay.setCropToFill(true);
        boxesOverlay.setTouchable(false);
        boxesOverlay.setListener(this::onBoxSelected);
        findViewById(R.id.close).setOnClickListener(view -> finish());
        photoButton.setOnClickListener(view -> openImagePicker());
        skipButton.setOnClickListener(view -> onSkipPaper());
        retryQrButton.setOnClickListener(view -> onRetryQr());
        scanButton.setOnClickListener(view -> onCapturePaper());
        retryCaptureButton.setOnClickListener(view -> {
            if (frozen && !frozenFromCamera) {
                onChooseAnotherImage();
            } else {
                onRetryCapture();
            }
        });
        qrManualButton.setOnClickListener(view -> {
            if (frozen && frozenQr != null) {
                showNameDialog(frozenQr, "");
            }
        });
        flashButton.setOnClickListener(view -> {
            if (!camera.isTorchSupported()) {
                Toast.makeText(getApplicationContext(),
                        R.string.flash_unavailable, Toast.LENGTH_SHORT).show();
                return;
            }
            torchOn = !torchOn;
            camera.setTorchEnabled(torchOn);
            updateFlashUi();
        });
        permissionAction.setOnClickListener(view -> onPermissionAction());

        if (savedInstanceState != null) {
            permissionDenied = savedInstanceState.getBoolean(STATE_PERMISSION_DENIED, false);
            byte[] codewords = savedInstanceState.getByteArray(STATE_QR_CODEWORDS);
            if (codewords != null) {
                restoredDialogQr = new QrData(
                        savedInstanceState.getInt(STATE_QR_VERSION),
                        savedInstanceState.getInt(STATE_QR_EC_LEVEL),
                        savedInstanceState.getInt(STATE_QR_MASK),
                        codewords,
                        savedInstanceState.getString(STATE_QR_TEXT));
                restoredDialogSuggested = savedInstanceState.getString(STATE_SUGGESTED_NAME, "");
            }
        }

        hasCameraPermission = checkSelfPermission(Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
        updatePermissionUi();
        updateScanUi();
        updateFlashUi();
        if (Build.VERSION.SDK_INT >= 33) {
            backCallback = () -> {
                if (!handleBackStep()) {
                    finish();
                }
            };
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback);
        }
        if (!hasCameraPermission && savedInstanceState == null) {
            requestCameraPermission();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_PERMISSION_DENIED, permissionDenied);
        if (activeDialogQr != null) {
            outState.putInt(STATE_QR_VERSION, activeDialogQr.version);
            outState.putInt(STATE_QR_EC_LEVEL, activeDialogQr.ecLevelBits);
            outState.putInt(STATE_QR_MASK, activeDialogQr.mask);
            outState.putByteArray(STATE_QR_CODEWORDS, activeDialogQr.codewords);
            outState.putString(STATE_QR_TEXT, activeDialogQr.text);
            outState.putString(STATE_SUGGESTED_NAME, currentDialogInputText());
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        debugModelLabel = OcrModelCatalog.resolve(
                PerfSettings.getModelVersionId(this)).label;
        debugHudEnabled = PerfSettings.isDebugHudEnabled(this);
        if (PerfSettings.isOcrEnabled(this)) {
            ocrEngine.applyModelSelectionAsync();
        }
        applyBorderStyle();
        refreshPermissionState();
        if (restoredDialogQr != null) {
            QrData data = restoredDialogQr;
            String suggested = restoredDialogSuggested;
            restoredDialogQr = null;
            restoredDialogSuggested = null;
            showNameDialog(data, suggested);
        } else if (pendingImage != null) {
            PickedImage pending = pendingImage;
            pendingImage = null;
            onPickedImageDecoded(pending.bitmap, pending.qr, pending.bounds);
        }
        applyDebugHudMode();
        if (imageLoading) {
            camera.stop();
            updateFlashUi();
        } else {
            syncCamera();
            updateScanUi();
            updateFlashUi();
            if (!frozen && !paperStep && nameDialog == null) {
                startLiveOcr();
            }
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        camera.refreshTransform();
        Dialogs.refreshWidth(this, nameDialog);
        if (frozen) {
            boxesOverlay.invalidate();
            boxesOverlay.post(this::recomputeFrozenHits);
        } else if (imageLoading) {
            camera.stop();
            updateFlashUi();
        } else {
            cancelQrFlash();
            pauseLiveOcr();
            boxesOverlay.clearHits();
            boxesOverlay.setVisibility(View.GONE);
            syncCamera();
            updateScanUi();
            if (!paperStep) {
                startLiveOcr();
            }
        }
    }

    @Override
    protected void onPause() {
        resumed = false;
        captureInFlight = false;
        boolean recognizing = selectionInFlight;
        cancelQrFlash();
        cancelPendingOcrDisabledDialog();
        pauseLiveOcr();
        if (frozen && recognizing) {
            boxesOverlay.setSelected(null);
            frozenStatus.setText(frozenIdleStatus());
        } else if (!frozen) {
            boxesOverlay.clearHits();
            boxesOverlay.setVisibility(View.GONE);
        }
        if (liveHandler != null) {
            liveHandler.removeCallbacks(debugHudTick);
        }
        releaseFallbackQrFrame();
        torchOn = false;
        camera.stop();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        freezeGeneration++;
        if (Build.VERSION.SDK_INT >= 33 && backCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback);
            backCallback = null;
        }
        cancelQrFlash();
        cancelPendingOcrDisabledDialog();
        pauseLiveOcr();
        if (nameDialog != null && nameDialog.isShowing()) {
            nameDialog.dismiss();
        }
        if (pendingImage != null && pendingImage.bitmap != null) {
            pendingImage.bitmap.recycle();
            pendingImage = null;
        }
        if (frozenBitmap != null) {
            if (frozenView != null) {
                frozenView.setImageBitmap(null);
            }
            bitmapReclaimer.recycleWhenIdle(frozenBitmap);
            frozenBitmap = null;
        }
        releaseFallbackQrFrame();
        if (loadingView != null) {
            loadingView.removeCallbacks(showLoading);
        }
        qrExecutor.shutdownNow();
        imageExecutor.shutdownNow();
        debugExecutor.shutdownNow();
        camera.stop();
        super.onDestroy();
    }

    private void applyBorderStyle() {
        boxesOverlay.setBorderColor(BoxBorderStyle.getColor(this));
    }

    private void updateFlashUi() {
        if (flashButton == null || camera == null) {
            return;
        }
        boolean visible = hasCameraPermission && !frozen && !imageLoading
                && camera.isRunning() && permissionPanel.getVisibility() != View.VISIBLE;
        flashButton.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (!visible) {
            return;
        }
        boolean supported = camera.isTorchSupported();
        flashButton.setAlpha(supported ? 1f : 0.35f);
        flashButton.setImageResource(torchOn && supported
                ? R.drawable.ic_flash_on : R.drawable.ic_flash_off);
        flashButton.setImageTintList(ColorStateList.valueOf(
                torchOn && supported ? 0xFFFFD54F : 0xFFFFFFFF));
        flashButton.setContentDescription(getString(torchOn && supported
                ? R.string.flash_turn_off : R.string.flash_turn_on));
    }

    private void refreshPermissionState() {
        boolean granted = checkSelfPermission(Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
        if (granted) {
            permissionDenied = false;
        }
        hasCameraPermission = granted;
        updatePermissionUi();
    }

    private void updatePermissionUi() {
        if (frozen || hasCameraPermission) {
            permissionPanel.setVisibility(View.GONE);
            updateFlashUi();
            updateScanUi();
            return;
        }
        permissionPanel.setVisibility(View.VISIBLE);
        boxesOverlay.clearHits();
        boxesOverlay.setVisibility(View.GONE);
        boolean openSettings = permissionDenied
                && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA);
        permissionAction.setText(openSettings
                ? R.string.camera_permission_settings
                : R.string.camera_permission_allow);
        updateFlashUi();
        updateScanUi();
    }

    private void updateScanUi() {
        if (frozen) {
            return;
        }
        if (!hasCameraPermission || permissionPanel.getVisibility() == View.VISIBLE) {
            frozenPanel.setVisibility(View.GONE);
            return;
        }
        frozenPanel.setVisibility(View.VISIBLE);
        if (paperStep) {
            scanActions.setVisibility(View.VISIBLE);
            frozenActions.setVisibility(View.GONE);
            qrManualButton.setVisibility(View.GONE);
            frozenStatus.setText(captureInFlight
                    ? R.string.scan_capturing : R.string.scan_step_paper);
            boolean enabled = !captureInFlight;
            skipButton.setEnabled(enabled);
            skipButton.setAlpha(enabled ? 1f : 0.5f);
            retryQrButton.setEnabled(enabled);
            retryQrButton.setAlpha(enabled ? 1f : 0.5f);
            scanButton.setEnabled(enabled);
            scanButton.setAlpha(enabled ? 1f : 0.5f);
        } else {
            scanActions.setVisibility(View.GONE);
            frozenActions.setVisibility(View.GONE);
            qrManualButton.setVisibility(View.GONE);
            frozenStatus.setText(R.string.scan_step_qr);
        }
    }

    private void requestCameraPermission() {
        requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
    }

    private void onPermissionAction() {
        if (hasCameraPermission) {
            return;
        }
        boolean openSettings = permissionDenied
                && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA);
        if (openSettings) {
            Intent intent = new Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null));
            try {
                startActivity(intent);
            } catch (ActivityNotFoundException ignored) {
            }
        } else {
            requestCameraPermission();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_CAMERA) {
            return;
        }
        boolean granted = grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (granted) {
            hasCameraPermission = true;
            permissionDenied = false;
        } else {
            permissionDenied = true;
            refreshPermissionState();
        }
        updatePermissionUi();
        syncCamera();
        updateScanUi();
        updateFlashUi();
        if (hasCameraPermission && !frozen && !paperStep) {
            startLiveOcr();
        }
    }

    private void syncCamera() {
        if (destroyed || isFinishing()) {
            return;
        }
        if (frozen || !hasCameraPermission) {
            camera.stop();
            return;
        }
        camera.start();
    }

    private boolean liveEligible() {
        return resumed && !destroyed && !isFinishing() && !frozen && !paperStep && !resultSaved
                && nameDialog == null && !imageLoading && hasCameraPermission
                && permissionPanel.getVisibility() != View.VISIBLE;
    }

    private void pauseLiveOcr() {
        if (liveHandler != null) {
            liveHandler.removeCallbacks(liveQrTick);
        }
        qrTickScheduled = false;
        liveLastQrLaunchMs = 0L;
        qrAppliedSeq = qrLaunchSeq;
        liveGeneration++;
        selectionToken++;
        selectionInFlight = false;
    }

    private void startLiveOcr() {
        if (liveHandler == null) {
            return;
        }
        liveHandler.removeCallbacks(liveQrTick);
        qrTickScheduled = false;
        if (!liveEligible()) {
            return;
        }
        liveLastQrLaunchMs = 0L;
        scheduleLiveQr(0L);
    }

    private void scheduleLiveQr(long delay) {
        if (liveHandler == null) {
            return;
        }
        liveHandler.removeCallbacks(liveQrTick);
        qrTickScheduled = false;
        if (!liveEligible()) {
            return;
        }
        qrTickScheduled = true;
        if (delay <= 0L) {
            liveHandler.post(liveQrTick);
        } else {
            liveHandler.postDelayed(liveQrTick, delay);
        }
    }

    private void scheduleNextQr() {
        if (liveHandler == null) {
            return;
        }
        liveHandler.removeCallbacks(liveQrTick);
        qrTickScheduled = false;
        if (!liveEligible()) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        long nextQr = liveLastQrLaunchMs == 0L
                ? now : liveLastQrLaunchMs + QR_SCAN_INTERVAL_MS;
        scheduleLiveQr(Math.max(0L, nextQr - now));
    }

    private void runLiveQrTick() {
        qrTickScheduled = false;
        if (!liveEligible()) {
            return;
        }
        final long now = SystemClock.elapsedRealtime();
        if (liveLastQrLaunchMs > 0L && now - liveLastQrLaunchMs < QR_SCAN_INTERVAL_MS) {
            scheduleLiveQr(QR_SCAN_INTERVAL_MS - (now - liveLastQrLaunchMs));
            return;
        }
        if (qrInFlight > 0) {
            return;
        }
        final byte[] luma;
        final Bitmap fallbackBitmap;
        final int frameWidth;
        final int frameHeight;
        final int frameRotation;
        if (camera.hasLiveReader()) {
            if (!camera.captureLiveFrame(liveQrFrame)
                    || liveQrFrame.sequence == lastLiveFrameSeq) {
                scheduleLiveQr(20L);
                return;
            }
            luma = liveQrFrame.luma;
            fallbackBitmap = null;
            frameWidth = liveQrFrame.width;
            frameHeight = liveQrFrame.height;
            frameRotation = liveQrFrame.rotationDegrees;
            lastLiveFrameSeq = liveQrFrame.sequence;
        } else {
            Bitmap fallback = captureFallbackQrFrame();
            if (fallback == null) {
                scheduleLiveQr(40L);
                return;
            }
            luma = null;
            fallbackBitmap = fallback;
            frameWidth = fallback.getWidth();
            frameHeight = fallback.getHeight();
            frameRotation = fallbackRawOrientation
                    ? camera.getPreviewRotationDegrees() : 0;
        }
        liveLastQrLaunchMs = now;
        recordQrLaunch(now);
        final int token = liveGeneration;
        final int qrSeq = ++qrLaunchSeq;
        qrInFlight = 1;
        scheduleLiveQr(QR_SCAN_INTERVAL_MS);
        if (fallbackBitmap != null) {
            bitmapReclaimer.acquire();
        }
        try {
            qrExecutor.execute(() -> {
                QrCodec.DecodeResult qrResult = null;
                long qrDecodeMs = 0L;
                try {
                    long qrStart = SystemClock.elapsedRealtime();
                    try {
                        if (fallbackBitmap != null) {
                            qrResult = QrCodec.decodeImageDetailed(fallbackBitmap);
                        } else {
                            qrResult = QrCodec.decodeLuminanceDetailed(
                                    luma, frameWidth, frameHeight);
                        }
                    } catch (Throwable t) {
                        Log.w(TAG, "live QR decode failed", t);
                        qrResult = null;
                    }
                    qrDecodeMs = SystemClock.elapsedRealtime() - qrStart;
                } finally {
                    if (fallbackBitmap != null) {
                        bitmapReclaimer.release();
                    }
                }
                final QrCodec.DecodeResult qrFinal = qrResult;
                final long qrDecodeMsFinal = qrDecodeMs;
                runOnUiThread(() -> {
                    qrInFlight = 0;
                    recordQrResult(qrDecodeMsFinal);
                    if (destroyed || isFinishing()) {
                        return;
                    }
                    if (token == liveGeneration && qrSeq > qrAppliedSeq && liveEligible()
                            && qrFinal != null && qrFinal.data != null) {
                        qrAppliedSeq = qrSeq;
                        boolean quarterTurn = frameRotation == 90 || frameRotation == 270;
                        int displayWidth = quarterTurn ? frameHeight : frameWidth;
                        int displayHeight = quarterTurn ? frameWidth : frameHeight;
                        QrBounds displayBounds = rotateBounds(
                                qrFinal.bounds, frameWidth, frameHeight, frameRotation);
                        enterPaperStep(qrFinal.data, displayBounds, displayWidth, displayHeight);
                        return;
                    }
                    if (fallbackBitmap != null && qrFinal == null) {
                        fallbackRawOrientation = !fallbackRawOrientation;
                    }
                    if (liveEligible() && !qrTickScheduled) {
                        scheduleNextQr();
                    }
                });
            });
        } catch (RejectedExecutionException e) {
            if (fallbackBitmap != null) {
                bitmapReclaimer.release();
            }
            qrInFlight = 0;
        }
    }

    private Bitmap captureFallbackQrFrame() {
        if (previewView == null || !previewView.isAvailable()) {
            return null;
        }
        Size previewSize = camera.getPreviewSize();
        if (previewSize == null || previewSize.getWidth() <= 0
                || previewSize.getHeight() <= 0) {
            return null;
        }
        int sourceWidth;
        int sourceHeight;
        if (fallbackRawOrientation) {
            sourceWidth = previewSize.getWidth();
            sourceHeight = previewSize.getHeight();
        } else {
            int rotation = camera.getPreviewRotationDegrees();
            boolean quarterTurn = rotation == 90 || rotation == 270;
            sourceWidth = quarterTurn ? previewSize.getHeight() : previewSize.getWidth();
            sourceHeight = quarterTurn ? previewSize.getWidth() : previewSize.getHeight();
        }
        int longSide = Math.max(sourceWidth, sourceHeight);
        float scale = longSide > 1280 ? 1280f / longSide : 1f;
        int targetWidth = Math.max(1, Math.round(sourceWidth * scale));
        int targetHeight = Math.max(1, Math.round(sourceHeight * scale));
        if (fallbackRawOrientation) {
            if (fallbackRawQrFrame != null && (fallbackRawQrFrame.isRecycled()
                    || fallbackRawQrFrame.getWidth() != targetWidth
                    || fallbackRawQrFrame.getHeight() != targetHeight)) {
                bitmapReclaimer.recycleWhenIdle(fallbackRawQrFrame);
                fallbackRawQrFrame = null;
            }
            try {
                if (fallbackRawQrFrame == null) {
                    fallbackRawQrFrame = Bitmap.createBitmap(
                            targetWidth, targetHeight, Bitmap.Config.ARGB_8888);
                }
                previewView.getBitmap(fallbackRawQrFrame);
                return fallbackRawQrFrame;
            } catch (RuntimeException | OutOfMemoryError e) {
                bitmapReclaimer.recycleWhenIdle(fallbackRawQrFrame);
                fallbackRawQrFrame = null;
                return null;
            }
        }
        if (fallbackQrFrame != null && (fallbackQrFrame.isRecycled()
                || fallbackQrFrame.getWidth() != targetWidth
                || fallbackQrFrame.getHeight() != targetHeight)) {
            bitmapReclaimer.recycleWhenIdle(fallbackQrFrame);
            fallbackQrFrame = null;
        }
        try {
            if (fallbackQrFrame == null) {
                fallbackQrFrame = Bitmap.createBitmap(
                        targetWidth, targetHeight, Bitmap.Config.ARGB_8888);
            }
            previewView.getBitmap(fallbackQrFrame);
            return fallbackQrFrame;
        } catch (RuntimeException | OutOfMemoryError e) {
            bitmapReclaimer.recycleWhenIdle(fallbackQrFrame);
            fallbackQrFrame = null;
            return null;
        }
    }

    private void releaseFallbackQrFrame() {
        if (fallbackQrFrame != null) {
            bitmapReclaimer.recycleWhenIdle(fallbackQrFrame);
            fallbackQrFrame = null;
        }
        if (fallbackRawQrFrame != null) {
            bitmapReclaimer.recycleWhenIdle(fallbackRawQrFrame);
            fallbackRawQrFrame = null;
        }
    }

    private void recordQrLaunch(long tickStart) {
        if (lastQrDetectionStartMs > 0) {
            long delta = tickStart - lastQrDetectionStartMs;
            if (delta > 0 && delta < 3000) {
                float instant = 1000f / delta;
                debugQrFps = debugQrFps <= 0f
                        ? instant
                        : debugQrFps * 0.8f + instant * 0.2f;
            }
        }
        lastQrDetectionStartMs = tickStart;
    }

    private void recordQrResult(long decodeMs) {
        debugQrDecodeLastMs = decodeMs;
        debugQrDecodeAvgMs = debugQrDecodeAvgMs <= 0f
                ? decodeMs
                : debugQrDecodeAvgMs * 0.8f + decodeMs * 0.2f;
    }

    private void recordRecognition(long recMs) {
        debugRecLastMs = recMs;
        debugRecAvgMs = debugRecAvgMs <= 0f
                ? recMs
                : debugRecAvgMs * 0.8f + recMs * 0.2f;
    }

    private void enterPaperStep(QrData data, QrBounds qrBounds, int frameWidth, int frameHeight) {
        if (frozen || paperStep || data == null || destroyed || isFinishing()) {
            return;
        }
        if (!PerfSettings.isOcrEnabled(this)) {
            pauseLiveOcr();
            updateScanUi();
            showQrFlash(qrBounds, frameWidth, frameHeight);
            scheduleOcrDisabledDialog(data);
            return;
        }
        liveQr = data;
        paperStep = true;
        captureInFlight = false;
        pauseLiveOcr();
        updateScanUi();
        showQrFlash(qrBounds, frameWidth, frameHeight);
    }

    private void showQrFlash(QrBounds bounds, int frameWidth, int frameHeight) {
        cancelQrFlash();
        if (boxesOverlay == null) {
            return;
        }
        boxesOverlay.setCropToFill(true);
        boxesOverlay.setTouchable(false);
        if (bounds == null || frameWidth <= 0 || frameHeight <= 0) {
            boxesOverlay.clearHits();
            boxesOverlay.setVisibility(View.GONE);
            return;
        }
        QrBounds clamped = bounds.clamp(frameWidth, frameHeight);
        if (clamped.width() <= 0 || clamped.height() <= 0) {
            boxesOverlay.clearHits();
            boxesOverlay.setVisibility(View.GONE);
            return;
        }
        TextHit hit = new TextHit(
                clamped.left / (float) frameWidth,
                clamped.top / (float) frameHeight,
                clamped.right / (float) frameWidth,
                clamped.bottom / (float) frameHeight);
        boxesOverlay.clearHits();
        boxesOverlay.setHits(Collections.singletonList(hit), frameWidth, frameHeight);
        boxesOverlay.setVisibility(View.VISIBLE);
        liveHandler.postDelayed(hideQrFlash, QR_FLASH_MS);
    }

    private void cancelQrFlash() {
        if (liveHandler != null) {
            liveHandler.removeCallbacks(hideQrFlash);
        }
    }

    private void scheduleOcrDisabledDialog(QrData data) {
        cancelPendingOcrDisabledDialog();
        pendingOcrDisabledDialog = () -> {
            pendingOcrDisabledDialog = null;
            if (destroyed || isFinishing() || frozen || paperStep || !resumed
                    || nameDialog != null) {
                return;
            }
            showNameDialog(data, "");
        };
        liveHandler.postDelayed(pendingOcrDisabledDialog, QR_FLASH_MS);
    }

    private void cancelPendingOcrDisabledDialog() {
        if (liveHandler != null && pendingOcrDisabledDialog != null) {
            liveHandler.removeCallbacks(pendingOcrDisabledDialog);
        }
        pendingOcrDisabledDialog = null;
    }

    private void onRetryQr() {
        if (frozen || !paperStep || captureInFlight || destroyed || isFinishing()) {
            return;
        }
        paperStep = false;
        liveQr = null;
        captureInFlight = false;
        cancelQrFlash();
        boxesOverlay.clearHits();
        boxesOverlay.setVisibility(View.GONE);
        pauseLiveOcr();
        updateScanUi();
        syncCamera();
        updateFlashUi();
        startLiveOcr();
    }

    private void onSkipPaper() {
        if (frozen || !paperStep || captureInFlight || liveQr == null
                || destroyed || isFinishing()) {
            return;
        }
        QrData qr = liveQr;
        paperStep = false;
        liveQr = null;
        cancelQrFlash();
        boxesOverlay.clearHits();
        boxesOverlay.setVisibility(View.GONE);
        pauseLiveOcr();
        updateScanUi();
        showNameDialog(qr, "");
    }

    private void onCapturePaper() {
        if (frozen || !paperStep || captureInFlight || liveQr == null
                || destroyed || isFinishing()) {
            return;
        }
        final QrData qr = liveQr;
        captureInFlight = true;
        cancelQrFlash();
        boxesOverlay.clearHits();
        boxesOverlay.setVisibility(View.GONE);
        updateScanUi();
        camera.captureStill(new QrCamera.StillCallback() {
            @Override
            public void onCaptured(Bitmap bitmap) {
                runOnUiThread(() -> handlePaperCaptured(bitmap, qr));
            }

            @Override
            public void onFailed() {
                runOnUiThread(() -> handlePaperCaptureFailed(qr));
            }
        });
    }

    private void handlePaperCaptured(Bitmap bitmap, QrData qr) {
        captureInFlight = false;
        if (destroyed || isFinishing()) {
            if (bitmap != null) {
                bitmap.recycle();
            }
            return;
        }
        if (bitmap == null || !paperStep || liveQr != qr) {
            if (bitmap != null) {
                bitmap.recycle();
            }
            if (paperStep) {
                updateScanUi();
            }
            return;
        }
        paperStep = false;
        enterFrozenSelection(bitmap, qr, null, false, true);
    }

    private void handlePaperCaptureFailed(QrData qr) {
        captureInFlight = false;
        if (destroyed || isFinishing() || !paperStep || liveQr != qr) {
            return;
        }
        updateScanUi();
        if (resumed) {
            Toast.makeText(getApplicationContext(),
                    R.string.scan_capture_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private static QrBounds rotateBounds(QrBounds bounds, int width, int height,
                                         int rotationDegrees) {
        if (bounds == null || width <= 0 || height <= 0) {
            return bounds;
        }
        int rotation = ((rotationDegrees % 360) + 360) % 360;
        QrBounds rotated;
        if (rotation == 90) {
            rotated = new QrBounds(
                    height - bounds.bottom, bounds.left,
                    height - bounds.top, bounds.right);
        } else if (rotation == 180) {
            rotated = new QrBounds(
                    width - bounds.right, height - bounds.bottom,
                    width - bounds.left, height - bounds.top);
        } else if (rotation == 270) {
            rotated = new QrBounds(
                    bounds.top, width - bounds.right,
                    bounds.bottom, width - bounds.left);
        } else {
            rotated = bounds;
        }
        boolean quarterTurn = rotation == 90 || rotation == 270;
        return rotated.clamp(
                quarterTurn ? height : width,
                quarterTurn ? width : height);
    }

    private void applyDebugHudMode() {
        if (debugHud == null || liveHandler == null) {
            return;
        }
        liveHandler.removeCallbacks(debugHudTick);
        debugHud.setVisibility(debugHudEnabled ? View.VISIBLE : View.GONE);
        if (debugHudEnabled && resumed) {
            liveHandler.post(debugHudTick);
        }
    }

    private void runDebugHudTick() {
        if (!debugHudEnabled || !resumed || destroyed || isFinishing()) {
            return;
        }
        if (!debugSampleInFlight) {
            debugSampleInFlight = true;
            try {
                debugExecutor.execute(() -> {
                    debugMetrics.sample();
                    runOnUiThread(() -> {
                        debugSampleInFlight = false;
                        if (!debugHudEnabled || !resumed || destroyed || isFinishing()) {
                            return;
                        }
                        debugHud.setText(buildDebugHudText());
                        debugHud.setVisibility(View.VISIBLE);
                        long now = SystemClock.elapsedRealtime();
                        if (now - debugHudLastLogMs >= DEBUG_LOG_INTERVAL_MS) {
                            debugHudLastLogMs = now;
                            Log.d("QrPerf", buildDebugLogLine());
                        }
                    });
                });
            } catch (RejectedExecutionException e) {
                debugSampleInFlight = false;
            }
        }
        liveHandler.postDelayed(debugHudTick, DEBUG_HUD_INTERVAL_MS);
    }

    private String currentEngineLabel() {
        return OcrEngineCatalog.resolve(ocrEngine.getActiveEngineId()).label;
    }

    private String buildDebugHudText() {
        String state = frozen ? "frozen" : (paperStep ? "paper-step" : "qr-scan");
        String qrState = frozen ? "frozen" : (paperStep ? "ready" : "scan");
        StringBuilder out = new StringBuilder(520);
        out.append("DEBUG ").append(state).append('\n');
        out.append("init ").append(ocrEngine.getReadyTimeMs()).append("ms\n");
        out.append("text ocr engine ").append(currentEngineLabel()).append('\n');
        out.append("qrcode engine ").append(QrCodec.ENGINE_LABEL).append('\n');
        out.append("detector model ").append(debugModelLabel).append('\n');
        out.append("recognition model ").append(debugModelLabel).append('\n');
        out.append(String.format(Locale.US,
                "qr fps set %d actual %.1f\n", SCAN_FPS, debugQrFps));
        out.append("text detect one-shot max ").append(PAPER_DETECT_MAX_SIDE).append("px\n");
        out.append(String.format(
                Locale.US,
                "det %dms avg %.0f  boxes %d\n",
                debugDetectLastMs,
                debugDetectAvgMs,
                debugBoxCount));
        out.append(String.format(
                Locale.US,
                "qr %dms avg %.0f  rec %dms avg %.0f\n",
                debugQrDecodeLastMs,
                debugQrDecodeAvgMs,
                debugRecLastMs,
                debugRecAvgMs));
        String gpuText = debugMetrics.gpuPercent >= 0f
                ? String.format(Locale.US, "%.0f%%", debugMetrics.gpuPercent)
                : "n/a";
        out.append(String.format(
                Locale.US,
                "cpu app %.0f%% sys %.0f%%  gpu %s\n",
                debugMetrics.cpuPercent,
                debugMetrics.sysCpuPercent,
                gpuText));
        out.append(String.format(
                Locale.US,
                "mem rss %dMB  sys %d/%dMB  thr %d  qrState %s\n",
                debugMetrics.rssMb,
                debugMetrics.memUsedMb,
                debugMetrics.memTotalMb,
                debugMetrics.threads,
                qrState));
        out.append(ocrEngine.getBackendInfo());
        return out.toString();
    }

    private String buildDebugLogLine() {
        return String.format(
                Locale.US,
                "state=%s qrTargetFps=%d qrFps=%.1f detLastMs=%d detAvgMs=%.0f boxes=%d "
                        + "qrDecodeMs=%d recLastMs=%d recAvgMs=%.0f cpuPct=%.0f "
                        + "sysCpuPct=%.0f gpuPct=%.0f rssMb=%d memUsedMb=%d memTotalMb=%d "
                        + "threads=%d modelReadyMs=%d textEngine=%s qrEngine=%s "
                        + "detectorModel=%s recognitionModel=%s paperDetectMax=%d backend=[%s]",
                frozen ? "frozen" : (paperStep ? "paper-step" : "qr-scan"),
                SCAN_FPS,
                debugQrFps,
                debugDetectLastMs,
                debugDetectAvgMs,
                debugBoxCount,
                debugQrDecodeLastMs,
                debugRecLastMs,
                debugRecAvgMs,
                debugMetrics.cpuPercent,
                debugMetrics.sysCpuPercent,
                debugMetrics.gpuPercent,
                debugMetrics.rssMb,
                debugMetrics.memUsedMb,
                debugMetrics.memTotalMb,
                debugMetrics.threads,
                ocrEngine.getReadyTimeMs(),
                currentEngineLabel(),
                QrCodec.ENGINE_LABEL,
                debugModelLabel,
                debugModelLabel,
                PAPER_DETECT_MAX_SIDE,
                ocrEngine.getBackendInfo());
    }

    private void openImagePicker() {
        if (frozen || captureInFlight || imageLoading) {
            return;
        }
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                startActivityForResult(new Intent(MediaStore.ACTION_PICK_IMAGES), REQ_PICK_IMAGE);
                return;
            } catch (ActivityNotFoundException ignored) {
            }
        }
        Intent documents = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        documents.addCategory(Intent.CATEGORY_OPENABLE);
        documents.setType("image/*");
        try {
            startActivityForResult(documents, REQ_PICK_IMAGE);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(getApplicationContext(), R.string.image_open_failed, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_IMAGE && resultCode == RESULT_OK && data != null) {
            Uri uri = data.getData();
            if (uri != null) {
                decodePickedImage(uri);
            }
        }
    }

    private void decodePickedImage(Uri uri) {
        cancelQrFlash();
        cancelPendingOcrDisabledDialog();
        pauseLiveOcr();
        liveQr = null;
        paperStep = false;
        captureInFlight = false;
        boxesOverlay.setTouchable(false);
        boxesOverlay.clearHits();
        boxesOverlay.setVisibility(View.GONE);
        frozenPanel.setVisibility(View.GONE);
        scanActions.setVisibility(View.GONE);
        qrManualButton.setVisibility(View.GONE);
        setLoading(true);
        final Context appContext = getApplicationContext();

        try {
            imageExecutor.execute(() -> {
                Bitmap bitmap = null;
                QrData decoded = null;
                QrBounds bounds = null;
                try {
                    bitmap = ImageLoader.load(appContext, uri);
                    if (bitmap != null) {
                        QrCodec.DecodeResult decodedResult = QrCodec.decodeImageDetailed(bitmap);
                        if (decodedResult != null) {
                            decoded = decodedResult.data;
                            bounds = decodedResult.bounds;
                        }
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "picked image decode failed", t);
                    decoded = null;
                    bounds = null;
                }
                final Bitmap displayBitmap = bitmap;
                final QrData result = decoded;
                final QrBounds boundsFinal = bounds;
                runOnUiThread(() -> {
                    if (destroyed || isFinishing()) {
                        if (displayBitmap != null) {
                            displayBitmap.recycle();
                        }
                        return;
                    }
                    if (!resumed) {
                        if (pendingImage != null && pendingImage.bitmap != null) {
                            pendingImage.bitmap.recycle();
                        }
                        pendingImage = new PickedImage(displayBitmap, result, boundsFinal);
                        return;
                    }
                    onPickedImageDecoded(displayBitmap, result, boundsFinal);
                });
            });
        } catch (RejectedExecutionException e) {
            setLoading(false);
        }
    }

    private void onPickedImageDecoded(Bitmap bitmap, QrData qr, QrBounds bounds) {
        if (bitmap == null) {
            setLoading(false);
            Toast.makeText(
                    getApplicationContext(),
                    R.string.image_open_failed,
                    Toast.LENGTH_SHORT).show();
            boxesOverlay.clearHits();
            boxesOverlay.setVisibility(View.GONE);
            syncCamera();
            updateScanUi();
            updateFlashUi();
            if (!paperStep && !frozen) {
                startLiveOcr();
            }
            return;
        }
        if (qr == null) {
            setLoading(false);
            bitmap.recycle();
            boxesOverlay.setTouchable(false);
            boxesOverlay.clearHits();
            boxesOverlay.setVisibility(View.GONE);
            Toast.makeText(getApplicationContext(),
                    R.string.scan_no_qr_found, Toast.LENGTH_SHORT).show();
            syncCamera();
            updateScanUi();
            updateFlashUi();
            if (!paperStep && !frozen) {
                startLiveOcr();
            }
            return;
        }
        if (!PerfSettings.isOcrEnabled(this)) {
            setLoading(false);
            bitmap.recycle();
            boxesOverlay.setTouchable(false);
            boxesOverlay.clearHits();
            boxesOverlay.setVisibility(View.GONE);
            pauseLiveOcr();
            updateScanUi();
            showNameDialog(qr, "");
            return;
        }
        enterFrozenSelection(bitmap, qr, bounds, true, false);
    }

    private void enterFrozenSelection(Bitmap image, QrData data, QrBounds bounds,
                                      boolean qrChecked, boolean fromCameraCapture) {
        if (destroyed || isFinishing() || image == null || data == null) {
            if (image != null) {
                image.recycle();
            }
            return;
        }
        cancelQrFlash();
        cancelPendingOcrDisabledDialog();
        pauseLiveOcr();
        liveQr = null;
        paperStep = false;
        captureInFlight = false;
        setLoading(false);
        final int token = ++freezeGeneration;
        frozen = true;
        if (frozenBitmap != null) {
            frozenView.setImageBitmap(null);
            bitmapReclaimer.recycleWhenIdle(frozenBitmap);
        }
        frozenBitmap = image;
        frozenQr = data;
        frozenHasBoxes = false;
        frozenFromCamera = fromCameraCapture;
        frozenRawHits = Collections.emptyList();
        frozenImageWidth = image.getWidth();
        frozenImageHeight = image.getHeight();
        scanActions.setVisibility(View.GONE);
        qrManualButton.setText(R.string.scan_qr_found_manual);
        qrManualButton.setVisibility(View.VISIBLE);
        retryCaptureButton.setText(frozenFromCamera
                ? R.string.scan_retry : R.string.scan_choose_another);
        retryCaptureButton.setVisibility(View.VISIBLE);
        frozenActions.setVisibility(View.VISIBLE);
        torchOn = false;
        camera.stop();
        previewView.setVisibility(View.INVISIBLE);
        updatePermissionUi();
        frozenView.setScaleType(frozenFromCamera
                ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
        frozenView.setImageBitmap(image);
        frozenView.setVisibility(View.VISIBLE);
        photoButton.setVisibility(View.GONE);
        boxesOverlay.setCropToFill(frozenFromCamera);
        boxesOverlay.setTouchable(true);
        boxesOverlay.clearHits();
        boxesOverlay.setHits(Collections.<TextHit>emptyList(), image.getWidth(), image.getHeight());
        boxesOverlay.setVisibility(View.VISIBLE);
        frozenPanel.setVisibility(View.VISIBLE);
        frozenStatus.setText(R.string.scan_detecting);
        final int imageWidth = image.getWidth();
        final int imageHeight = image.getHeight();

        bitmapReclaimer.acquire();
        try {
            imageExecutor.execute(() -> {
                QrBounds effectiveBounds = bounds;
                List<TextHit> hits = Collections.emptyList();
                final long detectStart = SystemClock.elapsedRealtime();
                try {
                    if (effectiveBounds == null && !qrChecked) {
                        QrCodec.DecodeResult decoded = QrCodec.decodeImageDetailed(image);
                        if (decoded != null) {
                            effectiveBounds = decoded.bounds;
                        }
                    }
                    hits = ocrEngine.detectBoxes(image, effectiveBounds, PAPER_DETECT_MAX_SIDE);
                } catch (Throwable t) {
                    Log.w(TAG, "frozen OCR detect failed", t);
                    hits = Collections.emptyList();
                } finally {
                    bitmapReclaimer.release();
                }
                final long detectMs = SystemClock.elapsedRealtime() - detectStart;
                final List<TextHit> resultHits = hits;
                runOnUiThread(() -> {
                    if (destroyed || isFinishing() || !frozen || token != freezeGeneration
                            || frozenBitmap != image) {
                        return;
                    }
                    frozenRawHits = resultHits;
                    debugDetectLastMs = detectMs;
                    debugDetectAvgMs = debugDetectAvgMs <= 0f
                            ? detectMs
                            : debugDetectAvgMs * 0.8f + detectMs * 0.2f;
                    debugBoxCount = resultHits.size();
                    recomputeFrozenHits();
                    if (!frozenHasBoxes && resumed) {
                        showNameDialog(data, "");
                    }
                });
            });
        } catch (RejectedExecutionException e) {
            bitmapReclaimer.release();
            frozenRawHits = Collections.emptyList();
            frozenHasBoxes = false;
            frozenStatus.setText(frozenIdleStatus());
            if (resumed) {
                showNameDialog(data, "");
            }
        }
    }

    private void recomputeFrozenHits() {
        if (!frozen) {
            return;
        }
        List<TextHit> visibleHits = filterVisibleHits(
                frozenRawHits, frozenImageWidth, frozenImageHeight, frozenFromCamera);
        frozenHasBoxes = !visibleHits.isEmpty();
        boxesOverlay.setHits(visibleHits, frozenImageWidth, frozenImageHeight);
        if (!selectionInFlight) {
            frozenStatus.setText(frozenIdleStatus());
        }
    }

    private List<TextHit> filterVisibleHits(List<TextHit> hits, int imageWidth,
                                            int imageHeight, boolean cropToFill) {
        if (!cropToFill || hits.isEmpty() || imageWidth <= 0 || imageHeight <= 0) {
            return hits;
        }
        float viewWidth = boxesOverlay.getWidth();
        float viewHeight = boxesOverlay.getHeight();
        if (viewWidth <= 0f || viewHeight <= 0f) {
            return hits;
        }
        float imageAspect = imageWidth / (float) imageHeight;
        float viewAspect = viewWidth / viewHeight;
        float left = 0f;
        float top = 0f;
        float right = 1f;
        float bottom = 1f;
        if (imageAspect > viewAspect) {
            float visible = viewAspect / imageAspect;
            left = (1f - visible) / 2f;
            right = (1f + visible) / 2f;
        } else if (imageAspect < viewAspect) {
            float visible = imageAspect / viewAspect;
            top = (1f - visible) / 2f;
            bottom = (1f + visible) / 2f;
        }
        List<TextHit> visibleHits = new ArrayList<>();
        for (TextHit hit : hits) {
            float centerX = (hit.left + hit.right) * 0.5f;
            float centerY = (hit.top + hit.bottom) * 0.5f;
            if (centerX >= left && centerX <= right
                    && centerY >= top && centerY <= bottom) {
                visibleHits.add(hit);
            }
        }
        return visibleHits;
    }

    private void onRetryCapture() {
        if (!frozen || !frozenFromCamera || frozenQr == null
                || destroyed || isFinishing()) {
            return;
        }
        QrData qr = frozenQr;
        selectionToken++;
        selectionInFlight = false;
        freezeGeneration++;
        frozen = false;
        frozenFromCamera = false;
        frozenHasBoxes = false;
        frozenQr = null;
        frozenRawHits = Collections.emptyList();
        frozenImageWidth = 0;
        frozenImageHeight = 0;
        paperStep = true;
        liveQr = qr;
        captureInFlight = false;
        cancelQrFlash();
        cancelPendingOcrDisabledDialog();
        setLoading(false);
        boxesOverlay.setSelected(null);
        boxesOverlay.setCropToFill(true);
        boxesOverlay.setTouchable(false);
        boxesOverlay.clearHits();
        boxesOverlay.setVisibility(View.GONE);
        frozenView.setImageBitmap(null);
        frozenView.setVisibility(View.GONE);
        Bitmap oldBitmap = frozenBitmap;
        frozenBitmap = null;
        if (oldBitmap != null) {
            bitmapReclaimer.recycleWhenIdle(oldBitmap);
        }
        frozenActions.setVisibility(View.GONE);
        scanActions.setVisibility(View.VISIBLE);
        previewView.setVisibility(View.VISIBLE);
        photoButton.setVisibility(View.VISIBLE);
        photoButton.setEnabled(true);
        photoButton.setAlpha(1f);
        torchOn = false;
        updateScanUi();
        syncCamera();
        updateFlashUi();
    }

    private void leaveFrozenToScan(boolean startScan) {
        selectionToken++;
        selectionInFlight = false;
        freezeGeneration++;
        frozen = false;
        frozenFromCamera = false;
        frozenHasBoxes = false;
        frozenQr = null;
        frozenRawHits = Collections.emptyList();
        frozenImageWidth = 0;
        frozenImageHeight = 0;
        cancelQrFlash();
        cancelPendingOcrDisabledDialog();
        setLoading(false);
        boxesOverlay.setSelected(null);
        boxesOverlay.setCropToFill(true);
        boxesOverlay.setTouchable(false);
        boxesOverlay.clearHits();
        boxesOverlay.setVisibility(View.GONE);
        frozenView.setImageBitmap(null);
        frozenView.setVisibility(View.GONE);
        Bitmap oldBitmap = frozenBitmap;
        frozenBitmap = null;
        if (oldBitmap != null) {
            bitmapReclaimer.recycleWhenIdle(oldBitmap);
        }
        frozenActions.setVisibility(View.GONE);
        scanActions.setVisibility(View.GONE);
        previewView.setVisibility(View.VISIBLE);
        photoButton.setVisibility(View.VISIBLE);
        photoButton.setEnabled(true);
        photoButton.setAlpha(1f);
        torchOn = false;
        updatePermissionUi();
        updateScanUi();
        if (startScan) {
            syncCamera();
            updateFlashUi();
            startLiveOcr();
        } else {
            updateFlashUi();
        }
    }

    private void onChooseAnotherImage() {
        if (!frozen || frozenFromCamera || destroyed || isFinishing()) {
            return;
        }
        leaveFrozenToScan(false);
        openImagePicker();
    }

    private boolean handleBackStep() {
        if (destroyed || isFinishing()
                || (nameDialog != null && nameDialog.isShowing())) {
            return false;
        }
        if (frozen) {
            if (frozenFromCamera && frozenQr != null) {
                onRetryCapture();
            } else {
                leaveFrozenToScan(true);
            }
            return true;
        }
        if (paperStep) {
            if (!captureInFlight) {
                onRetryQr();
            }
            return true;
        }
        return false;
    }

    @android.annotation.SuppressLint("GestureBackNavigation")
    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        if (handleBackStep()) {
            return;
        }
        super.onBackPressed();
    }

    private int frozenIdleStatus() {
        return frozenHasBoxes
                ? R.string.scan_pick_box_hint : R.string.scan_no_text_boxes;
    }

    private void onBoxSelected(TextHit hit) {
        if (destroyed || isFinishing() || hit == null || !frozen) {
            return;
        }
        if (frozenBitmap == null || selectionInFlight) {
            return;
        }
        final Bitmap source = frozenBitmap;
        final QrData qr = frozenQr;
        if (qr == null) {
            return;
        }
        final int token = ++selectionToken;
        selectionInFlight = true;
        boxesOverlay.setSelected(hit);
        frozenStatus.setText(R.string.scan_recognizing);
        bitmapReclaimer.acquire();
        try {
            imageExecutor.execute(() -> {
                String text;
                final long recStart = SystemClock.elapsedRealtime();
                try {
                    text = ocrEngine.recognizeBox(source, hit);
                } catch (Throwable t) {
                    text = "";
                } finally {
                    bitmapReclaimer.release();
                }
                final long recMs = SystemClock.elapsedRealtime() - recStart;
                final String recognized = text;
                runOnUiThread(() -> {
                    if (destroyed || isFinishing() || !frozen || token != selectionToken) {
                        return;
                    }
                    selectionInFlight = false;
                    boxesOverlay.setSelected(null);
                    recordRecognition(recMs);
                    frozenStatus.setText(frozenIdleStatus());
                    showNameDialog(qr, recognized);
                });
            });
        } catch (RejectedExecutionException e) {
            bitmapReclaimer.release();
            selectionInFlight = false;
            boxesOverlay.setSelected(null);
            frozenStatus.setText(frozenIdleStatus());
        }
    }

    private void setLoading(boolean loading) {
        imageLoading = loading;
        if (photoButton != null) {
            photoButton.setEnabled(!loading);
            photoButton.setAlpha(loading ? 0.5f : 1f);
        }
        updateFlashUi();
        loadingView.removeCallbacks(showLoading);
        if (loading) {
            if (loadingView.getVisibility() == View.VISIBLE) {
                return;
            }
            loadingView.setVisibility(View.GONE);
            loadingView.postDelayed(showLoading, LOADING_DELAY_MS);
        } else {
            loadingView.setVisibility(View.GONE);
        }
    }

    private String currentDialogInputText() {
        if (nameDialog != null) {
            EditText input = nameDialog.findViewById(R.id.input);
            if (input != null) {
                return input.getText().toString();
            }
        }
        return activeDialogSuggested == null ? "" : activeDialogSuggested;
    }

    private void showNameDialog(QrData data, String suggested) {
        if (destroyed || isFinishing() || !resumed
                || (nameDialog != null && nameDialog.isShowing())) {
            return;
        }
        pauseLiveOcr();

        QrMatrix matrix;
        try {
            matrix = QrCodec.buildMatrix(data);
        } catch (RuntimeException e) {
            if (!frozen) {
                syncCamera();
                updateScanUi();
                if (!paperStep) {
                    startLiveOcr();
                }
            }
            return;
        }

        String suggestedName = suggested == null ? "" : suggested;
        resultSaved = false;
        activeDialogQr = data;
        activeDialogSuggested = suggestedName;

        Dialog dialog = Dialogs.showName(
                this,
                R.string.dialog_name_title,
                matrix,
                suggestedName,
                name -> saveAndFinish(name, data));
        nameDialog = dialog;
        dialog.setOnDismissListener(dismissed -> {
            if (nameDialog == dismissed) {
                nameDialog = null;
                activeDialogQr = null;
                activeDialogSuggested = null;
            }
            if (!resultSaved && !destroyed && !isFinishing()) {
                if (!frozen) {
                    syncCamera();
                    updateScanUi();
                    if (!paperStep) {
                        startLiveOcr();
                    }
                }
            }
        });
    }

    private boolean saveAndFinish(String name, QrData data) {
        try {
            QrStore.get(this).insert(name, data);
        } catch (RuntimeException e) {
            resultSaved = false;
            Toast.makeText(getApplicationContext(), R.string.save_failed, Toast.LENGTH_SHORT).show();
            return false;
        }
        resultSaved = true;
        finish();
        return true;
    }

    @Override
    public void onTorchSupported(boolean supported) {
        if (!supported) {
            torchOn = false;
        }
        updateFlashUi();
    }

    @Override
    public void onCameraError(int messageRes) {
        if (destroyed || isFinishing()) {
            return;
        }
        pauseLiveOcr();
        releaseFallbackQrFrame();
        torchOn = false;
        updateFlashUi();
        Toast.makeText(getApplicationContext(), messageRes, Toast.LENGTH_SHORT).show();
    }
}
