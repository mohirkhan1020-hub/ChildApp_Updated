package com.example.childapp.workers;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.example.childapp.receivers.HeartbeatAlarmReceiver;
import com.example.childapp.utils.ActivityTimelineHelper;
import com.example.childapp.utils.AppInfoHelper;
import com.example.childapp.utils.ChildSyncManager;
import com.example.childapp.utils.FirebaseHelper;
import com.example.childapp.utils.LocationTelemetryHelper;
import com.example.childapp.utils.PrefsHelper;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class ReportUploadWorker extends Worker {

    private static final String TAG = "ReportUploadWorker";
    private static final String WORK_NAME = "ReportUploadWorkerTask";

    public ReportUploadWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    public static void schedule(@NonNull Context context) {
        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build();

        PeriodicWorkRequest request = new PeriodicWorkRequest.Builder(
                ReportUploadWorker.class, 15, TimeUnit.MINUTES
        ).setConstraints(constraints).build();

        WorkManager.getInstance(context.getApplicationContext()).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
        );
    }

    @NonNull
    @Override
    public Result doWork() {
        Context context = getApplicationContext();
        PrefsHelper prefsHelper = new PrefsHelper(context);

        if (!prefsHelper.isDeviceLinked()) {
            return Result.success();
        }

        HeartbeatAlarmReceiver.scheduleNext(context);
        ChildSyncManager.getInstance(context).start();

        String deviceId = prefsHelper.getDeviceId();
        String todayDate = AppInfoHelper.getTodayDateKey();
        Map<String, Long> usageMap = AppInfoHelper.getTodayAppUsageMinutes(context);

        int battery = LocationTelemetryHelper.getBatteryPercent(context);
        boolean charging = LocationTelemetryHelper.isCharging(context);
        String network = LocationTelemetryHelper.getNetworkType(context);

        FirebaseHelper firebaseHelper = new FirebaseHelper(context);
        firebaseHelper.forceGoOnline();
        CountDownLatch latch = new CountDownLatch(1);
        final boolean[] uploadSuccess = {false};

        firebaseHelper.ensureSignedIn(authOk -> {
            if (authOk) {
                firebaseHelper.setupPresence(deviceId);
                firebaseHelper.uploadUsageReport(deviceId, todayDate, usageMap);
                ActivityTimelineHelper.uploadTodayTimeline(context, deviceId, todayDate);
                firebaseHelper.uploadTelemetry(deviceId, battery, charging, network);
                firebaseHelper.updateLastSeen(deviceId, done -> {
                    prefsHelper.setLastSyncTime(System.currentTimeMillis());
                    uploadSuccess[0] = true;
                    latch.countDown();
                });
            } else {
                latch.countDown();
            }
        });

        try {
            latch.await(15, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        Log.d(TAG, "Report upload completed. Apps count: " + usageMap.size());
        return uploadSuccess[0] ? Result.success() : Result.retry();
    }
}