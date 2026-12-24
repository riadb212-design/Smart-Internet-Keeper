
package com.smart.internetkeeper;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;

public class InternetAccessibilityService extends AccessibilityService {

    private static final String TAG = "InternetKeeper";

    private Handler handler;
    private SharedPreferences preferences;
    private ConnectivityManager connectivityManager;

    private boolean running = false;

    private final Runnable monitorTask = new Runnable() {
        @Override
        public void run() {

            if (!running) return;

            boolean enabled = preferences.getBoolean(
                "monitor_enabled", false
            );

            if (enabled) {
                checkInternetConnection();
            }

            int minutes = preferences.getInt(
                "interval_minutes", 5
            );

            long interval = Math.max(1, minutes) * 60 * 1000L;

            handler.postDelayed(this, interval);
        }
    };

    private final ConnectivityManager.NetworkCallback networkCallback =
        new ConnectivityManager.NetworkCallback() {

            @Override
            public void onAvailable(Network network) {
                if (isMonitoringEnabled()) {
                    Log.d(TAG, "Network available");
                    checkInternetConnection();
                }
            }

            @Override
            public void onLost(Network network) {
                if (isMonitoringEnabled()) {
                    Log.d(TAG, "Network lost");
                }
            }

            @Override
            public void onCapabilitiesChanged(
                Network network,
                NetworkCapabilities capabilities
            ) {
                if (isMonitoringEnabled()) {
                    checkNetworkCapabilities(capabilities);
                }
            }
        };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();

        preferences = getSharedPreferences(
            "InternetKeeperSettings",
            Context.MODE_PRIVATE
        );

        handler = new Handler(Looper.getMainLooper());

        connectivityManager = (ConnectivityManager)
            getSystemService(Context.CONNECTIVITY_SERVICE);

        running = true;

        if (connectivityManager != null) {
            try {
                connectivityManager.registerDefaultNetworkCallback(
                    networkCallback
                );
            } catch (Exception e) {
                Log.e(TAG, "Network callback registration failed", e);
            }
        }

        handler.post(monitorTask);

        Log.d(TAG, "Service connected");
    }

    private boolean isMonitoringEnabled() {
        return preferences != null &&
            preferences.getBoolean("monitor_enabled", false);
    }

    private void checkInternetConnection() {

        if (connectivityManager == null) return;

        Network network = connectivityManager.getActiveNetwork();

        if (network == null) {
            Log.d(TAG, "No active network");
            return;
        }

        NetworkCapabilities capabilities =
            connectivityManager.getNetworkCapabilities(network);

        checkNetworkCapabilities(capabilities);
    }

    private void checkNetworkCapabilities(
        NetworkCapabilities capabilities
    ) {

        if (capabilities == null) return;

        boolean validated =
            capabilities.hasCapability(
                NetworkCapabilities.NET_CAPABILITY_VALIDATED
            );

        boolean wifi =
            capabilities.hasTransport(
                NetworkCapabilities.TRANSPORT_WIFI
            );

        boolean mobile =
            capabilities.hasTransport(
                NetworkCapabilities.TRANSPORT_CELLULAR
            );

        if (!validated) {
            Log.d(TAG, "Internet unavailable");
        } else if (wifi) {
            Log.d(TAG, "Connected through Wi-Fi");
        } else if (mobile) {
            Log.d(TAG, "Connected through mobile data");
        } else {
            Log.d(TAG, "Connected through another network");
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // No visible information or notifications.
    }

    @Override
    public void onInterrupt() {
        Log.d(TAG, "Service interrupted");
    }

    @Override
    public void onDestroy() {

        running = false;

        if (handler != null) {
            handler.removeCallbacks(monitorTask);
        }

        if (connectivityManager != null) {
            try {
                connectivityManager.unregisterNetworkCallback(
                    networkCallback
                );
            } catch (Exception e) {
                Log.e(TAG, "Network callback removal failed", e);
            }
        }

        super.onDestroy();
    }
}
