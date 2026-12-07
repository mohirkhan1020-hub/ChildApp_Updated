package com.example.childapp.services;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.animation.ObjectAnimator;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import android.graphics.PixelFormat;
import android.hardware.HardwareBuffer;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Base64;
import android.util.Log;
import android.view.ContextThemeWrapper;
import android.view.Display;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import com.example.childapp.R;
import com.example.childapp.activities.BlockScreenActivity;
import com.example.childapp.activities.LinkDeviceActivity;
import com.example.childapp.activities.ScreenCaptureConsentActivity;
import com.example.childapp.utils.ActivityTimelineHelper;
import com.example.childapp.utils.AppInfoHelper;
import com.example.childapp.utils.ChildHardwareSensorHelper;
import com.example.childapp.utils.ChildSyncManager;
import com.example.childapp.utils.DeepMonitoringHelper;
import com.example.childapp.utils.FirebaseHelper;
import com.example.childapp.utils.MediaWatcherHelper;
import com.example.childapp.utils.PermissionHelper;
import com.example.childapp.utils.PrefsHelper;
import com.example.childapp.utils.QuickSettingsGuardHelper;
import com.example.childapp.utils.SearchMonitorHelper;
import com.example.childapp.utils.ShortsQuotaHelper;
import com.example.childapp.utils.SystemTamperGuardHelper;
import com.google.android.material.button.MaterialButton;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.database.ValueEventListener;

import java.io.ByteArrayOutputStream;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

public class AppBlockService extends AccessibilityService {

    private static final String TAG = "AppBlockService";

    public static final String EXTRA_BLOCKED_PACKAGE = "extra_blocked_package";
    public static final String EXTRA_BLOCK_REASON = "extra_block_reason";

    public static final String REASON_APP_BLOCKED = "APP_BLOCKED";
    public static final String REASON_SLEEP_SCHEDULE = "SLEEP_SCHEDULE";
    public static final String REASON_DAILY_LIMIT = "DAILY_LIMIT";
    public static final String REASON_APP_TIME_LIMIT = "APP_TIME_LIMIT";
    public static final String REASON_TAMPER_GUARD = "TAMPER_GUARD";
    public static final String REASON_WEB_BLOCKED = "WEB_BLOCKED";
    public static final String REASON_WEB_TIME_LIMIT = "WEB_TIME_LIMIT";
    public static final String REASON_INSTANT_BLOCK = "INSTANT_BLOCK";
    public static final String REASON_APP_APPROVAL_PENDING = "APP_APPROVAL_PENDING";
    public static final String REASON_REELS_QUOTA_EXCEEDED = "REELS_QUOTA_EXCEEDED";
    public static final String REASON_POWER_MENU_BLOCKED = "POWER_MENU_BLOCKED";
    public static final String REASON_NETWORK_TOGGLE_BLOCKED = "NETWORK_TOGGLE_BLOCKED";
    public static final String REASON_GOOGLE_SEARCH_BLOCKED = "GOOGLE_SEARCH_BLOCKED";
    public static final String REASON_APP_SCHEDULE = "APP_SCHEDULE";

    private static final long BLOCK_COOLDOWN_MS = 1200L;
    private static final long USAGE_CHECK_INTERVAL_MS = 30_000L;
    private static final Pattern SEX_WORD_PATTERN = Pattern.compile("(^|[^a-z0-9])sex([^a-z0-9]|$)");

    private static final List<String> DEFAULT_SOCIAL_KEYWORDS = Arrays.asList(
            "suicide", "kill myself", "want to die", "self harm", "cut myself",
            "send nudes", "nude", "porn", "xxx", "sex video", "drug", "weed",
            "cocaine", "meth", "bully", "kill you", "hate you", "die",
            "আত্মহত্যা", "মরে যাব", "বাঁচতে চাই না", "গালি", "নেশা", "মাদক"
    );

    private static final Map<String, Long> SHARED_CHAT_DEDUP =
            Collections.synchronizedMap(new LinkedHashMap<String, Long>(120, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
                    return size() > 110;
                }
            });

    public static boolean markChatSeenIfNew(String appName, String partner, String message) {
        if (TextUtils.isEmpty(message)) return false;
        String key = (appName != null ? appName : "") + "|" + (partner != null ? partner : "") + "|" + message.trim();
        long now = System.currentTimeMillis();
        synchronized (SHARED_CHAT_DEDUP) {
            Long prev = SHARED_CHAT_DEDUP.get(key);
            if (prev != null && (now - prev) < 60_000L) {
                return false;
            }
            SHARED_CHAT_DEDUP.put(key, now);
            return true;
        }
    }

    private static volatile boolean mediaProjectionStreaming = false;
    private static volatile AppBlockService activeInstance = null;

    public static void setMediaProjectionStreaming(boolean active) {
        mediaProjectionStreaming = active;
    }

    public static AppBlockService getInstance() {
        return activeInstance;
    }

    private PrefsHelper prefsHelper;
    private FirebaseHelper firebaseHelper;
    private MediaWatcherHelper mediaWatcherHelper;
    private QuickSettingsGuardHelper quickSettingsGuardHelper;
    private WindowManager windowManager;
    private PowerManager powerManager;

    private ValueEventListener settingsListener;
    private ValueEventListener requestListener;
    private ValueEventListener approvalsListener;
    private ValueEventListener commandsListener;
    private DatabaseReference approvalsRef;
    private BroadcastReceiver linkReceiver;
    private boolean listenersAttached = false;

    private final Set<String> blockedAppsCache = new HashSet<>();
    private final Set<String> studyAppsCache = new HashSet<>();
    private final Map<String, Integer> perAppLimitsCache = new HashMap<>();
    private final List<String> multiSchedulesCache = new ArrayList<>();
    private final Map<String, Long> appUsageCache = new HashMap<>();
    private final Set<String> essentialWhitelist = new HashSet<>();

    private final Set<String> blockedDomainsCache = new HashSet<>();
    private final Set<String> allowedDomainsCache = new HashSet<>();
    private final Set<String> blockedCategoriesCache = new HashSet<>();
    private final Set<String> alertKeywordsCache = new HashSet<>();
    private boolean blockAdultSites = true;
    private boolean webWhitelistMode = false;

    private String lastCapturedTypedText = "";
    private String activeChatPartner = "";
    private String seededChatPartner = "";
    private long lastTypedTime = 0L;
    private String lastSentMessageText = "";
    private long lastOutgoingSentTime = 0L;
    private long lastWaScreenScanTime = 0L;

    private String lastBlockedUrl = "";
    private long lastBlockedUrlTime = 0L;
    private String lastLoggedWebUrl = "";
    private long lastWebLogTime = 0L;

    private String lastLoggedYtTitle = "";
    private String lastLoggedYtSearch = "";
    private long lastYtLogTime = 0L;
    private long lastShortsActionTime = 0L;
    private long lastReelsCheckEventTime = 0L;
    private long lastSocialScanTime = 0L;
    private long lastContentBlockCheckTime = 0L;
    private String currentForegroundPkg = "";

    private String lastBlockedPackage = "";
    private long lastBlockLaunchTime = 0L;
    private volatile long lastUsageCheckTime = 0L;
    private final AtomicBoolean usageRefreshing = new AtomicBoolean(false);
    private long lastTamperAlertTime = 0L;
    private long lastPowerAlertTime = 0L;
    private long lastGoogleBypassAlertTime = 0L;
    private volatile int dynamicStudyBonusMin = 0;

    private volatile boolean accessibilityScreenMirror = false;
    private long lastScreenshotTime = 0L;
    private long screenshotThrottleMs = 1500L;
    private int consecutiveScreenshotFailures = 0;
    private boolean projectionFallbackTriggered = false;
    private long lastScreenOffStatusTime = 0L;
    private volatile long lastHandledScreenSnapReqId = -1L;

    private Boolean lastWifiCmdState = null;
    private long lastWifiCmdTime = 0L;

    private final ExecutorService imageExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService usageExecutor = Executors.newSingleThreadExecutor();

    private final Set<String> seenOnScreenMessages = Collections.newSetFromMap(
            new LinkedHashMap<String, Boolean>(160, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                    return size() > 150;
                }
            });

    private final Map<String, Long> recentSocialAlerts = new LinkedHashMap<String, Long>(30, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
            return size() > 25;
        }
    };

    private View overlayView = null;
    private String currentOverlayKey = "";
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final Runnable mediaWatcherRunnable = new Runnable() {
        @Override
        public void run() {
            if (mediaWatcherHelper != null && prefsHelper != null && prefsHelper.isDeviceLinked()) {
                mediaWatcherHelper.scanRecentWhatsAppMedia();
            }
            mainHandler.postDelayed(this, 15_000L);
        }
    };

    private final Runnable liveTickerRunnable = new Runnable() {
        @Override
        public void run() {
            boolean screenOn = powerManager == null || powerManager.isInteractive();
            if (screenOn && prefsHelper != null && prefsHelper.isDeviceLinked()) {
                String today = AppInfoHelper.getTodayDateKey();
                String livePkg = resolveActiveWindowPackage();
                if (!TextUtils.isEmpty(livePkg) && !livePkg.equals(getPackageName())) {
                    currentForegroundPkg = livePkg;
                }
                String targetPkg = currentForegroundPkg;

                if (!TextUtils.isEmpty(targetPkg)
                        && !isEssentialPackage(targetPkg)
                        && !prefsHelper.isPinBypassActive(targetPkg)) {
                    if (prefsHelper.isInstantBlockEnabled() && !isCriticalCallOrSelf(targetPkg)) {
                        blockAppNow(targetPkg, REASON_INSTANT_BLOCK);
                    } else {
                        String reason = checkBlockCondition(targetPkg);
                        if (reason != null) {
                            blockAppNow(targetPkg, reason);
                        }
                    }
                }

                if (isReelsOrShortsApp(targetPkg)) {
                    checkShortsAndReelsLive(true);
                }

                if (PermissionHelper.isDeviceAdminActive(AppBlockService.this)) {
                    DeepMonitoringHelper.getInstance(AppBlockService.this).onTick(AppBlockService.this, firebaseHelper, prefsHelper);
                }
                ShortsQuotaHelper.checkAndEnforce(AppBlockService.this, prefsHelper, targetPkg, true, pkg -> {
                    blockAppNow(pkg, REASON_REELS_QUOTA_EXCEEDED);
                });

                if (AppInfoHelper.isBrowserPackage(targetPkg)
                        && !prefsHelper.isPinBypassActive(targetPkg)) {
                    prefsHelper.addTodayWebSeconds(today, 2L);
                    int webLimitMin = prefsHelper.getWebTimeLimitMin();
                    if (webLimitMin > 0 && (prefsHelper.getTodayWebSeconds(today) / 60L) >= webLimitMin) {
                        blockAppNow(targetPkg, REASON_WEB_TIME_LIMIT);
                    }
                }

                if (accessibilityScreenMirror && !mediaProjectionStreaming) {
                    captureAccessibilityScreenFrame();
                }
            } else if (!screenOn) {
                DeepMonitoringHelper.getInstance(AppBlockService.this).resetContinuousScreenTime();
                if (accessibilityScreenMirror && !mediaProjectionStreaming && prefsHelper != null && prefsHelper.isDeviceLinked()) {
                    long now = System.currentTimeMillis();
                    if (now - lastScreenOffStatusTime > 6000L) {
                        lastScreenOffStatusTime = now;
                        firebaseHelper.updateStreamStatus(prefsHelper.getDeviceId(), "screen",
                                "WAITING", "Child phone screen is OFF / Locked");
                    }
                }
            }
            mainHandler.postDelayed(this, 2000L);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        activeInstance = this;
        prefsHelper = new PrefsHelper(this);
        firebaseHelper = new FirebaseHelper(this);
        mediaWatcherHelper = new MediaWatcherHelper(this);
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (windowManager != null) {
            quickSettingsGuardHelper = new QuickSettingsGuardHelper(this, windowManager);
        }
        powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        initEssentialWhitelist();
        DeepMonitoringHelper.getInstance(this).init(this, firebaseHelper, prefsHelper);
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        activeInstance = this;
        try {
            AccessibilityServiceInfo info = getServiceInfo();
            if (info != null) {
                info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                        | AccessibilityEvent.TYPE_WINDOWS_CHANGED
                        | AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                        | AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
                        | AccessibilityEvent.TYPE_VIEW_CLICKED
                        | AccessibilityEvent.TYPE_VIEW_LONG_CLICKED
                        | AccessibilityEvent.TYPE_VIEW_SCROLLED;
                info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC;
                info.flags = AccessibilityServiceInfo.DEFAULT
                        | AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                        | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                        | AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
                info.notificationTimeout = 100;
                setServiceInfo(info);
            }
        } catch (Exception e) {
            Log.e(TAG, "setServiceInfo failed: " + e.getMessage());
        }

        prefsHelper.setServiceRunning(true);
        loadCachesFromPrefs();

        if (linkReceiver == null) {
            linkReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    firebaseHelper.ensureSignedIn(ok -> {
                        if (ok) attachAllListeners(true);
                    });
                }
            };
            ContextCompat.registerReceiver(this, linkReceiver,
                    new IntentFilter(LinkDeviceActivity.ACTION_DEVICE_LINKED),
                    ContextCompat.RECEIVER_NOT_EXPORTED);
        }

        mainHandler.removeCallbacks(mediaWatcherRunnable);
        mainHandler.postDelayed(mediaWatcherRunnable, 10_000L);

        mainHandler.removeCallbacks(liveTickerRunnable);
        mainHandler.postDelayed(liveTickerRunnable, 2000L);

        firebaseHelper.ensureSignedIn(ok -> {
            if (ok) {
                if (prefsHelper.isDeviceLinked()) {
                    attachAllListeners(false);
                } else {
                    firebaseHelper.tryRestoreDeviceLink(restoredId -> {
                        if (!TextUtils.isEmpty(restoredId)) {
                            attachAllListeners(true);
                        }
                    });
                }
            }
        });
    }

    private void attachAllListeners(boolean forceReattach) {
        if (!prefsHelper.isDeviceLinked()) return;
        ChildSyncManager.getInstance(this).start();
        if (listenersAttached && !forceReattach) return;
        listenersAttached = true;
        attachSettingsListener();
        attachRequestListener();
        attachAppApprovalListener();
        attachCommandsListener();
    }

    private void loadCachesFromPrefs() {
        blockedAppsCache.clear();
        blockedAppsCache.addAll(prefsHelper.getBlockedApps());
        studyAppsCache.clear();
        studyAppsCache.addAll(prefsHelper.getStudyApps());
        perAppLimitsCache.clear();
        perAppLimitsCache.putAll(prefsHelper.getPerAppLimits());
        multiSchedulesCache.clear();
        multiSchedulesCache.addAll(prefsHelper.getMultiSchedules());
        blockAdultSites = prefsHelper.isBlockAdultSitesEnabled();
        webWhitelistMode = prefsHelper.isWebWhitelistMode();
        blockedDomainsCache.clear();
        blockedDomainsCache.addAll(prefsHelper.getBlockedDomains());
        blockedCategoriesCache.clear();
        blockedCategoriesCache.addAll(prefsHelper.getBlockedWebCategories());
        alertKeywordsCache.clear();
        alertKeywordsCache.addAll(prefsHelper.getAlertKeywords());
    }

    private void initEssentialWhitelist() {
        essentialWhitelist.add(getPackageName());
        essentialWhitelist.add("com.android.systemui");
        essentialWhitelist.add("com.android.dialer");
        essentialWhitelist.add("com.google.android.dialer");
        essentialWhitelist.add("com.samsung.android.dialer");
        essentialWhitelist.add("com.samsung.android.incallui");
        essentialWhitelist.add("com.android.server.telecom");
        essentialWhitelist.add("com.android.phone");
        essentialWhitelist.add("com.google.android.inputmethod.latin");
        essentialWhitelist.add("com.samsung.android.honeyboard");
        essentialWhitelist.add("com.android.permissioncontroller");
        essentialWhitelist.add("com.google.android.permissioncontroller");
        essentialWhitelist.add("com.samsung.android.permissioncontroller");
    }

    private void attachCommandsListener() {
        if (!prefsHelper.isDeviceLinked()) return;
        String deviceId = prefsHelper.getDeviceId();
        if (TextUtils.isEmpty(deviceId)) return;

        if (commandsListener != null) {
            firebaseHelper.removeCommandsListener(deviceId, commandsListener);
        }

        commandsListener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                Boolean netBlk = snapshot.child("blockNetworkToggles").getValue(Boolean.class);
                if (netBlk != null) {
                    prefsHelper.setBlockNetworkTogglesEnabled(netBlk);
                    if (!netBlk && quickSettingsGuardHelper != null) {
                        mainHandler.post(() -> quickSettingsGuardHelper.clearShields());
                    }
                }
                Boolean wifiBlk = snapshot.child("blockWifiToggle").getValue(Boolean.class);
                if (wifiBlk != null) prefsHelper.setBlockWifiToggleEnabled(wifiBlk);
                Boolean dataBlk = snapshot.child("blockDataToggle").getValue(Boolean.class);
                if (dataBlk != null) prefsHelper.setBlockDataToggleEnabled(dataBlk);
                Boolean psBlk = snapshot.child("blockPowerSaverToggle").getValue(Boolean.class);
                if (psBlk != null) prefsHelper.setBlockPowerSaverToggleEnabled(psBlk);
                Boolean pwrBlk = snapshot.child("blockPowerMenu").getValue(Boolean.class);
                if (pwrBlk != null) prefsHelper.setBlockPowerMenuEnabled(pwrBlk);
                Boolean gsCmd = snapshot.child("guardSettings").getValue(Boolean.class);
                if (gsCmd != null) prefsHelper.setGuardSettingsEnabled(gsCmd);
                Boolean gpCmd = snapshot.child("guardPlayStore").getValue(Boolean.class);
                if (gpCmd != null) prefsHelper.setGuardPlayStoreEnabled(gpCmd);
                Boolean alCmd = snapshot.child("autoLockNewApps").getValue(Boolean.class);
                if (alCmd != null) prefsHelper.setAutoLockNewApps(alCmd);

                Boolean wifiCmd = snapshot.child("wifiState").getValue(Boolean.class);
                Long wifiCmdTimeObj = snapshot.child("wifiStateTime").getValue(Long.class);
                long wifiCmdTime = wifiCmdTimeObj != null ? wifiCmdTimeObj : 0L;
                if (wifiCmd != null) {
                    boolean changed = (lastWifiCmdState != null && !wifiCmd.equals(lastWifiCmdState))
                            || (wifiCmdTime > lastWifiCmdTime && wifiCmdTime > 0);
                    if (lastWifiCmdState == null && wifiCmdTime == 0L) {
                        lastWifiCmdState = wifiCmd;
                    } else if (changed) {
                        lastWifiCmdState = wifiCmd;
                        if (wifiCmdTime > 0) lastWifiCmdTime = wifiCmdTime;
                        handleRemoteWifiCommand(deviceId, wifiCmd);
                    }
                }

                boolean instant = Boolean.TRUE.equals(snapshot.child("instantBlock").getValue(Boolean.class));
                boolean prevInstant = prefsHelper.isInstantBlockEnabled();
                prefsHelper.setInstantBlockEnabled(instant);
                if (instant && !prevInstant) {
                    firebaseHelper.uploadEvent(deviceId, AppInfoHelper.getTodayDateKey(),
                            "INSTANT_BLOCK", "Instant Block Enabled", "Parent froze device remotely");
                    if (!isEssentialPackage(currentForegroundPkg)) {
                        blockAppNow(TextUtils.isEmpty(currentForegroundPkg) ? "device" : currentForegroundPkg,
                                REASON_INSTANT_BLOCK);
                    } else {
                        mainHandler.post(() -> showBlockOverlay("device", REASON_INSTANT_BLOCK));
                    }
                } else if (!instant && prevInstant) {
                    mainHandler.post(() -> {
                        if (overlayView != null && currentOverlayKey.endsWith("|" + REASON_INSTANT_BLOCK)) {
                            removeBlockOverlay();
                        }
                    });
                }

                DataSnapshot mirrorSnap = snapshot.child("screenMirror");
                boolean mirrorActive = false;
                String mirrorMode = "AUTO";
                if (mirrorSnap.getValue() instanceof Boolean) {
                    mirrorActive = Boolean.TRUE.equals(mirrorSnap.getValue(Boolean.class));
                } else if (mirrorSnap.exists()) {
                    mirrorActive = Boolean.TRUE.equals(mirrorSnap.child("active").getValue(Boolean.class));
                    String m = mirrorSnap.child("mode").getValue(String.class);
                    if (!TextUtils.isEmpty(m)) mirrorMode = m;
                }

                DataSnapshot snapCmd = snapshot.child("snapshot");
                if (snapCmd.exists()) {
                    String snapType = snapCmd.child("type").getValue(String.class);
                    Long reqIdObj = snapCmd.child("reqId").getValue(Long.class);
                    long reqId = reqIdObj != null ? reqIdObj : 0L;
                    if ("SCREEN".equalsIgnoreCase(snapType) && reqId != lastHandledScreenSnapReqId) {
                        lastHandledScreenSnapReqId = reqId;
                        takeSilentScreenSnapshot(deviceId);
                    }
                }
                DataSnapshot refreshTimeCmd = snapshot.child("refreshTimeline");
                if (refreshTimeCmd.exists()) {
                    ActivityTimelineHelper.uploadTodayTimeline(AppBlockService.this, deviceId, AppInfoHelper.getTodayDateKey());
                    FirebaseDatabase.getInstance().getReference("commands").child(deviceId).child("refreshTimeline").removeValue();
                }

                boolean shouldUseAccessibility = mirrorActive
                        && !"PROJECTION".equalsIgnoreCase(mirrorMode)
                        && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R;
                boolean prevAccMirror = accessibilityScreenMirror;
                accessibilityScreenMirror = shouldUseAccessibility;

                if (!mirrorActive) {
                    consecutiveScreenshotFailures = 0;
                    projectionFallbackTriggered = false;
                    if (prevAccMirror && !mediaProjectionStreaming) {
                        firebaseHelper.clearLiveStream(deviceId, "screen");
                    }
                } else if (shouldUseAccessibility && !mediaProjectionStreaming) {
                    if (!prevAccMirror) {
                        consecutiveScreenshotFailures = 0;
                        projectionFallbackTriggered = false;
                        firebaseHelper.updateStreamStatus(deviceId, "screen", "STARTING", "Starting Silent Mirror...");
                    }
                    captureAccessibilityScreenFrame();
                }
            }

            @Override
            public void onCancelled(@NonNull DatabaseError error) {}
        };
        firebaseHelper.listenToCommands(deviceId, commandsListener);
    }

    @SuppressWarnings("deprecation")
    private void handleRemoteWifiCommand(String deviceId, boolean enable) {
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null) return;
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                wm.setWifiEnabled(enable);
                firebaseHelper.sendAlert(deviceId, "REMOTE_WIFI",
                        enable ? "📶 প্যারেন্ট রিমোটলি Wi-Fi চালু করেছেন।" : "📶 প্যারেন্ট রিমোটলি Wi-Fi বন্ধ করেছেন।");
            } else {
                boolean currentOn = wm.isWifiEnabled();
                if (currentOn != enable) {
                    try {
                        Intent panel = new Intent(Settings.Panel.ACTION_WIFI);
                        panel.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(panel);
                    } catch (Exception e) {
                        try {
                            Intent wifiSettings = new Intent(Settings.ACTION_WIFI_SETTINGS);
                            wifiSettings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            startActivity(wifiSettings);
                        } catch (Exception ignored) {}
                    }
                    mainHandler.post(() -> Toast.makeText(this,
                            enable ? "প্যারেন্ট Wi-Fi চালু করতে বলেছেন" : "প্যারেন্ট Wi-Fi বন্ধ করতে বলেছেন",
                            Toast.LENGTH_LONG).show());
                }
            }
        } catch (Exception ignored) {}
    }

    private void attachSettingsListener() {
        if (!prefsHelper.isDeviceLinked()) return;
        String deviceId = prefsHelper.getDeviceId();
        if (TextUtils.isEmpty(deviceId)) return;

        if (settingsListener != null) {
            firebaseHelper.removeSettingsListener(deviceId, settingsListener);
        }

        settingsListener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                Set<String> newBlocked = parsePackageSet(snapshot.child("blockedApps"));
                blockedAppsCache.clear();
                blockedAppsCache.addAll(newBlocked);
                prefsHelper.setBlockedApps(newBlocked);

                for (String pendingPkg : prefsHelper.getPendingApprovalApps()) {
                    if (!newBlocked.contains(pendingPkg)) {
                        prefsHelper.removePendingApprovalApp(pendingPkg);
                    }
                }

                Set<String> newStudy = parsePackageSet(snapshot.child("studyApps"));
                studyAppsCache.clear();
                studyAppsCache.addAll(newStudy);
                prefsHelper.setStudyApps(newStudy);

                Map<String, Integer> newLimits = new HashMap<>();
                for (DataSnapshot c : snapshot.child("perAppLimits").getChildren()) {
                    if (c.getKey() != null && c.getValue() instanceof Number) {
                        int min = ((Number) c.getValue()).intValue();
                        if (min > 0) newLimits.put(FirebaseHelper.unsanitizePackageKey(c.getKey()), min);
                    }
                }
                perAppLimitsCache.clear();
                perAppLimitsCache.putAll(newLimits);
                prefsHelper.setPerAppLimits(newLimits);

                List<String> newSchedules = new ArrayList<>();
                for (DataSnapshot c : snapshot.child("schedules").getChildren()) {
                    Object start = c.child("start").getValue();
                    Object end = c.child("end").getValue();
                    Object days = c.child("days").getValue();
                    if (start != null && end != null) {
                        newSchedules.add(start.toString() + "|" + end.toString() + "|" + (days != null ? days.toString() : "ALL"));
                    }
                }
                multiSchedulesCache.clear();
                multiSchedulesCache.addAll(newSchedules);
                prefsHelper.setMultiSchedules(newSchedules);

                List<String> newAppSchedules = new ArrayList<>();
                for (DataSnapshot c : snapshot.child("appSchedules").getChildren()) {
                    String p = c.child("pkg").getValue(String.class);
                    String st = c.child("start").getValue(String.class);
                    String en = c.child("end").getValue(String.class);
                    String dy = c.child("days").getValue(String.class);
                    if (!TextUtils.isEmpty(p) && !TextUtils.isEmpty(st) && !TextUtils.isEmpty(en)) {
                        newAppSchedules.add(p + "|" + st + "|" + en + "|" + (dy != null ? dy : "ALL"));
                    }
                }
                prefsHelper.setAppSpecificSchedules(newAppSchedules);

                DataSnapshot tamperSnap = snapshot.child("antiTamper");
                if (tamperSnap.exists()) {
                    Boolean gs = tamperSnap.child("guardSettings").getValue(Boolean.class);
                    Boolean gp = tamperSnap.child("guardPlayStore").getValue(Boolean.class);
                    Boolean al = tamperSnap.child("autoLockNewApps").getValue(Boolean.class);
                    Boolean pu = tamperSnap.child("preventUninstall").getValue(Boolean.class);
                    Boolean bn = tamperSnap.child("blockNetworkToggles").getValue(Boolean.class);
                    Boolean bw = tamperSnap.child("blockWifiToggle").getValue(Boolean.class);
                    Boolean bd = tamperSnap.child("blockDataToggle").getValue(Boolean.class);
                    Boolean bps = tamperSnap.child("blockPowerSaverToggle").getValue(Boolean.class);
                    Boolean bp = tamperSnap.child("blockPowerMenu").getValue(Boolean.class);
                    Boolean awp = tamperSnap.child("alertWrongPin").getValue(Boolean.class);
                    Boolean aam = tamperSnap.child("alertAirplaneMode").getValue(Boolean.class);
                    Boolean asr = tamperSnap.child("alertSimRemoved").getValue(Boolean.class);
                    Boolean adr = tamperSnap.child("alertDeviceReboot").getValue(Boolean.class);

                    if (gs != null) prefsHelper.setGuardSettingsEnabled(gs);
                    if (gp != null) prefsHelper.setGuardPlayStoreEnabled(gp);
                    if (al != null) prefsHelper.setAutoLockNewApps(al);
                    if (pu != null) prefsHelper.setPreventUninstallEnabled(pu);
                    if (bn != null) {
                        prefsHelper.setBlockNetworkTogglesEnabled(bn);
                        if (!bn && quickSettingsGuardHelper != null) {
                            mainHandler.post(() -> quickSettingsGuardHelper.clearShields());
                        }
                    }
                    if (bw != null) prefsHelper.setBlockWifiToggleEnabled(bw);
                    if (bd != null) prefsHelper.setBlockDataToggleEnabled(bd);
                    if (bps != null) prefsHelper.setBlockPowerSaverToggleEnabled(bps);
                    if (bp != null) prefsHelper.setBlockPowerMenuEnabled(bp);
                    if (awp != null) prefsHelper.setAlertWrongPinEnabled(awp);
                    if (aam != null) prefsHelper.setAlertAirplaneModeEnabled(aam);
                    if (asr != null) prefsHelper.setAlertSimRemovedEnabled(asr);
                    if (adr != null) prefsHelper.setAlertRebootEnabled(adr);
                }

                Boolean blockGoogle = snapshot.child("blockGoogleSearch").getValue(Boolean.class);
                if (blockGoogle != null) {
                    prefsHelper.setBlockGoogleSearchEnabled(blockGoogle);
                }

                DataSnapshot webSnap = snapshot.child("webSafety");
                if (webSnap.exists()) {
                    Boolean adult = webSnap.child("blockAdultSites").getValue(Boolean.class);
                    blockAdultSites = (adult == null) || adult;
                    prefsHelper.setBlockAdultSitesEnabled(blockAdultSites);

                    Boolean wl = webSnap.child("whitelistMode").getValue(Boolean.class);
                    webWhitelistMode = Boolean.TRUE.equals(wl);
                    prefsHelper.setWebWhitelistMode(webWhitelistMode);

                    Set<String> domains = new HashSet<>();
                    for (DataSnapshot d : webSnap.child("blockedDomains").getChildren()) {
                        Object val = d.getValue();
                        if (val instanceof String) domains.add(((String) val).trim().toLowerCase(Locale.ROOT));
                    }
                    blockedDomainsCache.clear();
                    blockedDomainsCache.addAll(domains);
                    prefsHelper.setBlockedDomains(domains);

                    Set<String> allowed = new HashSet<>();
                    for (DataSnapshot d : webSnap.child("allowedDomains").getChildren()) {
                        Object val = d.getValue();
                        if (val instanceof String) allowed.add(((String) val).trim().toLowerCase(Locale.ROOT));
                    }
                    allowedDomainsCache.clear();
                    allowedDomainsCache.addAll(allowed);

                    Set<String> cats = new HashSet<>();
                    for (DataSnapshot c : webSnap.child("categories").getChildren()) {
                        Object val = c.getValue();
                        if (val instanceof String) cats.add(((String) val).trim().toUpperCase(Locale.US));
                        else if (val instanceof Boolean && Boolean.TRUE.equals(val) && c.getKey() != null) {
                            cats.add(c.getKey().trim().toUpperCase(Locale.US));
                        }
                    }
                    blockedCategoriesCache.clear();
                    blockedCategoriesCache.addAll(cats);
                    prefsHelper.setBlockedWebCategories(cats);
                }

                Object webLimitObj = snapshot.child("webTimeLimitMin").getValue();
                prefsHelper.setWebTimeLimitMin(webLimitObj instanceof Number ? ((Number) webLimitObj).intValue() : 0);

                Boolean monitorAll = snapshot.child("monitorAllNotifications").getValue(Boolean.class);
                if (monitorAll != null) prefsHelper.setMonitorAllNotificationsEnabled(monitorAll);

                Set<String> customKw = new HashSet<>();
                for (DataSnapshot k : snapshot.child("alertKeywords").getChildren()) {
                    Object val = k.getValue();
                    if (val instanceof String && !TextUtils.isEmpty(((String) val).trim())) {
                        customKw.add(((String) val).trim().toLowerCase(Locale.ROOT));
                    }
                }
                alertKeywordsCache.clear();
                alertKeywordsCache.addAll(customKw);
                prefsHelper.setAlertKeywords(customKw);

                Boolean unknownCall = snapshot.child("blockUnknownCalls").getValue(Boolean.class);
                if (unknownCall != null) prefsHelper.setBlockUnknownCallsEnabled(unknownCall);

                Object reelsObj = snapshot.child("reelsQuotaMin").getValue();
                if (reelsObj instanceof Number) {
                    prefsHelper.setReelsQuotaMin(((Number) reelsObj).intValue());
                }

                Object tkObj = snapshot.child("tiktokQuotaMin").getValue();
                prefsHelper.setTiktokQuotaMin(tkObj instanceof Number ? ((Number) tkObj).intValue() : -1);

                Object snapQObj = snapshot.child("snapchatSpotlightQuotaMin").getValue();
                prefsHelper.setSnapchatSpotlightQuotaMin(snapQObj instanceof Number ? ((Number) snapQObj).intValue() : -1);

                Object fbWatchObj = snapshot.child("fbWatchQuotaMin").getValue();
                prefsHelper.setFbWatchQuotaMin(fbWatchObj instanceof Number ? ((Number) fbWatchObj).intValue() : -1);

                Boolean safeSearch = snapshot.child("forceSafeSearch").getValue(Boolean.class);
                prefsHelper.setForceSafeSearchEnabled(safeSearch == null || safeSearch);

                Object limitObj = snapshot.child("dailyLimitMin").getValue();
                prefsHelper.setDailyLimitMin(limitObj instanceof Number ? ((Number) limitObj).intValue() : 0);

                Object startObj = snapshot.child("sleepStart").getValue();
                Object endObj = snapshot.child("sleepEnd").getValue();
                prefsHelper.setSleepStart(startObj != null ? startObj.toString() : "");
                prefsHelper.setSleepEnd(endObj != null ? endObj.toString() : "");

                Object pinObj = snapshot.child("pin").getValue();
                if (pinObj != null && !TextUtils.isEmpty(pinObj.toString())) {
                    prefsHelper.setParentPin(pinObj.toString());
                }

                prefsHelper.setLastSyncTime(System.currentTimeMillis());

                mainHandler.post(() -> {
                    String fg = !TextUtils.isEmpty(currentForegroundPkg) ? currentForegroundPkg : resolveActiveWindowPackage();
                    if (!TextUtils.isEmpty(fg) && !isEssentialPackage(fg) && !prefsHelper.isPinBypassActive(fg)) {
                        String reason = checkBlockCondition(fg);
                        if (reason != null) {
                            blockAppNow(fg, reason);
                        }
                    }
                });
            }

            @Override
            public void onCancelled(@NonNull DatabaseError error) {
                Log.e(TAG, "Settings listener error: " + error.getMessage());
            }
        };
        firebaseHelper.listenToSettings(deviceId, settingsListener);
    }

    private void attachRequestListener() {
        if (!prefsHelper.isDeviceLinked()) return;
        String deviceId = prefsHelper.getDeviceId();
        if (TextUtils.isEmpty(deviceId)) return;

        if (requestListener != null) {
            firebaseHelper.removeTimeRequestsListener(deviceId, requestListener);
        }

        requestListener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                String today = AppInfoHelper.getTodayDateKey();
                for (DataSnapshot req : snapshot.getChildren()) {
                    if ("appApprovals".equals(req.getKey())) continue;
                    String status = req.child("status").getValue(String.class);
                    if ("APPROVED".equals(status) && req.getKey() != null) {
                        String pkg = req.child("packageName").getValue(String.class);
                        String reason = req.child("reason").getValue(String.class);
                        Object minsObj = req.child("minutes").getValue();
                        int mins = minsObj instanceof Number ? ((Number) minsObj).intValue() : 15;

                        if ("CHORE_REWARD".equals(reason)) {
                            prefsHelper.addApprovedBonusMin(today, mins);
                            prefsHelper.setDailyLimitReached(false);
                        } else if (REASON_DAILY_LIMIT.equals(reason) || REASON_SLEEP_SCHEDULE.equals(reason)
                                || REASON_INSTANT_BLOCK.equals(reason)) {
                            prefsHelper.grantPinBypass(PrefsHelper.BYPASS_GLOBAL, mins * 60_000L);
                            prefsHelper.addApprovedBonusMin(today, mins);
                        } else if (!TextUtils.isEmpty(pkg)) {
                            prefsHelper.grantPinBypass(pkg, mins * 60_000L);
                        } else {
                            prefsHelper.grantPinBypass(PrefsHelper.BYPASS_GLOBAL, mins * 60_000L);
                        }

                        firebaseHelper.markRequestConsumed(deviceId, req.getKey());
                        mainHandler.post(() -> {
                            removeBlockOverlay();
                            Toast.makeText(AppBlockService.this,
                                    "প্যারেন্ট +" + mins + " মিনিট অনুমোদন করেছেন!", Toast.LENGTH_LONG).show();
                        });
                    }
                }
            }

            @Override
            public void onCancelled(@NonNull DatabaseError error) {}
        };
        firebaseHelper.listenToTimeRequests(deviceId, requestListener);
    }

    private void attachAppApprovalListener() {
        if (!prefsHelper.isDeviceLinked()) return;
        String deviceId = prefsHelper.getDeviceId();
        if (TextUtils.isEmpty(deviceId)) return;

        if (approvalsRef != null && approvalsListener != null) {
            approvalsRef.removeEventListener(approvalsListener);
        }

        approvalsRef = FirebaseDatabase.getInstance()
                .getReference("requests").child(deviceId).child("appApprovals");

        approvalsListener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                for (DataSnapshot c : snapshot.getChildren()) {
                    String status = c.child("status").getValue(String.class);
                    String pkg = c.child("packageName").getValue(String.class);
                    if (!TextUtils.isEmpty(pkg) && ("APPROVED".equals(status) || "REJECTED".equals(status))) {
                        prefsHelper.removePendingApprovalApp(pkg);
                        if ("APPROVED".equals(status)) {
                            mainHandler.post(() -> removeBlockOverlay());
                        }
                    }
                }
            }

            @Override
            public void onCancelled(@NonNull DatabaseError error) {}
        };
        approvalsRef.addValueEventListener(approvalsListener);
    }
  private String resolveActiveWindowPackage() {
        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
            if (root != null && root.getPackageName() != null) {
                return root.getPackageName().toString();
            }
        } catch (Exception ignored) {
        } finally {
            safeRecycle(root);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            try {
                List<AccessibilityWindowInfo> windows = getWindows();
                if (windows != null) {
                    for (AccessibilityWindowInfo w : windows) {
                        if (w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION) {
                            AccessibilityNodeInfo r = w.getRoot();
                            if (r != null) {
                                CharSequence p = r.getPackageName();
                                safeRecycle(r);
                                if (p != null) return p.toString();
                            }
                        }
                    }
                }
            } catch (Exception ignored) {}
        }
        return "";
    }

    private Set<String> parsePackageSet(DataSnapshot snap) {
        Set<String> set = new HashSet<>();
        if (snap == null || !snap.exists()) return set;
        for (DataSnapshot child : snap.getChildren()) {
            Object val = child.getValue();
            if (val instanceof String) {
                String s = ((String) val).trim();
                if (!TextUtils.isEmpty(s)) set.add(s);
            } else if (val instanceof Boolean && Boolean.TRUE.equals(val) && child.getKey() != null) {
                set.add(FirebaseHelper.unsanitizePackageKey(child.getKey()));
            }
        }
        return set;
    }

    private boolean isSetupSystemPackage(String pkg) {
        return "com.android.settings".equals(pkg)
                || "com.android.permissioncontroller".equals(pkg)
                || "com.google.android.permissioncontroller".equals(pkg)
                || "com.samsung.android.permissioncontroller".equals(pkg);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || prefsHelper == null || !prefsHelper.isDeviceLinked()) return;

        if (!listenersAttached) {
            firebaseHelper.ensureSignedIn(ok -> {
                if (ok) attachAllListeners(false);
            });
        }

        int eventType = event.getEventType();
        String packageName = extractForegroundPackage(event);
        if (TextUtils.isEmpty(packageName)) return;

        if (!packageName.equals(getPackageName())) {
            currentForegroundPkg = packageName;
        }

        if (isSetupSystemPackage(packageName)
                && (!PermissionHelper.isDeviceAdminActive(this) || !PermissionHelper.hasAllPermissions(this))) {
            if (quickSettingsGuardHelper != null) quickSettingsGuardHelper.clearShields();
            mainHandler.post(this::removeBlockOverlay);
            ChildHardwareSensorHelper.getInstance(this).hideTemporaryOverlays();
            return;
        }

        DeepMonitoringHelper.getInstance(this).onEvent(this, event, packageName, firebaseHelper, prefsHelper);
        if ("com.android.vending".equals(packageName) || "com.google.android.googlequicksearchbox".equals(packageName)) {
            SearchMonitorHelper.checkAppSearchInput(this, firebaseHelper, prefsHelper, packageName, event);
        }

        if ("com.android.systemui".equals(packageName)) {
            handleSystemUiGuards();
            return;
        } else if (quickSettingsGuardHelper != null && !packageName.equals(getPackageName())) {
            quickSettingsGuardHelper.clearShields();
        }

        if (prefsHelper.isInstantBlockEnabled()
                && !prefsHelper.isPinBypassActive(packageName)
                && !isCriticalCallOrSelf(packageName)) {
            if (packageName.equals(getDefaultLauncherPackage())) {
                mainHandler.post(() -> showBlockOverlay("device", REASON_INSTANT_BLOCK));
            } else {
                blockAppNow(packageName, REASON_INSTANT_BLOCK);
            }
            return;
        }

        if (packageName.equals(getDefaultLauncherPackage()) && !prefsHelper.isPinBypassActive(packageName)) {
            if (checkLauncherHomeSearchBypass(packageName)) {
                return;
            }
        }

        if (isEssentialPackage(packageName)) {
            return;
        }

        if (prefsHelper.getPendingApprovalApps().contains(packageName)) {
            blockAppNow(packageName, REASON_APP_APPROVAL_PENDING);
            return;
        }

        if (isGoogleSearchOrAssistantApp(packageName) && !prefsHelper.isPinBypassActive(packageName)) {
            boolean googleBlockedByDomain = blockedDomainsCache.contains("google.com")
                    || blockedDomainsCache.contains("www.google.com");
            if (prefsHelper.isBlockGoogleSearchEnabled()
                    || blockedAppsCache.contains(packageName)
                    || googleBlockedByDomain) {
                blockAppNow(packageName, REASON_GOOGLE_SEARCH_BLOCKED);
                return;
            }
            if (checkGoogleSearchForYouTubeBypass(packageName)) {
                return;
            }
        }

        if (isReelsOrShortsApp(packageName)) {
            long now = System.currentTimeMillis();
            if (now - lastReelsCheckEventTime > 600L) {
                lastReelsCheckEventTime = now;
                checkShortsAndReelsLive(false);
            }
        }

        if (isMessagingApp(packageName)) {
            handleMessagingAppCapture(event, packageName);
            if (eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
                    || eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
                return;
            }
        }

        if (isSocialOrContentApp(packageName)) {
            long now = System.currentTimeMillis();
            if (now - lastSocialScanTime > 2500L) {
                lastSocialScanTime = now;
                scanOnScreenSocialContent(packageName);
            }
        }

        if (AppInfoHelper.isBrowserPackage(packageName)) {
            int webLimitMin = prefsHelper.getWebTimeLimitMin();
            if (webLimitMin > 0 && !prefsHelper.isPinBypassActive(packageName)) {
                long usedWebMin = prefsHelper.getTodayWebSeconds(AppInfoHelper.getTodayDateKey()) / 60L;
                if (usedWebMin >= webLimitMin) {
                    blockAppNow(packageName, REASON_WEB_TIME_LIMIT);
                    return;
                }
            }
            if (checkAndFilterBrowserUrl(packageName)) {
                return;
            }
        }

        if (prefsHelper.isPinBypassActive(packageName)) {
            return;
        }

        String tamperType = SystemTamperGuardHelper.checkTamperScreen(this, prefsHelper, packageName);
        if (tamperType != null) {
            long now = System.currentTimeMillis();
            if (now - lastTamperAlertTime > 8000L) {
                lastTamperAlertTime = now;
                String msg = SystemTamperGuardHelper.TAMPER_UNINSTALL.equals(tamperType)
                        ? "সতর্কতা! শিশুর ফোনে Child Guard ডিলিট/আনইনস্টল বা বন্ধ করার চেষ্টা হয়েছে (" + packageName + ")"
                        : "সুরক্ষিত সেটিংস বা Play Store খোলার চেষ্টা (" + packageName + ")";
                firebaseHelper.logTamperAudit(prefsHelper.getDeviceId(), "TAMPER_" + tamperType, msg);
            }
            blockAppNow(packageName, REASON_TAMPER_GUARD);
            return;
        }

        if (eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                || eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            long now = System.currentTimeMillis();
            if (now - lastContentBlockCheckTime < 1000L) {
                return;
            }
            lastContentBlockCheckTime = now;
        }

        String blockReason = checkBlockCondition(packageName);
        if (blockReason != null) {
            blockAppNow(packageName, blockReason);
        }
    }

    private boolean isCriticalCallOrSelf(String pkg) {
        return getPackageName().equals(pkg)
                || "com.android.dialer".equals(pkg)
                || "com.google.android.dialer".equals(pkg)
                || "com.samsung.android.dialer".equals(pkg)
                || "com.samsung.android.incallui".equals(pkg)
                || "com.android.server.telecom".equals(pkg)
                || "com.android.phone".equals(pkg);
    }

    private void handleSystemUiGuards() {
        if (prefsHelper.isPinBypassActive(PrefsHelper.BYPASS_GLOBAL)
                || !PermissionHelper.isDeviceAdminActive(this)
                || !PermissionHelper.hasAllPermissions(this)) {
            if (quickSettingsGuardHelper != null) quickSettingsGuardHelper.clearShields();
            return;
        }
        List<AccessibilityNodeInfo> sysRoots = new ArrayList<>();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                List<AccessibilityWindowInfo> windows = getWindows();
                if (windows != null) {
                    for (AccessibilityWindowInfo w : windows) {
                        AccessibilityNodeInfo r = w.getRoot();
                        if (r != null) {
                            if ("com.android.systemui".equals(String.valueOf(r.getPackageName()))) {
                                sysRoots.add(r);
                            } else {
                                safeRecycle(r);
                            }
                        }
                    }
                }
            }
            if (sysRoots.isEmpty()) {
                AccessibilityNodeInfo active = getRootInActiveWindow();
                if (active != null) sysRoots.add(active);
            }
            if (sysRoots.isEmpty()) return;

            if (prefsHelper.isBlockPowerMenuEnabled()) {
                StringBuilder sb = new StringBuilder();
                for (AccessibilityNodeInfo r : sysRoots) {
                    collectNodeTexts(r, sb, new int[]{0});
                }
                String txt = sb.toString().toLowerCase(Locale.ROOT);
                boolean hasPower = txt.contains("power off") || txt.contains("shut down") || txt.contains("পাওয়ার অফ");
                boolean hasSecondary = txt.contains("restart") || txt.contains("reboot") || txt.contains("emergency") || txt.contains("lockdown");
                if (hasPower && hasSecondary) {
                    long now = System.currentTimeMillis();
                    if (now - lastPowerAlertTime > 8000L) {
                        lastPowerAlertTime = now;
                        firebaseHelper.logTamperAudit(prefsHelper.getDeviceId(),
                                "TAMPER_POWER_MENU", "শিশুর ফোনে Power Menu খোলার চেষ্টা প্রতিহত করা হয়েছে।");
                    }
                    performGlobalAction(GLOBAL_ACTION_BACK);
                    mainHandler.post(() -> showBlockOverlay("device", REASON_POWER_MENU_BLOCKED));
                    return;
                }
            }

            if (quickSettingsGuardHelper != null) {
                boolean masterQs = prefsHelper.isBlockNetworkTogglesEnabled();
                boolean lockWifi = masterQs && prefsHelper.isBlockWifiToggleEnabled();
                boolean lockData = masterQs && prefsHelper.isBlockDataToggleEnabled();
                boolean lockPs = masterQs && prefsHelper.isBlockPowerSaverToggleEnabled();
                if (lockWifi || lockData || lockPs) {
                    quickSettingsGuardHelper.updateQuickSettingsShields(sysRoots, lockWifi, lockData, lockPs);
                } else {
                    quickSettingsGuardHelper.clearShields();
                }
            }
        } catch (Exception ignored) {
        } finally {
            for (AccessibilityNodeInfo r : sysRoots) {
                safeRecycle(r);
            }
        }
    }

    private boolean isGoogleSearchOrAssistantApp(String pkg) {
        return "com.google.android.googlequicksearchbox".equals(pkg)
                || "com.google.android.apps.searchlite".equals(pkg);
    }

    private boolean isYouTubeRestricted() {
        return blockedAppsCache.contains("com.google.android.youtube")
                || blockedDomainsCache.contains("youtube.com")
                || blockedDomainsCache.contains("m.youtube.com")
                || blockedDomainsCache.contains("youtu.be")
                || prefsHelper.getReelsQuotaMin() <= 0;
    }

    private boolean checkLauncherHomeSearchBypass(String launcherPkg) {
        boolean googleBlocked = prefsHelper.isBlockGoogleSearchEnabled()
                || blockedDomainsCache.contains("google.com")
                || blockedDomainsCache.contains("www.google.com");

        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
            if (root == null) return false;

            AccessibilityNodeInfo focus = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            String focusedText = "";
            String focusedViewId = "";
            if (focus != null) {
                CharSequence ft = focus.getText();
                if (ft != null) focusedText = ft.toString().trim().toLowerCase(Locale.ROOT);
                String vid = focus.getViewIdResourceName();
                if (vid != null) focusedViewId = vid.toLowerCase(Locale.ROOT);
                safeRecycle(focus);
            }

            if (!TextUtils.isEmpty(focusedText)) {
                boolean isGoogleSearchWidget = focusedViewId.contains("google")
                        || focusedViewId.contains("qsb")
                        || focusedViewId.contains("search_widget")
                        || focusedText.contains("google.com");
                if (googleBlocked && isGoogleSearchWidget) {
                    performGlobalAction(GLOBAL_ACTION_HOME);
                    mainHandler.post(() -> showBlockOverlay(launcherPkg, REASON_GOOGLE_SEARCH_BLOCKED));
                    return true;
                }
                if (isYouTubeRestricted() && containsYouTubeBypassKeyword(focusedText)) {
                    performGlobalAction(GLOBAL_ACTION_HOME);
                    mainHandler.post(() -> showBlockOverlay(launcherPkg, REASON_APP_BLOCKED));
                    return true;
                }
            }

            if (isYouTubeRestricted()) {
                StringBuilder sb = new StringBuilder();
                collectNodeTexts(root, sb, new int[]{0});
                String screenText = sb.toString().toLowerCase(Locale.ROOT);
                if (screenText.contains("youtube.com") || screenText.contains("m.youtube.com")
                        || screenText.contains("youtu.be") || screenText.contains("watch on youtube")
                        || screenText.contains("youtube shorts")) {
                    performGlobalAction(GLOBAL_ACTION_HOME);
                    mainHandler.post(() -> showBlockOverlay(launcherPkg, REASON_APP_BLOCKED));
                    return true;
                }
            }
        } catch (Exception ignored) {
        } finally {
            safeRecycle(root);
        }
        return false;
    }

    private boolean checkGoogleSearchForYouTubeBypass(String packageName) {
        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
            if (root == null) return false;

            StringBuilder sb = new StringBuilder();
            collectNodeTexts(root, sb, new int[]{0});
            String fullText = sb.toString().toLowerCase(Locale.ROOT);

            for (String domain : blockedDomainsCache) {
                if (!TextUtils.isEmpty(domain) && fullText.contains(domain)) {
                    performGlobalAction(GLOBAL_ACTION_HOME);
                    mainHandler.post(() -> showBlockOverlay(packageName, REASON_WEB_BLOCKED));
                    return true;
                }
            }

            if (isYouTubeRestricted() && containsYouTubeBypassKeyword(fullText)) {
                long now = System.currentTimeMillis();
                if (now - lastGoogleBypassAlertTime > 8000L) {
                    lastGoogleBypassAlertTime = now;
                    firebaseHelper.logTamperAudit(prefsHelper.getDeviceId(),
                            "TAMPER_GOOGLE_YT_BYPASS", "Google Search-এর মাধ্যমে নিষিদ্ধ YouTube খোলার চেষ্টা প্রতিহত করা হয়েছে।");
                }
                performGlobalAction(GLOBAL_ACTION_HOME);
                mainHandler.post(() -> showBlockOverlay(packageName, REASON_APP_BLOCKED));
                return true;
            }
        } catch (Exception ignored) {
        } finally {
            safeRecycle(root);
        }
        return false;
    }

    private boolean containsYouTubeBypassKeyword(String text) {
        if (TextUtils.isEmpty(text)) return false;
        return text.contains("youtube.com") || text.contains("m.youtube.com")
                || text.contains("youtu.be") || text.contains("youtube shorts")
                || text.contains("watch on youtube") || text.contains("watch?v=")
                || text.contains("/shorts/")
                || (blockedAppsCache.contains("com.google.android.youtube") && text.contains("youtube"));
    }

    private void captureAccessibilityScreenFrame() {
        final String deviceId = prefsHelper.getDeviceId();
        if (TextUtils.isEmpty(deviceId) || mediaProjectionStreaming) return;

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return;
        }

        if (powerManager != null && !powerManager.isInteractive()) {
            long now = System.currentTimeMillis();
            if (now - lastScreenOffStatusTime > 6000L) {
                lastScreenOffStatusTime = now;
                firebaseHelper.updateStreamStatus(deviceId, "screen", "WAITING", "Child phone screen is OFF / Locked");
            }
            return;
        }

        long now = System.currentTimeMillis();
        if (now - lastScreenshotTime < screenshotThrottleMs) return;
        lastScreenshotTime = now;

        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
                @Override
                public void onSuccess(@NonNull ScreenshotResult screenshot) {
                    consecutiveScreenshotFailures = 0;
                    HardwareBuffer buffer = screenshot.getHardwareBuffer();
                    ColorSpace colorSpace = screenshot.getColorSpace() != null
                            ? screenshot.getColorSpace()
                            : ColorSpace.get(ColorSpace.Named.SRGB);
                    imageExecutor.execute(() -> {
                        Bitmap hwBitmap = null, swBitmap = null, scaled = null;
                        try {
                            if (!accessibilityScreenMirror || mediaProjectionStreaming) return;
                            hwBitmap = Bitmap.wrapHardwareBuffer(buffer, colorSpace);
                            if (hwBitmap == null) {
                                handleScreenshotFailure(deviceId, 1);
                                return;
                            }
                            swBitmap = hwBitmap.copy(Bitmap.Config.ARGB_8888, false);
                            if (swBitmap == null) {
                                handleScreenshotFailure(deviceId, 1);
                                return;
                            }
                            int targetW = 360;
                            int targetH = Math.max(240, (int) (swBitmap.getHeight() * (targetW / (float) Math.max(1, swBitmap.getWidth()))));
                            scaled = Bitmap.createScaledBitmap(swBitmap, targetW, targetH, true);
                            ByteArrayOutputStream baos = new ByteArrayOutputStream();
                            scaled.compress(Bitmap.CompressFormat.JPEG, 38, baos);
                            String b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);

                            if (!accessibilityScreenMirror || mediaProjectionStreaming) return;
                            Map<String, Object> extra = new HashMap<>();
                            extra.put("mode", "ACCESSIBILITY");
                            extra.put("foreground", currentForegroundPkg);
                            firebaseHelper.pushLiveFrame(deviceId, "screen", b64, extra);
                            firebaseHelper.updateStreamStatus(deviceId, "screen", "STREAMING", "Silent Mirror");
                        } catch (Exception e) {
                            firebaseHelper.updateStreamStatus(deviceId, "screen", "ERROR", "Encode: " + e.getMessage());
                        } finally {
                            if (scaled != null && scaled != swBitmap) scaled.recycle();
                            if (swBitmap != null) swBitmap.recycle();
                            if (hwBitmap != null) hwBitmap.recycle();
                            try { buffer.close(); } catch (Exception ignored) {}
                        }
                    });
                }

                @Override
                public void onFailure(int errorCode) {
                    handleScreenshotFailure(deviceId, errorCode);
                }
            });
        } catch (Exception e) {
            handleScreenshotFailure(deviceId, 2);
        }
    }

    private void handleScreenshotFailure(String deviceId, int errorCode) {
        if (!accessibilityScreenMirror || mediaProjectionStreaming) return;

        if (errorCode == 3) {
            screenshotThrottleMs = Math.min(2500L, screenshotThrottleMs + 300L);
            return;
        }
        if (errorCode == 5) {
            firebaseHelper.updateStreamStatus(deviceId, "screen", "WAITING",
                    "Protected/Lock screen active on child phone");
            return;
        }

        consecutiveScreenshotFailures++;
        if (errorCode == 2 || consecutiveScreenshotFailures >= 3) {
            if (!projectionFallbackTriggered && !ScreenCaptureConsentActivity.isConsentOpen) {
                projectionFallbackTriggered = true;
                accessibilityScreenMirror = false;
                firebaseHelper.updateStreamStatus(deviceId, "screen", "STARTING",
                        "Silent mirror unsupported; requesting HD Cast...");
                mainHandler.post(() -> {
                    try {
                        Intent i = new Intent(AppBlockService.this, ScreenCaptureConsentActivity.class);
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                        startActivity(i);
                    } catch (Exception e) {
                        firebaseHelper.updateStreamStatus(deviceId, "screen", "ERROR",
                                "Screenshot error " + errorCode + " (Switch to HD Cast mode)");
                    }
                });
            } else {
                firebaseHelper.updateStreamStatus(deviceId, "screen", "ERROR",
                        "Screenshot error code " + errorCode + " (Use HD Cast mode)");
            }
        }
    }

    private void scanOnScreenSocialContent(String packageName) {
        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
            if (root == null) return;
            StringBuilder buffer = new StringBuilder();
            collectNodeTexts(root, buffer, new int[]{0});
            String fullText = buffer.toString().trim();
            if (fullText.length() < 3) return;

            String matched = findMatchedKeyword(fullText);
            if (matched != null) {
                String appName = getCleanMessagingAppName(packageName);
                String dedupKey = appName + "|" + matched;
                long now = System.currentTimeMillis();
                Long prev = recentSocialAlerts.get(dedupKey);
                if (prev == null || (now - prev) > 120_000L) {
                    recentSocialAlerts.put(dedupKey, now);
                    String snippet = fullText.length() > 160 ? fullText.substring(0, 160) + "..." : fullText;
                    String partner = !TextUtils.isEmpty(activeChatPartner) ? activeChatPartner : appName;
                    firebaseHelper.uploadSocialAlert(prefsHelper.getDeviceId(),
                            AppInfoHelper.getTodayDateKey(), appName, partner,
                            snippet, matched, "ON_SCREEN", now);
                }
            }
        } catch (Exception ignored) {
        } finally {
            safeRecycle(root);
        }
    }

    private void collectNodeTexts(AccessibilityNodeInfo node, StringBuilder out, int[] visited) {
        if (node == null || visited[0] > 60 || out.length() > 1500) return;
        visited[0]++;
        CharSequence t = node.getText();
        if (!TextUtils.isEmpty(t) && t.length() > 2) out.append(t).append(' ');
        CharSequence d = node.getContentDescription();
        if (!TextUtils.isEmpty(d) && d.length() > 2) out.append(d).append(' ');
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                collectNodeTexts(child, out, visited);
                safeRecycle(child);
            }
        }
    }

    private String findMatchedKeyword(String text) {
        if (TextUtils.isEmpty(text)) return null;
        String lower = text.toLowerCase(Locale.ROOT);
        for (String kw : alertKeywordsCache) {
            if (!TextUtils.isEmpty(kw) && containsWholeOrPhrase(lower, kw)) return kw;
        }
        for (String kw : DEFAULT_SOCIAL_KEYWORDS) {
            if (containsWholeOrPhrase(lower, kw)) return kw;
        }
        return null;
    }

    private boolean containsWholeOrPhrase(String haystack, String needle) {
        if (needle.contains(" ")) return haystack.contains(needle);
        int idx = haystack.indexOf(needle);
        while (idx >= 0) {
            boolean leftOk = (idx == 0) || !Character.isLetterOrDigit(haystack.charAt(idx - 1));
            int end = idx + needle.length();
            boolean rightOk = (end >= haystack.length()) || !Character.isLetterOrDigit(haystack.charAt(end));
            if (leftOk && rightOk) return true;
            idx = haystack.indexOf(needle, idx + 1);
        }
        return false;
    }

    private boolean isReelsOrShortsApp(String pkg) {
        return "com.google.android.youtube".equals(pkg)
                || "com.instagram.android".equals(pkg)
                || "com.facebook.katana".equals(pkg);
    }

    private boolean isSocialOrContentApp(String pkg) {
        return isMessagingApp(pkg) || "com.google.android.youtube".equals(pkg)
                || "com.facebook.katana".equals(pkg) || "com.zhiliaoapp.musically".equals(pkg)
                || "com.ss.android.ugc.trill".equals(pkg) || "com.snapchat.android".equals(pkg)
                || AppInfoHelper.isBrowserPackage(pkg);
    }

    private AccessibilityNodeInfo findReelsAppRoot() {
        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
            if (root != null && root.getPackageName() != null
                    && isReelsOrShortsApp(root.getPackageName().toString())) {
                return root;
            }
            safeRecycle(root);
            root = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                List<AccessibilityWindowInfo> windows = getWindows();
                if (windows != null) {
                    for (AccessibilityWindowInfo w : windows) {
                        AccessibilityNodeInfo r = w.getRoot();
                        if (r != null) {
                            if (r.getPackageName() != null && isReelsOrShortsApp(r.getPackageName().toString())) {
                                return r;
                            }
                            safeRecycle(r);
                        }
                    }
                }
            }
        } catch (Exception ignored) {
            safeRecycle(root);
        }
        return null;
    }

    private void checkShortsAndReelsLive(boolean fromTicker) {
        AccessibilityNodeInfo root = findReelsAppRoot();
        if (root == null) return;
        try {
            String pkg = root.getPackageName() != null ? root.getPackageName().toString() : "";
            if (!isReelsOrShortsApp(pkg)) return;
            if ("com.google.android.youtube".equals(pkg)) logYouTubeActivity(root);
            if (prefsHelper.isPinBypassActive(pkg)) return;

            boolean inShortsPlayer = false;
            if ("com.google.android.youtube".equals(pkg)) inShortsPlayer = isYouTubeShortsPlayerActive(root);
            else if ("com.instagram.android".equals(pkg)) inShortsPlayer = isInstagramReelsActive(root);
            else if ("com.facebook.katana".equals(pkg)) inShortsPlayer = isFacebookReelsActive(root);

            if (inShortsPlayer) {
                String today = AppInfoHelper.getTodayDateKey();
                long quotaMin = prefsHelper.getReelsQuotaMin();
                long usedSec = prefsHelper.getTodayReelsSeconds(today);
                if (fromTicker) {
                    prefsHelper.addTodayReelsSeconds(today, 2L);
                    usedSec += 2L;
                }
                long now = System.currentTimeMillis();
                if (quotaMin <= 0 || usedSec >= (quotaMin * 60L)) {
                    if (now - lastShortsActionTime > 1400L) {
                        lastShortsActionTime = now;
                        performGlobalAction(GLOBAL_ACTION_BACK);
                        mainHandler.post(() -> {
                            Toast.makeText(AppBlockService.this, "শর্ট ভিডিও/রিলস দেখার অনুমতি নেই!", Toast.LENGTH_SHORT).show();
                            showBlockOverlay(pkg, REASON_REELS_QUOTA_EXCEEDED);
                        });
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Reels check error: " + e.getMessage());
        } finally {
            safeRecycle(root);
        }
    }

    private void logYouTubeActivity(AccessibilityNodeInfo root) {
        long now = System.currentTimeMillis();
        String foundTitle = findTextByIds(root, new String[]{
                "com.google.android.youtube:id/video_title", "com.google.android.youtube:id/title"});
        if (!TextUtils.isEmpty(foundTitle) && foundTitle.length() > 4
                && !foundTitle.equals(lastLoggedYtTitle) && (now - lastYtLogTime > 5000L)) {
            lastLoggedYtTitle = foundTitle;
            lastYtLogTime = now;
            firebaseHelper.uploadYoutubeLog(prefsHelper.getDeviceId(), AppInfoHelper.getTodayDateKey(),
                    foundTitle, "YouTube Video", "WATCHED");
            String matched = findMatchedKeyword(foundTitle);
            if (matched != null) {
                firebaseHelper.uploadSocialAlert(prefsHelper.getDeviceId(), AppInfoHelper.getTodayDateKey(),
                        "YouTube", "Video Title", foundTitle, matched, "YOUTUBE_WATCH", now);
            }
        }
        String searchQuery = findTextByIds(root, new String[]{"com.google.android.youtube:id/search_edit_text"});
        if (!TextUtils.isEmpty(searchQuery) && searchQuery.length() > 2
                && !searchQuery.equals("Search YouTube") && !searchQuery.equals(lastLoggedYtSearch)) {
            lastLoggedYtSearch = searchQuery;
            firebaseHelper.uploadYoutubeLog(prefsHelper.getDeviceId(), AppInfoHelper.getTodayDateKey(),
                    "Searched: " + searchQuery, searchQuery, "SEARCHED");
            String matched = findMatchedKeyword(searchQuery);
            if (matched != null) {
                firebaseHelper.uploadSocialAlert(prefsHelper.getDeviceId(), AppInfoHelper.getTodayDateKey(),
                        "YouTube", "Search Query", searchQuery, matched, "YOUTUBE_SEARCH", now);
            }
        }
    }

    private String findTextByIds(AccessibilityNodeInfo root, String[] ids) {
        if (root == null) return null;
        for (String id : ids) {
            try {
                List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByViewId(id);
                if (nodes != null && !nodes.isEmpty()) {
                    CharSequence txt = nodes.get(0).getText();
                    for (AccessibilityNodeInfo n : nodes) safeRecycle(n);
                    if (txt != null) return txt.toString().trim();
                }
            } catch (Exception ignored) {}
        }
        return null;
    }

    private AccessibilityNodeInfo findUrlNode(AccessibilityNodeInfo root) {
        String[] urlIds = {
                "com.android.chrome:id/url_bar", "com.chrome.beta:id/url_bar",
                "com.sec.android.app.sbrowser:id/location_bar_edit_text", "com.microsoft.emmx:id/url_bar",
                "org.mozilla.firefox:id/mozac_browser_toolbar_url_view", "com.opera.browser:id/url_field",
                "com.opera.mini.native:id/url_field", "com.brave.browser:id/url_bar",
                "com.duckduckgo.mobile.android:id/omnibarTextInput", "com.kiwibrowser.browser:id/url_bar",
                "com.UCMobile.intl:id/url_text", "com.mi.globalbrowser:id/url", "com.android.browser:id/url",
                "com.heytap.browser:id/url", "com.coloros.browser:id/url", "com.vivo.browser:id/url",
                "com.huawei.browser:id/url_bar", "com.google.android.googlequicksearchbox:id/googleapp_url_bar"
        };
        for (String id : urlIds) {
            try {
                List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByViewId(id);
                if (nodes != null && !nodes.isEmpty()) {
                    AccessibilityNodeInfo first = nodes.get(0);
                    for (int i = 1; i < nodes.size(); i++) safeRecycle(nodes.get(i));
                    return first;
                }
            } catch (Exception ignored) {}
        }
        return null;
    }

    private boolean isYouTubeShortsPlayerActive(AccessibilityNodeInfo root) {
        String[] shortsPlayerIds = {
                "com.google.android.youtube:id/reel_watch_player",
                "com.google.android.youtube:id/reel_player_page_container",
                "com.google.android.youtube:id/reel_recycler",
                "com.google.android.youtube:id/reel_dyn_like",
                "com.google.android.youtube:id/reel_dyn_comment",
                "com.google.android.youtube:id/reel_dyn_share",
                "com.google.android.youtube:id/reel_progress_bar",
                "com.google.android.youtube:id/reel_main_container",
                "com.google.android.youtube:id/reel_watch_fragment_root",
                "com.google.android.youtube:id/shorts_player_view_container",
                "com.google.android.youtube:id/shorts_player_container",
                "com.google.android.youtube:id/shorts_video_player",
                "com.google.android.youtube:id/shorts_playback_controls",
                "com.google.android.youtube:id/shorts_scrubber"
        };
        for (String id : shortsPlayerIds) {
            try {
                List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByViewId(id);
                if (nodes != null && !nodes.isEmpty()) {
                    for (AccessibilityNodeInfo n : nodes) safeRecycle(n);
                    return true;
                }
            } catch (Exception ignored) {}
        }
        return scanShortsIndicators(root, new int[]{0});
    }

    private boolean isNodeOrParentSelected(AccessibilityNodeInfo node) {
        if (node.isSelected()) return true;
        AccessibilityNodeInfo cur = node;
        for (int depth = 0; depth < 3; depth++) {
            AccessibilityNodeInfo parent = cur.getParent();
            if (cur != node) safeRecycle(cur);
            if (parent == null) break;
            if (parent.isSelected()) {
                safeRecycle(parent);
                return true;
            }
            cur = parent;
        }
        if (cur != node) safeRecycle(cur);
        return false;
    }

    private boolean scanShortsIndicators(AccessibilityNodeInfo node, int[] visited) {
        if (node == null || visited[0] > 260) return false;
        visited[0]++;
        String viewId = node.getViewIdResourceName();
        if (viewId != null) {
            String vid = viewId.toLowerCase(Locale.US);
            if (!vid.contains("shelf") && (vid.contains("reel_watch") || vid.contains("reel_player")
                    || vid.contains("reel_recycler") || vid.contains("reel_dyn_")
                    || vid.contains("shorts_player") || vid.contains("shorts_video"))) {
                return true;
            }
        }
        CharSequence text = node.getText(), desc = node.getContentDescription();
        String tStr = text != null ? text.toString().trim().toLowerCase(Locale.US) : "";
        String dStr = desc != null ? desc.toString().trim().toLowerCase(Locale.US) : "";

        if (("shorts".equals(tStr) || "shorts".equals(dStr) || "শর্টস".equals(tStr))
                && isNodeOrParentSelected(node)) {
            return true;
        }
        if (dStr.contains("shorts, selected") || dStr.contains("shorts tab selected")) {
            return true;
        }
        if (!TextUtils.isEmpty(dStr)) {
            if (dStr.contains("remix this short") || dStr.equals("remix")
                    || dStr.contains("use this sound") || dStr.contains("original sound")
                    || dStr.contains("comment on this short") || dStr.contains("like this short")
                    || dStr.contains("dislike this short") || dStr.contains("pause short")
                    || dStr.contains("play short") || dStr.contains("shorts player")) {
                return true;
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                boolean found = scanShortsIndicators(child, visited);
                safeRecycle(child);
                if (found) return true;
            }
        }
        return false;
    }

    private boolean isInstagramReelsActive(AccessibilityNodeInfo root) {
        for (String id : new String[]{"com.instagram.android:id/clips_viewer_view_pager", "com.instagram.android:id/clips_video_container"}) {
            try {
                List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByViewId(id);
                if (nodes != null && !nodes.isEmpty()) {
                    for (AccessibilityNodeInfo n : nodes) safeRecycle(n);
                    return true;
                }
            } catch (Exception ignored) {}
        }
        return false;
    }

    private boolean isFacebookReelsActive(AccessibilityNodeInfo root) {
        return scanFacebookReels(root, new int[]{0});
    }

    private boolean scanFacebookReels(AccessibilityNodeInfo node, int[] visited) {
        if (node == null || visited[0] > 80) return false;
        visited[0]++;
        CharSequence desc = node.getContentDescription();
        if (desc != null && desc.toString().toLowerCase(Locale.US).contains("reels player")) return true;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                boolean found = scanFacebookReels(child, visited);
                safeRecycle(child);
                if (found) return true;
            }
        }
        return false;
    }

    private boolean checkAndFilterBrowserUrl(String browserPkg) {
        AccessibilityNodeInfo root = null, urlNode = null;
        try {
            root = getRootInActiveWindow();
            if (root == null) return false;
            if (!prefsHelper.isPinBypassActive(browserPkg) && scanBrowserPageForYouTubeBypass(root, browserPkg)) return true;
            urlNode = findUrlNode(root);
            if (urlNode == null) return false;
            boolean isFocused = urlNode.isFocused();
            CharSequence txt = urlNode.getText();
            if (txt == null) return false;
            String currentUrl = txt.toString().trim().toLowerCase(Locale.ROOT);
            if (isFocused || TextUtils.isEmpty(currentUrl) || currentUrl.contains(" ") || !currentUrl.contains(".")) return false;
            if (currentUrl.startsWith("about:") || currentUrl.startsWith("chrome://")) return false;
            return evaluateAndBlockUrl(browserPkg, currentUrl);
        } catch (Exception ignored) {
            return false;
        } finally {
            safeRecycle(urlNode);
            safeRecycle(root);
        }
    }

    private boolean scanBrowserPageForYouTubeBypass(AccessibilityNodeInfo root, String browserPkg) {
        if (!isYouTubeRestricted()) return false;
        try {
            StringBuilder sb = new StringBuilder();
            collectNodeTexts(root, sb, new int[]{0});
            String content = sb.toString().toLowerCase(Locale.ROOT);
            if (content.contains("m.youtube.com") || content.contains("youtube.com/watch")
                    || content.contains("youtube.com/shorts") || content.contains("youtu.be/")
                    || content.contains("watch on youtube") || content.contains("youtube shorts")) {
                String deviceId = prefsHelper.getDeviceId();
                if (!TextUtils.isEmpty(deviceId)) {
                    long now = System.currentTimeMillis();
                    if (now - lastGoogleBypassAlertTime > 8000L) {
                        lastGoogleBypassAlertTime = now;
                        firebaseHelper.uploadWebLog(deviceId, AppInfoHelper.getTodayDateKey(),
                                "youtube-in-browser", true, "YOUTUBE_BYPASS_BLOCKED");
                        firebaseHelper.sendAlert(deviceId, "WEB_BLOCKED", "ব্রাউজার/সার্চ থেকে নিষিদ্ধ YouTube ভিডিও ব্লক করা হয়েছে।");
                    }
                }
                performGlobalAction(GLOBAL_ACTION_BACK);
                mainHandler.postDelayed(() -> blockAppNow(browserPkg, REASON_WEB_BLOCKED), 180L);
                return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    private boolean evaluateAndBlockUrl(String browserPkg, String url) {
        if (SearchMonitorHelper.checkBrowserSearchUrl(this, firebaseHelper, prefsHelper, browserPkg, url)) {
            return true;
        }

        if (prefsHelper.isPinBypassActive(browserPkg)) {
            logAllowedUrlIfChanged(url);
            return false;
        }
        boolean isBlocked = false;
        String reason = "";
        if (webWhitelistMode && !allowedDomainsCache.isEmpty()) {
            boolean allowed = false;
            for (String okDomain : allowedDomainsCache) {
                if (!TextUtils.isEmpty(okDomain) && url.contains(okDomain)) { allowed = true; break; }
            }
            if (!allowed) { isBlocked = true; reason = "NOT_IN_WHITELIST"; }
        }
        if (!isBlocked) {
            for (String domain : blockedDomainsCache) {
                if (!TextUtils.isEmpty(domain) && url.contains(domain)) { isBlocked = true; reason = "BLOCKED_DOMAIN"; break; }
            }
        }
        if (!isBlocked && (prefsHelper.isBlockGoogleSearchEnabled()
                || blockedDomainsCache.contains("google.com") || blockedDomainsCache.contains("www.google.com"))) {
            if (url.contains("google.com") || url.contains("google.co")) { isBlocked = true; reason = "GOOGLE_DOMAIN_BLOCKED"; }
        }
        if (!isBlocked && isYouTubeRestricted()) {
            if (url.contains("youtube.com") || url.contains("youtu.be")
                    || url.contains("m.youtube.com") || url.contains("youtube-nocookie.com")
                    || (url.contains("google.") && (url.contains("youtube") || url.contains("shorts")))) {
                isBlocked = true; reason = "YOUTUBE_WEB_BLOCKED";
            }
        }
        if (!isBlocked && (blockAdultSites || blockedCategoriesCache.contains("ADULT"))) {
            for (String kw : new String[]{"xxx", "porn", "xvideos", "xnxx", "pornhub", "redtube", "brazzers", "hentai", "xhamster"}) {
                if (url.contains(kw)) { isBlocked = true; reason = "ADULT_CONTENT"; break; }
            }
            if (!isBlocked && SEX_WORD_PATTERN.matcher(url).find()) {
                isBlocked = true; reason = "ADULT_CONTENT";
            }
        }
        if (!isBlocked && blockedCategoriesCache.contains("GAMBLING")) {
            for (String kw : new String[]{"bet365", "1xbet", "melbet", "mostbet", "casino", "poker", "gambling", "betting"}) {
                if (url.contains(kw)) { isBlocked = true; reason = "GAMBLING_SITE"; break; }
            }
        }
        if (!isBlocked && blockedCategoriesCache.contains("SOCIAL")) {
            for (String kw : new String[]{"facebook.com", "instagram.com", "tiktok.com", "snapchat.com", "twitter.com", "x.com", "reddit.com"}) {
                if (url.contains(kw)) { isBlocked = true; reason = "SOCIAL_MEDIA_SITE"; break; }
            }
        }
        if (!isBlocked && blockedCategoriesCache.contains("GAMING")) {
            for (String kw : new String[]{"poki.com", "crazygames.com", "miniclip.com", "roblox.com", "y8.com", "friv.com"}) {
                if (url.contains(kw)) { isBlocked = true; reason = "GAMING_SITE"; break; }
            }
        }

        String deviceId = prefsHelper.getDeviceId();
        String today = AppInfoHelper.getTodayDateKey();
        if (isBlocked) {
            long now = System.currentTimeMillis();
            if (!url.equals(lastBlockedUrl) || (now - lastBlockedUrlTime) > 5000L) {
                lastBlockedUrl = url;
                lastBlockedUrlTime = now;
                if (!TextUtils.isEmpty(deviceId)) {
                    firebaseHelper.uploadWebLog(deviceId, today, url, true, reason);
                    firebaseHelper.sendAlert(deviceId, "WEB_BLOCKED", "ক্ষতিকর সাইট ব্লক (" + reason + "): " + url);
                }
            }
            performGlobalAction(GLOBAL_ACTION_BACK);
            mainHandler.postDelayed(() -> blockAppNow(browserPkg, REASON_WEB_BLOCKED), 180L);
            return true;
        } else {
            logAllowedUrlIfChanged(url);
            return false;
        }
    }

    private void logAllowedUrlIfChanged(String url) {
        long now = System.currentTimeMillis();
        if (!url.equals(lastLoggedWebUrl) || (now - lastWebLogTime) > 60_000L) {
            lastLoggedWebUrl = url;
            lastWebLogTime = now;
            String deviceId = prefsHelper.getDeviceId();
            if (!TextUtils.isEmpty(deviceId)) {
                firebaseHelper.uploadWebLog(deviceId, AppInfoHelper.getTodayDateKey(), url, false, "VISITED");
            }
        }
    }

    private void handleMessagingAppCapture(AccessibilityEvent event, String packageName) {
        int eventType = event.getEventType();
        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
            if (root != null) {
                String detectedPartner = extractChatHeaderName(root);
                if (!TextUtils.isEmpty(detectedPartner)) {
                    activeChatPartner = detectedPartner;
                    if (mediaWatcherHelper != null) mediaWatcherHelper.setActiveChatPartner(detectedPartner);
                    if ("com.whatsapp".equals(packageName) || "com.whatsapp.w4b".equals(packageName)) {
                        long now = System.currentTimeMillis();
                        if (now - lastWaScreenScanTime > 2000L) {
                            lastWaScreenScanTime = now;
                            scanVisibleWhatsAppMessages(root, packageName, detectedPartner);
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            safeRecycle(root);
        }

        if (eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {
            AccessibilityNodeInfo source = null;
            try {
                source = event.getSource();
                if (source != null) {
                    String viewId = source.getViewIdResourceName() != null
                            ? source.getViewIdResourceName().toLowerCase(Locale.US) : "";
                    if (source.isEditable() && !viewId.contains("search")) {
                        List<CharSequence> texts = event.getText();
                        String str = (texts != null && !texts.isEmpty() && texts.get(0) != null)
                                ? texts.get(0).toString().trim() : "";
                        boolean isCleared = TextUtils.isEmpty(str) || str.equals("Message") || str.equals("Type a message");
                        long now = System.currentTimeMillis();
                        if (isCleared) {
                            if (lastCapturedTypedText.length() >= 2 && (now - lastTypedTime < 15_000L)) {
                                uploadOutgoingMessageOnce(packageName, lastCapturedTypedText);
                            }
                        } else {
                            lastCapturedTypedText = str;
                            lastTypedTime = now;
                        }
                    }
                }
            } catch (Exception ignored) {
            } finally {
                safeRecycle(source);
            }
        } else if (eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            AccessibilityNodeInfo clickedNode = null;
            boolean isSendButton = false;
            try {
                clickedNode = event.getSource();
                if (clickedNode == null) return;
                isSendButton = isSendButtonNodeOrParent(clickedNode);
            } catch (Exception ignored) {
            } finally {
                safeRecycle(clickedNode);
            }
            long now = System.currentTimeMillis();
            if (isSendButton && !TextUtils.isEmpty(lastCapturedTypedText) && (now - lastTypedTime < 20_000L)) {
                uploadOutgoingMessageOnce(packageName, lastCapturedTypedText);
            }
        }
    }

    private void uploadOutgoingMessageOnce(String packageName, String messageToSend) {
        long now = System.currentTimeMillis();
        if (messageToSend.equals(lastSentMessageText) && (now - lastOutgoingSentTime) < 2500L) return;
        lastSentMessageText = messageToSend;
        lastOutgoingSentTime = now;
        lastCapturedTypedText = "";

        String partner = !TextUtils.isEmpty(activeChatPartner) ? activeChatPartner : getCleanMessagingAppName(packageName);
        seenOnScreenMessages.add(partner + "|" + messageToSend);
        markChatSeenIfNew(getCleanMessagingAppName(packageName), partner, messageToSend);

        String deviceId = prefsHelper.getDeviceId();
        if (!TextUtils.isEmpty(deviceId)) {
            String today = AppInfoHelper.getTodayDateKey();
            String appName = getCleanMessagingAppName(packageName);
            firebaseHelper.uploadChatMessage(deviceId, today, appName, packageName,
                    partner, "Child", messageToSend, "OUTGOING", "TEXT", null, now);
            String matched = findMatchedKeyword(messageToSend);
            if (matched != null) {
                firebaseHelper.uploadSocialAlert(deviceId, today, appName, partner,
                        messageToSend, matched, "OUTGOING_CHAT", now);
            }
        }
    }

    private void scanVisibleWhatsAppMessages(AccessibilityNodeInfo root, String pkg, String partner) {
        List<String> visibleTexts = new ArrayList<>();
        for (String id : new String[]{"com.whatsapp:id/message_text", "com.whatsapp.w4b:id/message_text"}) {
            try {
                List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByViewId(id);
                if (nodes != null) {
                    for (AccessibilityNodeInfo n : nodes) {
                        CharSequence txt = n.getText();
                        if (!TextUtils.isEmpty(txt)) visibleTexts.add(txt.toString().trim());
                        safeRecycle(n);
                    }
                }
            } catch (Exception ignored) {}
        }
        if (visibleTexts.isEmpty()) return;
        if (!partner.equals(seededChatPartner)) {
            seededChatPartner = partner;
            for (String m : visibleTexts) {
                seenOnScreenMessages.add(partner + "|" + m);
                markChatSeenIfNew("WhatsApp", partner, m);
            }
            return;
        }
        String deviceId = prefsHelper.getDeviceId();
        if (TextUtils.isEmpty(deviceId)) return;
        String today = AppInfoHelper.getTodayDateKey();
        long now = System.currentTimeMillis();
        for (String m : visibleTexts) {
            String key = partner + "|" + m;
            if (!seenOnScreenMessages.contains(key)) {
                seenOnScreenMessages.add(key);
                if (!markChatSeenIfNew("WhatsApp", partner, m)) continue;
                firebaseHelper.uploadChatMessage(deviceId, today, "WhatsApp", pkg,
                        partner, partner, m, "INCOMING", "TEXT", null, now);
                String matched = findMatchedKeyword(m);
                if (matched != null) {
                    firebaseHelper.uploadSocialAlert(deviceId, today, "WhatsApp", partner,
                            m, matched, "WHATSAPP_LIVE_CHAT", now);
                }
            }
        }
    }

    private boolean isSendButtonNodeOrParent(AccessibilityNodeInfo node) {
        if (isSendButtonNode(node)) return true;
        AccessibilityNodeInfo parent = null;
        try {
            parent = node.getParent();
            if (parent != null && isSendButtonNode(parent)) return true;
        } catch (Exception ignored) {
        } finally {
            safeRecycle(parent);
        }
        return false;
    }

    private boolean isSendButtonNode(AccessibilityNodeInfo node) {
        String id = node.getViewIdResourceName() != null ? node.getViewIdResourceName().toLowerCase(Locale.US) : "";
        String desc = node.getContentDescription() != null ? node.getContentDescription().toString().toLowerCase(Locale.US) : "";
        String text = node.getText() != null ? node.getText().toString().toLowerCase(Locale.US) : "";
        return id.contains("send") || desc.equals("send") || desc.contains("send message")
                || text.equals("send") || desc.contains("পাঠান");
    }

    private String extractChatHeaderName(AccessibilityNodeInfo root) {
        return findTextByIds(root, new String[]{
                "com.whatsapp:id/conversation_contact_name", "com.whatsapp.w4b:id/conversation_contact_name",
                "com.facebook.orca:id/thread_title_name", "com.instagram.android:id/thread_title",
                "org.telegram.messenger:id/action_bar_title"
        });
    }

    private boolean isMessagingApp(String pkg) {
        return pkg.equals("com.whatsapp") || pkg.equals("com.whatsapp.w4b")
                || pkg.equals("com.facebook.orca") || pkg.equals("org.telegram.messenger")
                || pkg.equals("com.instagram.android") || pkg.equals("com.google.android.apps.messaging")
                || pkg.equals("com.samsung.android.messaging");
    }

    private String getCleanMessagingAppName(String pkg) {
        if (pkg.contains("whatsapp")) return "WhatsApp";
        if (pkg.contains("orca")) return "Messenger";
        if (pkg.contains("telegram")) return "Telegram";
        if (pkg.contains("instagram")) return "Instagram";
        if (pkg.contains("messaging")) return "SMS";
        if (pkg.contains("youtube")) return "YouTube";
        if (pkg.contains("katana")) return "Facebook";
        if (pkg.contains("snapchat")) return "Snapchat";
        if (pkg.contains("musically") || pkg.contains("trill")) return "TikTok";
        return pkg;
    }

    private String extractForegroundPackage(AccessibilityEvent event) {
        if (event.getPackageName() != null) return event.getPackageName().toString();
        return resolveActiveWindowPackage();
    }

    private boolean isEssentialPackage(String packageName) {
        if (TextUtils.isEmpty(packageName)) return true;
        if (essentialWhitelist.contains(packageName)) return true;
        if (packageName.equals(getDefaultLauncherPackage())) return true;
        try {
            String defaultIme = Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
            if (!TextUtils.isEmpty(defaultIme)) {
                ComponentName imeComponent = ComponentName.unflattenFromString(defaultIme);
                return imeComponent != null && packageName.equals(imeComponent.getPackageName());
            }
        } catch (Exception ignored) {}
        return false;
    }

    private String getDefaultLauncherPackage() {
        try {
            Intent intent = new Intent(Intent.ACTION_MAIN);
            intent.addCategory(Intent.CATEGORY_HOME);
            ResolveInfo resolveInfo = getPackageManager().resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY);
            if (resolveInfo != null && resolveInfo.activityInfo != null) return resolveInfo.activityInfo.packageName;
        } catch (Exception ignored) {}
        return "";
    }

    private String checkBlockCondition(String packageName) {
        refreshUsageIfNeeded();
        if (isWithinAnySchedule()) return REASON_SLEEP_SCHEDULE;
        if (isAppOutsideAllowedSchedule(packageName)) return REASON_APP_SCHEDULE;
        if (!studyAppsCache.contains(packageName) && isDailyLimitExceeded()) return REASON_DAILY_LIMIT;
        if (isPerAppLimitExceeded(packageName)) return REASON_APP_TIME_LIMIT;
        Set<String> currentBlocked = blockedAppsCache.isEmpty() ? prefsHelper.getBlockedApps() : blockedAppsCache;
        if (currentBlocked.contains(packageName)) return REASON_APP_BLOCKED;
        return null;
    }

    private void refreshUsageIfNeeded() {
        long now = System.currentTimeMillis();
        if (now - lastUsageCheckTime > USAGE_CHECK_INTERVAL_MS && usageRefreshing.compareAndSet(false, true)) {
            usageExecutor.execute(() -> {
                try {
                    long todayTotal = AppInfoHelper.getTodayTotalUsageMinutes(this);
                    prefsHelper.setTodayScreenTimeMin(todayTotal);
                    Map<String, Long> perApp = AppInfoHelper.getTodayAppUsageMinutes(this);
                    synchronized (appUsageCache) {
                        appUsageCache.clear();
                        appUsageCache.putAll(perApp);
                    }
                    long studyTotal = 0L;
                    for (String studyPkg : studyAppsCache) {
                        Long u = perApp.get(studyPkg);
                        if (u != null) studyTotal += u;
                    }
                    dynamicStudyBonusMin = (int) (studyTotal / 2L);
                    lastUsageCheckTime = System.currentTimeMillis();
                } catch (Exception ignored) {
                } finally {
                    usageRefreshing.set(false);
                }
            });
        }
    }

    private boolean isWithinAnySchedule() {
        if (isNowWithinTimeRange(prefsHelper.getSleepStart(), prefsHelper.getSleepEnd())) return true;
        String todayShort = new SimpleDateFormat("EEE", Locale.US).format(new Date()).toUpperCase(Locale.US);
        for (String slot : multiSchedulesCache) {
            String[] parts = slot.split("\\|");
            if (parts.length >= 2) {
                String days = parts.length >= 3 ? parts[2].toUpperCase(Locale.US) : "ALL";
                if (days.contains("ALL") || days.contains(todayShort)) {
                    if (isNowWithinTimeRange(parts[0], parts[1])) return true;
                }
            }
        }
        return false;
    }

    private boolean isNowWithinTimeRange(String startStr, String endStr) {
        if (TextUtils.isEmpty(startStr) || TextUtils.isEmpty(endStr)) return false;
        try {
            SimpleDateFormat sdf = new SimpleDateFormat("HH:mm", Locale.US);
            Date startTime = sdf.parse(startStr), endTime = sdf.parse(endStr);
            Calendar nowCal = Calendar.getInstance();
            Date nowTime = sdf.parse(String.format(Locale.US, "%02d:%02d",
                    nowCal.get(Calendar.HOUR_OF_DAY), nowCal.get(Calendar.MINUTE)));
            if (startTime == null || endTime == null || nowTime == null) return false;
            long s = startTime.getTime(), e = endTime.getTime(), n = nowTime.getTime();
            if (s < e) return n >= s && n < e;
            if (s > e) return n >= s || n < e;
        } catch (ParseException ignored) {}
        return false;
    }

    private boolean isDailyLimitExceeded() {
        int baseLimit = prefsHelper.getDailyLimitMin();
        if (baseLimit <= 0) return false;
        int effectiveLimit = baseLimit + dynamicStudyBonusMin + prefsHelper.getTodayBonusMin(AppInfoHelper.getTodayDateKey());
        boolean exceeded = prefsHelper.getTodayScreenTimeMin() >= effectiveLimit;
        prefsHelper.setDailyLimitReached(exceeded);
        return exceeded;
    }

    private boolean isPerAppLimitExceeded(String packageName) {
        Integer appLimit = perAppLimitsCache.get(packageName);
        if (appLimit == null || appLimit <= 0) return false;
        Long used;
        synchronized (appUsageCache) {
            used = appUsageCache.get(packageName);
        }
        return used != null && used >= appLimit;
    }

    private void blockAppNow(String packageName, String reason) {
        long now = System.currentTimeMillis();
        if (packageName.equals(lastBlockedPackage) && (now - lastBlockLaunchTime) < BLOCK_COOLDOWN_MS) return;
        lastBlockedPackage = packageName;
        lastBlockLaunchTime = now;
        performGlobalAction(GLOBAL_ACTION_HOME);
        mainHandler.post(() -> showBlockOverlay(packageName, reason));
    }

    private void showBlockOverlay(String packageName, String reason) {
        String key = REASON_INSTANT_BLOCK.equals(reason) ? ("device|" + reason) : (packageName + "|" + reason);
        if (overlayView != null && overlayView.isAttachedToWindow() && key.equals(currentOverlayKey)) return;
        removeBlockOverlay();
        if (windowManager == null) return;
        try {
            Context themedContext = new ContextThemeWrapper(this, R.style.Theme_ChildApp);
            overlayView = LayoutInflater.from(themedContext).inflate(R.layout.activity_block_screen, null);
            currentOverlayKey = key;

            TextView tvTitle = overlayView.findViewById(R.id.tvBlockTitle);
            TextView tvSubtitle = overlayView.findViewById(R.id.tvBlockSubtitle);
            TextView tvPinError = overlayView.findViewById(R.id.tvPinError);
            LinearLayout pinDotsContainer = overlayView.findViewById(R.id.pinDotsContainer);
            MaterialButton btnRequestTime = overlayView.findViewById(R.id.btnRequestTime);
            View[] pinDots = new View[]{
                    overlayView.findViewById(R.id.dot1), overlayView.findViewById(R.id.dot2),
                    overlayView.findViewById(R.id.dot3), overlayView.findViewById(R.id.dot4)
            };

            String appName = "device".equals(packageName) ? "Device" : AppInfoHelper.getAppName(this, packageName);
            if (REASON_APP_SCHEDULE.equals(reason)) {
                tvTitle.setText("অ্যাপ ব্যবহারের সময় শেষ ⏰");
                tvSubtitle.setText(appName + " শুধুমাত্র প্যারেন্টের নির্ধারিত সময়ে ব্যবহার করা যাবে।");
                btnRequestTime.setVisibility(View.GONE);
            } else if (REASON_POWER_MENU_BLOCKED.equals(reason)) {
                tvTitle.setText("ফোন বন্ধ করা নিষিদ্ধ 🔒");
                tvSubtitle.setText("প্যারেন্টের অনুমতি বা PIN ছাড়া ফোন বন্ধ বা রিস্টার্ট করা যাবে না।");
                btnRequestTime.setVisibility(View.GONE);
            } else if (REASON_NETWORK_TOGGLE_BLOCKED.equals(reason)) {
                tvTitle.setText("নেটওয়ার্ক গার্ড সক্রিয় 🛡️");
                tvSubtitle.setText("প্যারেন্টের অনুমতি ছাড়া Wi-Fi বা মোবাইল ডাটা বন্ধ করা যাবে না।");
                btnRequestTime.setVisibility(View.GONE);
            } else if (REASON_GOOGLE_SEARCH_BLOCKED.equals(reason)) {
                tvTitle.setText("গুগল সার্চ বন্ধ করা হয়েছে 🔍");
                tvSubtitle.setText("প্যারেন্ট গুগল সার্চ ব্যবহার ব্লক করেছেন।");
            } else if (REASON_INSTANT_BLOCK.equals(reason)) {
                tvTitle.setText("ফোন সাময়িকভাবে লক করা হয়েছে 🔒");
                tvSubtitle.setText("প্যারেন্ট ইনস্ট্যান্ট ব্লক চালু করেছেন। আনলক করতে PIN দিন অথবা প্যারেন্টকে অনুরোধ করুন।");
            } else if (REASON_WEB_TIME_LIMIT.equals(reason)) {
                tvTitle.setText("ব্রাউজার সময়সীমা শেষ 🌐");
                tvSubtitle.setText("আজকের ওয়েব ব্রাউজিং লিমিট পূর্ণ হয়েছে।");
            } else if (REASON_APP_APPROVAL_PENDING.equals(reason)) {
                tvTitle.setText("অ্যাপটি অনুমোদনের অপেক্ষায় ⏳");
                tvSubtitle.setText("প্যারেন্ট এই অ্যাপটি অনুমোদন দিলে তবেই ব্যবহার করা যাবে।");
                btnRequestTime.setVisibility(View.GONE);
            } else if (REASON_REELS_QUOTA_EXCEEDED.equals(reason)) {
                tvTitle.setText("রিলস/শর্টস ভিডিও নিষিদ্ধ 🎬");
                tvSubtitle.setText("শর্ট ভিডিও দেখার লিমিট শেষ। Back চেপে সাধারণ ভিডিও দেখুন।");
                btnRequestTime.setVisibility(View.GONE);
            } else if (REASON_WEB_BLOCKED.equals(reason)) {
                tvTitle.setText("ওয়েবসাইট ব্লক করা হয়েছে 🛡️");
                tvSubtitle.setText(TextUtils.isEmpty(lastBlockedUrl) ? "নিরাপত্তাজনিত কারণে নিষেধ।" : "সুরক্ষার জন্য ব্লক: " + lastBlockedUrl);
                btnRequestTime.setVisibility(View.GONE);
            } else if (REASON_TAMPER_GUARD.equals(reason)) {
                tvTitle.setText(R.string.block_title_tamper);
                tvSubtitle.setText(R.string.block_desc_tamper);
                btnRequestTime.setVisibility(View.GONE);
            } else if (REASON_SLEEP_SCHEDULE.equals(reason)) {
                tvTitle.setText(R.string.block_title_sleep);
                tvSubtitle.setText(R.string.block_desc_sleep);
            } else if (REASON_DAILY_LIMIT.equals(reason)) {
                tvTitle.setText(R.string.block_title_limit);
                tvSubtitle.setText(R.string.block_desc_limit);
            } else if (REASON_APP_TIME_LIMIT.equals(reason)) {
                tvTitle.setText(R.string.block_title_app_limit);
                tvSubtitle.setText(getString(R.string.block_desc_app_limit, appName));
            } else {
                tvTitle.setText(R.string.block_title_app);
                tvSubtitle.setText(TextUtils.isEmpty(appName)
                        ? getString(R.string.block_desc_app_generic) : getString(R.string.block_desc_app_named, appName));
            }

            btnRequestTime.setOnClickListener(v -> {
                btnRequestTime.setEnabled(false);
                firebaseHelper.sendTimeRequest(prefsHelper.getDeviceId(), packageName, appName, reason);
                Toast.makeText(this, R.string.msg_request_sent, Toast.LENGTH_SHORT).show();
            });

            final StringBuilder enteredPin = new StringBuilder();
            int[] keyIds = {R.id.btnKey0, R.id.btnKey1, R.id.btnKey2, R.id.btnKey3, R.id.btnKey4,
                    R.id.btnKey5, R.id.btnKey6, R.id.btnKey7, R.id.btnKey8, R.id.btnKey9};
            Runnable refreshDots = () -> {
                int len = enteredPin.length();
                for (int i = 0; i < 4; i++) {
                    if (pinDots[i] != null) {
                        pinDots[i].setBackgroundResource(i < len ? R.drawable.bg_pin_dot_filled : R.drawable.bg_pin_dot_empty);
                    }
                }
            };
            for (int i = 0; i < keyIds.length; i++) {
                final String digit = String.valueOf(i);
                MaterialButton btn = overlayView.findViewById(keyIds[i]);
                if (btn != null) {
                    btn.setOnClickListener(v -> {
                        if (enteredPin.length() >= 4) return;
                        tvPinError.setVisibility(View.INVISIBLE);
                        enteredPin.append(digit);
                        refreshDots.run();
                        if (enteredPin.length() == 4) {
                            if (enteredPin.toString().equals(prefsHelper.getParentPin())) {
                                prefsHelper.resetWrongPinCount();
                                String target = (REASON_APP_BLOCKED.equals(reason) || REASON_APP_TIME_LIMIT.equals(reason)
                                        || REASON_WEB_TIME_LIMIT.equals(reason)
                                        || REASON_GOOGLE_SEARCH_BLOCKED.equals(reason)
                                        || REASON_APP_SCHEDULE.equals(reason)) ? packageName : PrefsHelper.BYPASS_GLOBAL;
                                prefsHelper.grantPinBypass(target, 5 * 60_000L);
                                Toast.makeText(this, R.string.msg_pin_bypass_granted, Toast.LENGTH_SHORT).show();
                                removeBlockOverlay();
                            } else {
                                int wrongCount = prefsHelper.incrementWrongPinCount();
                                if (wrongCount >= 3 && prefsHelper.isDeviceLinked()) {
                                    prefsHelper.resetWrongPinCount();
                                    if (prefsHelper.isAlertWrongPinEnabled()) firebaseHelper.logTamperAudit(prefsHelper.getDeviceId(),
                                            "TAMPER_WRONG_PIN", "শিশুর ফোনে ৩ বার ভুল PIN!");
                                }
                                tvPinError.setVisibility(View.VISIBLE);
                                ObjectAnimator.ofFloat(pinDotsContainer, "translationX",
                                                0f, 25f, -25f, 25f, -25f, 15f, -15f, 6f, -6f, 0f)
                                        .setDuration(450).start();
                                mainHandler.postDelayed(() -> {
                                    enteredPin.setLength(0);
                                    refreshDots.run();
                                }, 350);
                            }
                        }
                    });
                }
            }
            MaterialButton btnBackspace = overlayView.findViewById(R.id.btnKeyBackspace);
            if (btnBackspace != null) {
                btnBackspace.setOnClickListener(v -> {
                    if (enteredPin.length() > 0) {
                        enteredPin.deleteCharAt(enteredPin.length() - 1);
                        refreshDots.run();
                    }
                });
            }

            overlayView.setFocusableInTouchMode(true);
            overlayView.requestFocus();
            overlayView.setOnKeyListener((v, keyCode, event) -> {
                if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                    performGlobalAction(GLOBAL_ACTION_HOME);
                    if (!REASON_INSTANT_BLOCK.equals(reason)) removeBlockOverlay();
                    return true;
                }
                return false;
            });

            int layoutType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1
                    ? WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE;
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, layoutType,
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_FULLSCREEN,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.CENTER;
            windowManager.addView(overlayView, params);
        } catch (Exception e) {
            Log.e(TAG, "Overlay failed: " + e.getMessage());
            removeBlockOverlay();
            try {
                Intent intent = new Intent(this, BlockScreenActivity.class);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                intent.putExtra(EXTRA_BLOCKED_PACKAGE, packageName);
                intent.putExtra(EXTRA_BLOCK_REASON, reason);
                startActivity(intent);
            } catch (Exception ignored) {}
        }
    }

    private void removeBlockOverlay() {
        currentOverlayKey = "";
        if (overlayView != null && windowManager != null) {
            try { windowManager.removeViewImmediate(overlayView); } catch (Exception ignored) {}
            overlayView = null;
        }
    }

    private void safeRecycle(AccessibilityNodeInfo node) {
        if (node != null) {
            try { node.recycle(); } catch (Exception ignored) {}
        }
    }

    private void takeSilentScreenSnapshot(String deviceId) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            firebaseHelper.updateStreamStatus(deviceId, "snapshot", "ERROR", "Screen snapshot requires Android 11+");
            FirebaseDatabase.getInstance().getReference("commands").child(deviceId).child("snapshot").removeValue();
            return;
        }

        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
                @Override
                public void onSuccess(@NonNull ScreenshotResult result) {
                    HardwareBuffer buf = result.getHardwareBuffer();
                    ColorSpace cs = result.getColorSpace() != null
                            ? result.getColorSpace()
                            : ColorSpace.get(ColorSpace.Named.SRGB);
                    imageExecutor.execute(() -> {
                        Bitmap hw = null, sw = null, scaled = null;
                        try {
                            hw = Bitmap.wrapHardwareBuffer(buf, cs);
                            if (hw == null) return;
                            sw = hw.copy(Bitmap.Config.ARGB_8888, false);
                            if (sw == null) return;
                            int targetW = 480;
                            int targetH = Math.max(320, (int) (sw.getHeight() * (targetW / (float) Math.max(1, sw.getWidth()))));
                            scaled = Bitmap.createScaledBitmap(sw, targetW, targetH, true);
                            ByteArrayOutputStream baos = new ByteArrayOutputStream();
                            scaled.compress(Bitmap.CompressFormat.JPEG, 45, baos);
                            String b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);

                            DatabaseReference ref = FirebaseDatabase.getInstance().getReference("devices")
                                    .child(deviceId).child("snapshots").push();
                            Map<String, Object> map = new HashMap<>();
                            map.put("type", "SCREEN");
                            map.put("data", b64);
                            map.put("timestamp", com.google.firebase.database.ServerValue.TIMESTAMP);
                            ref.setValue(map);

                            firebaseHelper.updateStreamStatus(deviceId, "snapshot", "READY", "Screen snapshot ready");
                        } catch (Exception e) {
                            firebaseHelper.updateStreamStatus(deviceId, "snapshot", "ERROR", e.getMessage());
                        } finally {
                            if (scaled != null && scaled != sw) scaled.recycle();
                            if (sw != null) sw.recycle();
                            if (hw != null) hw.recycle();
                            try { buf.close(); } catch (Exception ignored) {}
                            FirebaseDatabase.getInstance().getReference("commands").child(deviceId).child("snapshot").removeValue();
                        }
                    });
                }

                @Override
                public void onFailure(int errorCode) {
                    firebaseHelper.updateStreamStatus(deviceId, "snapshot", "ERROR", "Code " + errorCode);
                    FirebaseDatabase.getInstance().getReference("commands").child(deviceId).child("snapshot").removeValue();
                }
            });
        } catch (Exception e) {
            firebaseHelper.updateStreamStatus(deviceId, "snapshot", "ERROR", e.getMessage());
            FirebaseDatabase.getInstance().getReference("commands").child(deviceId).child("snapshot").removeValue();
        }
    }

    @Override public void onInterrupt() { removeBlockOverlay(); }

    @Override
    public boolean onUnbind(Intent intent) {
        cleanupOnStop();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        cleanupOnStop();
        imageExecutor.shutdownNow();
        usageExecutor.shutdownNow();
        activeInstance = null;
        super.onDestroy();
    }

    private void cleanupOnStop() {
        removeBlockOverlay();
        if (quickSettingsGuardHelper != null) {
            quickSettingsGuardHelper.clearShields();
        }
        mainHandler.removeCallbacks(mediaWatcherRunnable);
        mainHandler.removeCallbacks(liveTickerRunnable);
        if (prefsHelper != null) prefsHelper.setServiceRunning(false);
        if (linkReceiver != null) {
            try { unregisterReceiver(linkReceiver); } catch (Exception ignored) {}
            linkReceiver = null;
        }
        if (prefsHelper != null && prefsHelper.isDeviceLinked()) {
            String deviceId = prefsHelper.getDeviceId();
            if (settingsListener != null) firebaseHelper.removeSettingsListener(deviceId, settingsListener);
            if (requestListener != null) firebaseHelper.removeTimeRequestsListener(deviceId, requestListener);
            if (commandsListener != null) firebaseHelper.removeCommandsListener(deviceId, commandsListener);
            if (approvalsRef != null && approvalsListener != null) approvalsRef.removeEventListener(approvalsListener);
        }
        DeepMonitoringHelper.getInstance(this).cleanup();
        listenersAttached = false;
    }

    private boolean isAppOutsideAllowedSchedule(String pkg) {
        if (TextUtils.isEmpty(pkg) || prefsHelper == null) return false;
        List<String> list = prefsHelper.getAppSpecificSchedules();
        if (list.isEmpty()) return false;
        String todayShort = new SimpleDateFormat("EEE", Locale.US).format(new Date()).toUpperCase(Locale.US);
        for (String rule : list) {
            String[] parts = rule.split("\\|");
            if (parts.length >= 3 && parts[0].equalsIgnoreCase(pkg)) {
                String days = parts.length >= 4 ? parts[3].toUpperCase(Locale.US) : "ALL";
                if (days.contains("ALL") || days.contains(todayShort)) {
                    if (!isNowWithinTimeRange(parts[1], parts[2])) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}