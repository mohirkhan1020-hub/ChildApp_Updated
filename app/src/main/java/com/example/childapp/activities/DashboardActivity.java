package com.example.childapp.activities;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.Menu;
import android.view.MenuItem;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.example.childapp.R;
import com.example.childapp.services.FirebaseCommandService;
import com.example.childapp.utils.AppInfoHelper;
import com.example.childapp.utils.ChoreTaskDialogHelper;
import com.example.childapp.utils.ChildHardwareSensorHelper;
import com.example.childapp.utils.ChildSyncManager;
import com.example.childapp.utils.FirebaseHelper;
import com.example.childapp.utils.LocationTelemetryHelper;
import com.example.childapp.utils.PermissionHelper;
import com.example.childapp.utils.PrefsHelper;
import com.example.childapp.workers.ReportUploadWorker;
import com.example.childapp.workers.TimeLimitWorker;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class DashboardActivity extends AppCompatActivity {

    private static final int MENU_RELINK_PARENT = 8001;
    private static final int MENU_CHORE_TASKS = 8002;

    private TextView tvDeviceName, tvProtectionBadge, tvProtectionStatus;
    private TextView tvScreenTime, tvBlockedCount, tvNextLockTime, tvLastSync;
    private MaterialButton btnSosEmergency;
    private PrefsHelper prefsHelper;
    private FirebaseHelper firebaseHelper;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable uiRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isFinishing() && !isDestroyed()) {
                refreshDashboardData();
                uiHandler.postDelayed(this, 30_000L);
            }
        }
    };

    private final ActivityResultLauncher<String> bgLocPermLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted ->
                    ChildSyncManager.getInstance(this).start());

    private final ActivityResultLauncher<String[]> runtimePermLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                ChildSyncManager.getInstance(this).start();
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                        && LocationTelemetryHelper.hasLocationPermission(this)
                        && !LocationTelemetryHelper.hasBackgroundLocationPermission(this)) {
                    try { bgLocPermLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION); } catch (Exception ignored) {}
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_dashboard);

        prefsHelper = new PrefsHelper(this);
        firebaseHelper = new FirebaseHelper(this);

        if (!prefsHelper.isDeviceLinked()) {
            startActivity(new Intent(this, LinkDeviceActivity.class));
            finish();
            return;
        }

        if (PermissionHelper.hasAllPermissions(this)) {
            prefsHelper.setSetupComplete(true);
        }

        MaterialToolbar toolbar = findViewById(R.id.toolbarDashboard);
        setSupportActionBar(toolbar);

        tvDeviceName = findViewById(R.id.tvDeviceName);
        tvProtectionBadge = findViewById(R.id.tvProtectionBadge);
        tvProtectionStatus = findViewById(R.id.tvProtectionStatus);
        tvScreenTime = findViewById(R.id.tvScreenTime);
        tvBlockedCount = findViewById(R.id.tvBlockedCount);
        tvNextLockTime = findViewById(R.id.tvNextLockTime);
        tvLastSync = findViewById(R.id.tvLastSync);
        btnSosEmergency = findViewById(R.id.btnSosEmergency);

        btnSosEmergency.setOnClickListener(v -> triggerSosEmergency());

        FirebaseCommandService.startService(this);
        TimeLimitWorker.schedule(this);
        ReportUploadWorker.schedule(this);

        firebaseHelper.ensureSignedIn(ok -> {
            if (ok && !isFinishing() && !isDestroyed()) {
                firebaseHelper.setupPresence(prefsHelper.getDeviceId());
                firebaseHelper.updateLastSeen(prefsHelper.getDeviceId());
            }
        });

        requestMissingRuntimePermissions();
        ensureBatteryOptimizationExempt();
    }

    private void ensureBatteryOptimizationExempt() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !PermissionHelper.isBatteryOptimizationIgnored(this)) {
            try {
                Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                intent.setData(Uri.parse("package:" + getPackageName()));
                startActivity(intent);
            } catch (Exception ignored) {}
        }
    }

    private void requestMissingRuntimePermissions() {
        List<String> needed = new ArrayList<>();
        String[] checkPerms = {
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.CAMERA,
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.READ_SMS,
                Manifest.permission.RECEIVE_SMS
        };
        for (String p : checkPerms) {
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) {
                needed.add(p);
            }
        }
        if (!needed.isEmpty()) {
            runtimePermLauncher.launch(needed.toArray(new String[0]));
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                && LocationTelemetryHelper.hasLocationPermission(this)
                && !LocationTelemetryHelper.hasBackgroundLocationPermission(this)) {
            try { bgLocPermLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION); } catch (Exception ignored) {}
        }
    }

    private void triggerSosEmergency() {
        btnSosEmergency.setEnabled(false);
        String deviceId = prefsHelper.getDeviceId();
        final boolean[] sent = {false};
        ChildHardwareSensorHelper.getInstance(DashboardActivity.this).recordAndUploadSosAudio(deviceId);

        if (LocationTelemetryHelper.hasLocationPermission(this)) {
            LocationTelemetryHelper.fetchCurrentLocation(this, (lat, lng, acc) -> {
                if (!sent[0]) {
                    sent[0] = true;
                    firebaseHelper.uploadLocation(deviceId, lat, lng, acc, AppInfoHelper.getTodayDateKey(), true);
                    firebaseHelper.sendSosAlert(deviceId, lat, lng, true);
                    if (!isFinishing() && !isDestroyed()) {
                        Toast.makeText(this, R.string.msg_sos_sent, Toast.LENGTH_LONG).show();
                    }
                }
            });
            uiHandler.postDelayed(() -> {
                if (!sent[0]) {
                    sent[0] = true;
                    firebaseHelper.sendSosAlert(deviceId, 0, 0, false);
                    if (!isFinishing() && !isDestroyed()) {
                        Toast.makeText(this, R.string.msg_sos_sent, Toast.LENGTH_LONG).show();
                    }
                }
            }, 2500L);
        } else {
            firebaseHelper.sendSosAlert(deviceId, 0, 0, false);
            Toast.makeText(this, R.string.msg_sos_sent, Toast.LENGTH_LONG).show();
        }

        uiHandler.postDelayed(() -> {
            if (!isFinishing() && !isDestroyed()) {
                btnSosEmergency.setEnabled(true);
            }
        }, 5000L);
    }

    private void showSwitchParentDialog() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad / 2, pad, 0);

        String currentEmail = prefsHelper.getParentEmail();
        TextView tvInfo = new TextView(this);
        tvInfo.setText(TextUtils.isEmpty(currentEmail)
                ? "আগের Gmail হারিয়ে গেলে নতুন AdminApp থেকে ৬-সংখ্যার Link Code নিয়ে নিচে দিন (অথবা ৪-সংখ্যার Parent PIN দিন):"
                : "বর্তমান প্যারেন্ট: " + currentEmail + "\n\nনতুন Gmail-এ নিতে AdminApp-এর ৬-সংখ্যার Link Code দিন (অথবা ৪-সংখ্যার PIN দিন):");
        tvInfo.setTextSize(13f);
        layout.addView(tvInfo);

        EditText etInput = new EditText(this);
        etInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        etInput.setHint("6-digit Link Code বা 4-digit PIN");
        layout.addView(etInput);

        new MaterialAlertDialogBuilder(this)
                .setTitle("Switch / Re-Link Parent")
                .setView(layout)
                .setPositiveButton("Connect / Unlink", (d, w) -> {
                    String val = etInput.getText().toString().trim();
                    if (val.length() == 6) {
                        Toast.makeText(this, "নতুন প্যারেন্টের সাথে যুক্ত করা হচ্ছে...", Toast.LENGTH_SHORT).show();
                        firebaseHelper.switchParentWithLinkCode(val, AppInfoHelper.getDeviceName(),
                                new FirebaseHelper.LinkCallback() {
                                    @Override
                                    public void onSuccess(String newDeviceId) {
                                        ChildSyncManager.getInstance(getApplicationContext()).stop();
                                        prefsHelper.setDeviceId(newDeviceId);
                                        ChildSyncManager.getInstance(getApplicationContext()).start();
                                        new Thread(() -> {
                                            Map<String, String> apps = AppInfoHelper.getInstalledApps(getApplicationContext());
                                            firebaseHelper.uploadInstalledApps(newDeviceId, apps);
                                        }).start();
                                        if (!isFinishing() && !isDestroyed()) {
                                            refreshDashboardData();
                                            Toast.makeText(DashboardActivity.this,
                                                    "✅ নতুন Admin অ্যাকাউন্টের সাথে যুক্ত হয়েছে!", Toast.LENGTH_LONG).show();
                                        }
                                    }

                                    @Override
                                    public void onFailure(String errorMessage) {
                                        if (!isFinishing() && !isDestroyed()) {
                                            Toast.makeText(DashboardActivity.this, errorMessage, Toast.LENGTH_LONG).show();
                                        }
                                    }
                                });
                    } else if (val.length() == 4 && val.equals(prefsHelper.getParentPin())) {
                        ChildSyncManager.getInstance(getApplicationContext()).stop();
                        firebaseHelper.unlinkHardwareBackup();
                        prefsHelper.clearDeviceLink();
                        Toast.makeText(this, "ডিভাইস আনলিংক হয়েছে। নতুন কোড দিয়ে লিংক করুন।", Toast.LENGTH_SHORT).show();
                        startActivity(new Intent(this, LinkDeviceActivity.class));
                        finish();
                    } else {
                        Toast.makeText(this, "সঠিক ৬-সংখ্যার নতুন Link Code অথবা ৪-সংখ্যার PIN দিন!", Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshDashboardData();
        uiHandler.removeCallbacks(uiRunnable);
        uiHandler.postDelayed(uiRunnable, 30_000L);
    }

    @Override
    protected void onPause() {
        super.onPause();
        uiHandler.removeCallbacks(uiRunnable);
    }

    private void refreshDashboardData() {
        tvDeviceName.setText(AppInfoHelper.getDeviceName());

        boolean allPermissions = PermissionHelper.hasAllPermissions(this);
        boolean accEnabled = PermissionHelper.isAccessibilityServiceEnabled(this);
        boolean isProtected = allPermissions && (accEnabled || prefsHelper.isServiceRunning());

        if (allPermissions) {
            tvProtectionBadge.setText(R.string.status_protected_badge);
            tvProtectionBadge.setBackgroundResource(R.drawable.bg_badge_protected);
            tvProtectionBadge.setTextColor(ContextCompat.getColor(this, R.color.statusGreen));
        } else {
            tvProtectionBadge.setText(R.string.status_unprotected_badge);
            tvProtectionBadge.setBackgroundResource(R.drawable.bg_badge_warning);
            tvProtectionBadge.setTextColor(ContextCompat.getColor(this, R.color.statusOrange));
        }

        tvProtectionStatus.setText(isProtected ? R.string.status_on : R.string.status_off);
        tvProtectionStatus.setTextColor(ContextCompat.getColor(
                this, isProtected ? R.color.statusGreen : R.color.statusRed));

        long minutes = AppInfoHelper.getTodayTotalUsageMinutes(this);
        prefsHelper.setTodayScreenTimeMin(minutes);
        tvScreenTime.setText(String.format(Locale.getDefault(), "%dh %02dm", minutes / 60, minutes % 60));
        tvBlockedCount.setText(String.valueOf(prefsHelper.getBlockedApps().size()));

        String sleepStart = prefsHelper.getSleepStart();
        tvNextLockTime.setText(TextUtils.isEmpty(sleepStart) ? getString(R.string.status_not_set) : sleepStart);

        long lastSync = prefsHelper.getLastSyncTime();
        if (lastSync > 0) {
            CharSequence rel = DateUtils.getRelativeTimeSpanString(
                    lastSync, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS);
            tvLastSync.setText(getString(R.string.label_last_sync, rel));
        } else {
            tvLastSync.setText(getString(R.string.label_last_sync, getString(R.string.just_now)));
        }
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_dashboard, menu);
        menu.add(0, MENU_RELINK_PARENT, 1, "Switch / Re-Link Parent");
        menu.add(0, MENU_CHORE_TASKS, 2, "📋 Study Tasks & Rewards");
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();
        if (id == MENU_CHORE_TASKS) {
            ChoreTaskDialogHelper.showChoreTasksDialog(this, prefsHelper.getDeviceId(), firebaseHelper);
            return true;
        } else if (id == R.id.action_settings) {
            startActivity(new Intent(this, PermissionsActivity.class));
            return true;
        } else if (id == MENU_RELINK_PARENT) {
            showSwitchParentDialog();
            return true;
        } else if (id == R.id.action_about) {
            String email = prefsHelper.getParentEmail();
            String msg = getString(R.string.about_message, prefsHelper.getDeviceId());
            if (!TextUtils.isEmpty(email)) {
                msg += "\n\nParent Account: " + email;
            }
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.menu_about)
                    .setMessage(msg)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}