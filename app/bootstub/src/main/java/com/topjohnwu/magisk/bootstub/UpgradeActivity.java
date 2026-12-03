package com.topjohnwu.magisk.bootstub;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.topjohnwu.magisk.utils.APKInstall;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URL;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.net.ssl.HttpsURLConnection;

public final class UpgradeActivity extends Activity {
    private static final int INSTALL_SETTINGS = 1;
    private static final long APK_SIZE_LIMIT = 64L * 1024 * 1024;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private TextView status;
    private Button button;
    private File downloaded;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent intent = getIntent();
        if (!Intent.ACTION_MAIN.equals(intent.getAction()) || !intent.hasCategory(Intent.CATEGORY_INFO)) {
            finish();
            return;
        }
        setTitle(R.string.upgrade_title);
        status = new TextView(this);
        button = new Button(this);
        var layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int inset = (int) (20 * getResources().getDisplayMetrics().density);
        layout.setPadding(inset, inset, inset, inset);
        layout.addView(status);
        layout.addView(button);
        setContentView(layout);
        startDownload();
    }

    private void show(int message, int buttonLabel, Runnable action) {
        status.setText(message);
        button.setVisibility(action == null ? View.GONE : View.VISIBLE);
        if (action != null) {
            button.setText(buttonLabel);
            button.setOnClickListener(view -> action.run());
        }
    }

    private void startDownload() {
        show(R.string.manager_downloading, 0, null);
        worker.execute(() -> {
            File file = null;
            try {
                file = File.createTempFile("magisk-", ".apk", getCacheDir());
                download(file);
                verify(file);
                File verified = file;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        verified.delete();
                        return;
                    }
                    downloaded = verified;
                    install();
                });
            } catch (IOException | PackageManager.NameNotFoundException | RuntimeException e) {
                if (file != null) file.delete();
                Log.w("MagiskBootStub", "Manager download failed", e);
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        show(R.string.manager_download_error, R.string.manager_retry, this::startDownload);
                    }
                });
            }
        });
    }

    private void download(File file) throws IOException {
        var connection = (HttpsURLConnection) new URL(BuildConfig.MANAGER_APK_URL).openConnection();
        connection.setConnectTimeout(15_000);
        connection.setReadTimeout(15_000);
        try {
            if (connection.getResponseCode() != HttpsURLConnection.HTTP_OK
                    || !"https".equals(connection.getURL().getProtocol())) {
                throw new IOException("Unexpected APK download response");
            }
            try (var input = connection.getInputStream(); var output = new FileOutputStream(file)) {
                byte[] buffer = new byte[16 * 1024];
                long bytes = 0;
                for (int n; (n = input.read(buffer)) != -1; ) {
                    bytes += n;
                    if (bytes > APK_SIZE_LIMIT || Thread.currentThread().isInterrupted()) {
                        throw new IOException("APK download stopped");
                    }
                    output.write(buffer, 0, n);
                }
            }
        } finally {
            connection.disconnect();
        }
    }

    @SuppressWarnings("deprecation")
    private void verify(File file) throws PackageManager.NameNotFoundException, IOException {
        var packages = getPackageManager();
        int signingFlag = Build.VERSION.SDK_INT >= 28
                ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo current = packages.getPackageInfo(getPackageName(), signingFlag);
        PackageInfo update = packages.getPackageArchiveInfo(file.getPath(),
                signingFlag | PackageManager.GET_ACTIVITIES);
        if (update == null || !getPackageName().equals(update.packageName)) {
            throw new IOException("Unexpected update package");
        }
        long version = Build.VERSION.SDK_INT >= 28 ? update.getLongVersionCode() : update.versionCode;
        Signature[] installed = signers(current);
        boolean hasManager = update.activities != null && Arrays.stream(update.activities)
                .anyMatch(activity -> "com.topjohnwu.magisk.ui.MainActivity".equals(activity.name));
        if (version != BuildConfig.MANAGER_VERSION_CODE || !hasManager
                || installed == null || installed.length == 0 || !Arrays.equals(installed, signers(update))) {
            throw new IOException("Unexpected manager version or signing certificate");
        }
    }

    @SuppressWarnings("deprecation")
    private static Signature[] signers(PackageInfo info) {
        if (Build.VERSION.SDK_INT < 28) return info.signatures;
        return info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
    }

    private void install() {
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            show(R.string.manager_permission, R.string.manager_settings, this::openInstallSettings);
            return;
        }
        show(R.string.manager_installing, 0, null);
        File apk = downloaded;
        downloaded = null;
        worker.execute(() -> {
            try {
                var session = APKInstall.startSession(this, true);
                try (var input = new FileInputStream(apk); var output = session.openStream(this)) {
                    APKInstall.transfer(input, output);
                }
                Intent confirmation = session.waitIntent();
                if (confirmation == null) throw new IOException("Missing installation confirmation");
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        startActivity(confirmation);
                        finish();
                    }
                });
            } catch (IOException | RuntimeException e) {
                Log.w("MagiskBootStub", "Manager installation failed", e);
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        show(R.string.manager_install_error, R.string.manager_retry, this::startDownload);
                    }
                });
            } finally {
                apk.delete();
            }
        });
    }

    private void openInstallSettings() {
        var settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.fromParts("package", getPackageName(), null));
        startActivityForResult(settings, INSTALL_SETTINGS);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == INSTALL_SETTINGS && downloaded != null) install();
    }

    @Override
    protected void onDestroy() {
        worker.shutdownNow();
        if (downloaded != null) downloaded.delete();
        super.onDestroy();
    }
}
