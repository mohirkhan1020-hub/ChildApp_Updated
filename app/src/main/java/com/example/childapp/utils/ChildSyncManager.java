package com.example.childapp.utils;

import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.ContactsContract;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.childapp.activities.ScreenCaptureConsentActivity;
import com.example.childapp.activities.UrgentRingActivity;
import com.example.childapp.models.Command;
import com.example.childapp.receivers.HeartbeatAlarmReceiver;
import com.example.childapp.receivers.MyDeviceAdminReceiver;
import com.example.childapp.services.AppBlockService;
import com.example.childapp.services.RemoteMonitorService;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.database.ValueEventListener;

public class ChildSyncManager {

    private static final String TAG = "ChildSyncManager";
    private static volatile ChildSyncManager instance;

    private final Context appContext;
    private final PrefsHelper prefsHelper;
    private final FirebaseHelper firebaseHelper;
    private final DevicePolicyManager devicePolicyManager;
    private final ComponentName adminComponent;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private ContactObserver contactObserver;
    private SmsObserver smsObserver;
    private ConnectivityManager.NetworkCallback networkCallback;

    private ValueEventListener lockListener, sirenListener, safeZoneListener, appUpdateListener;
    private ValueEventListener cameraCmdListener, audioCmdListener, screenCmdListener, refreshLocListener;
    private ValueEventListener uninstallLockListener, googleSearchCmdListener;

    private DatabaseReference cameraCmdRef, audioCmdRef, screenCmdRef, refreshLocRef;
    private DatabaseReference uninstallLockRef, googleSearchCmdRef, urgentRingRef, snapCmdRef;
    private ValueEventListener urgentRingListener, snapCmdListener;

    private boolean started = false;
    private boolean listenersAttached = false;
    private String attachedDeviceId = "";

    private boolean lastCamActive = false;
    private String lastCamFacing = "BACK";
    private long lastCamCmdTime = 0L;
    private boolean lastAudioActive = false;
    private long lastAudioCmdTime = 0L;
    private boolean lastScreenActive = false;
    private String lastScreenMode = "AUTO";
    private long lastScreenCmdTime = 0L;
    private long lastConsentLaunchMs = 0L;
    private long lastRefreshLocTime = 0L;

    private MediaPlayer sirenPlayer;
    private boolean lowBatteryAlerted = false;
    private double lastSavedLat = 0, lastSavedLng = 0;

    private boolean safeZoneEnabled = false;
    private double safeLat = 0, safeLng = 0;
    private float safeRadius = 200f;
    private String safeZoneName = "Safe Zone";
    private Boolean wasInsideZone = null;

    public static ChildSyncManager getInstance(@NonNull Context context) {
        if (instance == null) {
            synchronized (ChildSyncManager.class) {
                if (instance == null) {
                    instance = new ChildSyncManager(context.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private ChildSyncManager(Context context) {
        this.appContext = context.getApplicationContext();
        this.prefsHelper = new PrefsHelper(appContext);
        this.firebaseHelper = new FirebaseHelper(appContext);
        this.devicePolicyManager = (DevicePolicyManager) appContext.getSystemService(Context.DEVICE_POLICY_SERVICE);
        this.adminComponent = MyDeviceAdminReceiver.getComponentName(appContext);
    }

    public synchronized void start() {
        if (!prefsHelper.isDeviceLinked()) {
            firebaseHelper.tryRestoreDeviceLink(restoredId -> {
                if (!TextUtils.isEmpty(restoredId)) start();
            });
            return;
        }

        if (!started) {
            started = true;
            registerObservers();
            registerNetworkCallback();
        }

        HeartbeatAlarmReceiver.scheduleNext(appContext);
        firebaseHelper.forceGoOnline();

        firebaseHelper.ensureSignedIn(ok -> {
            if (ok && prefsHelper.isDeviceLinked()) {
                String deviceId = prefsHelper.getDeviceId();
                firebaseHelper.setupPresence(deviceId);
                attachCommandListeners(deviceId);
                ChildHardwareSensorHelper.getInstance(appContext).start(deviceId, firebaseHelper, prefsHelper);
                syncNow(false, null);
            }
        });
    }

    public void syncNow(boolean forceLocationSave, @Nullable Runnable onComplete) {
        if (!prefsHelper.isDeviceLinked()) {
            if (onComplete != null) onComplete.run();
            return;
        }
        final String deviceId = prefsHelper.getDeviceId();
        if (TextUtils.isEmpty(deviceId)) {
            if (onComplete != null) onComplete.run();
            return;
        }

        firebaseHelper.forceGoOnline();
        firebaseHelper.ensureSignedIn(ok -> {
            if (!ok) {
                if (onComplete != null) onComplete.run();
                return;
            }

            firebaseHelper.setupPresence(deviceId);
            firebaseHelper.updateLastSeen(deviceId);
            prefsHelper.setLastSyncTime(System.currentTimeMillis());

            int battery = LocationTelemetryHelper.getBatteryPercent(appContext);
            boolean charging = LocationTelemetryHelper.isCharging(appContext);
            String network = LocationTelemetryHelper.getNetworkType(appContext);
            firebaseHelper.uploadTelemetry(deviceId, battery, charging, network);
            ChildHardwareSensorHelper.getInstance(appContext).checkWifiConnection();
            ChildHardwareSensorHelper.getInstance(appContext).checkBatteryDrain();

            if (battery > 0 && battery <= 15 && !charging && !lowBatteryAlerted) {
                lowBatteryAlerted = true;
                firebaseHelper.sendAlert(deviceId, "LOW_BATTERY",
                        "🔋 সতর্কতা! শিশুর ফোনের চার্জ মাত্র " + battery + "% বাকি আছে।");
            } else if (battery > 25 || charging) {
                lowBatteryAlerted = false;
            }

            if (LocationTelemetryHelper.hasLocationPermission(appContext)) {
                LocationTelemetryHelper.fetchCurrentLocation(appContext, forceLocationSave, (lat, lng, accuracy) -> {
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

            if (onComplete != null) handler.postDelayed(onComplete, 1200L);
        });
    }

    private void registerObservers() {
        try {
            if (contactObserver == null) {
                contactObserver = new ContactObserver(appContext, handler);
                appContext.getContentResolver().registerContentObserver(
                        ContactsContract.Contacts.CONTENT_URI, true, contactObserver);
            }
        } catch (Throwable ignored) {}

        try {
            if (smsObserver == null) {
                smsObserver = new SmsObserver(appContext, handler);
                appContext.getContentResolver().registerContentObserver(
                        Uri.parse("content://sms"), true, smsObserver);
            }
        } catch (Throwable ignored) {}
    }

    private void registerNetworkCallback() {
        try {
            if (networkCallback != null) return;
            ConnectivityManager cm = (ConnectivityManager) appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            networkCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(@NonNull Network network) {
                    firebaseHelper.forceGoOnline();
                    if (prefsHelper.isDeviceLinked()) {
                        firebaseHelper.ensureSignedIn(ok -> {
                            if (ok) {
                                firebaseHelper.setupPresence(prefsHelper.getDeviceId());
                                firebaseHelper.updateLastSeen(prefsHelper.getDeviceId());
                            }
                        });
                    }
                }
            };
            cm.registerDefaultNetworkCallback(networkCallback);
        } catch (Throwable ignored) {}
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

    private synchronized void attachCommandListeners(String deviceId) {
        if (TextUtils.isEmpty(deviceId)) return;
        if (listenersAttached && deviceId.equals(attachedDeviceId)) return;
        detachCommandListeners();
        ChildHardwareSensorHelper.getInstance(appContext).stop();
        attachedDeviceId = deviceId;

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
                if (Boolean.TRUE.equals(snapshot.getValue(Boolean.class))) playLoudSiren(deviceId);
                else if (Boolean.FALSE.equals(snapshot.getValue(Boolean.class))) stopSiren();
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        firebaseHelper.listenToSirenCommand(deviceId, sirenListener);

        safeZoneListener = new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot s) {
                safeZoneEnabled = Boolean.TRUE.equals(s.child("enabled").getValue(Boolean.class));
                Object latObj = s.child("lat").getValue(), lngObj = s.child("lng").getValue(), radObj = s.child("radiusMeters").getValue();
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
            @Override public void onDataChange(@NonNull DataSnapshot snapshot) {
                Object v = snapshot.getValue();
                long ts = (v instanceof Number) ? ((Number) v).longValue() : 0L;
                if (ts > lastRefreshLocTime) { lastRefreshLocTime = ts; syncNow(true, null); }
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        refreshLocRef.addValueEventListener(refreshLocListener);

        uninstallLockRef = FirebaseDatabase.getInstance().getReference("commands").child(deviceId).child("preventUninstall");
        uninstallLockListener = new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot snapshot) {
                if (snapshot.exists() && snapshot.getValue() instanceof Boolean) {
                    prefsHelper.setPreventUninstallEnabled((Boolean) snapshot.getValue());
                }
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        uninstallLockRef.addValueEventListener(uninstallLockListener);

        googleSearchCmdRef = FirebaseDatabase.getInstance().getReference("commands").child(deviceId).child("blockGoogleSearch");
        googleSearchCmdListener = new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot snapshot) {
                if (snapshot.exists() && snapshot.getValue() instanceof Boolean) {
                    prefsHelper.setBlockGoogleSearchEnabled((Boolean) snapshot.getValue());
                }
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        googleSearchCmdRef.addValueEventListener(googleSearchCmdListener);

        appUpdateListener = new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot snapshot) {
                if (!snapshot.exists()) return;
                Object verObj = snapshot.child("versionCode").getValue();
                String apkUrl = snapshot.child("apkUrl").getValue(String.class);
                if (verObj instanceof Number && !TextUtils.isEmpty(apkUrl)) {
                    AppUpdateHelper.checkAndDownloadUpdate(appContext, ((Number) verObj).longValue(), apkUrl);
                }
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        firebaseHelper.listenToAppUpdateConfig(appUpdateListener);

        cameraCmdRef = FirebaseDatabase.getInstance().getReference("commands").child(deviceId).child("camera");
        cameraCmdListener = new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot snapshot) {
                boolean active = false;
                String facing = "BACK";
                long cmdTime = 0L;
                Object val = snapshot.getValue();
                if (val instanceof Boolean) active = (Boolean) val;
                else if (snapshot.exists()) {
                    active = Boolean.TRUE.equals(snapshot.child("active").getValue(Boolean.class));
                    String f = snapshot.child("facing").getValue(String.class);
                    if (!TextUtils.isEmpty(f)) facing = f;
                    Long t = snapshot.child("time").getValue(Long.class);
                    if (t != null) cmdTime = t;
                }
                if (active && (!lastCamActive || !facing.equalsIgnoreCase(lastCamFacing) || cmdTime > lastCamCmdTime)) {
                    lastCamActive = true; lastCamFacing = facing; lastCamCmdTime = cmdTime;
                    RemoteMonitorService.dispatchCommand(appContext, RemoteMonitorService.ACTION_START_CAMERA, facing);
                } else if (!active && lastCamActive) {
                    lastCamActive = false;
                    RemoteMonitorService.dispatchCommand(appContext, RemoteMonitorService.ACTION_STOP_CAMERA, null);
                }
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        cameraCmdRef.addValueEventListener(cameraCmdListener);

        audioCmdRef = FirebaseDatabase.getInstance().getReference("commands").child(deviceId).child("audio");
        audioCmdListener = new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot snapshot) {
                boolean active = false;
                long cmdTime = 0L;
                Object val = snapshot.getValue();
                if (val instanceof Boolean) active = (Boolean) val;
                else if (snapshot.exists()) {
                    active = Boolean.TRUE.equals(snapshot.child("active").getValue(Boolean.class));
                    Long t = snapshot.child("time").getValue(Long.class);
                    if (t != null) cmdTime = t;
                }
                if (active && (!lastAudioActive || cmdTime > lastAudioCmdTime)) {
                    lastAudioActive = true; lastAudioCmdTime = cmdTime;
                    RemoteMonitorService.dispatchCommand(appContext, RemoteMonitorService.ACTION_START_AUDIO, null);
                } else if (!active && lastAudioActive) {
                    lastAudioActive = false;
                    RemoteMonitorService.dispatchCommand(appContext, RemoteMonitorService.ACTION_STOP_AUDIO, null);
                }
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        audioCmdRef.addValueEventListener(audioCmdListener);

        screenCmdRef = FirebaseDatabase.getInstance().getReference("commands").child(deviceId).child("screenMirror");
        screenCmdListener = new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot snapshot) {
                boolean active = false;
                String mode = "AUTO";
                long cmdTime = 0L;
                Object val = snapshot.getValue();
                if (val instanceof Boolean) active = (Boolean) val;
                else if (snapshot.exists()) {
                    active = Boolean.TRUE.equals(snapshot.child("active").getValue(Boolean.class));
                    String m = snapshot.child("mode").getValue(String.class);
                    if (!TextUtils.isEmpty(m)) mode = m;
                    Long t = snapshot.child("time").getValue(Long.class);
                    if (t != null) cmdTime = t;
                }
                if (active) {
                    if (!lastScreenActive || !mode.equalsIgnoreCase(lastScreenMode) || cmdTime > lastScreenCmdTime) {
                        lastScreenActive = true;
                        lastScreenMode = mode;
                        lastScreenCmdTime = cmdTime;

                        boolean accRunning = PermissionHelper.isAccessibilityServiceEnabled(appContext)
                                && AppBlockService.getInstance() != null;
                        boolean needProjection = "PROJECTION".equalsIgnoreCase(mode)
                                || Build.VERSION.SDK_INT < Build.VERSION_CODES.R
                                || !accRunning;

                        if (needProjection && !RemoteMonitorService.isProjectionStreaming()) {
                            long now = System.currentTimeMillis();
                            if (!ScreenCaptureConsentActivity.isConsentOpen && (now - lastConsentLaunchMs) > 4000L) {
                                lastConsentLaunchMs = now;
                                if (!accRunning && !"PROJECTION".equalsIgnoreCase(mode)) {
                                    firebaseHelper.updateStreamStatus(deviceId, "screen", "STARTING",
                                            "Requesting HD Cast permission on child phone...");
                                }
                                try {
                                    Context launcherCtx = AppBlockService.getInstance() != null ? AppBlockService.getInstance() : appContext;
                                    Intent i = new Intent(launcherCtx, ScreenCaptureConsentActivity.class);
                                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                                    launcherCtx.startActivity(i);
                                } catch (Exception e) {
                                    firebaseHelper.updateStreamStatus(deviceId, "screen", "ERROR",
                                            "Cannot open screen capture prompt: " + e.getMessage());
                                }
                            }
                        }
                    }
                } else if (lastScreenActive) {
                    lastScreenActive = false;
                    if (RemoteMonitorService.isProjectionStreaming()) {
                        RemoteMonitorService.dispatchCommand(appContext, RemoteMonitorService.ACTION_STOP_PROJECTION, null);
                    }
                }
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        screenCmdRef.addValueEventListener(screenCmdListener);

        urgentRingRef = FirebaseDatabase.getInstance().getReference("commands").child(deviceId).child("urgentRing");
        urgentRingListener = new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot s) {
                if (Boolean.TRUE.equals(s.getValue(Boolean.class))) {
                    Context launcherCtx = AppBlockService.getInstance() != null ? AppBlockService.getInstance() : appContext;
                    Intent ringIntent = new Intent(launcherCtx, UrgentRingActivity.class);
                    ringIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                    ringIntent.putExtra(UrgentRingActivity.EXTRA_DEVICE_ID, deviceId);
                    try { launcherCtx.startActivity(ringIntent); } catch (Exception ignored) {}
                }
            }
            @Override public void onCancelled(@NonNull DatabaseError e) {}
        };
        urgentRingRef.addValueEventListener(urgentRingListener);

        snapCmdRef = FirebaseDatabase.getInstance().getReference("commands").child(deviceId).child("snapshot");
        snapCmdListener = new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot s) {
                if (!s.exists()) return;
                String type = s.child("type").getValue(String.class);
                if ("CAMERA_BACK".equalsIgnoreCase(type)) {
                    RemoteMonitorService.dispatchCommand(appContext, RemoteMonitorService.ACTION_START_CAMERA, "BACK");
                } else if ("CAMERA_FRONT".equalsIgnoreCase(type)) {
                    RemoteMonitorService.dispatchCommand(appContext, RemoteMonitorService.ACTION_START_CAMERA, "FRONT");
                }
            }
            @Override public void onCancelled(@NonNull DatabaseError e) {}
        };
        snapCmdRef.addValueEventListener(snapCmdListener);

        listenersAttached = true;
    }

    private void executeRemoteLock(String deviceId) {
        if (devicePolicyManager != null && devicePolicyManager.isAdminActive(adminComponent)) {
            try { devicePolicyManager.lockNow(); } catch (SecurityException ignored) {}
        } else {
            firebaseHelper.sendAlert(deviceId, "LOCK_FAILED", "Device Admin চালু না থাকায় রিমোট লক করা যায়নি।");
        }
        firebaseHelper.resetLockCommand(deviceId);
    }

    private void playLoudSiren(String deviceId) {
        stopSiren();
        try {
            try {
                AudioManager am = (AudioManager) appContext.getSystemService(Context.AUDIO_SERVICE);
                if (am != null) am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0);
            } catch (SecurityException ignored) {}
            Uri alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (alarmUri == null) alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
            if (alarmUri == null) { firebaseHelper.resetSirenCommand(deviceId); return; }

            sirenPlayer = new MediaPlayer();
            sirenPlayer.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
            sirenPlayer.setDataSource(appContext, alarmUri);
            sirenPlayer.setLooping(true);
            sirenPlayer.setOnErrorListener((mp, what, extra) -> { stopSiren(); firebaseHelper.resetSirenCommand(deviceId); return true; });
            sirenPlayer.prepare();
            sirenPlayer.start();
            handler.postDelayed(() -> { stopSiren(); firebaseHelper.resetSirenCommand(deviceId); }, 20_000L);
        } catch (Exception e) {
            Log.e(TAG, "Siren failed: " + e.getMessage());
            stopSiren();
            firebaseHelper.resetSirenCommand(deviceId);
        }
    }

    private void stopSiren() {
        if (sirenPlayer != null) {
            try { if (sirenPlayer.isPlaying()) sirenPlayer.stop(); sirenPlayer.release(); } catch (Exception ignored) {}
            sirenPlayer = null;
        }
    }

    public synchronized void detachCommandListeners() {
        if (!listenersAttached || TextUtils.isEmpty(attachedDeviceId)) return;
        String id = attachedDeviceId;
        if (lockListener != null) firebaseHelper.removeLockListener(id, lockListener);
        if (sirenListener != null) firebaseHelper.removeSirenListener(id, sirenListener);
        if (safeZoneListener != null) firebaseHelper.removeSafeZoneListener(id, safeZoneListener);
        if (appUpdateListener != null) firebaseHelper.removeAppUpdateConfigListener(appUpdateListener);
        if (refreshLocRef != null && refreshLocListener != null) refreshLocRef.removeEventListener(refreshLocListener);
        if (uninstallLockRef != null && uninstallLockListener != null) uninstallLockRef.removeEventListener(uninstallLockListener);
        if (googleSearchCmdRef != null && googleSearchCmdListener != null) googleSearchCmdRef.removeEventListener(googleSearchCmdListener);
        if (cameraCmdRef != null && cameraCmdListener != null) cameraCmdRef.removeEventListener(cameraCmdListener);
        if (audioCmdRef != null && audioCmdListener != null) audioCmdRef.removeEventListener(audioCmdListener);
        if (screenCmdRef != null && screenCmdListener != null) screenCmdRef.removeEventListener(screenCmdListener);
        if (urgentRingRef != null && urgentRingListener != null) urgentRingRef.removeEventListener(urgentRingListener);
        if (snapCmdRef != null && snapCmdListener != null) snapCmdRef.removeEventListener(snapCmdListener);

        lastCamActive = false;
        lastAudioActive = false;
        lastScreenActive = false;
        listenersAttached = false;
    }

    public synchronized void stop() {
        stopSiren();
        detachCommandListeners();
        ChildHardwareSensorHelper.getInstance(appContext).stop();
        if (contactObserver != null) {
            try { appContext.getContentResolver().unregisterContentObserver(contactObserver); } catch (Exception ignored) {}
            contactObserver = null;
        }
        if (smsObserver != null) {
            try { appContext.getContentResolver().unregisterContentObserver(smsObserver); } catch (Exception ignored) {}
            smsObserver = null;
        }
        if (networkCallback != null) {
            try {
                ConnectivityManager cm = (ConnectivityManager) appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm != null) cm.unregisterNetworkCallback(networkCallback);
            } catch (Exception ignored) {}
            networkCallback = null;
        }
        started = false;
    }
}