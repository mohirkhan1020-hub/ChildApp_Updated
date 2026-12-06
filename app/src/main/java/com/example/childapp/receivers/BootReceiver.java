package com.example.childapp.receivers;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import androidx.core.os.UserManagerCompat;

import com.example.childapp.utils.ChildSyncManager;
import com.example.childapp.utils.FirebaseHelper;
import com.example.childapp.utils.PrefsHelper;
import com.example.childapp.workers.ReportUploadWorker;
import com.example.childapp.workers.TimeLimitWorker;

import java.util.concurrent.atomic.AtomicBoolean;

public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        if (!UserManagerCompat.isUserUnlocked(context)) return;

        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action)) {

            final Context appCtx = context.getApplicationContext();
            final PrefsHelper prefsHelper = new PrefsHelper(appCtx);

            final PendingResult pendingResult = goAsync();
            final AtomicBoolean finished = new AtomicBoolean(false);
            Runnable safeFinish = () -> {
                if (finished.compareAndSet(false, true)) pendingResult.finish();
            };
            new Handler(Looper.getMainLooper()).postDelayed(safeFinish, 8000L);

            Runnable startAll = () -> {
                TimeLimitWorker.schedule(appCtx);
                ReportUploadWorker.schedule(appCtx);
                HeartbeatAlarmReceiver.scheduleNext(appCtx);
                ChildSyncManager.getInstance(appCtx).start();

                FirebaseHelper fh = new FirebaseHelper(appCtx);
                fh.ensureSignedIn(ok -> {
                    if (ok && prefsHelper.isDeviceLinked()) {
                        fh.setupPresence(prefsHelper.getDeviceId());
                        if (Intent.ACTION_BOOT_COMPLETED.equals(action) && prefsHelper.isAlertRebootEnabled()) {
                            fh.logTamperAudit(prefsHelper.getDeviceId(),
                                    "DEVICE_REBOOTED", "শিশুর ফোন রিস্টার্ট হয়েছে।",
                                    done -> safeFinish.run());
                        } else {
                            fh.updateLastSeen(prefsHelper.getDeviceId(), done -> safeFinish.run());
                        }
                    } else {
                        safeFinish.run();
                    }
                });
            };

            if (prefsHelper.isDeviceLinked()) {
                startAll.run();
            } else {
                new FirebaseHelper(appCtx).tryRestoreDeviceLink(restoredId -> {
                    if (!TextUtils.isEmpty(restoredId)) {
                        startAll.run();
                    } else {
                        safeFinish.run();
                    }
                });
            }
        }
    }
}