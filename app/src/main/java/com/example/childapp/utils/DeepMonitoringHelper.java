package com.example.childapp.utils;

import android.accessibilityservice.AccessibilityService;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

public class DeepMonitoringHelper {

    private static volatile DeepMonitoringHelper instance;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private ClipboardManager clipboardManager;
    private ClipboardManager.OnPrimaryClipChangedListener clipListener;
    private String lastCopiedText = "";

    // Keystroke Debouncer
    private String pendingTypedText = "";
    private String pendingAppPkg = "";
    private String pendingAppName = "";
    private long lastTypeTime = 0L;
    private final Runnable uploadTypedRunnable = this::flushPendingKeylog;

    // Incognito Block Cooldown
    private long lastIncognitoAlertTime = 0L;

    // Sideload Block Cooldown
    private long lastSideloadAlertTime = 0L;

    // Eye Protection Tracking
    private long continuousInteractiveSeconds = 0L;
    private boolean isEyeRestShowing = false;
    private View eyeRestOverlayView = null;

    private FirebaseHelper cachedFirebaseHelper;
    private PrefsHelper cachedPrefsHelper;
    private Context appContext;

    private static final List<String> INCOGNITO_KEYWORDS = Arrays.asList(
            "incognito", "private tab", "secret mode", "inprivate",
            "new incognito tab", "গোপন ট্যাব", "ইনকগনিটো", "private browsing"
    );

    private static final List<String> INSTALLER_PACKAGES = Arrays.asList(
            "com.google.android.packageinstaller",
            "com.android.packageinstaller",
            "com.oplus.appdetail",
            "com.miui.packageinstaller"
    );

    public static DeepMonitoringHelper getInstance(@NonNull Context context) {
        if (instance == null) {
            synchronized (DeepMonitoringHelper.class) {
                if (instance == null) {
                    instance = new DeepMonitoringHelper(context.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private DeepMonitoringHelper(Context context) {
        this.appContext = context;
    }

    public void init(Context context, FirebaseHelper fb, PrefsHelper prefs) {
        this.cachedFirebaseHelper = fb;
        this.cachedPrefsHelper = prefs;
        try {
            if (clipboardManager == null) {
                clipboardManager = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                if (clipboardManager != null) {
                    clipListener = () -> {
                        if (cachedPrefsHelper == null || !cachedPrefsHelper.isDeviceLinked()) return;
                        try {
                            ClipData clip = clipboardManager.getPrimaryClip();
                            if (clip != null && clip.getItemCount() > 0) {
                                CharSequence text = clip.getItemAt(0).getText();
                                if (text != null && text.length() > 0) {
                                    String copied = text.toString().trim();
                                    if (!copied.equals(lastCopiedText)) {
                                        lastCopiedText = copied;
                                        String deviceId = cachedPrefsHelper.getDeviceId();
                                        cachedFirebaseHelper.uploadClipboard(deviceId, AppInfoHelper.getTodayDateKey(), copied);
                                    }
                                }
                            }
                        } catch (Exception ignored) {}
                    };
                    clipboardManager.addPrimaryClipChangedListener(clipListener);
                }
            }
        } catch (Exception ignored) {}
    }

    public void onEvent(AccessibilityService service, AccessibilityEvent event, String pkg,
                        FirebaseHelper fb, PrefsHelper prefs) {
        this.cachedFirebaseHelper = fb;
        this.cachedPrefsHelper = prefs;
        if (prefs == null || !prefs.isDeviceLinked()) return;

        int eventType = event.getEventType();

        // ১. Keystroke Logger (সব অ্যাপের টাইপিং ট্র্যাক)
        if (eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {
            handleKeystroke(service, event, pkg);
        }

        // ২. Incognito / Private Tab Blocker
        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            if (AppInfoHelper.isBrowserPackage(pkg)) {
                checkIncognitoTab(service, pkg);
            }
        }

        // ৩. Sideload / Unknown APK Installer Blocker
        if (INSTALLER_PACKAGES.contains(pkg)) {
            checkSideloadInstaller(service, pkg);
        }
    }

    private void handleKeystroke(AccessibilityService service, AccessibilityEvent event, String pkg) {
        if (pkg.equals(appContext.getPackageName()) || pkg.contains("inputmethod")) return;
        AccessibilityNodeInfo source = null;
        try {
            source = event.getSource();
            if (source != null) {
                // পাসওয়ার্ড বা পিন প্যাড ইনপুট নিরাপত্তা খাতিরে স্কিপ
                if (source.isPassword()) return;
                String viewId = source.getViewIdResourceName() != null ? source.getViewIdResourceName().toLowerCase(Locale.ROOT) : "";
                if (viewId.contains("password") || viewId.contains("pin") || viewId.contains("passcode")) return;

                List<CharSequence> texts = event.getText();
                if (texts != null && !texts.isEmpty() && texts.get(0) != null) {
                    String str = texts.get(0).toString().trim();
                    if (str.length() >= 2) {
                        pendingTypedText = str;
                        pendingAppPkg = pkg;
                        pendingAppName = AppInfoHelper.getAppName(service, pkg);
                        lastTypeTime = System.currentTimeMillis();

                        handler.removeCallbacks(uploadTypedRunnable);
                        handler.postDelayed(uploadTypedRunnable, 4000L);
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (source != null) try { source.recycle(); } catch (Exception ignored) {}
        }
    }

    private void flushPendingKeylog() {
        if (TextUtils.isEmpty(pendingTypedText) || cachedPrefsHelper == null || cachedFirebaseHelper == null) return;
        String deviceId = cachedPrefsHelper.getDeviceId();
        if (!TextUtils.isEmpty(deviceId)) {
            cachedFirebaseHelper.uploadKeylog(deviceId, AppInfoHelper.getTodayDateKey(),
                    pendingAppName, pendingAppPkg, pendingTypedText);
        }
        pendingTypedText = "";
    }

    private void checkIncognitoTab(AccessibilityService service, String pkg) {
        AccessibilityNodeInfo root = null;
        try {
            root = service.getRootInActiveWindow();
            if (root == null) return;

            StringBuilder sb = new StringBuilder();
            collectBrowserChromeTexts(root, sb, new int[]{0});
            String content = sb.toString().toLowerCase(Locale.ROOT);

            for (String kw : INCOGNITO_KEYWORDS) {
                if (content.contains(kw)) {
                    long now = System.currentTimeMillis();
                    if (now - lastIncognitoAlertTime > 5000L) {
                        lastIncognitoAlertTime = now;
                        service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
                        Toast.makeText(service, "🚫 Incognito / Private Browsing নিষিদ্ধ!", Toast.LENGTH_SHORT).show();

                        String deviceId = cachedPrefsHelper.getDeviceId();
                        if (!TextUtils.isEmpty(deviceId)) {
                            cachedFirebaseHelper.sendAlert(deviceId, "INCOGNITO_BLOCKED",
                                    "🚨 শিশু ব্রাউজারে Incognito / Private Tab খোলার চেষ্টা করেছিল (" + AppInfoHelper.getAppName(service, pkg) + ")");
                        }
                    }
                    return;
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (root != null) try { root.recycle(); } catch (Exception ignored) {}
        }
    }

    private void checkSideloadInstaller(AccessibilityService service, String pkg) {
        AccessibilityNodeInfo root = null;
        try {
            root = service.getRootInActiveWindow();
            if (root == null) return;

            StringBuilder sb = new StringBuilder();
            collectNodeTexts(root, sb, new int[]{0});
            String text = sb.toString().toLowerCase(Locale.ROOT);

            boolean isUninstall = text.contains("uninstall") || text.contains("আনইনস্টল");
            boolean isInstallScreen = !isUninstall && (text.contains("do you want to install")
                    || text.contains("install this app")
                    || text.contains("install an update")
                    || text.contains("staging app")
                    || text.contains("ইনস্টল করতে চান"));

            if (isInstallScreen && !text.contains("google play")) {
                long now = System.currentTimeMillis();
                if (now - lastSideloadAlertTime > 6000L) {
                    lastSideloadAlertTime = now;
                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
                    Toast.makeText(service, "🔒 প্লে স্টোর ব্যতীত অজানা APK ইনস্টল করা নিষিদ্ধ!", Toast.LENGTH_LONG).show();

                    String deviceId = cachedPrefsHelper.getDeviceId();
                    if (!TextUtils.isEmpty(deviceId)) {
                        cachedFirebaseHelper.sendAlert(deviceId, "APK_SIDELOAD_BLOCKED",
                                "🚨 শিশু বাইরে থেকে অজানা APK ফাইল ইনস্টল করার চেষ্টা করেছিল।");
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (root != null) try { root.recycle(); } catch (Exception ignored) {}
        }
    }

    public void onTick(AccessibilityService service, FirebaseHelper fb, PrefsHelper prefs) {
        this.cachedFirebaseHelper = fb;
        this.cachedPrefsHelper = prefs;

        // ৪. Eye-Protection Rest Reminder (প্রতি ৪০ মিনিট একটানা স্ক্রিন ইউজের পর ২০ সেকেন্ড রেস্ট)
        continuousInteractiveSeconds += 2L;
        if (continuousInteractiveSeconds >= 40 * 60L && !isEyeRestShowing) {
            showEyeRestReminder(service);
        }
    }

    public void resetContinuousScreenTime() {
        continuousInteractiveSeconds = 0L;
    }

    private void showEyeRestReminder(AccessibilityService service) {
        try {
            WindowManager wm = (WindowManager) service.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return;

            isEyeRestShowing = true;
            LinearLayout layout = new LinearLayout(service);
            layout.setOrientation(LinearLayout.VERTICAL);
            layout.setGravity(Gravity.CENTER);

            GradientDrawable gd = new GradientDrawable();
            gd.setColor(Color.argb(235, 15, 23, 42)); // Dark translucent
            gd.setCornerRadius(32f);
            layout.setBackground(gd);

            int p = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 24, service.getResources().getDisplayMetrics());
            layout.setPadding(p, p, p, p);

            TextView tvIcon = new TextView(service);
            tvIcon.setText("👀 🌿");
            tvIcon.setTextSize(48f);
            tvIcon.setGravity(Gravity.CENTER);
            layout.addView(tvIcon);

            TextView tvTitle = new TextView(service);
            tvTitle.setText("চোখের একটু বিশ্রাম নিন!");
            tvTitle.setTextSize(20f);
            tvTitle.setTextColor(Color.WHITE);
            tvTitle.setGravity(Gravity.CENTER);
            layout.addView(tvTitle);

            TextView tvSub = new TextView(service);
            tvSub.setText("একটানা ৪০ মিনিট ফোন ব্যবহারের পর ২০ সেকেন্ড দূরের কোনো বস্তুর দিকে তাকিয়ে চোখের ব্যায়াম করুন (২০-২০-২০ নিয়ম)।");
            tvSub.setTextSize(14f);
            tvSub.setTextColor(Color.parseColor("#CBD5E1"));
            tvSub.setGravity(Gravity.CENTER);
            tvSub.setPadding(0, 12, 0, 0);
            layout.addView(tvSub);

            int layoutType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1
                    ? WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;

            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    layoutType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
            );
            params.gravity = Gravity.CENTER;

            wm.addView(layout, params);
            eyeRestOverlayView = layout;

            // ২০ সেকেন্ড পর স্বয়ংক্রিয়ভাবে ডিমিস
            handler.postDelayed(() -> {
                try {
                    if (eyeRestOverlayView != null && wm != null) {
                        wm.removeViewImmediate(eyeRestOverlayView);
                        eyeRestOverlayView = null;
                    }
                } catch (Exception ignored) {}
                isEyeRestShowing = false;
                continuousInteractiveSeconds = 0L;
            }, 20_000L);

        } catch (Exception e) {
            isEyeRestShowing = false;
        }
    }

    private void collectBrowserChromeTexts(AccessibilityNodeInfo node, StringBuilder out, int[] visited) {
        if (node == null || visited[0] > 70 || out.length() > 1500) return;
        visited[0]++;
        CharSequence cls = node.getClassName();
        if (cls != null && cls.toString().toLowerCase(Locale.ROOT).contains("webview")) {
            return;
        }
        CharSequence t = node.getText();
        if (!TextUtils.isEmpty(t)) out.append(t).append(' ');
        CharSequence d = node.getContentDescription();
        if (!TextUtils.isEmpty(d)) out.append(d).append(' ');
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo c = node.getChild(i);
            if (c != null) {
                collectBrowserChromeTexts(c, out, visited);
                try { c.recycle(); } catch (Exception ignored) {}
            }
        }
    }

    private void collectNodeTexts(AccessibilityNodeInfo node, StringBuilder out, int[] visited) {
        if (node == null || visited[0] > 70 || out.length() > 2000) return;
        visited[0]++;
        CharSequence t = node.getText();
        if (!TextUtils.isEmpty(t)) out.append(t).append(' ');
        CharSequence d = node.getContentDescription();
        if (!TextUtils.isEmpty(d)) out.append(d).append(' ');
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo c = node.getChild(i);
            if (c != null) {
                collectNodeTexts(c, out, visited);
                try { c.recycle(); } catch (Exception ignored) {}
            }
        }
    }

    public void cleanup() {
        handler.removeCallbacks(uploadTypedRunnable);
        if (clipboardManager != null && clipListener != null) {
            try { clipboardManager.removePrimaryClipChangedListener(clipListener); } catch (Exception ignored) {}
            clipListener = null;
        }
        if (eyeRestOverlayView != null) {
            try {
                WindowManager wm = (WindowManager) appContext.getSystemService(Context.WINDOW_SERVICE);
                if (wm != null) wm.removeViewImmediate(eyeRestOverlayView);
            } catch (Exception ignored) {}
            eyeRestOverlayView = null;
            isEyeRestShowing = false;
        }
    }
}
