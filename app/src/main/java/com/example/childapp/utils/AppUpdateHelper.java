package com.example.childapp.utils;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.core.content.FileProvider;
import androidx.core.content.pm.PackageInfoCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class AppUpdateHelper {

    private static final String TAG = "AppUpdateHelper";
    private static final ExecutorService executor = Executors.newSingleThreadExecutor();
    private static volatile boolean downloading = false;

    public static long getCurrentVersionCode(@NonNull Context context) {
        try {
            PackageInfo pInfo = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return PackageInfoCompat.getLongVersionCode(pInfo);
        } catch (Exception e) {
            return 0L;
        }
    }

    public static void checkAndDownloadUpdate(@NonNull Context context, long remoteVersionCode, @NonNull String apkUrl) {
        if (TextUtils.isEmpty(apkUrl) || downloading) return;
        long currentVer = getCurrentVersionCode(context);
        if (remoteVersionCode <= currentVer) return;

        PrefsHelper prefs = new PrefsHelper(context);
        if (remoteVersionCode <= prefs.getLastUpdateVer()) {
            // ইতিমধ্যে ডাউনলোড চেষ্টা করা হয়েছে, তবে আবার চাইলে ফোর্স করা যাবে
            File existing = new File(context.getExternalCacheDir(), "childapp_update.apk");
            if (existing.exists() && existing.length() > 100_000L) {
                launchInstaller(context, existing);
                return;
            }
        }

        downloading = true;
        final Context appCtx = context.getApplicationContext();

        executor.execute(() -> {
            HttpURLConnection conn = null;
            try {
                String currentUrl = apkUrl;
                for (int redirects = 0; redirects < 6; redirects++) {
                    URL url = new URL(currentUrl);
                    conn = (HttpURLConnection) url.openConnection();
                    conn.setInstanceFollowRedirects(false);
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(30000);
                    int code = conn.getResponseCode();
                    if (code == HttpURLConnection.HTTP_MOVED_TEMP
                            || code == HttpURLConnection.HTTP_MOVED_PERM
                            || code == HttpURLConnection.HTTP_SEE_OTHER
                            || code == 307 || code == 308) {
                        String nextUrl = conn.getHeaderField("Location");
                        conn.disconnect();
                        if (TextUtils.isEmpty(nextUrl)) break;
                        currentUrl = nextUrl;
                    } else {
                        break;
                    }
                }

                if (conn == null || conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                    downloading = false;
                    return;
                }

                File cacheDir = appCtx.getExternalCacheDir();
                if (cacheDir == null) cacheDir = appCtx.getCacheDir();
                File apkFile = new File(cacheDir, "childapp_update.apk");
                if (apkFile.exists()) apkFile.delete();

                try (InputStream in = conn.getInputStream();
                     FileOutputStream out = new FileOutputStream(apkFile)) {
                    byte[] buf = new byte[8192];
                    int len;
                    while ((len = in.read(buf)) != -1) {
                        out.write(buf, 0, len);
                    }
                    out.flush();
                }

                prefs.setLastUpdateVer((int) remoteVersionCode);
                new Handler(Looper.getMainLooper()).post(() -> launchInstaller(appCtx, apkFile));
            } catch (Exception e) {
                Log.e(TAG, "Auto-update download failed: " + e.getMessage());
            } finally {
                if (conn != null) conn.disconnect();
                downloading = false;
            }
        });
    }

    public static void launchInstaller(@NonNull Context context, @NonNull File apkFile) {
        try {
            Uri apkUri;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                apkUri = FileProvider.getUriForFile(context, context.getPackageName() + ".provider", apkFile);
            } else {
                apkUri = Uri.fromFile(apkFile);
            }

            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            context.startActivity(intent);
        } catch (Exception e) {
            Log.e(TAG, "Failed to launch installer: " + e.getMessage());
        }
    }
}
