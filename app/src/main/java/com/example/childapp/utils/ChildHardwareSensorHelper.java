package com.example.childapp.utils;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import com.example.childapp.services.AppBlockService;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.database.ValueEventListener;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

public class ChildHardwareSensorHelper implements SensorEventListener {

    private static volatile ChildHardwareSensorHelper instance;

    private final Context context;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private FirebaseHelper firebaseHelper;
    private PrefsHelper prefsHelper;
    private String deviceId = "";
    private volatile boolean started = false;

    // Sensor & Walking Alert
    private SensorManager sensorManager;
    private Sensor accelerometer;
    private PowerManager powerManager;
    private long walkingConsecutiveCount = 0L;
    private long lastWalkingAlertTime = 0L;

    // Flashlight
    private CameraManager cameraManager;
    private String backCameraId = null;
    private boolean isTorchOn = false;

    // Wi-Fi Tracker
    private String lastRecordedSsid = "";

    // Battery Drain Tracker (15 mins)
    private int lastBatterySample = -1;
    private long lastBatterySampleTime = 0L;

    // Lockscreen Custom Notice Overlay
    private View lockNoticeOverlay = null;
    private WindowManager windowManager;
    private WindowManager activeOverlayWm = null;

    // Intercom Voice
    private long lastPlayedIntercomTime = 0L;
    private MediaPlayer intercomPlayer = null;
    private File lastIntercomFile = null;

    // Firebase Listeners
    private ValueEventListener flashlightListener, lockNoticeListener, intercomListener, grayscaleListener;
    private DatabaseReference flashlightRef, lockNoticeRef, intercomRef, grayscaleRef;

    public static ChildHardwareSensorHelper getInstance(@NonNull Context ctx) {
        if (instance == null) {
            synchronized (ChildHardwareSensorHelper.class) {
                if (instance == null) {
                    instance = new ChildHardwareSensorHelper(ctx.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private ChildHardwareSensorHelper(Context ctx) {
        this.context = ctx;
        this.sensorManager = (SensorManager) ctx.getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager != null) {
            this.accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        }
        this.powerManager = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        this.windowManager = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        initCamera();
    }

    private void initCamera() {
        try {
            cameraManager = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
            if (cameraManager != null) {
                for (String id : cameraManager.getCameraIdList()) {
                    CameraCharacteristics chars = cameraManager.getCameraCharacteristics(id);
                    Integer facing = chars.get(CameraCharacteristics.LENS_FACING);
                    Boolean flashAvailable = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                    if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK
                            && flashAvailable != null && flashAvailable) {
                        backCameraId = id;
                        break;
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    public synchronized void start(String devId, FirebaseHelper fb, PrefsHelper prefs) {
        if (TextUtils.isEmpty(devId)) return;
        this.firebaseHelper = fb;
        this.prefsHelper = prefs;
        if (started && devId.equals(this.deviceId)) {
            checkWifiConnection();
            checkBatteryDrain();
            return;
        }
        stop();
        this.deviceId = devId;
        this.started = true;

        registerMotionSensor();
        attachFirebaseCommands();
        checkWifiConnection();
        checkBatteryDrain();
    }

    private void registerMotionSensor() {
        if (sensorManager != null && accelerometer != null) {
            try {
                sensorManager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_NORMAL);
            } catch (Exception ignored) {}
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() != Sensor.TYPE_ACCELEROMETER) return;

        boolean isScreenOn = powerManager != null && powerManager.isInteractive();
        if (!isScreenOn) {
            walkingConsecutiveCount = 0L;
            return;
        }

        float x = event.values[0];
        float y = event.values[1];
        float z = event.values[2];
        double mag = Math.sqrt(x * x + y * y + z * z);
        double delta = Math.abs(mag - SensorManager.GRAVITY_EARTH);

        if (delta > 2.2) {
            walkingConsecutiveCount++;
            if (walkingConsecutiveCount >= 10) {
                long now = System.currentTimeMillis();
                if (now - lastWalkingAlertTime > 60_000L) {
                    lastWalkingAlertTime = now;
                    mainHandler.post(() ->
                            Toast.makeText(context, "⚠️ রাস্তা পার হওয়ার সময় ফোনে তাকাবেন না!", Toast.LENGTH_LONG).show());
                    if (firebaseHelper != null && !TextUtils.isEmpty(deviceId)) {
                        firebaseHelper.sendAlert(deviceId, "WALKING_AND_LOOKING",
                                "⚠️ শিশু রাস্তায় হেঁটে চলার সময় ফোনে তাকিয়ে ছিল!");
                    }
                }
            }
        } else {
            if (walkingConsecutiveCount > 0) walkingConsecutiveCount--;
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private void attachFirebaseCommands() {
        if (TextUtils.isEmpty(deviceId)) return;

        grayscaleRef = FirebaseDatabase.getInstance().getReference("settings").child(deviceId).child("bedtimeGrayscale");
        grayscaleListener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot s) {
                boolean enable = Boolean.TRUE.equals(s.getValue(Boolean.class));
                setGrayscaleMode(enable);
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        grayscaleRef.addValueEventListener(grayscaleListener);

        flashlightRef = FirebaseDatabase.getInstance().getReference("commands").child(deviceId).child("flashlight");
        flashlightListener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot s) {
                Boolean state = s.getValue(Boolean.class);
                setFlashlight(Boolean.TRUE.equals(state));
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        flashlightRef.addValueEventListener(flashlightListener);

        lockNoticeRef = FirebaseDatabase.getInstance().getReference("settings").child(deviceId).child("lockscreenNotice");
        lockNoticeListener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot s) {
                boolean enabled = Boolean.TRUE.equals(s.child("enabled").getValue(Boolean.class));
                String text = s.child("text").getValue(String.class);
                updateLockscreenNotice(text, enabled);
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        lockNoticeRef.addValueEventListener(lockNoticeListener);

        intercomRef = FirebaseDatabase.getInstance().getReference("commands").child(deviceId).child("intercom");
        intercomListener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot s) {
                if (!s.exists()) return;
                String b64 = s.child("data").getValue(String.class);
                Long ts = s.child("timestamp").getValue(Long.class);
                long time = ts != null ? ts : 0L;
                if (!TextUtils.isEmpty(b64) && time > lastPlayedIntercomTime) {
                    lastPlayedIntercomTime = time;
                    playIntercomVoice(b64);
                }
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        intercomRef.addValueEventListener(intercomListener);
    }

    public void setFlashlight(boolean enable) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && cameraManager != null && backCameraId != null) {
            try {
                cameraManager.setTorchMode(backCameraId, enable);
                isTorchOn = enable;
            } catch (Exception ignored) {}
        }
    }

    public void checkWifiConnection() {
        try {
            WifiManager wm = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null && wm.isWifiEnabled()) {
                WifiInfo info = wm.getConnectionInfo();
                if (info != null) {
                    String ssid = info.getSSID();
                    if (!TextUtils.isEmpty(ssid) && !ssid.contains("unknown ssid")) {
                        ssid = ssid.replace("\"", "");
                        String bssid = info.getBSSID();
                        if (!ssid.equals(lastRecordedSsid) && !TextUtils.isEmpty(ssid)) {
                            lastRecordedSsid = ssid;
                            if (firebaseHelper != null && !TextUtils.isEmpty(deviceId)) {
                                firebaseHelper.uploadWifiHistory(deviceId, AppInfoHelper.getTodayDateKey(), ssid, bssid);
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    public void checkBatteryDrain() {
        try {
            Intent batIntent = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (batIntent == null) return;
            int level = batIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = batIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            int plugged = batIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);

            if (level >= 0 && scale > 0 && plugged == 0) {
                int pct = Math.round((level * 100f) / scale);
                long now = System.currentTimeMillis();

                if (lastBatterySample == -1) {
                    lastBatterySample = pct;
                    lastBatterySampleTime = now;
                    return;
                }

                if (now - lastBatterySampleTime >= 15 * 60_000L) {
                    int drop = lastBatterySample - pct;
                    if (drop >= 10) {
                        if (firebaseHelper != null && !TextUtils.isEmpty(deviceId)) {
                            firebaseHelper.sendAlert(deviceId, "RAPID_BATTERY_DRAIN",
                                    "⚡ ব্যাটারি দ্রুত খরচ হচ্ছে (১৫ মিনিটে " + drop + "% কমেছে)—সম্ভবত হেভি গেম বা ভিডিও চলছে!");
                        }
                    }
                    lastBatterySample = pct;
                    lastBatterySampleTime = now;
                }
            } else {
                lastBatterySample = -1;
            }
        } catch (Exception ignored) {}
    }

    public void hideTemporaryOverlays() {
        mainHandler.post(() -> {
            if (lockNoticeOverlay != null && activeOverlayWm != null) {
                try { activeOverlayWm.removeViewImmediate(lockNoticeOverlay); } catch (Exception ignored) {}
                lockNoticeOverlay = null;
                activeOverlayWm = null;
            }
        });
    }

    private void updateLockscreenNotice(String text, boolean enabled) {
        mainHandler.post(() -> {
            try {
                if (lockNoticeOverlay != null && activeOverlayWm != null) {
                    try { activeOverlayWm.removeViewImmediate(lockNoticeOverlay); } catch (Exception ignored) {}
                    lockNoticeOverlay = null;
                    activeOverlayWm = null;
                }
                if (!enabled || TextUtils.isEmpty(text)) {
                    return;
                }
                if (!PermissionHelper.isDeviceAdminActive(context) || !PermissionHelper.hasAllPermissions(context)) {
                    return;
                }

                AppBlockService accService = AppBlockService.getInstance();
                WindowManager targetWm = null;
                int layoutType;
                if (accService != null) {
                    targetWm = (WindowManager) accService.getSystemService(Context.WINDOW_SERVICE);
                    layoutType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1
                            ? WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                            : WindowManager.LayoutParams.TYPE_PHONE;
                } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)) {
                    targetWm = windowManager;
                    layoutType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                            : WindowManager.LayoutParams.TYPE_PHONE;
                } else {
                    return;
                }
                if (targetWm == null) return;

                LinearLayout layout = new LinearLayout(context);
                layout.setOrientation(LinearLayout.VERTICAL);
                layout.setGravity(Gravity.CENTER);

                GradientDrawable gd = new GradientDrawable();
                gd.setColor(Color.argb(240, 220, 38, 38));
                gd.setCornerRadius(28f);
                layout.setBackground(gd);

                int p = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 16, context.getResources().getDisplayMetrics());
                layout.setPadding(p, p, p, p);

                TextView tv = new TextView(context);
                tv.setText("📢 জরুরি নোটিশ:\n" + text);
                tv.setTextColor(Color.WHITE);
                tv.setTextSize(16f);
                tv.setGravity(Gravity.CENTER);
                layout.addView(tv);

                WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        layoutType,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT
                );
                params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                params.y = 80;

                targetWm.addView(layout, params);
                lockNoticeOverlay = layout;
                activeOverlayWm = targetWm;
            } catch (Exception ignored) {}
        });
    }

    private void playIntercomVoice(String base64PcmOrAudio) {
        new Thread(() -> {
            try {
                byte[] audioBytes = Base64.decode(base64PcmOrAudio, Base64.DEFAULT);
                File tempAudio = new File(context.getCacheDir(), "intercom_" + System.currentTimeMillis() + ".3gp");
                try (FileOutputStream fos = new FileOutputStream(tempAudio)) {
                    fos.write(audioBytes);
                }

                mainHandler.post(() -> {
                    try {
                        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
                        if (am != null) {
                            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                            am.setStreamVolume(AudioManager.STREAM_MUSIC, (int) (max * 0.85f), 0);
                        }

                        if (intercomPlayer != null) {
                            try { intercomPlayer.release(); } catch (Exception ignored) {}
                        }
                        if (lastIntercomFile != null && lastIntercomFile.exists()) {
                            lastIntercomFile.delete();
                        }
                        lastIntercomFile = tempAudio;

                        intercomPlayer = new MediaPlayer();
                        intercomPlayer.setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build());
                        intercomPlayer.setDataSource(tempAudio.getAbsolutePath());
                        intercomPlayer.setOnCompletionListener(mp -> {
                            try { tempAudio.delete(); } catch (Exception ignored) {}
                        });
                        intercomPlayer.prepare();
                        intercomPlayer.start();
                        Toast.makeText(context, "📢 প্যারেন্টের ভয়েস মেসেজ...", Toast.LENGTH_SHORT).show();
                    } catch (Exception ignored) {}
                });
            } catch (Exception ignored) {}
        }).start();
    }

    public void recordAndUploadSosAudio(String devId) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        new Thread(() -> {
            MediaRecorder recorder = null;
            final File tempSos = new File(context.getCacheDir(), "sos_" + System.currentTimeMillis() + ".3gp");
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    recorder = new MediaRecorder(context);
                } else {
                    recorder = new MediaRecorder();
                }
                recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
                recorder.setOutputFormat(MediaRecorder.OutputFormat.THREE_GPP);
                recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AMR_NB);
                recorder.setOutputFile(tempSos.getAbsolutePath());
                recorder.prepare();
                recorder.start();

                final MediaRecorder activeRecorder = recorder;
                mainHandler.postDelayed(() -> {
                    try {
                        activeRecorder.stop();
                    } catch (Exception ignored) {
                    } finally {
                        try { activeRecorder.release(); } catch (Exception ignored) {}
                    }
                    new Thread(() -> {
                        try {
                            if (tempSos.exists() && tempSos.length() > 500) {
                                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                                try (FileInputStream fis = new FileInputStream(tempSos)) {
                                    byte[] buf = new byte[4096];
                                    int n;
                                    while ((n = fis.read(buf)) != -1) {
                                        baos.write(buf, 0, n);
                                    }
                                }
                                String b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                                if (firebaseHelper != null && !TextUtils.isEmpty(devId)) {
                                    firebaseHelper.uploadSosAudio(devId, AppInfoHelper.getTodayDateKey(), b64, 10);
                                    firebaseHelper.sendAlert(devId, "SOS_AUDIO_RECORDED", "🎙️ SOS জরুরি ১০ সেকেন্ডের আশপাশের অডিও আপলোড হয়েছে।");
                                }
                            }
                        } catch (Exception ignored) {
                        } finally {
                            try { if (tempSos.exists()) tempSos.delete(); } catch (Exception ignored) {}
                        }
                    }).start();
                }, 10_000L);
            } catch (Exception e) {
                if (recorder != null) try { recorder.release(); } catch (Exception ignored) {}
                try { if (tempSos.exists()) tempSos.delete(); } catch (Exception ignored) {}
            }
        }).start();
    }

    public synchronized void stop() {
        if (sensorManager != null) {
            try { sensorManager.unregisterListener(this); } catch (Exception ignored) {}
        }
        setFlashlight(false);
        updateLockscreenNotice("", false);
        if (flashlightRef != null && flashlightListener != null) flashlightRef.removeEventListener(flashlightListener);
        if (lockNoticeRef != null && lockNoticeListener != null) lockNoticeRef.removeEventListener(lockNoticeListener);
        if (intercomRef != null && intercomListener != null) intercomRef.removeEventListener(intercomListener);
        if (grayscaleRef != null && grayscaleListener != null) grayscaleRef.removeEventListener(grayscaleListener);
        flashlightListener = null;
        lockNoticeListener = null;
        intercomListener = null;
        grayscaleListener = null;
        started = false;
        if (intercomPlayer != null) {
            try { intercomPlayer.release(); } catch (Exception ignored) {}
            intercomPlayer = null;
        }
        if (lastIntercomFile != null && lastIntercomFile.exists()) {
            try { lastIntercomFile.delete(); } catch (Exception ignored) {}
            lastIntercomFile = null;
        }
    }

    private void setGrayscaleMode(boolean enable) {
        try {
            Settings.Secure.putInt(context.getContentResolver(), "accessibility_display_daltonizer_enabled", enable ? 1 : 0);
            Settings.Secure.putInt(context.getContentResolver(), "accessibility_display_daltonizer", 0);
        } catch (Exception ignored) {}
    }
}