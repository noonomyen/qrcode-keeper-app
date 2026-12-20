package com.noonomyen.qrcodekeeper.ui;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.PersistableBundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.noonomyen.qrcodekeeper.R;
import com.noonomyen.qrcodekeeper.data.QrEntry;
import com.noonomyen.qrcodekeeper.qr.QrMatrix;
import com.noonomyen.qrcodekeeper.qr.QrMeta;
import com.noonomyen.qrcodekeeper.qr.QrRenderer;

import java.util.Locale;

public final class Dialogs {

    private static final int INSPECT_PAYLOAD_LIMIT = 300;

    public interface NameCallback {

        boolean onName(String name);
    }

    public interface ColorCallback {

        boolean onColor(int color);
    }

    public interface OptionCallback {
        void onOption(int index);
    }

    private Dialogs() {
    }

    @SuppressLint("InflateParams")
    public static Dialog showName(Activity activity,
                                  int titleRes,
                                  QrMatrix preview,
                                  String initial,
                                  NameCallback callback) {
        Dialog dialog = new Dialog(activity, Build.VERSION.SDK_INT >= 30
                ? R.style.Theme_QrKeep_Dialog_Fullscreen
                : R.style.Theme_QrKeep_Dialog);
        ScrollView card = (ScrollView) LayoutInflater.from(activity).inflate(R.layout.dialog_name, null);

        ImageView previewView = card.findViewById(R.id.preview);
        previewView.setClipToOutline(true);
        TextView title = card.findViewById(R.id.title);
        EditText input = card.findViewById(R.id.input);
        TextView cancel = card.findViewById(R.id.cancel);
        TextView save = card.findViewById(R.id.save);

        if (preview != null) {
            int px = Math.round(124 * activity.getResources().getDisplayMetrics().density);
            final android.graphics.Bitmap previewBitmap = QrRenderer.toBitmap(preview, px);
            previewView.setImageBitmap(previewBitmap);
            previewView.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View v) {
                }

                @Override
                public void onViewDetachedFromWindow(View v) {
                    v.removeOnAttachStateChangeListener(this);
                    previewView.setImageBitmap(null);
                    if (previewBitmap != null && !previewBitmap.isRecycled()) {
                        previewBitmap.recycle();
                    }
                }
            });
        } else {
            previewView.setVisibility(View.GONE);
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) title.getLayoutParams();
            params.topMargin = 0;
            title.setLayoutParams(params);
        }

        title.setText(titleRes);
        input.setText(initial);
        input.setSelection(input.getText().length());

        Runnable confirm = () -> {
            String entered = input.getText().toString().trim();
            String name;
            if (entered.isEmpty()) {
                boolean keepInitial = preview == null && initial != null
                        && !initial.trim().isEmpty();
                name = keepInitial ? initial.trim() : activity.getString(R.string.default_qr_name);
            } else {
                name = entered;
            }
            if (callback.onName(name)) {
                dialog.dismiss();
            }
        };

        save.setOnClickListener(view -> confirm.run());
        cancel.setOnClickListener(view -> dialog.dismiss());
        input.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                confirm.run();
                return true;
            }
            return false;
        });

        dialog.setCanceledOnTouchOutside(false);
        if (Build.VERSION.SDK_INT >= 30) {
            showFullscreenDialog(activity, dialog, card, false);
        } else {
            showFloatingNameDialog(activity, dialog, card);
        }
        return dialog;
    }

    @SuppressLint("InflateParams")
    public static Dialog showOptions(Activity activity, CharSequence title, String[] labels,
                                     int selectedIndex, OptionCallback callback) {
        Dialog dialog = new Dialog(activity, Build.VERSION.SDK_INT >= 30
                ? R.style.Theme_QrKeep_Dialog_Fullscreen
                : R.style.Theme_QrKeep_Dialog);
        ScrollView card = (ScrollView) LayoutInflater.from(activity).inflate(R.layout.dialog_options, null);
        TextView titleView = card.findViewById(R.id.title);
        titleView.setText(title);
        LinearLayout options = card.findViewById(R.id.options);
        TextView cancel = card.findViewById(R.id.cancel);
        float density = activity.getResources().getDisplayMetrics().density;
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            boolean selected = i == selectedIndex;
            TextView option = new TextView(activity);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            int margin = Math.round(3 * density);
            params.setMargins(0, margin, 0, margin);
            option.setLayoutParams(params);
            option.setGravity(Gravity.CENTER);
            option.setMinHeight(Math.round(48 * density));
            option.setPadding(Math.round(16 * density), Math.round(8 * density),
                    Math.round(16 * density), Math.round(8 * density));
            option.setText(labels[i]);
            option.setTextSize(15);
            option.setClickable(true);
            option.setFocusable(true);
            GradientDrawable background = new GradientDrawable();
            background.setShape(GradientDrawable.RECTANGLE);
            background.setCornerRadius(24 * density);
            if (selected) {
                background.setColor(activity.getColor(R.color.accent));
                background.setStroke(Math.max(1, Math.round(density)),
                        activity.getColor(R.color.accent));
                option.setTextColor(activity.getColor(R.color.on_accent));
            } else {
                background.setColor(activity.getColor(R.color.input_bg));
                background.setStroke(Math.max(1, Math.round(density)),
                        activity.getColor(R.color.input_stroke));
                option.setTextColor(activity.getColor(R.color.text_primary));
            }
            option.setBackground(background);
            option.setOnClickListener(view -> {
                dialog.dismiss();
                callback.onOption(index);
            });
            options.addView(option);
        }
        cancel.setOnClickListener(view -> dialog.dismiss());
        dialog.setCanceledOnTouchOutside(false);
        if (Build.VERSION.SDK_INT >= 30) {
            showFullscreenDialog(activity, dialog, card, false);
        } else {
            showFloatingNameDialog(activity, dialog, card);
        }
        return dialog;
    }

    @SuppressLint("InflateParams")
    public static Dialog showCustomColor(Activity activity, CharSequence title, int initialColor,
                                         ColorCallback callback) {
        Dialog dialog = new Dialog(activity, Build.VERSION.SDK_INT >= 30
                ? R.style.Theme_QrKeep_Dialog_Fullscreen
                : R.style.Theme_QrKeep_Dialog);
        ScrollView card = (ScrollView) LayoutInflater.from(activity).inflate(R.layout.dialog_color, null);
        TextView titleView = card.findViewById(R.id.title);
        titleView.setText(title);
        View preview = card.findViewById(R.id.color_preview);
        ColorWheelView wheel = card.findViewById(R.id.color_wheel);
        EditText hexInput = card.findViewById(R.id.hex_input);
        TextView error = card.findViewById(R.id.error);
        TextView cancel = card.findViewById(R.id.cancel);
        TextView save = card.findViewById(R.id.save);

        final int[] selected = {initialColor | 0xFF000000};
        final boolean[] syncing = {false};
        final float density = activity.getResources().getDisplayMetrics().density;
        GradientDrawable previewBackground = new GradientDrawable();
        previewBackground.setShape(GradientDrawable.OVAL);
        previewBackground.setStroke(
                Math.max(1, Math.round(density)), activity.getColor(R.color.card_stroke));
        preview.setBackground(previewBackground);
        Runnable refreshPreview = () -> previewBackground.setColor(selected[0]);
        Runnable refreshSaveState = () -> {
            boolean valid = parseHexColor(hexInput.getText().toString()) != null;
            save.setEnabled(valid);
            save.setAlpha(valid ? 1f : 0.35f);
        };

        wheel.setColor(selected[0]);
        hexInput.setText(formatHex(selected[0]));
        hexInput.setSelection(hexInput.getText().length());
        refreshPreview.run();
        refreshSaveState.run();

        wheel.setListener(color -> {
            if (syncing[0]) {
                return;
            }
            syncing[0] = true;
            selected[0] = color | 0xFF000000;
            String hex = formatHex(selected[0]);
            hexInput.setText(hex);
            hexInput.setSelection(hex.length());
            error.setVisibility(View.GONE);
            syncing[0] = false;
            refreshPreview.run();
            refreshSaveState.run();
        });

        hexInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (syncing[0]) {
                    return;
                }
                String raw = s.toString();
                String cleaned = normalizeHexInput(raw);
                if (!cleaned.equals(raw)) {
                    syncing[0] = true;
                    s.replace(0, s.length(), cleaned);
                    syncing[0] = false;
                }
                Integer parsed = parseHexColor(cleaned);
                if (parsed == null) {
                    error.setVisibility(View.VISIBLE);
                    refreshSaveState.run();
                    return;
                }
                syncing[0] = true;
                selected[0] = parsed | 0xFF000000;
                wheel.setColor(selected[0]);
                error.setVisibility(View.GONE);
                syncing[0] = false;
                refreshPreview.run();
                refreshSaveState.run();
            }
        });
        hexInput.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                if (save.isEnabled()) {
                    save.performClick();
                }
                return true;
            }
            return false;
        });

        save.setOnClickListener(view -> {
            Integer parsed = parseHexColor(hexInput.getText().toString());
            if (parsed == null) {
                error.setVisibility(View.VISIBLE);
                refreshSaveState.run();
                hexInput.requestFocus();
                return;
            }
            selected[0] = parsed | 0xFF000000;
            refreshPreview.run();
            if (callback.onColor(selected[0])) {
                dialog.dismiss();
            }
        });
        cancel.setOnClickListener(view -> dialog.dismiss());
        dialog.setCanceledOnTouchOutside(false);
        if (Build.VERSION.SDK_INT >= 30) {
            showFullscreenDialog(activity, dialog, card, false);
        } else {
            showFloatingNameDialog(activity, dialog, card);
        }
        return dialog;
    }

    private static String formatHex(int color) {
        return String.format(Locale.US, "%06X", color & 0xFFFFFF);
    }

    private static String normalizeHexInput(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length() && out.length() < 6; i++) {
            char c = raw.charAt(i);
            if (Character.digit(c, 16) >= 0) {
                out.append(Character.toUpperCase(c));
            }
        }
        return out.toString();
    }

    private static Integer parseHexColor(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.length() != 6) {
            return null;
        }
        for (int i = 0; i < value.length(); i++) {
            if (Character.digit(value.charAt(i), 16) < 0) {
                return null;
            }
        }
        return Integer.parseInt(value, 16);
    }

    @SuppressLint("InflateParams")
    public static Dialog showLoading(Activity activity, CharSequence message) {
        Dialog dialog = new Dialog(activity, R.style.Theme_QrKeep_Dialog);
        View content = LayoutInflater.from(activity).inflate(R.layout.dialog_loading, null);
        TextView label = content.findViewById(R.id.message);
        label.setText(message);
        dialog.setContentView(content);
        dialog.setCancelable(false);
        dialog.setCanceledOnTouchOutside(false);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
        return dialog;
    }

    // API 30+ uses a full-screen dialog so IME insets move the card without resizing the window.
    @TargetApi(Build.VERSION_CODES.R)
    private static void showFullscreenDialog(Activity activity, Dialog dialog,
                                             View card, boolean cancelOnOutside) {
        FrameLayout container = new FrameLayout(activity);
        container.setBackgroundColor(Color.TRANSPARENT);
        container.setClickable(true);
        container.setFocusable(true);
        container.setFocusableInTouchMode(true);
        container.setOnClickListener(view -> {
            if (cancelOnOutside) {
                dialog.cancel();
            }
        });
        dialog.setContentView(container);

        float density = activity.getResources().getDisplayMetrics().density;
        int sideMargin = Math.round(20 * density);
        int maxCardWidth = Math.round(420 * density);
        container.setPadding(sideMargin, 0, sideMargin, 0);
        container.addView(card, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        Runnable updateCardWidth = () -> {
            int available = container.getWidth() - container.getPaddingLeft()
                    - container.getPaddingRight();
            int desired = Math.min(maxCardWidth, Math.max(0, available));
            if (desired <= 0) {
                return;
            }
            ViewGroup.LayoutParams params = card.getLayoutParams();
            if (params.width != desired) {
                params.width = desired;
                card.setLayoutParams(params);
            }
        };
        container.addOnLayoutChangeListener(
                (view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom)
                        -> updateCardWidth.run());

        DialogInsetsController insetController =
                new DialogInsetsController(container, sideMargin, updateCardWidth);
        container.setOnApplyWindowInsetsListener((view, insets) -> {
            insetController.apply(insets);
            return insets;
        });
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
            window.setNavigationBarContrastEnforced(false);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.42f);
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            window.setDecorFitsSystemWindows(false);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);

            boolean dark = (activity.getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                    == android.content.res.Configuration.UI_MODE_NIGHT_YES;
            boolean darkBackground = dark
                    || activity instanceof com.noonomyen.qrcodekeeper.ScannerActivity;
            int lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                controller.setSystemBarsAppearance(darkBackground ? 0 : lightBars, lightBars);
            }
            WindowManager.LayoutParams params = window.getAttributes();
            params.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            window.setAttributes(params);
        }

        dialog.show();
        container.requestApplyInsets();
        container.requestFocus();
    }

    @TargetApi(Build.VERSION_CODES.R)
    private static final class DialogInsetsController {
        private final View container;
        private final int sideMargin;
        private final Runnable onPaddingChanged;

        DialogInsetsController(View container, int sideMargin, Runnable onPaddingChanged) {
            this.container = container;
            this.sideMargin = sideMargin;
            this.onPaddingChanged = onPaddingChanged;
        }

        void apply(WindowInsets insets) {
            Insets safeBars = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            int imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom;
            container.setPadding(
                    sideMargin + safeBars.left,
                    safeBars.top,
                    sideMargin + safeBars.right,
                    Math.max(safeBars.bottom, imeBottom));
            onPaddingChanged.run();
        }
    }

    public static void refreshWidth(Activity activity, Dialog dialog) {
        if (dialog == null) {
            return;
        }
        Window window = dialog.getWindow();
        if (window == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= 30) {
            ScrollView card = dialog.findViewById(R.id.scroll);
            if (card != null && card.getParent() instanceof View) {
                ((View) card.getParent()).requestLayout();
            }
        } else {
            window.setLayout(dialogWidth(activity), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private static void showFloatingNameDialog(Activity activity, Dialog dialog, ScrollView card) {
        dialog.setContentView(card);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(dialogWidth(activity), ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        }
        dialog.show();
        card.requestFocus();
    }

    @SuppressLint("InflateParams")
    public static Dialog showDelete(Activity activity, String name, Runnable onConfirm) {
        boolean fullscreen = Build.VERSION.SDK_INT >= 30;
        Dialog dialog = new Dialog(activity, fullscreen
                ? R.style.Theme_QrKeep_Dialog_Fullscreen
                : R.style.Theme_QrKeep_Dialog);
        View content = LayoutInflater.from(activity).inflate(R.layout.dialog_confirm, null);

        TextView message = content.findViewById(R.id.message);
        message.setText(activity.getString(R.string.dialog_delete_message, name));

        content.findViewById(R.id.cancel).setOnClickListener(view -> dialog.dismiss());
        content.findViewById(R.id.confirm).setOnClickListener(view -> {
            onConfirm.run();
            dialog.dismiss();
        });

        dialog.setCanceledOnTouchOutside(!fullscreen);
        if (fullscreen) {
            showFullscreenDialog(activity, dialog, content, true);
        } else {
            dialog.setContentView(content);
            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                window.setLayout(dialogWidth(activity), ViewGroup.LayoutParams.WRAP_CONTENT);
            }
            dialog.show();
        }
        return dialog;
    }

    @SuppressLint("InflateParams")
    public static Dialog showInspect(Activity activity, QrEntry entry) {
        boolean fullscreen = Build.VERSION.SDK_INT >= 30;
        Dialog dialog = new Dialog(activity, fullscreen
                ? R.style.Theme_QrKeep_Dialog_Fullscreen
                : R.style.Theme_QrKeep_Dialog);
        View content = LayoutInflater.from(activity).inflate(R.layout.dialog_inspect, null);

        TextView title = content.findViewById(R.id.title);
        TextView payload = content.findViewById(R.id.payload);
        TextView meta = content.findViewById(R.id.meta);
        TextView copy = content.findViewById(R.id.copy);
        TextView close = content.findViewById(R.id.close);

        String name = entry.name == null || entry.name.trim().isEmpty()
                ? activity.getString(R.string.default_qr_name)
                : entry.name;
        title.setText(name);

        String text = entry.qr.text;
        if (text == null || text.isEmpty()) {
            payload.setText(R.string.inspect_no_payload);
            payload.setTextColor(activity.getColor(R.color.text_secondary));
            copy.setVisibility(View.GONE);
        } else {
            int totalChars = text.codePointCount(0, text.length());
            String shown = text;
            if (totalChars > INSPECT_PAYLOAD_LIMIT) {
                int end = text.offsetByCodePoints(0, INSPECT_PAYLOAD_LIMIT);
                shown = text.substring(0, end) + "\n\n"
                        + activity.getString(R.string.inspect_payload_truncated, totalChars);
            }
            payload.setText(shown);
            copy.setVisibility(View.VISIBLE);
            copy.setOnClickListener(view -> {
                ClipboardManager manager = (ClipboardManager) activity.getSystemService(
                        Context.CLIPBOARD_SERVICE);
                if (manager != null) {
                    ClipData clip = ClipData.newPlainText(
                            activity.getString(R.string.inspect_payload_label), text);
                    if (Build.VERSION.SDK_INT >= 33) {
                        PersistableBundle extras = new PersistableBundle();
                        extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
                        clip.getDescription().setExtras(extras);
                    }
                    manager.setPrimaryClip(clip);
                    if (Build.VERSION.SDK_INT < 33) {
                        Toast.makeText(activity.getApplicationContext(),
                                R.string.inspect_copied, Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        try {
            QrMeta.Info info = QrMeta.inspect(entry.qr);
            meta.setText(activity.getString(
                    R.string.inspect_metadata,
                    Dates.format(entry.createdAt),
                    info.version,
                    info.dimension,
                    info.ecLabel,
                    info.mask,
                    info.totalCodewords,
                    info.dataCodewords,
                    info.ecCodewords,
                    info.blocks));
        } catch (RuntimeException e) {
            meta.setText(R.string.inspect_metadata_unavailable);
        }

        close.setOnClickListener(view -> dialog.dismiss());
        dialog.setCanceledOnTouchOutside(true);
        if (fullscreen) {
            showFullscreenDialog(activity, dialog, content, true);
        } else {
            dialog.setContentView(content);
            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                window.setLayout(dialogWidth(activity), ViewGroup.LayoutParams.WRAP_CONTENT);
            }
            dialog.show();
        }
        return dialog;
    }

    private static int dialogWidth(Activity activity) {
        DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
        return Math.min(
                metrics.widthPixels - Math.round(40 * metrics.density),
                Math.round(420 * metrics.density));
    }
}
