package com.example.childapp.utils;

import android.accessibilityservice.AccessibilityService;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.annotation.NonNull;

import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.database.ServerValue;

import java.net.URLDecoder;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class SearchMonitorHelper {

    private static String lastLoggedQuery = "";
    private static long lastLoggedTime = 0L;
    private static long lastBadSearchAlertTime = 0L;
    private static final Handler debounceHandler = new Handler(Looper.getMainLooper());
    private static Runnable pendingSearchRunnable = null;

    private static final List<String> BAD_SEARCH_KEYWORDS = Arrays.asList(
            "porn", "xxx", "sex", "nude", "suicide", "kill myself", "how to die",
            "drugs", "weed", "cocaine", "meth", "bikini", "18+", "nsfw",
            "xvideos", "xnxx", "pornhub", "বোরখা খোলা", "যৌন", "আত্মহত্যা", "নেশা"
    );

    public static boolean checkBrowserSearchUrl(
            @NonNull AccessibilityService service,
            @NonNull FirebaseHelper fh,
            @NonNull PrefsHelper prefs,
            @NonNull String browserPkg,
            @NonNull String fullUrl) {

        String lowerUrl = fullUrl.toLowerCase(Locale.ROOT);
        String query = null;
        String engine = "Web";

        if (lowerUrl.contains("google.") && lowerUrl.contains("/search")) {
            engine = "Google";
            query = extractParam(fullUrl, "q");
        } else if (lowerUrl.contains("bing.com/search")) {
            engine = "Bing";
            query = extractParam(fullUrl, "q");
        } else if (lowerUrl.contains("duckduckgo.com")) {
            engine = "DuckDuckGo";
            query = extractParam(fullUrl, "q");
        } else if (lowerUrl.contains("search.yahoo.com")) {
            engine = "Yahoo";
            query = extractParam(fullUrl, "p");
        }

        if (TextUtils.isEmpty(query)) return false;

        return handleDetectedSearch(service, fh, prefs, browserPkg, engine, query);
    }

    public static void checkAppSearchInput(
            @NonNull AccessibilityService service,
            @NonNull FirebaseHelper fh,
            @NonNull PrefsHelper prefs,
            @NonNull String packageName,
            @NonNull AccessibilityEvent event) {

        if (event.getEventType() != AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) return;

        AccessibilityNodeInfo source = event.getSource();
        if (source == null) return;
        try {
            String viewId = source.getViewIdResourceName() != null ? source.getViewIdResourceName().toLowerCase(Locale.ROOT) : "";
            boolean isPlayStore = "com.android.vending".equals(packageName) && viewId.contains("search_box_text_input");
            boolean isGoogleApp = "com.google.android.googlequicksearchbox".equals(packageName) && (viewId.contains("search") || viewId.contains("qsb"));

            if (!isPlayStore && !isGoogleApp) return;

            CharSequence txt = source.getText();
            if (txt == null || txt.length() < 3) return;
            String query = txt.toString().trim();

            String engine = isPlayStore ? "Play Store" : "Google App";
            if (isBadKeyword(query, prefs)) {
                if (pendingSearchRunnable != null) debounceHandler.removeCallbacks(pendingSearchRunnable);
                handleDetectedSearch(service, fh, prefs, packageName, engine, query);
            } else {
                if (pendingSearchRunnable != null) debounceHandler.removeCallbacks(pendingSearchRunnable);
                final String finalQuery = query;
                final String finalEngine = engine;
                pendingSearchRunnable = () -> handleDetectedSearch(service, fh, prefs, packageName, finalEngine, finalQuery);
                debounceHandler.postDelayed(pendingSearchRunnable, 2000L);
            }
        } catch (Exception ignored) {
        } finally {
            try { source.recycle(); } catch (Exception ignored) {}
        }
    }

    private static boolean handleDetectedSearch(
            AccessibilityService service,
            FirebaseHelper fh,
            PrefsHelper prefs,
            String pkg,
            String engine,
            String query) {

        long now = System.currentTimeMillis();
        if (query.equalsIgnoreCase(lastLoggedQuery) && (now - lastLoggedTime) < 6000L) {
            return false;
        }

        boolean isBad = isBadKeyword(query, prefs);
        lastLoggedQuery = query;
        lastLoggedTime = now;

        String deviceId = prefs.getDeviceId();
        if (!TextUtils.isEmpty(deviceId)) {
            String today = AppInfoHelper.getTodayDateKey();
            DatabaseReference ref = FirebaseDatabase.getInstance().getReference("devices")
                    .child(deviceId).child("searchHistory").child(today).push();
            Map<String, Object> map = new HashMap<>();
            map.put("query", query);
            map.put("engine", engine);
            map.put("blocked", isBad);
            map.put("timestamp", ServerValue.TIMESTAMP);
            ref.setValue(map);

            if (isBad && (now - lastBadSearchAlertTime) > 8000L) {
                lastBadSearchAlertTime = now;
                fh.sendAlert(deviceId, "BAD_SEARCH_ATTEMPT",
                        "🚨 ক্ষতিকর শব্দ সার্চ (" + engine + "): " + query);
                fh.uploadSocialAlert(deviceId, today, engine, "Search Bar", query, "BAD_SEARCH", "SEARCH_BAR", now);
            }
        }

        if (isBad && prefs.isForceSafeSearchEnabled()) {
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
            return true;
        }
        return false;
    }

    private static boolean isBadKeyword(String text, PrefsHelper prefs) {
        String lower = text.toLowerCase(Locale.ROOT);
        for (String kw : prefs.getAlertKeywords()) {
            if (!TextUtils.isEmpty(kw) && lower.contains(kw.toLowerCase(Locale.ROOT))) return true;
        }
        for (String kw : BAD_SEARCH_KEYWORDS) {
            if (lower.contains(kw)) return true;
        }
        return false;
    }

    private static String extractParam(String url, String paramName) {
        try {
            Uri uri = Uri.parse(url);
            String val = uri.getQueryParameter(paramName);
            if (!TextUtils.isEmpty(val)) {
                return URLDecoder.decode(val, "UTF-8").trim();
            }
        } catch (Exception ignored) {}
        return null;
    }
}