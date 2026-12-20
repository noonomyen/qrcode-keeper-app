package com.noonomyen.qrcodekeeper;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.noonomyen.qrcodekeeper.ocr.OcrEngine;
import com.noonomyen.qrcodekeeper.ocr.OcrModelCatalog;
import com.noonomyen.qrcodekeeper.ui.BoxBorderStyle;
import com.noonomyen.qrcodekeeper.ui.Dialogs;
import com.noonomyen.qrcodekeeper.ui.SystemUi;

import java.util.List;
import java.util.Locale;

public final class SettingsActivity extends Activity {

    private LinearLayout settingsContent;
    private TextView recompileShaders;
    private Dialog loadingDialog;
    private Dialog currentDialog;
    private boolean firstRow;
    private int ocrApplyGeneration;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        SystemUi.applyAppWindow(this, findViewById(R.id.root));

        settingsContent = findViewById(R.id.settings_content);
        findViewById(R.id.back).setOnClickListener(view -> finish());
        buildRows();
        applyResponsiveWidth();
    }

    @Override
    protected void onDestroy() {
        if (currentDialog != null && currentDialog.isShowing()) {
            currentDialog.dismiss();
        }
        currentDialog = null;
        ocrApplyGeneration++;
        dismissLoading();
        super.onDestroy();
    }

    private void trackDialog(Dialog dialog) {
        if (currentDialog != null && currentDialog != dialog) {
            currentDialog.dismiss();
        }
        currentDialog = dialog;
        if (dialog != null) {
            dialog.setOnDismissListener(dismissed -> {
                if (currentDialog == dismissed) {
                    currentDialog = null;
                }
            });
        }
    }

    private void dismissLoading() {
        if (loadingDialog != null) {
            loadingDialog.dismiss();
            loadingDialog = null;
        }
    }

    private void applyResponsiveWidth() {
        if (settingsContent == null) {
            return;
        }
        View root = findViewById(R.id.root);
        root.addOnLayoutChangeListener((view, left, top, right, bottom,
                                        oldLeft, oldTop, oldRight, oldBottom) -> {
            int parentPadding = view.getPaddingLeft() + view.getPaddingRight();
            int available = Math.max(0, view.getWidth() - parentPadding);
            int target = Math.min(available, dp(640));
            if (target <= 0) {
                return;
            }
            ViewGroup.LayoutParams params = settingsContent.getLayoutParams();
            if (params.width != target) {
                params.width = target;
                settingsContent.setLayoutParams(params);
            }
        });
    }

    private void buildRows() {
        settingsContent.removeAllViews();
        firstRow = true;
        addOcrRow();
        addModelVersionRow();
        addEngineRow();
        addColorRow(R.string.settings_border_title, R.string.settings_border_description);
        addRecompileRow();
        addDebugOverlayRow();
        addAboutRow();
    }

    private void addOcrRow() {
        TextView toggle = createChoicePill("");
        Runnable refresh = () -> {
            boolean enabled = PerfSettings.isOcrEnabled(this);
            toggle.setText(enabled ? R.string.settings_toggle_on : R.string.settings_toggle_off);
            toggle.setContentDescription(getString(R.string.settings_ocr_title) + ": "
                    + getString(enabled ? R.string.settings_toggle_on : R.string.settings_toggle_off));
            applyPillStyle(toggle, enabled);
        };
        refresh.run();
        toggle.setOnClickListener(view -> {
            boolean enabled = !PerfSettings.isOcrEnabled(this);
            PerfSettings.setOcrEnabled(this, enabled);
            refresh.run();
            if (enabled) {
                applyOcrSelectionWithLoading();
            } else {
                ocrApplyGeneration++;
                dismissLoading();
                updateRecompileState();
            }
        });
        addRow(R.string.settings_ocr_title, R.string.settings_ocr_description, toggle);
    }

    private void addModelVersionRow() {
        List<OcrModelCatalog.ModelVersion> models = OcrModelCatalog.versions();
        TextView pill = createChoicePill("");
        Runnable refresh = () -> {
            String current = PerfSettings.getModelVersionId(this);
            String label = OcrModelCatalog.resolve(current).label;
            pill.setText(getString(R.string.settings_choice_value, label));
            pill.setContentDescription(getString(R.string.settings_model_version_title)
                    + ": " + label);
        };
        refresh.run();
        pill.setOnClickListener(view -> {
            String current = PerfSettings.getModelVersionId(this);
            String[] labels = new String[models.size()];
            int selected = 0;
            for (int i = 0; i < models.size(); i++) {
                labels[i] = models.get(i).label;
                if (models.get(i).id.equals(current)) {
                    selected = i;
                }
            }
            trackDialog(Dialogs.showOptions(this, getString(R.string.settings_model_version_title),
                    labels, selected, index -> {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        String targetId = models.get(index).id;
                        if (targetId.equals(PerfSettings.getModelVersionId(this))) {
                            return;
                        }
                        PerfSettings.setModelVersionId(this, targetId);
                        refresh.run();
                        applyOcrSelectionWithLoading();
                    }));
        });
        addRow(R.string.settings_model_version_title,
                R.string.settings_model_version_desc, pill);
    }

    private void applyOcrSelectionWithLoading() {
        updateRecompileState();
        if (!PerfSettings.isOcrEnabled(this)) {
            dismissLoading();
            return;
        }
        final int generation = ++ocrApplyGeneration;
        OcrEngine.shared(getApplicationContext()).applyModelSelectionAsync(
                () -> {
                    if (generation != ocrApplyGeneration
                            || isFinishing() || isDestroyed()) {
                        return;
                    }
                    if (loadingDialog == null) {
                        loadingDialog = Dialogs.showLoading(
                                this, getString(R.string.shader_compiling));
                    }
                    updateRecompileState();
                },
                () -> {
                    if (generation != ocrApplyGeneration) {
                        return;
                    }
                    dismissLoading();
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    updateRecompileState();
                });
    }

    private void addEngineRow() {
        TextView toggle = createChoicePill("");
        Runnable refresh = () -> {
            boolean enabled = PerfSettings.isVulkanComputeEnabled(this);
            toggle.setText(enabled ? R.string.settings_toggle_on : R.string.settings_toggle_off);
            toggle.setContentDescription(getString(R.string.settings_engine_title) + ": "
                    + getString(enabled ? R.string.settings_toggle_on : R.string.settings_toggle_off));
            applyPillStyle(toggle, enabled);
        };
        refresh.run();
        toggle.setOnClickListener(view -> {
            boolean enabled = !PerfSettings.isVulkanComputeEnabled(this);
            PerfSettings.setVulkanComputeEnabled(this, enabled);
            refresh.run();
            applyOcrSelectionWithLoading();
        });
        addRow(R.string.settings_engine_title, R.string.settings_engine_desc, toggle);
    }

    private void addColorRow(int titleRes, int descRes) {
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setMinimumHeight(dp(48));
        pill.setPadding(dp(12), dp(6), dp(12), dp(6));
        applyPillBackground(pill, false);
        pill.setClickable(true);
        pill.setFocusable(true);

        View dot = new View(this);
        LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(dp(18), dp(18));
        dot.setLayoutParams(dotParams);
        pill.addView(dot);

        TextView label = new TextView(this);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        labelParams.setMarginStart(dp(8));
        label.setLayoutParams(labelParams);
        label.setTextSize(14);
        label.setTextColor(getColor(R.color.text_primary));
        pill.addView(label);

        Runnable refresh = () -> {
            int color = BoxBorderStyle.getColor(this);
            GradientDrawable dotBg = new GradientDrawable();
            dotBg.setShape(GradientDrawable.OVAL);
            dotBg.setColor(color);
            dotBg.setStroke(Math.max(1, dp(1)), getColor(R.color.input_stroke));
            dot.setBackground(dotBg);
            String hex = String.format(Locale.US, "%06X", color & 0xFFFFFF);
            label.setText(hex);
            pill.setContentDescription(getString(titleRes) + ": " + hex);
        };
        refresh.run();

        pill.setOnClickListener(view -> {
            int current = BoxBorderStyle.getColor(this);
            trackDialog(Dialogs.showCustomColor(this, getString(titleRes), current, color -> {
                if (isFinishing() || isDestroyed()) {
                    return false;
                }
                BoxBorderStyle.setColor(this, color);
                refresh.run();
                return true;
            }));
        });
        addRow(titleRes, descRes, pill);
    }

    private void addRecompileRow() {
        recompileShaders = createActionPill(getString(R.string.settings_recompile_action));
        recompileShaders.setContentDescription(getString(R.string.settings_shader_title)
                + ": " + getString(R.string.settings_recompile_action));
        recompileShaders.setOnClickListener(view -> startShaderRecompile());
        updateRecompileState();
        addRow(R.string.settings_shader_title, R.string.settings_shader_description,
                recompileShaders);
    }

    private void updateRecompileState() {
        if (recompileShaders == null) {
            return;
        }
        boolean enabled = PerfSettings.isVulkanComputeEnabled(this) && loadingDialog == null;
        recompileShaders.setEnabled(enabled);
        recompileShaders.setAlpha(enabled ? 1f : 0.35f);
    }

    private void addDebugOverlayRow() {
        TextView toggle = createChoicePill("");
        Runnable refresh = () -> {
            boolean enabled = PerfSettings.isDebugHudEnabled(this);
            toggle.setText(enabled ? R.string.settings_toggle_on : R.string.settings_toggle_off);
            toggle.setContentDescription(getString(R.string.settings_debug_title) + ": "
                    + getString(enabled ? R.string.settings_toggle_on : R.string.settings_toggle_off));
            applyPillStyle(toggle, enabled);
        };
        refresh.run();
        toggle.setOnClickListener(view -> {
            PerfSettings.setDebugHudEnabled(this, !PerfSettings.isDebugHudEnabled(this));
            refresh.run();
        });
        addRow(R.string.settings_debug_title, R.string.settings_debug_description, toggle);
    }

    private void addAboutRow() {
        TextView open = createChoicePill(getString(R.string.settings_about_action));
        open.setContentDescription(getString(R.string.settings_about_title) + ": "
                + getString(R.string.settings_about_action));
        open.setOnClickListener(view ->
                startActivity(new Intent(this, AboutActivity.class)));
        addRow(R.string.settings_about_title, R.string.settings_about_description, open);
    }

    private void addRow(int titleRes, int descRes, View control) {
        if (!firstRow) {
            View divider = new View(this);
            divider.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
            divider.setBackgroundColor(getColor(R.color.card_stroke));
            settingsContent.addView(divider);
        }
        firstRow = false;

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(13), 0, dp(13));
        row.setMinimumHeight(dp(68));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams leftParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        left.setLayoutParams(leftParams);

        TextView title = new TextView(this);
        title.setText(titleRes);
        title.setTextColor(getColor(R.color.text_primary));
        title.setTextSize(16);
        title.setTypeface(android.graphics.Typeface.create("sans-serif-medium",
                android.graphics.Typeface.NORMAL));
        left.addView(title);

        TextView desc = new TextView(this);
        desc.setText(descRes);
        desc.setTextColor(getColor(R.color.text_secondary));
        desc.setTextSize(13);
        desc.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams descParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        descParams.topMargin = dp(3);
        desc.setLayoutParams(descParams);
        left.addView(desc);
        row.addView(left);

        if (control != null) {
            LinearLayout.LayoutParams controlParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            controlParams.setMarginStart(dp(12));
            control.setLayoutParams(controlParams);
            row.addView(control);
        }
        settingsContent.addView(row);
    }

    private TextView createChoicePill(String text) {
        TextView pill = new TextView(this);
        pill.setText(text);
        pill.setTextSize(14);
        pill.setGravity(Gravity.CENTER);
        pill.setMinHeight(dp(48));
        pill.setMinWidth(dp(64));
        pill.setPadding(dp(13), dp(7), dp(13), dp(7));
        pill.setClickable(true);
        pill.setFocusable(true);
        applyPillStyle(pill, false);
        return pill;
    }

    private TextView createActionPill(String text) {
        TextView pill = new TextView(this);
        pill.setText(text);
        pill.setTextSize(14);
        pill.setGravity(Gravity.CENTER);
        pill.setMinHeight(dp(48));
        pill.setPadding(dp(14), dp(7), dp(14), dp(7));
        pill.setClickable(true);
        pill.setFocusable(true);
        applyPillStyle(pill, true);
        return pill;
    }

    private void startShaderRecompile() {
        if (loadingDialog != null || !PerfSettings.isVulkanComputeEnabled(this)) {
            return;
        }
        loadingDialog = Dialogs.showLoading(
                this, getString(R.string.settings_shader_recompiling));
        updateRecompileState();
        OcrEngine.recompileShadersAsync(getApplicationContext(), success -> {
            dismissLoading();
            if (isFinishing() || isDestroyed()) {
                return;
            }
            updateRecompileState();
            Toast.makeText(
                    getApplicationContext(),
                    success ? R.string.settings_shader_recompiled
                            : R.string.settings_shader_recompile_failed,
                    Toast.LENGTH_SHORT).show();
        });
    }

    private void applyPillStyle(TextView view, boolean selected) {
        applyPillBackground(view, selected);
        view.setTextColor(getColor(selected ? R.color.on_accent : R.color.text_primary));
    }

    private void applyPillBackground(View view, boolean selected) {
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.RECTANGLE);
        background.setCornerRadius(dp(22));
        if (selected) {
            background.setColor(getColor(R.color.accent));
            background.setStroke(dp(1), getColor(R.color.accent));
        } else {
            background.setColor(getColor(R.color.input_bg));
            background.setStroke(dp(1), getColor(R.color.input_stroke));
        }
        view.setBackground(background);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
