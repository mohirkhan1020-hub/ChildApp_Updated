package com.example.childapp.activities;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.text.TextUtils;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.example.childapp.services.RemoteMonitorService;
import com.example.childapp.utils.FirebaseHelper;
import com.example.childapp.utils.PrefsHelper;
import com.google.firebase.database.FirebaseDatabase;

public class ScreenCaptureConsentActivity extends AppCompatActivity {

    public static volatile boolean isConsentOpen = false;

    private final ActivityResultLauncher<Intent> consentLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                isConsentOpen = false;
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                    Intent svc = new Intent(this, RemoteMonitorService.class);
                    svc.setAction(RemoteMonitorService.ACTION_START_PROJECTION);
                    svc.putExtra(RemoteMonitorService.EXTRA_RESULT_CODE, result.getResultCode());
                    svc.putExtra(RemoteMonitorService.EXTRA_RESULT_DATA, result.getData());
                    ContextCompat.startForegroundService(this, svc);
                } else {
                    String deviceId = new PrefsHelper(this).getDeviceId();
                    if (!TextUtils.isEmpty(deviceId)) {
                        FirebaseDatabase.getInstance().getReference("commands")
                                .child(deviceId).child("screenMirror").child("active").setValue(false);
                        new FirebaseHelper(this).updateStreamStatus(
                                deviceId, "screen", "ERROR", "Screen cast permission denied on child phone");
                    }
                }
                finish();
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isConsentOpen || RemoteMonitorService.isProjectionStreaming()) {
            finish();
            return;
        }
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        if (mpm != null) {
            isConsentOpen = true;
            consentLauncher.launch(mpm.createScreenCaptureIntent());
        } else {
            finish();
        }
    }

    @Override
    protected void onDestroy() {
        isConsentOpen = false;
        super.onDestroy();
    }
}
