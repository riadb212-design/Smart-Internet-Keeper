
package com.smart.internetkeeper;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.PowerManager;
import android.os.SystemClock;

public class ScreenWakeTestReceiver extends BroadcastReceiver {

    private static final String PREFS_NAME =
            "InternetKeeperSettings";

    private static final String KEY_MONITOR =
            "monitor_enabled";

    private static final String KEY_INTERVAL =
            "interval_minutes";

    private static final int DEFAULT_INTERVAL = 1;
    private static final int MIN_INTERVAL = 1;
    private static final int MAX_INTERVAL = 15;

    private static final int ALARM_REQUEST_CODE = 7101;

    @Override
    public void onReceive(Context context, Intent intent) {

        SharedPreferences preferences =
                context.getSharedPreferences(
                        PREFS_NAME,
                        Context.MODE_PRIVATE
                );

        if (!preferences.getBoolean(KEY_MONITOR, false)) {
            cancelNextAlarm(context);
            return;
        }

        PowerManager powerManager =
                (PowerManager) context.getSystemService(
                        Context.POWER_SERVICE
                );

        if (powerManager == null) {
            scheduleNextAlarm(context, preferences);
            return;
        }

        try {

            // إبقاء المعالج مستيقظاً أثناء إرسال أمر الفحص.
            PowerManager.WakeLock cpuWakeLock =
                    powerManager.newWakeLock(
                            PowerManager.PARTIAL_WAKE_LOCK,
                            "SmartInternetKeeper:CPUWake"
                    );

            cpuWakeLock.acquire(30000);

            // إيقاظ الشاشة مع إبقاء الهاتف مقفلاً.
            PowerManager.WakeLock screenWakeLock =
                    powerManager.newWakeLock(
                            PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                                    | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                            "SmartInternetKeeper:ScreenWake"
                    );

            screenWakeLock.acquire(25000);

            // إرسال أمر الفحص إلى خدمة Accessibility.
            Intent wakeIntent = new Intent(
                    InternetAccessibilityService.ACTION_WAKE_AND_CHECK
            );

            wakeIntent.setPackage(context.getPackageName());

            context.sendBroadcast(wakeIntent);

        } catch (Exception ignored) {
        }

        // جدولة الاستيقاظ التالي.
        scheduleNextAlarm(context, preferences);
    }

    private void scheduleNextAlarm(
            Context context,
            SharedPreferences preferences) {

        try {

            int minutes = preferences.getInt(
                    KEY_INTERVAL,
                    DEFAULT_INTERVAL
            );

            minutes = Math.max(
                    MIN_INTERVAL,
                    Math.min(MAX_INTERVAL, minutes)
            );

            long delay = minutes * 60L * 1000L;

            long triggerAt =
                    SystemClock.elapsedRealtime() + delay;

            AlarmManager alarmManager =
                    (AlarmManager) context.getSystemService(
                            Context.ALARM_SERVICE
                    );

            if (alarmManager == null) return;

            Intent intent = new Intent(
                    context,
                    ScreenWakeTestReceiver.class
            );

            PendingIntent pendingIntent =
                    PendingIntent.getBroadcast(
                            context,
                            ALARM_REQUEST_CODE,
                            intent,
                            PendingIntent.FLAG_UPDATE_CURRENT
                                    | PendingIntent.FLAG_IMMUTABLE
                    );

            alarmManager.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    triggerAt,
                    pendingIntent
            );

        } catch (Exception ignored) {
        }
    }

    private void cancelNextAlarm(Context context) {

        try {

            Intent intent = new Intent(
                    context,
                    ScreenWakeTestReceiver.class
            );

            PendingIntent pendingIntent =
                    PendingIntent.getBroadcast(
                            context,
                            ALARM_REQUEST_CODE,
                            intent,
                            PendingIntent.FLAG_UPDATE_CURRENT
                                    | PendingIntent.FLAG_IMMUTABLE
                    );

            AlarmManager alarmManager =
                    (AlarmManager) context.getSystemService(
                            Context.ALARM_SERVICE
                    );

            if (alarmManager != null) {
                alarmManager.cancel(pendingIntent);
            }

            pendingIntent.cancel();

        } catch (Exception ignored) {
        }
    }
}
