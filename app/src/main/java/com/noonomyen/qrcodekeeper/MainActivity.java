package com.noonomyen.qrcodekeeper;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import com.noonomyen.qrcodekeeper.data.QrEntry;
import com.noonomyen.qrcodekeeper.data.QrStore;
import com.noonomyen.qrcodekeeper.ocr.OcrEngine;
import com.noonomyen.qrcodekeeper.ui.Dialogs;
import com.noonomyen.qrcodekeeper.ui.QrAdapter;
import com.noonomyen.qrcodekeeper.ui.SystemUi;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

public final class MainActivity extends Activity implements QrAdapter.Listener {

    private QrStore store;
    private QrAdapter adapter;
    private ListView listView;
    private TextView emptyText;
    private Dialog currentDialog;
    private Dialog loadingDialog;
    private ExecutorService ioExecutor;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private int reloadGeneration;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        SystemUi.applyAppWindow(this, findViewById(R.id.root));

        store = QrStore.get(this);
        ioExecutor = Executors.newSingleThreadExecutor();
        listView = findViewById(R.id.list);
        adapter = new QrAdapter(this, this);
        listView.setAdapter(adapter);
        emptyText = findViewById(R.id.empty_text);

        findViewById(R.id.add).setOnClickListener(view -> openScanner());
        findViewById(R.id.settings).setOnClickListener(view ->
                startActivity(new Intent(this, SettingsActivity.class)));
        if (PerfSettings.isOcrEnabled(this)) {
            OcrEngine.prepareAsync(getApplicationContext(), new OcrEngine.PrepareCallback() {
                @Override
                public void onCompileStarted() {
                    if (isFinishing() || isDestroyed() || loadingDialog != null) {
                        return;
                    }
                    loadingDialog = Dialogs.showLoading(
                            MainActivity.this, getString(R.string.shader_compiling));
                }

                @Override
                public void onComplete(boolean success) {
                    if (loadingDialog != null) {
                        loadingDialog.dismiss();
                        loadingDialog = null;
                    }
                }
            });
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        SystemUi.refreshAppBars(this);
        reload();
    }

    @Override
    protected void onDestroy() {
        if (currentDialog != null && currentDialog.isShowing()) {
            currentDialog.dismiss();
        }
        currentDialog = null;
        if (loadingDialog != null) {
            loadingDialog.dismiss();
            loadingDialog = null;
        }
        if (listView != null) {
            listView.setAdapter(null);
        }
        if (adapter != null) {
            adapter.release();
        }
        reloadGeneration++;
        if (ioExecutor != null) {
            ioExecutor.shutdownNow();
        }
        super.onDestroy();
    }

    private void reload() {
        final int generation = ++reloadGeneration;
        try {
            ioExecutor.execute(() -> {
                List<QrEntry> loaded;
                try {
                    loaded = store.all();
                } catch (RuntimeException e) {
                    loaded = Collections.emptyList();
                }
                final List<QrEntry> entries = loaded;
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()
                            || generation != reloadGeneration) {
                        return;
                    }
                    adapter.setItems(entries);
                    emptyText.setVisibility(entries.isEmpty() ? View.VISIBLE : View.GONE);
                });
            });
        } catch (RejectedExecutionException e) {
        }
    }

    private void openScanner() {
        startActivity(new Intent(this, ScannerActivity.class));
    }

    private void dismissCurrentDialog() {
        if (currentDialog != null) {
            currentDialog.dismiss();
            currentDialog = null;
        }
    }

    @Override
    public void onOpen(QrEntry entry) {
        startActivity(new Intent(this, ShowActivity.class).putExtra(ShowActivity.EXTRA_ID, entry.id));
    }

    @Override
    public void onRename(QrEntry entry) {
        dismissCurrentDialog();
        currentDialog = Dialogs.showName(this, R.string.dialog_rename_title, null, entry.name, name -> {
            if (isFinishing() || isDestroyed()) {
                return false;
            }
            try {
                if (store.rename(entry.id, name)) {
                    reload();
                }
            } catch (RuntimeException e) {
                Toast.makeText(getApplicationContext(), R.string.rename_failed, Toast.LENGTH_SHORT).show();
                return false;
            }
            return true;
        });
        currentDialog.setOnDismissListener(dialog -> {
            if (currentDialog == dialog) {
                currentDialog = null;
            }
        });
    }

    @Override
    public void onInspect(QrEntry entry) {
        dismissCurrentDialog();
        currentDialog = Dialogs.showInspect(this, entry);
        currentDialog.setOnDismissListener(dialog -> {
            if (currentDialog == dialog) {
                currentDialog = null;
            }
        });
    }

    @Override
    public void onDelete(QrEntry entry) {
        dismissCurrentDialog();
        currentDialog = Dialogs.showDelete(this, entry.name, () -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            try {
                store.delete(entry.id);
                reload();
            } catch (RuntimeException e) {
                Toast.makeText(getApplicationContext(), R.string.delete_failed, Toast.LENGTH_SHORT).show();
            }
        });
        currentDialog.setOnDismissListener(dialog -> {
            if (currentDialog == dialog) {
                currentDialog = null;
            }
        });
    }
}
