// Created with Wevlo Studio
package com.example.childapp.receivers;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import androidx.annotation.NonNull;

import com.example.childapp.services.FirebaseCommandService;
import com.example.childapp.utils.ChildSyncManager;
import com.example.childapp.utils.PrefsHelper;

import java.util.concurrent.atomic.AtomicBoolean;

public class HeartbeatAlarmReceiver extends BroadcastReceiver {

    public static final String ACTION_HEARTBEAT = "com.example.childapp.ACTION_HEARTBEAT";
    private static final long INTERVAL_MS = 3 * 60 * 1000L;

    public static void scheduleNext(@NonNull Context context) {
        try {
            Context appCtx = context.getApplicationContext();
            PrefsHelper prefs = new PrefsHelper(appCtx);
            if (!prefs.isDeviceLinked()) return;

            AlarmManager am = (AlarmManager) appCtx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;

            Intent intent = new Intent(appCtx, HeartbeatAlarmReceiver.class);
            intent.setAction(ACTION_HEARTBEAT);
            PendingIntent pi = PendingIntent.getBroadcast(
                    appCtx, 3001, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            long triggerAt = SystemClock.elapsedRealtime() + INTERVAL_MS;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi);
            } else {
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi);
            }
        } catch (Exception ignored) {}
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null) return;
        Context appCtx = context.getApplicationContext();
        PrefsHelper prefs = new PrefsHelper(appCtx);
        if (!prefs.isDeviceLinked()) return;

        scheduleNext(appCtx);

        final PendingResult pendingResult = goAsync();
        final AtomicBoolean finished = new AtomicBoolean(false);
        PowerManager pm = (PowerManager) appCtx.getSystemService(Context.POWER_SERVICE);
        final PowerManager.WakeLock wl = pm != null
                ? pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ChildGuard:HeartbeatWL")
                : null;

        try {
            if (wl != null) wl.acquire(12_000L);
        } catch (Exception ignored) {}

        Runnable finishSafe = () -> {
            if (finished.compareAndSet(false, true)) {
                try {
                    if (wl != null && wl.isHeld()) wl.release();
                } catch (Exception ignored) {}
                pendingResult.finish();
            }
        };

        new Handler(Looper.getMainLooper()).postDelayed(finishSafe, 10_000L);

        FirebaseCommandService.startService(appCtx);
        ChildSyncManager manager = ChildSyncManager.getInstance(appCtx);
        manager.start();
        manager.syncNow(false, finishSafe);
    }
}