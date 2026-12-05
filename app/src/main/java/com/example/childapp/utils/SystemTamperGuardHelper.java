package com.example.childapp.utils;

import android.accessibilityservice.AccessibilityService;
import android.os.Build;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import androidx.annotation.NonNull;

import java.util.List;
import java.util.Locale;

public class SystemTamperGuardHelper {

    public static final String TAMPER_NONE = null;
    public static final String TAMPER_UNINSTALL = "UNINSTALL";
    public static final String TAMPER_SETTINGS_PROTECT = "SETTINGS_PROTECT";
    public static final String TAMPER_NETWORK_SETTINGS = "NETWORK_SETTINGS";
    public static final String TAMPER_PLAYSTORE = "PLAYSTORE";

    public static boolean isPowerMenuDialogVisible(
            @NonNull AccessibilityService service,
            @NonNull AccessibilityEvent event,
            @NonNull String pkg) {

        if (event.getText() != null) {
            StringBuilder evText = new StringBuilder();
            for (CharSequence cs : event.getText()) {
                if (cs != null) evText.append(cs.toString().toLowerCase(Locale.ROOT)).append(" ");
            }
            if (matchesPowerKeywords(evText.toString())) return true;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            try {
                List<AccessibilityWindowInfo> windows = service.getWindows();
                if (windows != null) {
                    for (AccessibilityWindowInfo win : windows) {
                        if (win == null) continue;
                        AccessibilityNodeInfo winRoot = win.getRoot();
                        if (winRoot != null) {
                            String wPkg = winRoot.getPackageName() != null ? winRoot.getPackageName().toString() : "";
                            boolean isSysWin = "android".equals(wPkg)
                                    || wPkg.contains("systemui")
                                    || wPkg.contains("power")
                                    || wPkg.contains("globalactions")
                                    || wPkg.contains("hwstartupguide");
                            boolean found = isSysWin && scanWindowForPowerKeywords(winRoot);
                            safeRecycle(winRoot);
                            if (found) return true;
                        }
                    }
                }
            } catch (Exception ignored) {}
        }

        if (!"android".equals(pkg) && !pkg.contains("systemui")
                && !pkg.contains("power") && !pkg.contains("globalactions")) {
            return false;
        }

        AccessibilityNodeInfo root = null;
        try {
            root = service.getRootInActiveWindow();
            if (root != null) {
                return scanWindowForPowerKeywords(root);
            }
        } catch (Exception ignored) {
        } finally {
            safeRecycle(root);
        }
        return false;
    }

    private static boolean scanWindowForPowerKeywords(AccessibilityNodeInfo root) {
        String[] powerTexts = {
                "power off", "restart", "reboot", "emergency mode", "lockdown",
                "slide to power off", "tap to power off", "shut down", "shutdown",
                "পাওয়ার বন্ধ", "রিস্টার্ট", "বন্ধ করুন", "পুনরায় চালু"
        };
        for (String kw : powerTexts) {
            List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(kw);
            if (nodes != null && !nodes.isEmpty()) {
                for (AccessibilityNodeInfo n : nodes) safeRecycle(n);
                return true;
            }
        }
        return false;
    }

    private static boolean matchesPowerKeywords(String text) {
        if (TextUtils.isEmpty(text)) return false;
        return text.contains("power off") || text.contains("restart")
                || text.contains("reboot") || text.contains("shut down")
                || text.contains("shutdown") || text.contains("পাওয়ার বন্ধ")
                || text.contains("রিস্টার্ট") || text.contains("বন্ধ করুন");
    }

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
                || packageName.contains("oplus.wirelesssettings")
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

            if ((prefs.isBlockWifiToggleEnabled() || prefs.isBlockDataToggleEnabled()) && isSettingsOrSecurity) {
                if (prefs.isBlockWifiToggleEnabled() && (screen.contains("wi-fi") || screen.contains("wlan"))) {
                    return TAMPER_NETWORK_SETTINGS;
                }
                if (prefs.isBlockDataToggleEnabled() && (screen.contains("mobile network")
                        || screen.contains("mobile data")
                        || screen.contains("sim card")
                        || screen.contains("airplane mode")
                        || screen.contains("personal hotspot")
                        || screen.contains("portable hotspot"))) {
                    return TAMPER_NETWORK_SETTINGS;
                }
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