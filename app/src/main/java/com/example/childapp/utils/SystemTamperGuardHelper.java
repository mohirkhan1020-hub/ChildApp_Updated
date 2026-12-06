package com.example.childapp.utils;

import android.accessibilityservice.AccessibilityService;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.annotation.NonNull;

import java.util.Locale;

public class SystemTamperGuardHelper {

    public static final String TAMPER_NONE = null;
    public static final String TAMPER_UNINSTALL = "UNINSTALL";
    public static final String TAMPER_SETTINGS_PROTECT = "SETTINGS_PROTECT";
    public static final String TAMPER_PLAYSTORE = "PLAYSTORE";

    public static String checkTamperScreen(
            @NonNull AccessibilityService service,
            @NonNull PrefsHelper prefs,
            @NonNull String packageName) {

        if (!prefs.isSetupComplete() && !PermissionHelper.hasAllPermissions(service)) {
            return TAMPER_NONE;
        }

        if (prefs.isGuardPlayStoreEnabled() && "com.android.vending".equals(packageName)) {
            return TAMPER_PLAYSTORE;
        }

        boolean isInstaller = packageName.contains("packageinstaller")
                || packageName.contains("oplus.appdetail")
                || packageName.contains("miui.packageinstaller");

        boolean isSettingsOrSecurity = packageName.equals("com.android.settings")
                || packageName.contains("oplus.settings")
                || packageName.contains("miui.securitycenter")
                || packageName.contains("coloros.safecenter")
                || packageName.contains("oplus.safecenter")
                || packageName.contains("huawei.systemmanager")
                || packageName.contains("hihonor.systemmanager");

        if (!isInstaller && !isSettingsOrSecurity) {
            return TAMPER_NONE;
        }

        AccessibilityNodeInfo root = null;
        try {
            root = service.getRootInActiveWindow();
            if (root == null) return TAMPER_NONE;

            StringBuilder sb = new StringBuilder();
            collectScreenText(root, sb, new int[]{0});
            String screen = sb.toString().toLowerCase(Locale.ROOT);

            boolean mentionsChildApp = screen.contains("child guard")
                    || screen.contains("childapp")
                    || screen.contains("com.example.childapp");

            if (prefs.isPreventUninstallEnabled()) {
                if (isInstaller && (mentionsChildApp || screen.contains("uninstall"))) {
                    return TAMPER_UNINSTALL;
                }
                if (mentionsChildApp && (screen.contains("uninstall")
                        || screen.contains("force stop")
                        || screen.contains("clear data")
                        || screen.contains("clear storage")
                        || screen.contains("deactivate")
                        || screen.contains("disable")
                        || screen.contains("device admin")
                        || screen.contains("accessibility")
                        || screen.contains("app info"))) {
                    return TAMPER_UNINSTALL;
                }
                if (screen.contains("device admin") || screen.contains("device administrators")
                        || screen.contains("downloaded apps") || screen.contains("accessibility")) {
                    if (mentionsChildApp || screen.contains("deactivate")) {
                        return TAMPER_UNINSTALL;
                    }
                }
            }

            if (prefs.isGuardSettingsEnabled() && mentionsChildApp) {
                return TAMPER_SETTINGS_PROTECT;
            }

            if (prefs.isGuardSettingsEnabled() && screen.contains("developer options")) {
                return TAMPER_SETTINGS_PROTECT;
            }
        } catch (Exception ignored) {
        } finally {
            safeRecycle(root);
        }

        return TAMPER_NONE;
    }

    private static void collectScreenText(AccessibilityNodeInfo node, StringBuilder sb, int[] visited) {
        if (node == null || visited[0] > 70 || sb.length() > 2500) return;
        visited[0]++;
        CharSequence t = node.getText();
        if (!TextUtils.isEmpty(t)) sb.append(t).append(' ');
        CharSequence d = node.getContentDescription();
        if (!TextUtils.isEmpty(d)) sb.append(d).append(' ');
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                collectScreenText(child, sb, visited);
                safeRecycle(child);
            }
        }
    }

    private static void safeRecycle(AccessibilityNodeInfo node) {
        if (node != null) {
            try { node.recycle(); } catch (Exception ignored) {}
        }
    }
}