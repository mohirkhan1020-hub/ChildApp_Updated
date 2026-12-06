package com.example.childapp.utils;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;

import com.example.childapp.models.ChoreTask;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.database.ValueEventListener;

import java.util.ArrayList;
import java.util.List;

public class ChoreTaskDialogHelper {

    public static void showChoreTasksDialog(@NonNull Context context, String deviceId, FirebaseHelper firebaseHelper) {
        if (TextUtils.isEmpty(deviceId)) {
            Toast.makeText(context, "ডিভাইস লিংক করা নেই", Toast.LENGTH_SHORT).show();
            return;
        }

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 16, context.getResources().getDisplayMetrics());
        root.setPadding(pad, pad / 2, pad, pad);

        ProgressBar progress = new ProgressBar(context);
        root.addView(progress);

        TextView tvEmpty = new TextView(context);
        tvEmpty.setText("প্যারেন্টের দেওয়া কোনো স্টাডি টাস্ক বা কাজ বাকি নেই 🎉");
        tvEmpty.setGravity(Gravity.CENTER);
        tvEmpty.setPadding(0, pad * 2, 0, pad * 2);
        tvEmpty.setTextColor(Color.parseColor("#64748B"));
        tvEmpty.setVisibility(View.GONE);
        root.addView(tvEmpty);

        ScrollView scroll = new ScrollView(context);
        LinearLayout listContainer = new LinearLayout(context);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listContainer);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 320, context.getResources().getDisplayMetrics())));

        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                .setTitle("📋 Study Tasks & Bonus Screen Time")
                .setView(root)
                .setPositiveButton("Close", null)
                .show();

        FirebaseDatabase.getInstance().getReference("tasks").child(deviceId)
                .addListenerForSingleValueEvent(new ValueEventListener() {
                    @Override
                    public void onDataChange(@NonNull DataSnapshot snapshot) {
                        progress.setVisibility(View.GONE);
                        List<ChoreTask> tasks = new ArrayList<>();
                        for (DataSnapshot c : snapshot.getChildren()) {
                            ChoreTask t = c.getValue(ChoreTask.class);
                            if (t != null) {
                                t.setId(c.getKey());
                                tasks.add(t);
                            }
                        }

                        if (tasks.isEmpty()) {
                            tvEmpty.setVisibility(View.VISIBLE);
                            return;
                        }

                        for (ChoreTask task : tasks) {
                            LinearLayout card = new LinearLayout(context);
                            card.setOrientation(LinearLayout.VERTICAL);
                            GradientDrawable bg = new GradientDrawable();
                            bg.setColor(Color.parseColor("#F8FAFC"));
                            bg.setCornerRadius(20f);
                            bg.setStroke(2, Color.parseColor("#E2E8F0"));
                            card.setBackground(bg);
                            card.setPadding(pad, pad, pad, pad);
                            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                            clp.bottomMargin = pad / 2;
                            card.setLayoutParams(clp);

                            TextView tvTitle = new TextView(context);
                            tvTitle.setText("📝 " + task.getTitle());
                            tvTitle.setTextSize(16f);
                            tvTitle.setTextColor(Color.parseColor("#0F172A"));
                            tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
                            card.addView(tvTitle);

                            TextView tvReward = new TextView(context);
                            tvReward.setText("🎁 রিওয়ার্ড: +" + task.getRewardMinutes() + " মিনিট বোনাস স্ক্রিন টাইম");
                            tvReward.setTextColor(Color.parseColor("#2563EB"));
                            tvReward.setTextSize(13f);
                            tvReward.setPadding(0, 4, 0, 8);
                            card.addView(tvReward);

                            MaterialButton btnAction = new MaterialButton(context);
                            btnAction.setCornerRadius(14);

                            if ("SUBMITTED".equals(task.getStatus())) {
                                btnAction.setText("⏳ অনুমোদনের অপেক্ষায় (Submitted)");
                                btnAction.setEnabled(false);
                            } else if ("APPROVED".equals(task.getStatus())) {
                                btnAction.setText("✅ সম্পন্ন ও বোনাস যুক্ত হয়েছে!");
                                btnAction.setEnabled(false);
                            } else if ("REJECTED".equals(task.getStatus())) {
                                btnAction.setText("❌ অনুমোদন হয়নি (আবার জমা দিন)");
                                btnAction.setOnClickListener(v -> submitTask(context, deviceId, task.getId(), btnAction, firebaseHelper));
                            } else {
                                btnAction.setText("কাজ শেষ—অনুমোদন চান (Submit)");
                                btnAction.setOnClickListener(v -> submitTask(context, deviceId, task.getId(), btnAction, firebaseHelper));
                            }

                            card.addView(btnAction);
                            listContainer.addView(card);
                        }
                    }

                    @Override
                    public void onCancelled(@NonNull DatabaseError error) {
                        progress.setVisibility(View.GONE);
                    }
                });
    }

    private static void submitTask(Context context, String deviceId, String taskId, MaterialButton btn, FirebaseHelper fb) {
        btn.setEnabled(false);
        btn.setText("জমা দেওয়া হচ্ছে...");
        fb.submitChoreTask(deviceId, taskId, ok -> {
            if (ok) {
                btn.setText("⏳ অনুমোদনের অপেক্ষায় (Submitted)");
                Toast.makeText(context, "প্যারেন্টের কাছে কাজের অনুমোদনের রিকোয়েস্ট পাঠানো হয়েছে!", Toast.LENGTH_LONG).show();
            } else {
                btn.setEnabled(true);
                btn.setText("আবার চেষ্টা করুন");
            }
        });
    }
}
