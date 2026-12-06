package com.example.childapp.services;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import com.example.childapp.receivers.HeartbeatAlarmReceiver;
import com.example.childapp.utils.ChildSyncManager;
import com.example.childapp.utils.PermissionHelper;
import com.example.childapp.utils.PrefsHelper;

public class FirebaseCommandService extends Service {

    private static final String CHANNEL_ID = "child_guard_keepalive";
    private static final int NOTIFICATION_ID = 1001;
    private static final long KEEP_ALIVE_MS = 2 * 60 * 1000L;

    private final Handler keepAliveHandler = new Handler(Looper.getMainLooper());
    private BroadcastReceiver screenReceiver;

    private final Runnable keepAliveRunnable = new Runnable() {
        @Override
        public void run() {
            Context appCtx = getApplicationContext();
            PrefsHelper prefs = new PrefsHelper(appCtx);
            if (prefs.isDeviceLinked()) {
                ChildSyncManager manager = ChildSyncManager.getInstance(appCtx);
                manager.start();
                manager.syncNow(false, null);
                keepAliveHandler.postDelayed(this, KEEP_ALIVE_MS);
            }
        }
    };

    public static void startService(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        PrefsHelper prefs = new PrefsHelper(appCtx);
        if (!prefs.isDeviceLinked()) return;

        ChildSyncManager.getInstance(appCtx).start();
        HeartbeatAlarmReceiver.scheduleNext(appCtx);

        boolean canStartFg = AppBlockService.getInstance() != null
                || PermissionHelper.isBatteryOptimizationIgnored(appCtx)
                || Build.VERSION.SDK_INT < Build.VERSION_CODES.S;

        if (canStartFg) {
            try {
                Intent svc = new Intent(appCtx, FirebaseCommandService.class);
                ContextCompat.startForegroundService(appCtx, svc);
            } catch (Exception ignored) {}
        }
    }

    public static boolean canStartFromBackground(@NonNull Context context) {
        return AppBlockService.getInstance() != null
                || PermissionHelper.isBatteryOptimizationIgnored(context)
                || Build.VERSION.SDK_INT < Build.VERSION_CODES.S;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createSilentChannel();
        promoteForeground();
        registerScreenReceiver();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        promoteForeground();
        PrefsHelper prefs = new PrefsHelper(this);
        if (!prefs.isDeviceLinked()) {
            stopSelf();
            return START_NOT_STICKY;
        }

        ChildSyncManager.getInstance(this).start();
        HeartbeatAlarmReceiver.scheduleNext(this);

        keepAliveHandler.removeCallbacks(keepAliveRunnable);
        keepAliveHandler.postDelayed(keepAliveRunnable, KEEP_ALIVE_MS);
        return START_STICKY;
    }

    private void promoteForeground() {
        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Child Guard Active")
                .setContentText("Background protection synced")
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setOngoing(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                .build();

        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                ? ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC : 0;
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type);
        } catch (Exception ignored) {}
    }

    private void createSilentChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "Background Protection", NotificationManager.IMPORTANCE_MIN);
            ch.setShowBadge(false);
            ch.setSound(null, null);
            ch.enableVibration(false);
            ch.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private void registerScreenReceiver() {
        if (screenReceiver != null) return;
        screenReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (new PrefsHelper(context).isDeviceLinked()) {
                    ChildSyncManager.getInstance(context).syncNow(false, null);
                }
            }
        };
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        ContextCompat.registerReceiver(this, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        HeartbeatAlarmReceiver.scheduleNext(getApplicationContext());
        startService(getApplicationContext());
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        keepAliveHandler.removeCallbacks(keepAliveRunnable);
        if (screenReceiver != null) {
            try { unregisterReceiver(screenReceiver); } catch (Exception ignored) {}
            screenReceiver = null;
        }
        if (new PrefsHelper(this).isDeviceLinked()) {
            HeartbeatAlarmReceiver.scheduleNext(getApplicationContext());
        }
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
