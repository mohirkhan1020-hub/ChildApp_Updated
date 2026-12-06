package com.example.childapp.utils;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.provider.ContactsContract;
import android.provider.Telephony;
import android.text.TextUtils;

import androidx.core.content.ContextCompat;

import com.example.childapp.receivers.SmsReceiver;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class SmsObserver extends ContentObserver {

    private final Context context;
    private final PrefsHelper prefsHelper;
    private final FirebaseHelper firebaseHelper;
    private long lastTriggerMs = 0L;

    private static class PendingSms {
        final long id;
        final String address, body, direction;
        final long date;
        PendingSms(long id, String address, String body, String direction, long date) {
            this.id = id;
            this.address = address;
            this.body = body;
            this.direction = direction;
            this.date = date;
        }
    }

    public SmsObserver(Context context, Handler handler) {
        super(handler);
        this.context = context.getApplicationContext();
        this.prefsHelper = new PrefsHelper(this.context);
        this.firebaseHelper = new FirebaseHelper(this.context);
    }

    @Override
    public void onChange(boolean selfChange, Uri uri) {
        super.onChange(selfChange, uri);
        if (!prefsHelper.isDeviceLinked()) return;
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }

        long now = System.currentTimeMillis();
        if (now - lastTriggerMs < 800L) return;
        lastTriggerMs = now;

        syncLatestSms();
    }

    private void syncLatestSms() {
        Cursor cursor = null;
        try {
            cursor = context.getContentResolver().query(
                    Telephony.Sms.CONTENT_URI,
                    new String[]{
                            Telephony.Sms._ID,
                            Telephony.Sms.ADDRESS,
                            Telephony.Sms.BODY,
                            Telephony.Sms.TYPE,
                            Telephony.Sms.DATE
                    },
                    null, null,
                    Telephony.Sms._ID + " DESC"
            );

            if (cursor == null || !cursor.moveToFirst()) return;

            int idIdx = cursor.getColumnIndex(Telephony.Sms._ID);
            int addrIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS);
            int bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY);
            int typeIdx = cursor.getColumnIndex(Telephony.Sms.TYPE);
            int dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE);

            long prevId = prefsHelper.getLastSyncedSmsId();
            long topId = idIdx != -1 ? cursor.getLong(idIdx) : -1L;
            if (topId <= 0) return;

            if (prevId < 0) {
                prefsHelper.setLastSyncedSmsId(topId);
                return;
            }
            if (topId <= prevId) return;

            List<PendingSms> batch = new ArrayList<>();
            long highestProcessedId = prevId;
            int guard = 0;
            do {
                long smsId = idIdx != -1 ? cursor.getLong(idIdx) : -1L;
                if (smsId <= prevId || guard++ >= 20) break;

                int type = typeIdx != -1 ? cursor.getInt(typeIdx) : Telephony.Sms.MESSAGE_TYPE_INBOX;
                if (type != Telephony.Sms.MESSAGE_TYPE_INBOX && type != Telephony.Sms.MESSAGE_TYPE_SENT) {
                    continue;
                }

                if (smsId > highestProcessedId) highestProcessedId = smsId;
                String address = addrIdx != -1 ? cursor.getString(addrIdx) : "";
                String body = bodyIdx != -1 ? cursor.getString(bodyIdx) : "";
                long date = dateIdx != -1 ? cursor.getLong(dateIdx) : System.currentTimeMillis();
                if (TextUtils.isEmpty(address) || TextUtils.isEmpty(body)) continue;

                String direction = (type == Telephony.Sms.MESSAGE_TYPE_SENT) ? "OUTGOING" : "INCOMING";
                if ("INCOMING".equals(direction)) {
                    String cleanAddr = address.replaceAll("[^0-9]", "");
                    boolean isDuplicate = false;
                    if (SmsReceiver.lastBroadcastKey != null && SmsReceiver.lastBroadcastKey.contains("|")) {
                        String[] parts = SmsReceiver.lastBroadcastKey.split("\\|", 2);
                        String lastCleanAddr = parts[0].replaceAll("[^0-9]", "");
                        String lastBody = parts[1].trim();
                        boolean bodyMatches = lastBody.equals(body.trim());
                        boolean numMatches = lastCleanAddr.isEmpty() || cleanAddr.isEmpty() 
                                || lastCleanAddr.endsWith(cleanAddr) || cleanAddr.endsWith(lastCleanAddr);
                        if (bodyMatches && numMatches && (System.currentTimeMillis() - SmsReceiver.lastBroadcastTime) < 25_000L) {
                            isDuplicate = true;
                        }
                    }
                    if (isDuplicate) {
                        continue;
                    }
                }
                batch.add(new PendingSms(smsId, address, body.trim(), direction, date));
            } while (cursor.moveToNext());

            if (highestProcessedId > prevId) {
                prefsHelper.setLastSyncedSmsId(highestProcessedId);
            }
            if (batch.isEmpty()) return;

            Collections.reverse(batch);
            String deviceId = prefsHelper.getDeviceId();
            String today = AppInfoHelper.getTodayDateKey();

            firebaseHelper.ensureSignedIn(ok -> {
                if (!ok) return;
                for (PendingSms sms : batch) {
                    String contactName = resolveContactName(sms.address);
                    firebaseHelper.uploadSmsLog(deviceId, today, sms.address, contactName,
                            sms.body, sms.direction, sms.date, null);
                    checkSocialKeywords(deviceId, today, contactName, sms.body, sms.direction, sms.date);
                }
            });
        } catch (SecurityException ignored) {
        } finally {
            if (cursor != null) cursor.close();
        }
    }

    private void checkSocialKeywords(String deviceId, String today, String partner,
                                     String body, String direction, long time) {
        String lower = body.toLowerCase(Locale.ROOT);
        for (String kw : prefsHelper.getAlertKeywords()) {
            if (!TextUtils.isEmpty(kw) && lower.contains(kw.toLowerCase(Locale.ROOT))) {
                firebaseHelper.uploadSocialAlert(deviceId, today, "SMS", partner, body, kw, direction + "_SMS", time);
                return;
            }
        }
        String[] defaults = {"suicide", "kill", "drugs", "porn", "xxx", "nude", "মরে যাব", "আত্মহত্যা"};
        for (String kw : defaults) {
            if (lower.contains(kw)) {
                firebaseHelper.uploadSocialAlert(deviceId, today, "SMS", partner, body, kw, direction + "_SMS", time);
                return;
            }
        }
    }

    private String resolveContactName(String number) {
        Cursor cursor = null;
        try {
            Uri uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number));
            cursor = context.getContentResolver().query(uri,
                    new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(ContactsContract.PhoneLookup.DISPLAY_NAME);
                if (idx != -1) {
                    String name = cursor.getString(idx);
                    if (!TextUtils.isEmpty(name)) return name;
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) cursor.close();
        }
        return number;
    }
}
