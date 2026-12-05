// Created with Wevlo Studio
package com.example.childapp.utils;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class QuickSettingsGuardHelper {

    private final Context context;
    private final WindowManager windowManager;
    private final List<View> activeShieldViews = new ArrayList<>();
    private final List<Rect> activeRects = new ArrayList<>();
    private long lastToastMs = 0L;

    public QuickSettingsGuardHelper(@NonNull Context context, @NonNull WindowManager windowManager) {
        this.context = context.getApplicationContext();
        this.windowManager = windowManager;
    }

    public void updateQuickSettingsShields(
            List<AccessibilityNodeInfo> systemUiRoots,
            boolean lockWifi,
            boolean lockData,
            boolean lockPowerSaver) {

        if ((!lockWifi && !lockData && !lockPowerSaver) || systemUiRoots == null || systemUiRoots.isEmpty()) {
            clearShields();
            return;
        }

        List<Rect> targetRects = new ArrayList<>();
        int screenW = context.getResources().getDisplayMetrics().widthPixels;
        int screenH = context.getResources().getDisplayMetrics().heightPixels;

        for (AccessibilityNodeInfo root : systemUiRoots) {
            if (root == null) continue;
            collectProtectedTileRects(root, lockWifi, lockData, lockPowerSaver, targetRects, screenW, screenH, new int[]{0});
        }

        if (targetRects.isEmpty()) {
            clearShields();
            return;
        }

        List<Rect> merged = deduplicateRects(targetRects);
        if (sameRectList(merged, activeRects)) {
            return;
        }

        clearShields();
        for (Rect r : merged) {
            addShieldAt(r);
        }
        activeRects.addAll(merged);
    }

    private void collectProtectedTileRects(
            AccessibilityNodeInfo node,
            boolean lockWifi,
            boolean lockData,
            boolean lockPowerSaver,
            List<Rect> outRects,
            int screenW,
            int screenH,
            int[] visited) {

        if (node == null || visited[0] > 200) return;
        visited[0]++;

        String viewId = node.getViewIdResourceName() != null
                ? node.getViewIdResourceName().toLowerCase(Locale.ROOT) : "";
        String text = node.getText() != null
                ? node.getText().toString().toLowerCase(Locale.ROOT) : "";
        String desc = node.getContentDescription() != null
                ? node.getContentDescription().toString().toLowerCase(Locale.ROOT) : "";
        String combined = (text + " " + desc + " " + viewId).trim();

        boolean matchWifi = lockWifi && isWifiTileText(combined);
        boolean matchData = lockData && isDataOrAirplaneTileText(combined);
        boolean matchPower = lockPowerSaver && isPowerTileText(combined);

        if (matchWifi || matchData || matchPower) {
            AccessibilityNodeInfo targetNode = findClickableAncestor(node);
            Rect r = new Rect();
            (targetNode != null ? targetNode : node).getBoundsInScreen(r);
            if (targetNode != null && targetNode != node) {
                try { targetNode.recycle(); } catch (Exception ignored) {}
            }

            if (r.width() >= 70 && r.height() >= 70
                    && r.width() <= (int) (screenW * 0.92f)
                    && r.height() <= (int) (screenH * 0.35f)
                    && r.top >= 60 && r.bottom <= screenH) {
                outRects.add(r);
                return;
            }
        }

        int childCount = node.getChildCount();
        for (int i = 0; i < childCount; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                collectProtectedTileRects(child, lockWifi, lockData, lockPowerSaver, outRects, screenW, screenH, visited);
                try { child.recycle(); } catch (Exception ignored) {}
            }
        }
    }

    private AccessibilityNodeInfo findClickableAncestor(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo current = node;
        for (int depth = 0; depth < 3; depth++) {
            if (current.isClickable()) {
                return current == node ? node : current;
            }
            AccessibilityNodeInfo parent = current.getParent();
            if (current != node) {
                try { current.recycle(); } catch (Exception ignored) {}
            }
            if (parent == null) break;
            current = parent;
        }
        if (current != node) {
            try { current.recycle(); } catch (Exception ignored) {}
        }
        return null;
    }

    private boolean isWifiTileText(String s) {
        if (TextUtils.isEmpty(s)) return false;
        return s.contains("wi-fi") || s.contains("wifi") || s.contains("wlan")
                || s.contains("internet") || s.contains("ওয়াইফাই") || s.contains("ওয়াই-ফাই")
                || s.contains("qs_tile_wifi") || s.contains("wifi_tile");
    }

    private boolean isDataOrAirplaneTileText(String s) {
        if (TextUtils.isEmpty(s)) return false;
        return s.contains("mobile data") || s.contains("cellular") || s.contains("sim data")
                || s.contains("airplane") || s.contains("flight mode") || s.contains("hotspot")
                || s.contains("tethering") || s.contains("মোবাইল ডেটা") || s.contains("বিমান মোড")
                || s.contains("হটস্পট") || s.contains("qs_tile_cell") || s.contains("qs_tile_data")
                || s.contains("mobile_data") || s.contains("data_tile") || s.contains("cell_tile")
                || s.contains("airplane_mode");
    }

    private boolean isPowerTileText(String s) {
        if (TextUtils.isEmpty(s)) return false;
        return s.contains("ultra power") || s.contains("super power")
                || s.contains("power saving") || s.contains("power saver")
                || s.contains("power boost");
    }

    private void addShieldAt(Rect r) {
        try {
            FrameLayout shield = new FrameLayout(context);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.argb(42, 15, 23, 42));
            bg.setCornerRadius(24f);
            bg.setStroke(2, Color.argb(95, 239, 68, 68));
            shield.setBackground(bg);

            TextView lockBadge = new TextView(context);
            lockBadge.setText("🔒");
            lockBadge.setTextSize(11f);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.TOP | Gravity.END;
            lp.setMargins(0, 6, 8, 0);
            shield.addView(lockBadge, lp);

            shield.setOnClickListener(v -> {
                long now = System.currentTimeMillis();
                if (now - lastToastMs > 2000L) {
                    lastToastMs = now;
                    Toast.makeText(context, "🔒 প্যারেন্ট এই কন্ট্রোলটি লক করে রেখেছেন", Toast.LENGTH_SHORT).show();
                }
            });

            int layoutType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1
                    ? WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;

            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    r.width(),
                    r.height(),
                    layoutType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
            );
            params.gravity = Gravity.TOP | Gravity.START;
            params.x = r.left;
            params.y = r.top;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                params.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }

            windowManager.addView(shield, params);
            activeShieldViews.add(shield);
        } catch (Exception ignored) {}
    }

    private List<Rect> deduplicateRects(List<Rect> input) {
        List<Rect> out = new ArrayList<>();
        for (Rect r : input) {
            boolean duplicate = false;
            for (Rect existing : out) {
                if (Rect.intersects(existing, r)) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) out.add(r);
        }
        return out;
    }

    private boolean sameRectList(List<Rect> a, List<Rect> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            if (!a.get(i).equals(b.get(i))) return false;
        }
        return true;
    }

    public void clearShields() {
        for (View v : activeShieldViews) {
            try {
                windowManager.removeViewImmediate(v);
            } catch (Exception ignored) {}
        }
        activeShieldViews.clear();
        activeRects.clear();
    }
}