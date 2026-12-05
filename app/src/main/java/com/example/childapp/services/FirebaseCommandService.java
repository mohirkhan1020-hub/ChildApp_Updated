package com.example.childapp.services;

import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.childapp.receivers.HeartbeatAlarmReceiver;
import com.example.childapp.utils.ChildSyncManager;
import com.example.childapp.utils.PrefsHelper;

public class FirebaseCommandService extends Service {

    private static final String CHANNEL_ID = "sys_sync_v2";
    private static final int NOTIFICATION_ID = 1001;

    public static void startService(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        PrefsHelper prefs = new PrefsHelper(appCtx);

        ChildSyncManager.getInstance(appCtx).start();
        if (prefs.isDeviceLinked()) {
            HeartbeatAlarmReceiver.scheduleNext(appCtx);
        }

        try {
            NotificationManager nm = (NotificationManager) appCtx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.cancel(NOTIFICATION_ID);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    nm.deleteNotificationChannel(CHANNEL_ID);
                }
            }
        } catch (Exception ignored) {}
    }

    public static boolean canStartFromBackground(@NonNull Context context) {
        return true;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startService(this);
        stopSelf();
        return START_NOT_STICKY;
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}