package com.topjohnwu.magisk.bootstub;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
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
import java.util.UUID;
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
    private int installId = -1;
    private final String installAction = UUID.randomUUID().toString();
    private final BroadcastReceiver installResult = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent result) {
            if (installId < 0 || result.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) != installId) {
                return;
            }
            int status = result.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirmation = result.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirmation != null) {
                    try {
                        startActivity(confirmation);
                        installId = -1; // The system installer now owns confirmation.
                        finish();
                        return;
                    } catch (ActivityNotFoundException | SecurityException e) {
                        Log.w("MagiskBootStub", "Cannot open installer", e);
                    }
                }
            } else if (status == PackageInstaller.STATUS_SUCCESS) {
                installId = -1;
                finish();
                return;
            }
            installFailed();
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent intent = getIntent();
        if (!Intent.ACTION_MAIN.equals(intent.getAction()) || !intent.hasCategory(Intent.CATEGORY_INFO)) {
            finish();
            return;
        }
        APKInstall.registerReceiver(this, installResult, new IntentFilter(installAction));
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
        boolean hasManager = false;
        if (update.activities != null) {
            for (var activity : update.activities) {
                if ("com.topjohnwu.magisk.ui.MainActivity".equals(activity.name)) {
                    hasManager = true;
                    break;
                }
            }
        }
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
        var installer = getPackageManager().getPackageInstaller();
        var params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
        }
        try {
            installId = installer.createSession(params);
        } catch (IOException | RuntimeException e) {
            Log.w("MagiskBootStub", "Cannot create installation session", e);
            installFailed();
            return;
        }
        int id = installId;
        File apk = downloaded;
        worker.execute(() -> {
            try (var session = installer.openSession(id)) {
                try (var input = new FileInputStream(apk);
                     var output = session.openWrite("base.apk", 0, apk.length())) {
                    APKInstall.transfer(input, output);
                }
                var callback = new Intent(installAction).setPackage(getPackageName());
                var result = PendingIntent.getBroadcast(this, id, callback, PendingIntent.FLAG_MUTABLE);
                session.commit(result.getIntentSender());
            } catch (IOException | RuntimeException e) {
                Log.w("MagiskBootStub", "Manager installation failed", e);
                runOnUiThread(() -> {
                    if (installId == id) installFailed();
                });
            }
        });
    }

    private void abandonInstall() {
        if (installId >= 0) {
            try {
                getPackageManager().getPackageInstaller().abandonSession(installId);
            } catch (SecurityException ignored) {
                // PackageInstaller already finished this session.
            }
            installId = -1;
        }
    }

    private void installFailed() {
        abandonInstall();
        show(R.string.manager_install_error, R.string.manager_retry, this::install);
    }

    private void openInstallSettings() {
        var settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.fromParts("package", getPackageName(), null));
        try {
            startActivityForResult(settings, INSTALL_SETTINGS);
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.w("MagiskBootStub", "Cannot open install settings", e);
            show(R.string.manager_permission, R.string.manager_retry, this::install);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == INSTALL_SETTINGS && downloaded != null) install();
    }

    @Override
    protected void onDestroy() {
        if (status != null) unregisterReceiver(installResult);
        abandonInstall();
        worker.shutdownNow();
        if (downloaded != null) downloaded.delete();
        super.onDestroy();
    }
}
