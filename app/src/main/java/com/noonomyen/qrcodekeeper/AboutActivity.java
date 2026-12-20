package com.noonomyen.qrcodekeeper;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Paint;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.noonomyen.qrcodekeeper.ui.SystemUi;

public final class AboutActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_about);
        SystemUi.applyAppWindow(this, findViewById(R.id.root));
        findViewById(R.id.back).setOnClickListener(view -> finish());

        ViewGroup content = findViewById(R.id.about_content);
        View root = findViewById(R.id.root);
        root.addOnLayoutChangeListener((view, left, top, right, bottom,
                                        oldLeft, oldTop, oldRight, oldBottom) -> {
            int parentPadding = view.getPaddingLeft() + view.getPaddingRight();
            int available = Math.max(0, view.getWidth() - parentPadding);
            int target = Math.min(available, dp(640));
            if (target <= 0) {
                return;
            }
            ViewGroup.LayoutParams params = content.getLayoutParams();
            if (params.width != target) {
                params.width = target;
                content.setLayoutParams(params);
            }
        });

        TextView versionView = findViewById(R.id.about_version);
        versionView.setText(getString(R.string.about_version, versionName(), versionCode()));
        populateThirdParty();

        TextView repo = findViewById(R.id.about_repository);
        repo.setPaintFlags(repo.getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG);
        repo.setOnClickListener(view -> {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(
                    getString(R.string.about_repository_url)));
            try {
                startActivity(intent);
            } catch (ActivityNotFoundException e) {
                Toast.makeText(getApplicationContext(),
                        R.string.about_open_link_failed, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void populateThirdParty() {
        LinearLayout list = findViewById(R.id.third_party_list);
        String[] names = getResources().getStringArray(R.array.third_party_names);
        String[] versions = getResources().getStringArray(R.array.third_party_versions);
        String[] licenses = getResources().getStringArray(R.array.third_party_licenses);
        int count = Math.min(names.length, Math.min(versions.length, licenses.length));
        LayoutInflater inflater = LayoutInflater.from(this);
        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < count; i++) {
            View row = inflater.inflate(R.layout.item_third_party, list, false);
            ((TextView) row.findViewById(R.id.third_party_name)).setText(names[i]);
            ((TextView) row.findViewById(R.id.third_party_version)).setText(versions[i]);
            ((TextView) row.findViewById(R.id.third_party_license)).setText(licenses[i]);
            list.addView(row);
            if (i < count - 1) {
                View divider = new View(this);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(density)));
                divider.setLayoutParams(params);
                divider.setBackgroundColor(getColor(R.color.card_stroke));
                list.addView(divider);
            }
        }
    }

    private String versionName() {
        try {
            PackageManager manager = getPackageManager();
            return manager.getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    private long versionCode() {
        try {
            PackageManager manager = getPackageManager();
            PackageInfo info = manager.getPackageInfo(getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
        } catch (PackageManager.NameNotFoundException e) {
            return 0L;
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
