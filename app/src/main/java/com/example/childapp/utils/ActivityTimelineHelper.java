package com.example.childapp.utils;

import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.text.TextUtils;

import androidx.annotation.NonNull;

import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ActivityTimelineHelper {

    public static class SessionItem {
        public String pkg;
        public String name;
        public long startTime;
        public long endTime;
        public long durationMin;

        public SessionItem(String pkg, String name, long startTime, long endTime) {
            this.pkg = pkg;
            this.name = name;
            this.startTime = startTime;
            this.endTime = endTime;
            this.durationMin = Math.max(1L, (endTime - startTime) / 60_000L);
        }
    }

    public static void uploadTodayTimeline(@NonNull Context context, @NonNull String deviceId, @NonNull String dateKey) {
        if (!PermissionHelper.hasUsageStatsPermission(context) || TextUtils.isEmpty(deviceId)) {
            return;
        }

        new Thread(() -> {
            try {
                UsageStatsManager usm = (UsageStatsManager) context.getSystemService(Context.USAGE_STATS_SERVICE);
                if (usm == null) return;

                Calendar cal = Calendar.getInstance();
                cal.set(Calendar.HOUR_OF_DAY, 0);
                cal.set(Calendar.MINUTE, 0);
                cal.set(Calendar.SECOND, 0);
                cal.set(Calendar.MILLISECOND, 0);
                long startTime = cal.getTimeInMillis();
                long endTime = System.currentTimeMillis();

                UsageEvents events = usm.queryEvents(startTime, endTime);
                if (events == null) return;

                Map<String, Long> activeStarts = new HashMap<>();
                List<SessionItem> sessions = new ArrayList<>();
                UsageEvents.Event event = new UsageEvents.Event();

                while (events.hasNextEvent()) {
                    events.getNextEvent(event);
                    String pkg = event.getPackageName();
                    if (TextUtils.isEmpty(pkg) || pkg.equals(context.getPackageName()) || pkg.equals("com.android.systemui")) {
                        continue;
                    }

                    int type = event.getEventType();
                    if (type == UsageEvents.Event.ACTIVITY_RESUMED) {
                        activeStarts.put(pkg, event.getTimeStamp());
                    } else if (type == UsageEvents.Event.ACTIVITY_PAUSED || type == UsageEvents.Event.ACTIVITY_STOPPED) {
                        Long start = activeStarts.remove(pkg);
                        if (start != null && event.getTimeStamp() > start) {
                            long durMs = event.getTimeStamp() - start;
                            if (durMs >= 20_000L) { // Only log meaningful sessions >= 20 seconds
                                String label = AppInfoHelper.getAppName(context, pkg);
                                sessions.add(new SessionItem(pkg, label, start, event.getTimeStamp()));
                            }
                        }
                    }
                }

                // Currently active foreground sessions
                for (Map.Entry<String, Long> entry : activeStarts.entrySet()) {
                    if (endTime > entry.getValue() && (endTime - entry.getValue()) >= 20_000L) {
                        String label = AppInfoHelper.getAppName(context, entry.getKey());
                        sessions.add(new SessionItem(entry.getKey(), label, entry.getValue(), endTime));
                    }
                }

                if (sessions.isEmpty()) return;

                // Keep newest 60 sessions to prevent database bloat
                Collections.sort(sessions, (a, b) -> Long.compare(b.startTime, a.startTime));
                if (sessions.size() > 60) {
                    sessions = sessions.subList(0, 60);
                }

                Map<String, Object> uploadMap = new HashMap<>();
                for (int i = 0; i < sessions.size(); i++) {
                    SessionItem s = sessions.get(i);
                    Map<String, Object> data = new HashMap<>();
                    data.put("pkg", s.pkg);
                    data.put("name", s.name);
                    data.put("startTime", s.startTime);
                    data.put("endTime", s.endTime);
                    data.put("durationMin", s.durationMin);
                    uploadMap.put("s_" + s.startTime, data);
                }

                DatabaseReference ref = FirebaseDatabase.getInstance().getReference("devices")
                        .child(deviceId).child("activityTimeline").child(dateKey);
                ref.updateChildren(uploadMap);
            } catch (Exception ignored) {}
        }).start();
    }
}
