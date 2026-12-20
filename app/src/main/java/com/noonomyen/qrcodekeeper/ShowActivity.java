package com.noonomyen.qrcodekeeper;

import android.app.Activity;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.DisplayCutout;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.TextView;

import com.noonomyen.qrcodekeeper.data.QrEntry;
import com.noonomyen.qrcodekeeper.data.QrStore;
import com.noonomyen.qrcodekeeper.qr.QrCodec;
import com.noonomyen.qrcodekeeper.qr.QrMatrix;
import com.noonomyen.qrcodekeeper.qr.QrView;
import com.noonomyen.qrcodekeeper.ui.Dates;
import com.noonomyen.qrcodekeeper.ui.SystemUi;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

public final class ShowActivity extends Activity {

    public static final String EXTRA_ID = "qr_id";
    private static final long CONTROLS_TIMEOUT_MS = 3000;

    private View controls;
    private float originalBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
    private boolean brightnessBoosted;
    private final Runnable hideControls = this::hideControls;
    private ExecutorService ioExecutor;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.activity_show);
        SystemUi.enterImmersive(this);
        final long id = getIntent().getLongExtra(EXTRA_ID, -1L);
        ioExecutor = Executors.newSingleThreadExecutor();
        try {
            ioExecutor.execute(() -> {
                QrEntry entry = null;
                try {
                    entry = QrStore.get(this).get(id);
                } catch (RuntimeException ignored) {
                }
                QrMatrix matrix = null;
                if (entry != null) {
                    try {
                        matrix = QrCodec.buildMatrix(entry.qr);
                    } catch (RuntimeException ignored) {
                    }
                }
                final QrEntry loadedEntry = entry;
                final QrMatrix loadedMatrix = matrix;
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    if (loadedEntry == null || loadedMatrix == null) {
                        finish();
                        return;
                    }
                    bindEntry(loadedEntry, loadedMatrix);
                });
            });
        } catch (RejectedExecutionException e) {
            finish();
        }
    }

    private void bindEntry(QrEntry entry, QrMatrix matrix) {
        QrView qrView = findViewById(R.id.qr);
        qrView.setMatrix(matrix);
        applyQrMargins(qrView);
        ((TextView) findViewById(R.id.name)).setText(entry.name);
        ((TextView) findViewById(R.id.date)).setText(Dates.format(entry.createdAt));
        controls = findViewById(R.id.controls);
        View root = findViewById(R.id.root);

        findViewById(R.id.close).setOnClickListener(view -> finish());
        root.setOnClickListener(view -> toggleControls());
        applyControlsInsets(root);
        hideControls();
    }

    private void applyQrMargins(View qrView) {
        ViewGroup.MarginLayoutParams params =
                (ViewGroup.MarginLayoutParams) qrView.getLayoutParams();
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        boolean landscape = getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
        int side = Math.round(10 * metrics.density);
        int vertical = Math.round((landscape ? 24 : 100) * metrics.density);
        int bottom = Math.round(24 * metrics.density);
        params.setMargins(side, vertical, side, bottom);
        qrView.setLayoutParams(params);
    }

    private void applyControlsInsets(View root) {
        if (Build.VERSION.SDK_INT < 28) {
            return;
        }
        final int baseLeft = controls.getPaddingLeft();
        final int baseTop = controls.getPaddingTop();
        final int baseRight = controls.getPaddingRight();
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            int safeTop = 0;
            int safeLeft = 0;
            int safeRight = 0;
            if (Build.VERSION.SDK_INT >= 30) {
                Insets safe = insets.getInsetsIgnoringVisibility(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                safeTop = safe.top;
                safeLeft = safe.left;
                safeRight = safe.right;
            } else {
                DisplayCutout cutout = insets.getDisplayCutout();
                if (cutout != null) {
                    safeTop = cutout.getSafeInsetTop();
                    safeLeft = cutout.getSafeInsetLeft();
                    safeRight = cutout.getSafeInsetRight();
                }
            }
            controls.setPadding(
                    baseLeft + safeLeft, baseTop + safeTop, baseRight + safeRight, controls.getPaddingBottom());
            return insets;
        });
        root.requestApplyInsets();
    }

    @Override
    protected void onResume() {
        super.onResume();
        SystemUi.enterImmersive(this);
        boostBrightness();
        if (controls != null) {
            hideControls();
        }
    }

    @Override
    protected void onPause() {
        restoreBrightness();
        if (controls != null) {
            controls.removeCallbacks(hideControls);
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        restoreBrightness();
        if (ioExecutor != null) {
            ioExecutor.shutdownNow();
        }
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            SystemUi.enterImmersive(this);
        }
    }

    private void boostBrightness() {
        if (brightnessBoosted) {
            return;
        }
        WindowManager.LayoutParams params = getWindow().getAttributes();
        originalBrightness = params.screenBrightness;
        params.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL;
        getWindow().setAttributes(params);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        brightnessBoosted = true;
    }

    private void restoreBrightness() {
        if (!brightnessBoosted) {
            return;
        }
        WindowManager.LayoutParams params = getWindow().getAttributes();
        params.screenBrightness = originalBrightness;
        getWindow().setAttributes(params);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        brightnessBoosted = false;
    }

    private void showControls() {
        if (controls == null) {
            return;
        }
        controls.setVisibility(View.VISIBLE);
        controls.removeCallbacks(hideControls);
        controls.postDelayed(hideControls, CONTROLS_TIMEOUT_MS);
    }

    private void hideControls() {
        if (controls == null) {
            return;
        }
        controls.removeCallbacks(hideControls);
        controls.setVisibility(View.INVISIBLE);
    }

    private void toggleControls() {
        if (controls.getVisibility() == View.VISIBLE) {
            hideControls();
        } else {
            showControls();
        }
    }
}
