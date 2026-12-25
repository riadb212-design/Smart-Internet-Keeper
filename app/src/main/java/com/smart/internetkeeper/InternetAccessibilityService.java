
package com.smart.internetkeeper;

import android.accessibilityservice.AccessibilityService;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;

public class InternetAccessibilityService extends AccessibilityService
        implements SharedPreferences.OnSharedPreferenceChangeListener {

    private static final String PREFS_NAME =
            "InternetKeeperSettings";

    private static final String KEY_MONITOR =
            "monitor_enabled";

    private static final String KEY_INTERVAL =
            "interval_minutes";

    private static final int DEFAULT_INTERVAL = 1;
    private static final int MIN_INTERVAL = 1;
    private static final int MAX_INTERVAL = 15;

    private final Handler handler =
            new Handler(Looper.getMainLooper());

    private SharedPreferences preferences;

    private ConnectivityManager connectivityManager;

    private boolean wifiHasInternet = false;
    private boolean mobileHasInternet = false;
    private boolean internetAvailable = false;

    private boolean serviceReady = false;

    private final Runnable monitoringRunnable =
            new Runnable() {
                @Override
                public void run() {

                    if (!serviceReady || !isMonitoringEnabled()) {
                        resetStatus();
                        return;
                    }

                    inspectNetworks();

                    scheduleNextCheck();
                }
            };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();

        preferences = getSharedPreferences(
                PREFS_NAME,
                MODE_PRIVATE
        );

        preferences.registerOnSharedPreferenceChangeListener(this);

        connectivityManager =
                (ConnectivityManager) getSystemService(
                        CONNECTIVITY_SERVICE
                );

        serviceReady = true;

        handler.removeCallbacks(monitoringRunnable);

        if (isMonitoringEnabled()) {
            handler.post(monitoringRunnable);
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // No Quick Settings panel.
        // No screen interaction.
        // No automatic button clicks.
    }

    @Override
    public void onInterrupt() {
        handler.removeCallbacks(monitoringRunnable);
    }

    @Override
    public void onSharedPreferenceChanged(
            SharedPreferences sharedPreferences,
            String key) {

        if (KEY_MONITOR.equals(key)) {

            handler.removeCallbacks(monitoringRunnable);

            if (isMonitoringEnabled()) {
                handler.post(monitoringRunnable);
            } else {
                resetStatus();
            }

        } else if (KEY_INTERVAL.equals(key)) {

            if (isMonitoringEnabled()) {
                handler.removeCallbacks(monitoringRunnable);
                handler.post(monitoringRunnable);
            }
        }
    }

    private boolean isMonitoringEnabled() {

        return preferences != null
                && preferences.getBoolean(KEY_MONITOR, false);
    }

    private int getIntervalMinutes() {

        if (preferences == null) {
            return DEFAULT_INTERVAL;
        }

        int value = preferences.getInt(
                KEY_INTERVAL,
                DEFAULT_INTERVAL
        );

        return Math.max(
                MIN_INTERVAL,
                Math.min(MAX_INTERVAL, value)
        );
    }

    private void inspectNetworks() {

        wifiHasInternet = false;
        mobileHasInternet = false;
        internetAvailable = false;

        if (connectivityManager == null) {
            return;
        }

        try {

            Network[] networks =
                    connectivityManager.getAllNetworks();

            for (Network network : networks) {

                NetworkCapabilities capabilities =
                        connectivityManager.getNetworkCapabilities(
                                network
                        );

                if (capabilities == null) {
                    continue;
                }

                boolean hasInternet =
                        capabilities.hasCapability(
                                NetworkCapabilities.NET_CAPABILITY_INTERNET
                        )
                        && capabilities.hasCapability(
                                NetworkCapabilities.NET_CAPABILITY_VALIDATED
                        );

                if (!hasInternet) {
                    continue;
                }

                if (capabilities.hasTransport(
                        NetworkCapabilities.TRANSPORT_WIFI)) {

                    wifiHasInternet = true;
                }

                if (capabilities.hasTransport(
                        NetworkCapabilities.TRANSPORT_CELLULAR)) {

                    mobileHasInternet = true;
                }
            }

            internetAvailable =
                    wifiHasInternet || mobileHasInternet;

        } catch (SecurityException ignored) {

            resetStatus();

        } catch (Exception ignored) {

            resetStatus();
        }
    }

    private void scheduleNextCheck() {

        handler.removeCallbacks(monitoringRunnable);

        if (!isMonitoringEnabled()) {
            return;
        }

        long delay =
                getIntervalMinutes() * 60L * 1000L;

        handler.postDelayed(
                monitoringRunnable,
                delay
        );
    }

    private void resetStatus() {

        wifiHasInternet = false;
        mobileHasInternet = false;
        internetAvailable = false;
    }

    @Override
    public void onDestroy() {

        serviceReady = false;

        handler.removeCallbacksAndMessages(null);

        if (preferences != null) {
            preferences.unregisterOnSharedPreferenceChangeListener(this);
        }

        super.onDestroy();
    }
}
