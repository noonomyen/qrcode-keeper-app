package com.noonomyen.qrcodekeeper.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Color;
import android.graphics.Insets;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

import com.noonomyen.qrcodekeeper.R;

@SuppressLint("InlinedApi")
public final class SystemUi {

    private static final int LIGHT_BARS =
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;

    private SystemUi() {
    }

    public static void applyAppWindow(Activity activity, View root) {
        Window window = activity.getWindow();

        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
            window.setNavigationBarContrastEnforced(false);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
            root.requestApplyInsets();
        } else {
            int background = activity.getColor(R.color.bg);
            window.setStatusBarColor(background);
            window.setNavigationBarColor(background);
        }
        refreshAppBars(activity);
    }

    public static void refreshAppBars(Activity activity) {
        Window window = activity.getWindow();
        boolean light = !isNight(activity);

        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                controller.setSystemBarsAppearance(light ? LIGHT_BARS : 0, LIGHT_BARS);
            }
            return;
        }

        int flags = 0;
        if (light) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 27) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            } else {
                window.setNavigationBarColor(Color.BLACK);
            }
        }
        window.getDecorView().setSystemUiVisibility(flags);
    }

    public static void applyCameraWindow(Activity activity, View root, View topBar,
                                         View bottomPanel, View debugHud) {
        Window window = activity.getWindow();

        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
            window.setNavigationBarContrastEnforced(false);
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                controller.setSystemBarsAppearance(0, LIGHT_BARS);
            }
            final int topLeft = topBar.getPaddingLeft();
            final int topTop = topBar.getPaddingTop();
            final int topRight = topBar.getPaddingRight();
            final int topBottom = topBar.getPaddingBottom();
            final int panelLeft = bottomPanel.getPaddingLeft();
            final int panelTop = bottomPanel.getPaddingTop();
            final int panelRight = bottomPanel.getPaddingRight();
            final int panelBottom = bottomPanel.getPaddingBottom();
            final ViewGroup.MarginLayoutParams debugParams = debugHud == null
                    ? null : (ViewGroup.MarginLayoutParams) debugHud.getLayoutParams();
            final int debugTop = debugParams == null ? 0 : debugParams.topMargin;
            final int debugStart = debugParams == null ? 0 : debugParams.getMarginStart();
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                topBar.setPadding(
                        topLeft + bars.left, topTop + bars.top,
                        topRight + bars.right, topBottom);
                bottomPanel.setPadding(
                        panelLeft + bars.left, panelTop,
                        panelRight + bars.right, panelBottom + bars.bottom);
                if (debugParams != null) {
                    int debugInset = debugHud.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL
                            ? bars.right : bars.left;
                    debugParams.topMargin = debugTop + bars.top;
                    debugParams.setMarginStart(debugStart + debugInset);
                    debugHud.setLayoutParams(debugParams);
                }
                return insets;
            });
            root.requestApplyInsets();
        } else {
            int background = activity.getColor(R.color.camera_bg);
            window.setStatusBarColor(background);
            window.setNavigationBarColor(background);
            window.getDecorView().setSystemUiVisibility(0);
        }
    }

    public static void enterImmersive(Activity activity) {
        Window window = activity.getWindow();
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            window.setNavigationBarContrastEnforced(false);
        }

        if (Build.VERSION.SDK_INT >= 28) {
            int cutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            if (Build.VERSION.SDK_INT >= 30) {
                cutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            }
            WindowManager.LayoutParams params = window.getAttributes();
            if (params.layoutInDisplayCutoutMode != cutoutMode) {
                params.layoutInDisplayCutoutMode = cutoutMode;
                window.setAttributes(params);
            }
        }

        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                controller.setSystemBarsAppearance(LIGHT_BARS, LIGHT_BARS);
                controller.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(WindowInsets.Type.systemBars());
            }
        } else {
            int lightFlags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 27) {
                lightFlags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            window.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | lightFlags);
        }
    }

    private static boolean isNight(Activity activity) {
        int mode = activity.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        return mode == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }
}
