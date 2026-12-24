
package com.smart.internetkeeper;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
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
    private boolean wifiCallbackRegistered = false;
    private boolean mobileCallbackRegistered = false;

    private ConnectivityManager.NetworkCallback wifiCallback;
    private ConnectivityManager.NetworkCallback mobileCallback;

    private final Runnable monitorTask = new Runnable() {
        @Override
        public void run() {

            if (!running) return;

            if (isMonitoringEnabled()) {
                checkAllNetworks();
            }

            int minutes = preferences.getInt(
                "interval_minutes", 5
            );

            long interval = Math.max(1, minutes) * 60 * 1000L;

            handler.postDelayed(this, interval);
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

        registerNetworkMonitoring();

        handler.post(monitorTask);

        Log.d(TAG, "Monitoring service connected");
    }

    private boolean isMonitoringEnabled() {
        return preferences != null &&
            preferences.getBoolean("monitor_enabled", false);
    }

    private void registerNetworkMonitoring() {

        if (connectivityManager == null) return;

        NetworkRequest wifiRequest = new NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build();

        NetworkRequest mobileRequest = new NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .build();

        wifiCallback = createCallback("Wi-Fi");
        mobileCallback = createCallback("Mobile data");

        try {
            connectivityManager.registerNetworkCallback(
                wifiRequest, wifiCallback
            );
            wifiCallbackRegistered = true;
        } catch (Exception e) {
            Log.e(TAG, "Wi-Fi monitoring registration failed", e);
        }

        try {
            connectivityManager.registerNetworkCallback(
                mobileRequest, mobileCallback
            );
            mobileCallbackRegistered = true;
        } catch (Exception e) {
            Log.e(TAG, "Mobile monitoring registration failed", e);
        }
    }

    private ConnectivityManager.NetworkCallback createCallback(
        String networkName
    ) {
        return new ConnectivityManager.NetworkCallback() {

            @Override
            public void onAvailable(Network network) {
                if (isMonitoringEnabled()) {
                    Log.d(TAG, networkName + " network available");
                }
            }

            @Override
            public void onLost(Network network) {
                if (isMonitoringEnabled()) {
                    Log.d(TAG, networkName + " network lost");
                }
            }

            @Override
            public void onCapabilitiesChanged(
                Network network,
                NetworkCapabilities capabilities
            ) {
                if (isMonitoringEnabled()) {
                    checkNetwork(networkName, capabilities);
                }
            }
        };
    }

    private void checkAllNetworks() {

        if (connectivityManager == null) return;

        Network[] networks = connectivityManager.getAllNetworks();

        boolean wifiFound = false;
        boolean mobileFound = false;

        for (Network network : networks) {

            NetworkCapabilities capabilities =
                connectivityManager.getNetworkCapabilities(network);

            if (capabilities == null) continue;

            if (capabilities.hasTransport(
                NetworkCapabilities.TRANSPORT_WIFI)) {

                wifiFound = true;
                checkNetwork("Wi-Fi", capabilities);

            } else if (capabilities.hasTransport(
                NetworkCapabilities.TRANSPORT_CELLULAR)) {

                mobileFound = true;
                checkNetwork("Mobile data", capabilities);
            }
        }

        if (!wifiFound) {
            Log.d(TAG, "Wi-Fi network unavailable");
        }

        if (!mobileFound) {
            Log.d(TAG, "Mobile network unavailable");
        }
    }

    private void checkNetwork(
        String networkName,
        NetworkCapabilities capabilities
    ) {

        boolean validated = capabilities.hasCapability(
            NetworkCapabilities.NET_CAPABILITY_VALIDATED
        );

        boolean internet = capabilities.hasCapability(
            NetworkCapabilities.NET_CAPABILITY_INTERNET
        );

        if (internet && validated) {
            Log.d(TAG, networkName + " has working internet");
        } else {
            Log.d(TAG, networkName + " has no validated internet");
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // No visible information or notifications.
    }

    @Override
    public void onInterrupt() {
        Log.d(TAG, "Monitoring interrupted");
    }

    @Override
    public void onDestroy() {

        running = false;

        if (handler != null) {
            handler.removeCallbacks(monitorTask);
        }

        if (connectivityManager != null) {

            if (wifiCallbackRegistered && wifiCallback != null) {
                try {
                    connectivityManager.unregisterNetworkCallback(
                        wifiCallback
                    );
                } catch (Exception e) {
                    Log.e(TAG, "Wi-Fi callback removal failed", e);
                }
            }

            if (mobileCallbackRegistered && mobileCallback != null) {
                try {
                    connectivityManager.unregisterNetworkCallback(
                        mobileCallback
                    );
                } catch (Exception e) {
                    Log.e(TAG, "Mobile callback removal failed", e);
                }
            }
        }

        super.onDestroy();
    }
}
