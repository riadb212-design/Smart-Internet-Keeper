
package com.smart.internetkeeper;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.app.AlarmManager;
import android.app.PendingIntent;

public class InternetAccessibilityService extends AccessibilityService
        implements SharedPreferences.OnSharedPreferenceChangeListener {

    private static final String PREFS_NAME = "InternetKeeperSettings";
    private static final String KEY_MONITOR = "monitor_enabled";
    private static final String KEY_INTERVAL = "interval_minutes";

    public static final String ACTION_WAKE_AND_CHECK =
            "com.smart.internetkeeper.WAKE_AND_CHECK";

    private static final int DEFAULT_INTERVAL = 1;
    private static final int MIN_INTERVAL = 1;
    private static final int MAX_INTERVAL = 15;

    private static final long WIFI_VERIFY_WAIT = 1500;
    private static final long CONNECTION_POLL_WAIT = 1000;
    private static final int MAX_CONNECTION_ATTEMPTS = 5;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private SharedPreferences preferences;
    private ConnectivityManager connectivityManager;
    private WifiManager wifiManager;
    private AlarmManager alarmManager;

    private boolean serviceReady = false;
    private boolean wifiHasInternet = false;
    private boolean mobileHasInternet = false;
    private boolean waitingForWifi = false;
    private boolean wakeReceiverRegistered = false;

    private BroadcastReceiver wakeReceiver;

    private final Runnable monitoringRunnable = this::runMonitoring;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();

        preferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        preferences.registerOnSharedPreferenceChangeListener(this);

        connectivityManager = (ConnectivityManager)
                getSystemService(CONNECTIVITY_SERVICE);

        wifiManager = (WifiManager)
                getApplicationContext().getSystemService(WIFI_SERVICE);

        alarmManager = (AlarmManager)
                getSystemService(ALARM_SERVICE);

        registerWakeReceiver();

        serviceReady = true;

        if (isMonitoringEnabled()) {
            scheduleWakeAlarm();
            handler.post(monitoringRunnable);
        } else {
            cancelWakeAlarm();
        }
    }

    private void registerWakeReceiver() {

        wakeReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {

                if (!ACTION_WAKE_AND_CHECK.equals(intent.getAction())) {
                    return;
                }

                if (!isMonitoringEnabled() || !serviceReady) {
                    return;
                }

                if (waitingForWifi) {
                    return;
                }

                handler.removeCallbacks(monitoringRunnable);
                handler.post(monitoringRunnable);
            }
        };

        IntentFilter filter = new IntentFilter(ACTION_WAKE_AND_CHECK);

        try {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(
                        wakeReceiver,
                        filter,
                        Context.RECEIVER_NOT_EXPORTED
                );
            } else {
                registerReceiver(wakeReceiver, filter);
            }

            wakeReceiverRegistered = true;

        } catch (Exception ignored) {
            wakeReceiverRegistered = false;
        }
    }

    @Override
    public void onAccessibilityEvent(
            android.view.accessibility.AccessibilityEvent event) {
        // لا نفتح أي لوحة أو نافذة للنظام.
    }

    @Override
    public void onInterrupt() {
        handler.removeCallbacks(monitoringRunnable);
    }

    @Override
    public void onSharedPreferenceChanged(
            SharedPreferences sharedPreferences, String key) {

        if (KEY_MONITOR.equals(key) || KEY_INTERVAL.equals(key)) {

            handler.removeCallbacksAndMessages(null);
            waitingForWifi = false;

            if (isMonitoringEnabled() && serviceReady) {
                scheduleWakeAlarm();
                handler.post(monitoringRunnable);
            } else {
                cancelWakeAlarm();
            }
        }
    }

    private boolean isMonitoringEnabled() {
        return preferences != null
                && preferences.getBoolean(KEY_MONITOR, false);
    }

    private int getIntervalMinutes() {

        int value = preferences.getInt(
                KEY_INTERVAL, DEFAULT_INTERVAL);

        return Math.max(
                MIN_INTERVAL,
                Math.min(MAX_INTERVAL, value)
        );
    }

    private void scheduleWakeAlarm() {

        if (alarmManager == null || !isMonitoringEnabled()) {
            return;
        }

        try {
            Intent intent = new Intent(
                    this,
                    ScreenWakeTestReceiver.class
            );

            PendingIntent pendingIntent = PendingIntent.getBroadcast(
                    this,
                    7101,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT
                            | PendingIntent.FLAG_IMMUTABLE
            );

            long delay = getIntervalMinutes() * 60L * 1000L;

            long triggerAt =
                    android.os.SystemClock.elapsedRealtime() + delay;

            alarmManager.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    triggerAt,
                    pendingIntent
            );

        } catch (Exception ignored) {
        }
    }

    private void cancelWakeAlarm() {

        try {
            Intent intent = new Intent(
                    this,
                    ScreenWakeTestReceiver.class
            );

            PendingIntent pendingIntent = PendingIntent.getBroadcast(
                    this,
                    7101,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT
                            | PendingIntent.FLAG_IMMUTABLE
            );

            if (alarmManager != null) {
                alarmManager.cancel(pendingIntent);
            }

            pendingIntent.cancel();

        } catch (Exception ignored) {
        }
    }

    private void runMonitoring() {

        if (!serviceReady || !isMonitoringEnabled()) {
            return;
        }

        if (waitingForWifi) {
            return;
        }

        inspectNetworks();

        if (wifiHasInternet || mobileHasInternet) {
            scheduleNextCheck();
            return;
        }

        tryEnableWifiSilently();
    }

    private void inspectNetworks() {

        wifiHasInternet = false;
        mobileHasInternet = false;

        if (connectivityManager == null) {
            return;
        }

        try {
            for (Network network :
                    connectivityManager.getAllNetworks()) {

                NetworkCapabilities caps =
                        connectivityManager.getNetworkCapabilities(network);

                if (caps == null) {
                    continue;
                }

                boolean validated =
                        caps.hasCapability(
                                NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        && caps.hasCapability(
                                NetworkCapabilities.NET_CAPABILITY_VALIDATED);

                if (!validated) {
                    continue;
                }

                if (caps.hasTransport(
                        NetworkCapabilities.TRANSPORT_WIFI)) {
                    wifiHasInternet = true;
                }

                if (caps.hasTransport(
                        NetworkCapabilities.TRANSPORT_CELLULAR)) {
                    mobileHasInternet = true;
                }
            }

        } catch (Exception ignored) {
            wifiHasInternet = false;
            mobileHasInternet = false;
        }
    }

    private void tryEnableWifiSilently() {

        if (!isMonitoringEnabled() || wifiManager == null) {
            scheduleNextCheck();
            return;
        }

        try {
            if (!wifiManager.isWifiEnabled()) {

                boolean requestAccepted =
                        wifiManager.setWifiEnabled(true);

                if (!requestAccepted) {
                    scheduleNextCheck();
                    return;
                }
            }

            waitingForWifi = true;

            handler.postDelayed(
                    () -> verifyWifiConnection(0),
                    WIFI_VERIFY_WAIT
            );

        } catch (SecurityException | IllegalStateException ignored) {
            waitingForWifi = false;
            scheduleNextCheck();
        } catch (Exception ignored) {
            waitingForWifi = false;
            scheduleNextCheck();
        }
    }

    private void verifyWifiConnection(int attempt) {

        if (!isMonitoringEnabled()) {
            waitingForWifi = false;
            scheduleNextCheck();
            return;
        }

        inspectNetworks();

        if (wifiHasInternet) {
            waitingForWifi = false;
            scheduleNextCheck();
            return;
        }

        if (attempt >= MAX_CONNECTION_ATTEMPTS - 1) {
            waitingForWifi = false;
            scheduleNextCheck();
            return;
        }

        handler.postDelayed(
                () -> verifyWifiConnection(attempt + 1),
                CONNECTION_POLL_WAIT
        );
    }

    private void scheduleNextCheck() {

        handler.removeCallbacks(monitoringRunnable);

        if (serviceReady && isMonitoringEnabled()) {

            long delay = getIntervalMinutes() * 60L * 1000L;

            handler.postDelayed(monitoringRunnable, delay);

            scheduleWakeAlarm();

        } else {
            cancelWakeAlarm();
        }
    }

    @Override
    public void onDestroy() {

        serviceReady = false;

        handler.removeCallbacksAndMessages(null);

        waitingForWifi = false;

        cancelWakeAlarm();

        if (wakeReceiverRegistered && wakeReceiver != null) {
            try {
                unregisterReceiver(wakeReceiver);
            } catch (Exception ignored) {
            }
        }

        if (preferences != null) {
            preferences.unregisterOnSharedPreferenceChangeListener(this);
        }

        super.onDestroy();
    }
}
