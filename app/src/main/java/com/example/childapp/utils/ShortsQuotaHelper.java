package com.example.childapp.utils;

import android.accessibilityservice.AccessibilityService;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.annotation.NonNull;

import java.util.Locale;

public class ShortsQuotaHelper {

    private static long lastBlockActionMs = 0L;

    public interface BlockCallback {
        void onBlockRequired(String pkg);
    }

    public static void checkAndEnforce(
            @NonNull AccessibilityService service,
            @NonNull PrefsHelper prefs,
            @NonNull String pkg,
            boolean isTicker,
            @NonNull BlockCallback callback) {

        if (prefs.isPinBypassActive(pkg)) return;
        String today = AppInfoHelper.getTodayDateKey();

        // 1. TikTok Quota
        if ("com.zhiliaoapp.musically".equals(pkg) || "com.ss.android.ugc.trill".equals(pkg)) {
            int q = prefs.getTiktokQuotaMin();
            if (q >= 0) { // -1 means unlimited
                if (isTicker) prefs.addTodayTiktokSeconds(today, 2L);
                long used = prefs.getTodayTiktokSeconds(today);
                if (q == 0 || used >= (q * 60L)) {
                    triggerBlock(service, pkg, callback);
                }
            }
            return;
        }

        // 2. Snapchat Spotlight Quota
        if ("com.snapchat.android".equals(pkg)) {
            int q = prefs.getSnapchatSpotlightQuotaMin();
            if (q >= 0 && isSpotlightActive(service)) {
                if (isTicker) prefs.addTodaySnapchatSeconds(today, 2L);
                long used = prefs.getTodaySnapchatSeconds(today);
                if (q == 0 || used >= (q * 60L)) {
                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
                    triggerBlock(service, pkg, callback);
                }
            }
            return;
        }

        // 3. Facebook Watch / Reels Quota
        if ("com.facebook.katana".equals(pkg)) {
            int q = prefs.getFbWatchQuotaMin();
            if (q >= 0 && isFbWatchOrReelsActive(service)) {
                if (isTicker) prefs.addTodayFbWatchSeconds(today, 2L);
                long used = prefs.getTodayFbWatchSeconds(today);
                if (q == 0 || used >= (q * 60L)) {
                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
                    triggerBlock(service, pkg, callback);
                }
            }
            return;
        }
    }

    private static void triggerBlock(AccessibilityService service, String pkg, BlockCallback cb) {
        long now = System.currentTimeMillis();
        if (now - lastBlockActionMs > 1800L) {
            lastBlockActionMs = now;
            cb.onBlockRequired(pkg);
        }
    }

    private static boolean isSpotlightActive(AccessibilityService service) {
        AccessibilityNodeInfo root = null;
        try {
            root = service.getRootInActiveWindow();
            if (root == null) return false;
            return scanForKeywords(root, new String[]{"spotlight"}, new int[]{0});
        } catch (Exception e) {
            return false;
        } finally {
            if (root != null) try { root.recycle(); } catch (Exception ignored) {}
        }
    }

    private static boolean isFbWatchOrReelsActive(AccessibilityService service) {
        AccessibilityNodeInfo root = null;
        try {
            root = service.getRootInActiveWindow();
            if (root == null) return false;
            return scanForKeywords(root, new String[]{"reels player", "watch and scroll", "video player"}, new int[]{0});
        } catch (Exception e) {
            return false;
        } finally {
            if (root != null) try { root.recycle(); } catch (Exception ignored) {}
        }
    }

    private static boolean scanForKeywords(AccessibilityNodeInfo node, String[] keywords, int[] visited) {
        if (node == null || visited[0] > 50) return false;
        visited[0]++;
        CharSequence d = node.getContentDescription();
        CharSequence t = node.getText();
        String s = ((d != null ? d.toString() : "") + " " + (t != null ? t.toString() : "")).toLowerCase(Locale.ROOT);
        for (String k : keywords) {
            if (s.contains(k)) return true;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                boolean found = scanForKeywords(child, keywords, visited);
                try { child.recycle(); } catch (Exception ignored) {}
                if (found) return true;
            }
        }
        return false;
    }
}
