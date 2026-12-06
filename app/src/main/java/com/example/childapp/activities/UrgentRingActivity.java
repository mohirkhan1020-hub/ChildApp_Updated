package com.example.childapp.activities;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.example.childapp.utils.FirebaseHelper;
import com.example.childapp.utils.PrefsHelper;
import com.google.android.material.button.MaterialButton;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.database.ValueEventListener;

public class UrgentRingActivity extends AppCompatActivity {

    public static final String EXTRA_DEVICE_ID = "extra_device_id";

    private String deviceId = "";
    private MediaPlayer ringPlayer;
    private AudioManager audioManager;
    private int originalVolume = -1;
    private DatabaseReference urgentRef, sirenRef;
    private ValueEventListener urgentListener, sirenListener;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setupWakeLockAndScreenOn();

        deviceId = getIntent().getStringExtra(EXTRA_DEVICE_ID);
        if (TextUtils.isEmpty(deviceId)) {
            deviceId = new PrefsHelper(this).getDeviceId();
        }

        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        setContentView(buildUi());
        startUrgentRinging();
        listenToRemoteCancel();
    }

    private void setupWakeLockAndScreenOn() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                            | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                            | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                            | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
        }
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                PowerManager.WakeLock wl = pm.newWakeLock(
                        PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                        "ChildGuard:UrgentRingWL");
                wl.acquire(15_000L);
            }
        } catch (Exception ignored) {}
    }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(0xFFDC2626); // Bright Urgent Red
        float d = getResources().getDisplayMetrics().density;
        root.setPadding(Math.round(24 * d), Math.round(32 * d), Math.round(24 * d), Math.round(32 * d));

        TextView tvIcon = new TextView(this);
        tvIcon.setText("📢");
        tvIcon.setTextSize(64f);
        tvIcon.setGravity(Gravity.CENTER);
        root.addView(tvIcon);

        TextView tvTitle = new TextView(this);
        tvTitle.setText("জরুরি অ্যালার্ট কল!");
        tvTitle.setTextSize(24f);
        tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        tvTitle.setTextColor(0xFFFFFFFF);
        tvTitle.setGravity(Gravity.CENTER);
        tvTitle.setPadding(0, Math.round(16 * d), 0, Math.round(8 * d));
        root.addView(tvTitle);

        TextView tvSub = new TextView(this);
        tvSub.setText("প্যারেন্ট আপনাকে অত্যন্ত জরুরি প্রয়োজনে খুঁজছেন। অবিলম্বে ফোনে সাড়া দিন!");
        tvSub.setTextSize(15f);
        tvSub.setTextColor(0xFFFEE2E2);
        tvSub.setGravity(Gravity.CENTER);
        tvSub.setPadding(0, 0, 0, Math.round(36 * d));
        root.addView(tvSub);

        MaterialButton btnAck = new MaterialButton(this);
        btnAck.setText("✅ আমি শুনছি / Stop Ring");
        btnAck.setBackgroundColor(0xFFFFFFFF);
        btnAck.setTextColor(0xFFDC2626);
        btnAck.setTextSize(16f);
        btnAck.setTypeface(null, android.graphics.Typeface.BOLD);
        btnAck.setCornerRadius(Math.round(16 * d));
        btnAck.setPadding(0, Math.round(14 * d), 0, Math.round(14 * d));
        btnAck.setOnClickListener(v -> acknowledgeAndStop());

        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        root.addView(btnAck, blp);
        return root;
    }

    private void startUrgentRinging() {
        try {
            if (audioManager != null) {
                originalVolume = audioManager.getStreamVolume(AudioManager.STREAM_ALARM);
                int maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM);
                audioManager.setStreamVolume(AudioManager.STREAM_ALARM, maxVol, 0);
            }
            Uri ringUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (ringUri == null) ringUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);

            ringPlayer = new MediaPlayer();
            ringPlayer.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
            ringPlayer.setDataSource(this, ringUri);
            ringPlayer.setLooping(true);
            ringPlayer.prepare();
            ringPlayer.start();
        } catch (Exception e) {
            stopRinging();
        }
    }

    private void stopRinging() {
        if (ringPlayer != null) {
            try {
                if (ringPlayer.isPlaying()) ringPlayer.stop();
                ringPlayer.release();
            } catch (Exception ignored) {}
            ringPlayer = null;
        }
        if (audioManager != null && originalVolume >= 0) {
            try { audioManager.setStreamVolume(AudioManager.STREAM_ALARM, originalVolume, 0); } catch (Exception ignored) {}
        }
    }

    private void acknowledgeAndStop() {
        stopRinging();
        if (!TextUtils.isEmpty(deviceId)) {
            DatabaseReference cmd = FirebaseDatabase.getInstance().getReference("commands").child(deviceId);
            cmd.child("urgentRing").setValue(false);
            cmd.child("siren").setValue(false);
            new FirebaseHelper(this).sendAlert(deviceId, "URGENT_RING_ACK",
                    "✅ শিশু জরুরি রিং শুনে ফোনে সাড়া দিয়েছে (Acknowledged)।");
        }
        finish();
    }

    private void listenToRemoteCancel() {
        if (TextUtils.isEmpty(deviceId)) return;
        DatabaseReference cmd = FirebaseDatabase.getInstance().getReference("commands").child(deviceId);
        urgentRef = cmd.child("urgentRing");
        sirenRef = cmd.child("siren");

        ValueEventListener cancelCheck = new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot s) {
                if (Boolean.FALSE.equals(s.getValue(Boolean.class))) {
                    stopRinging();
                    finish();
                }
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        urgentListener = cancelCheck;
        sirenListener = cancelCheck;
        urgentRef.addValueEventListener(urgentListener);
        sirenRef.addValueEventListener(sirenListener);
    }

    @Override
    protected void onDestroy() {
        stopRinging();
        if (urgentRef != null && urgentListener != null) urgentRef.removeEventListener(urgentListener);
        if (sirenRef != null && sirenListener != null) sirenRef.removeEventListener(sirenListener);
        super.onDestroy();
    }
}
