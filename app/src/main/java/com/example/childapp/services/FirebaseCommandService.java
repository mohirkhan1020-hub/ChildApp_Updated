package com.example.childapp.services;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.ContactsContract;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import com.example.childapp.activities.DashboardActivity;
import com.example.childapp.activities.ScreenCaptureConsentActivity;
import com.example.childapp.models.Command;
import com.example.childapp.receivers.MyDeviceAdminReceiver;
import com.example.childapp.utils.AppInfoHelper;
import com.example.childapp.utils.AppUpdateHelper;
import com.example.childapp.utils.ContactObserver;
import com.example.childapp.utils.FirebaseHelper;
import com.example.childapp.utils.LocationTelemetryHelper;
import com.example.childapp.utils.PermissionHelper;
import com.example.childapp.utils.PrefsHelper;
import com.example.childapp.utils.SmsObserver;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.database.ValueEventListener;

public class FirebaseCommandService extends Service {

    private static final String TAG = "FirebaseCommandService";
    private static final String CHANNEL_ID = "sys_sync_v2";
    private static final int NOTIFICATION_ID = 1001;
    private static final long HEARTBEAT_INTERVAL_MS = 90 * 1000L;

    private PrefsHelper prefsHelper;
    private FirebaseHelper firebaseHelper;
    private DevicePolicyManager devicePolicyManager;
    private ComponentName adminComponent;
    private ContactObserver contactObserver;
    private SmsObserver smsObserver;

    private ValueEventListener lockListener, sirenListener, safeZoneListener, appUpdateListener;
    private ValueEventListener cameraCmdListener, audioCmdListener, screenCmdListener, refreshLocListener;
    private ValueEventListener networkToggleCmdListener, powerMenuCmdListener, googleSearchCmdListener, wifiCmdListener;
    private DatabaseReference cameraCmdRef, audioCmdRef, screenCmdRef, refreshLocRef;
    private DatabaseReference networkToggleCmdRef, powerMenuCmdRef, googleSearchCmdRef, wifiCmdRef;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean listenersAttached = false;

    private boolean lastCamActive = false;
    private String lastCamFacing = "BACK";
    private long lastCamCmdTime = 0L;
    private boolean lastAudioActive = false;
    private long lastAudioCmdTime = 0L;
    private boolean lastScreenActive = false;
    private long lastRefreshLocTime = 0L;

    private MediaPlayer sirenPlayer;
    private boolean lowBatteryAlerted = false;
    private double lastSavedLat = 0, lastSavedLng = 0;

    private boolean safeZoneEnabled = false;
    private double safeLat = 0, safeLng = 0;
    private float safeRadius = 200f;
    private String safeZoneName = "Safe Zone";
    private Boolean wasInsideZone = null;

    public static void startService(@NonNull Context context) {
        try {
            Intent intent = new Intent(context.getApplicationContext(), FirebaseCommandService.class);
            ContextCompat.startForegroundService(context.getApplicationContext(), intent);
        } catch (Exception e) {
            Log.w(TAG, "Cannot start ForegroundService from background: " + e.getMessage());
        }
    }

    public static boolean canStartFromBackground(@NonNull Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true;
        try {
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(context.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    private final Runnable heartbeatRunnable = new Runnable() {
        @Override
        public void run() {
            syncTelemetryAndLocation(false);
            handler.postDelayed(this, HEARTBEAT_INTERVAL_MS);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            FirebaseDatabase.getInstance().setPersistenceEnabled(true);
        } catch (Throwable ignored) {}

        prefsHelper = new PrefsHelper(this);
        firebaseHelper = new FirebaseHelper(this);
        devicePolicyManager = (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
        adminComponent = MyDeviceAdminReceiver.getComponentName(this);

        createNotificationChannel();
        startAsForeground();

        try {
            contactObserver = new ContactObserver(this, handler);
            getContentResolver().registerContentObserver(
                    ContactsContract.Contacts.CONTENT_URI, true, contactObserver);
        } catch (Throwable ignored) {}

        try {
            smsObserver = new SmsObserver(this, handler);
            getContentResolver().registerContentObserver(
                    Uri.parse("content://sms"), true, smsObserver);
        } catch (Throwable ignored) {}
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startAsForeground();
        try { FirebaseDatabase.getInstance().goOnline(); } catch (Throwable ignored) {}

        firebaseHelper.ensureSignedIn(success -> {
            if (success && prefsHelper.isDeviceLinked()) {
                attachCommandListeners();
                syncTelemetryAndLocation(true);
            }
        });

        handler.removeCallbacks(heartbeatRunnable);
        handler.postDelayed(heartbeatRunnable, HEARTBEAT_INTERVAL_MS);
        return START_STICKY;
    }

    private void syncTelemetryAndLocation(boolean forceLocationSave) {
        if (prefsHelper == null || !prefsHelper.isDeviceLinked()) return;
        String deviceId = prefsHelper.getDeviceId();
        if (TextUtils.isEmpty(deviceId)) return;

        firebaseHelper.ensureSignedIn(ok -> {
            if (!ok) return;

            firebaseHelper.updateLastSeen(deviceId);
            prefsHelper.setLastSyncTime(System.currentTimeMillis());

            int battery = LocationTelemetryHelper.getBatteryPercent(this);
            boolean charging = LocationTelemetryHelper.isCharging(this);
            String network = LocationTelemetryHelper.getNetworkType(this);
            firebaseHelper.uploadTelemetry(deviceId, battery, charging, network);

            if (battery > 0 && battery <= 15 && !charging && !lowBatteryAlerted) {
                lowBatteryAlerted = true;
                firebaseHelper.sendAlert(deviceId, "LOW_BATTERY",
                        "🔋 সতর্কতা! শিশুর ফোনের চার্জ মাত্র " + battery + "% বাকি আছে।");
            } else if (battery > 25 || charging) {
                lowBatteryAlerted = false;
            }

            if (LocationTelemetryHelper.hasLocationPermission(this)) {
                LocationTelemetryHelper.fetchCurrentLocation(this, (lat, lng, accuracy) -> {
                    boolean moved = forceLocationSave || lastSavedLat == 0
                            || LocationTelemetryHelper.distanceMeters(lat, lng, lastSavedLat, lastSavedLng) >= 35f;
                    if (moved) {
                        lastSavedLat = lat;
                        lastSavedLng = lng;
                    }
                    firebaseHelper.uploadLocation(deviceId, lat, lng, accuracy,
                            AppInfoHelper.getTodayDateKey(), moved);
                    checkSafeZone(deviceId, lat, lng);
                });
            }
        });
    }

    private void checkSafeZone(String deviceId, double lat, double lng) {
        if (!safeZoneEnabled || (safeLat == 0 && safeLng == 0)) return;
        float dist = LocationTelemetryHelper.distanceMeters(lat, lng, safeLat, safeLng);
        boolean isInside = dist <= safeRadius;

        if (wasInsideZone != null && wasInsideZone != isInside) {
            if (isInside) {
                firebaseHelper.sendAlert(deviceId, "GEOFENCE_ENTER",
                        "📍 শিশু '" + safeZoneName + "' এরিয়ায় প্রবেশ করেছে।");
            } else {
                firebaseHelper.sendAlert(deviceId, "GEOFENCE_EXIT",
                        "🚨 সতর্কতা! শিশু '" + safeZoneName + "' সেফ জোনের বাইরে গেছে!");
            }
        }
        wasInsideZone = isInside;
    }

    @SuppressWarnings("deprecation")
    private void handleRemoteWifiToggle(String deviceId, boolean enable) {
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    wm.setWifiEnabled(enable);
                } else {
                    firebaseHelper.sendAlert(deviceId, "WIFI_COMMAND_INFO",
                            "Android 10+ নিরাপত্তার কারণে সাইলেন্ট Wi-Fi টগল সীমাবদ্ধ; তবে কুইক সেটিংস লক সক্রিয় রয়েছে।");
                }
            }
        } catch (Exception ignored) {}
    }

    private void attachCommandListeners() {
        String deviceId = prefsHelper.getDeviceId();
        if (TextUtils.isEmpty(deviceId) || listenersAttached) return;

        lockListener = new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot snapshot) {
                if (!snapshot.exists()) return;
                boolean shouldLock = false;
                Object val = snapshot.getValue();
                if (val instanceof Boolean) shouldLock = (Boolean) val;
                else {
                    Command cmd = snapshot.getValue(Command.class);
                    if (cmd != null && cmd.isActive()) shouldLock = true;
                }
                if (shouldLock) executeRemoteLock(deviceId);
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        firebaseHelper.listenToLockCommand(deviceId, lockListener);

        sirenListener = new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot snapshot) {
                if (Boolean.TRUE.equals(snapshot.getValue(Boolean.class))) {
                    playLoudSiren(deviceId);
                } else if (Boolean.FALSE.equals(snapshot.getValue(Boolean.class))) {
                    stopSiren();
                }
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        firebaseHelper.listenToSirenCommand(deviceId, sirenListener);

        safeZoneListener = new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot s) {
                safeZoneEnabled = Boolean.TRUE.equals(s.child("enabled").getValue(Boolean.class));
                Object latObj = s.child("lat").getValue();
                Object lngObj = s.child("lng").getValue();
                Object radObj = s.child("radiusMeters").getValue();
                String name = s.child("name").getValue(String.class);
                if (latObj instanceof Number) safeLat = ((Number) latObj).doubleValue();
                if (lngObj instanceof Number) safeLng = ((Number) lngObj).doubleValue();
                if (radObj instanceof Number) safeRadius = ((Number) radObj).floatValue();
                if (!TextUtils.isEmpty(name)) safeZoneName = name;
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        firebaseHelper.listenToSafeZone(deviceId, safeZoneListener);

        refreshLocRef = FirebaseDatabase.getInstance().getReference("commands").child(deviceId).child("refreshLocation");
        refreshLocListener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                Object v = snapshot.getValue();
                long ts = (v instanceof Number) ? ((Number) v).longValue() : 0L;
                if (ts > lastRefreshLocTime) {
                    lastRefreshLocTime = ts;
                    syncTelemetryAndLocation(true);
                }
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        refreshLocRef.addValueEventListener(refreshLocListener);

        networkToggleCmdRef = FirebaseDatabase.getInstance().getReference("commands").child(deviceId).child("blockNetworkToggles");
        networkToggleCmdListener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                if (snapshot.exists() && snapshot.getValue() instanceof Boolean) {
                    prefsHelper.setBlockNetworkTogglesEnabled((Boolean) snapshot.getValue());
                }
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        networkToggleCmdRef.addValueEventListener(networkToggleCmdListener);

        powerMenuCmdRef = FirebaseDatabase.getInstance().getReference("commands").child(deviceId).child("blockPowerMenu");
        powerMenuCmdListener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                if (snapshot.exists() && snapshot.getValue() instanceof Boolean) {
                    prefsHelper.setBlockPowerMenuEnabled((Boolean) snapshot.getValue());
                }
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        powerMenuCmdRef.addValueEventListener(powerMenuCmdListener);

        googleSearchCmdRef = FirebaseDatabase.getInstance().getReference("commands").child(deviceId).child("blockGoogleSearch");
        googleSearchCmdListener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                if (snapshot.exists() && snapshot.getValue() instanceof Boolean) {
                    prefsHelper.setBlockGoogleSearchEnabled((Boolean) snapshot.getValue());
                }
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        googleSearchCmdRef.addValueEventListener(googleSearchCmdListener);

        wifiCmdRef = FirebaseDatabase.getInstance().getReference("commands").child(deviceId).child("wifiState");
        wifiCmdListener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                if (snapshot.exists() && snapshot.getValue() instanceof Boolean) {
                    boolean enable = (Boolean) snapshot.getValue();
                    handleRemoteWifiToggle(deviceId, enable);
                    wifiCmdRef.removeValue();
                }
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        wifiCmdRef.addValueEventListener(wifiCmdListener);

        appUpdateListener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                if (!snapshot.exists()) return;
                Object verObj = snapshot.child("versionCode").getValue();
                String apkUrl = snapshot.child("apkUrl").getValue(String.class);
                if (verObj instanceof Number && !TextUtils.isEmpty(apkUrl)) {
                    long ver = ((Number) verObj).longValue();
                    AppUpdateHelper.checkAndDownloadUpdate(FirebaseCommandService.this, ver, apkUrl);
                }
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        firebaseHelper.listenToAppUpdateConfig(appUpdateListener);

        cameraCmdRef = FirebaseDatabase.getInstance().getReference("commands").child(deviceId).child("camera");
        cameraCmdListener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                boolean active = false;
                String facing = "BACK";
                long cmdTime = 0L;
                Object val = snapshot.getValue();
                if (val instanceof Boolean) {
                    active = (Boolean) val;
                } else if (snapshot.exists()) {
                    active = Boolean.TRUE.equals(snapshot.child("active").getValue(Boolean.class));
                    String f = snapshot.child("facing").getValue(String.class);
                    if (!TextUtils.isEmpty(f)) facing = f;
                    Long t = snapshot.child("time").getValue(Long.class);
                    if (t != null) cmdTime = t;
                }

                if (active && (!lastCamActive || !facing.equalsIgnoreCase(lastCamFacing) || cmdTime > lastCamCmdTime)) {
                    lastCamActive = true;
                    lastCamFacing = facing;
                    lastCamCmdTime = cmdTime;
                    RemoteMonitorService.dispatchCommand(FirebaseCommandService.this,
                            RemoteMonitorService.ACTION_START_CAMERA, facing);
                } else if (!active && lastCamActive) {
                    lastCamActive = false;
                    RemoteMonitorService.dispatchCommand(FirebaseCommandService.this,
                            RemoteMonitorService.ACTION_STOP_CAMERA, null);
                }
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        cameraCmdRef.addValueEventListener(cameraCmdListener);

        audioCmdRef = FirebaseDatabase.getInstance().getReference("commands").child(deviceId).child("audio");
        audioCmdListener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                boolean active = false;
                long cmdTime = 0L;
                Object val = snapshot.getValue();
                if (val instanceof Boolean) {
                    active = (Boolean) val;
                } else if (snapshot.exists()) {
                    active = Boolean.TRUE.equals(snapshot.child("active").getValue(Boolean.class));
                    Long t = snapshot.child("time").getValue(Long.class);
                    if (t != null) cmdTime = t;
                }

                if (active && (!lastAudioActive || cmdTime > lastAudioCmdTime)) {
                    lastAudioActive = true;
                    lastAudioCmdTime = cmdTime;
                    RemoteMonitorService.dispatchCommand(FirebaseCommandService.this,
                            RemoteMonitorService.ACTION_START_AUDIO, null);
                } else if (!active && lastAudioActive) {
                    lastAudioActive = false;
                    RemoteMonitorService.dispatchCommand(FirebaseCommandService.this,
                            RemoteMonitorService.ACTION_STOP_AUDIO, null);
                }
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        audioCmdRef.addValueEventListener(audioCmdListener);

        screenCmdRef = FirebaseDatabase.getInstance().getReference("commands").child(deviceId).child("screenMirror");
        screenCmdListener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                boolean active = false;
                String mode = "AUTO";
                Object val = snapshot.getValue();
                if (val instanceof Boolean) {
                    active = (Boolean) val;
                } else if (snapshot.exists()) {
                    active = Boolean.TRUE.equals(snapshot.child("active").getValue(Boolean.class));
                    String m = snapshot.child("mode").getValue(String.class);
                    if (!TextUtils.isEmpty(m)) mode = m;
                }

                if (active) {
                    lastScreenActive = true;
                    boolean needProjection = "PROJECTION".equalsIgnoreCase(mode)
                            || Build.VERSION.SDK_INT < Build.VERSION_CODES.R;
                    if (needProjection) {
                        try {
                            Context launcherCtx = AppBlockService.getInstance() != null
                                    ? AppBlockService.getInstance()
                                    : FirebaseCommandService.this;
                            Intent i = new Intent(launcherCtx, ScreenCaptureConsentActivity.class);
                            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            launcherCtx.startActivity(i);
                        } catch (Exception e) {
                            firebaseHelper.updateStreamStatus(deviceId, "screen", "ERROR",
                                    "Cannot open screen capture prompt: " + e.getMessage());
                        }
                    } else if (!PermissionHelper.isAccessibilityServiceEnabled(FirebaseCommandService.this)
                            || AppBlockService.getInstance() == null) {
                        firebaseHelper.updateStreamStatus(deviceId, "screen", "ERROR",
                                "Enable Accessibility Service on child phone for Silent Mirror");
                    }
                } else if (lastScreenActive) {
                    lastScreenActive = false;
                    RemoteMonitorService.dispatchCommand(FirebaseCommandService.this,
                            RemoteMonitorService.ACTION_STOP_PROJECTION, null);
                }
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        screenCmdRef.addValueEventListener(screenCmdListener);

        listenersAttached = true;
    }

    private void executeRemoteLock(String deviceId) {
        if (devicePolicyManager != null && devicePolicyManager.isAdminActive(adminComponent)) {
            try { devicePolicyManager.lockNow(); } catch (SecurityException ignored) {}
        } else {
            firebaseHelper.sendAlert(deviceId, "LOCK_FAILED",
                    "Device Admin চালু না থাকায় রিমোট লক করা যায়নি।");
        }
        firebaseHelper.resetLockCommand(deviceId);
    }

    private void playLoudSiren(String deviceId) {
        stopSiren();
        try {
            try {
                AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                if (am != null) {
                    int maxVol = am.getStreamMaxVolume(AudioManager.STREAM_ALARM);
                    am.setStreamVolume(AudioManager.STREAM_ALARM, maxVol, 0);
                }
            } catch (SecurityException ignored) {}

            Uri alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (alarmUri == null) alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
            if (alarmUri == null) {
                firebaseHelper.resetSirenCommand(deviceId);
                return;
            }

            sirenPlayer = new MediaPlayer();
            sirenPlayer.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
            sirenPlayer.setDataSource(this, alarmUri);
            sirenPlayer.setLooping(true);
            sirenPlayer.setOnErrorListener((mp, what, extra) -> {
                stopSiren();
                firebaseHelper.resetSirenCommand(deviceId);
                return true;
            });
            sirenPlayer.prepare();
            sirenPlayer.start();

            handler.postDelayed(() -> {
                stopSiren();
                firebaseHelper.resetSirenCommand(deviceId);
            }, 20_000L);
        } catch (Exception e) {
            Log.e(TAG, "Siren failed: " + e.getMessage());
            stopSiren();
            firebaseHelper.resetSirenCommand(deviceId);
        }
    }

    private void stopSiren() {
        if (sirenPlayer != null) {
            try {
                if (sirenPlayer.isPlaying()) sirenPlayer.stop();
                sirenPlayer.release();
            } catch (Exception ignored) {}
            sirenPlayer = null;
        }
    }

    private void startAsForeground() {
        Intent openIntent = new Intent(this, DashboardActivity.class);
        PendingIntent pendingIntent = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("System Sync")
                .setContentText("Background service active")
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setOngoing(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                .setContentIntent(pendingIntent)
                .build();

        int serviceType = 0;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            serviceType = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC;
            boolean allowLocationFgs = LocationTelemetryHelper.hasLocationPermission(this)
                    && (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                    || LocationTelemetryHelper.hasBackgroundLocationPermission(this));
            if (allowLocationFgs) {
                serviceType |= ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION;
            }
        }

        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType);
        } catch (Exception e) {
            try {
                int fallbackType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                        ? ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC : 0;
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fallbackType);
            } catch (Exception fatal) {
                Log.e(TAG, "startAsForeground fallback failed: " + fatal.getMessage());
                stopSelf();
            }
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "System Sync", NotificationManager.IMPORTANCE_MIN);
            channel.setShowBadge(false);
            channel.setSound(null, null);
            channel.enableVibration(false);
            channel.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        if (prefsHelper != null && prefsHelper.isDeviceLinked() && canStartFromBackground(this)) {
            startService(getApplicationContext());
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        stopSiren();
        handler.removeCallbacks(heartbeatRunnable);

        if (contactObserver != null) {
            try { getContentResolver().unregisterContentObserver(contactObserver); } catch (Exception ignored) {}
        }
        if (smsObserver != null) {
            try { getContentResolver().unregisterContentObserver(smsObserver); } catch (Exception ignored) {}
        }

        if (prefsHelper != null && prefsHelper.isDeviceLinked()) {
            String deviceId = prefsHelper.getDeviceId();
            if (lockListener != null) firebaseHelper.removeLockListener(deviceId, lockListener);
            if (sirenListener != null) firebaseHelper.removeSirenListener(deviceId, sirenListener);
            if (safeZoneListener != null) firebaseHelper.removeSafeZoneListener(deviceId, safeZoneListener);
            if (appUpdateListener != null) firebaseHelper.removeAppUpdateConfigListener(appUpdateListener);
            if (refreshLocRef != null && refreshLocListener != null) refreshLocRef.removeEventListener(refreshLocListener);
            if (cameraCmdRef != null && cameraCmdListener != null) cameraCmdRef.removeEventListener(cameraCmdListener);
            if (audioCmdRef != null && audioCmdListener != null) audioCmdRef.removeEventListener(audioCmdListener);
            if (screenCmdRef != null && screenCmdListener != null) screenCmdRef.removeEventListener(screenCmdListener);
            if (networkToggleCmdRef != null && networkToggleCmdListener != null) networkToggleCmdRef.removeEventListener(networkToggleCmdListener);
            if (powerMenuCmdRef != null && powerMenuCmdListener != null) powerMenuCmdRef.removeEventListener(powerMenuCmdListener);
            if (googleSearchCmdRef != null && googleSearchCmdListener != null) googleSearchCmdRef.removeEventListener(googleSearchCmdListener);
            if (wifiCmdRef != null && wifiCmdListener != null) wifiCmdRef.removeEventListener(wifiCmdListener);
            listenersAttached = false;
        }
        super.onDestroy();
    }

    @Nullable @Override public IBinder onBind(Intent intent) { return null; }
}
