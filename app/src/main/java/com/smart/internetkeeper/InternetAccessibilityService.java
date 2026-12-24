
package com.smart.internetkeeper;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;

public class InternetAccessibilityService extends AccessibilityService {

    private static final String TAG = "InternetKeeper";

    private static final long CHECK_INTERVAL = 5 * 60 * 1000;

    private Handler handler;
    private boolean monitoring = false;

    private final Runnable monitorTask = new Runnable() {
        @Override
        public void run() {
            if (!monitoring) return;

            checkInternetConnection();

            handler.postDelayed(this, CHECK_INTERVAL);
        }
    };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();

        handler = new Handler(Looper.getMainLooper());
        monitoring = true;

        Log.d(TAG, "Internet monitoring started");

        handler.post(monitorTask);
    }

    private void checkInternetConnection() {

        ConnectivityManager manager =
            (ConnectivityManager) getSystemService(
                Context.CONNECTIVITY_SERVICE
            );

        if (manager == null) return;

        Network network = manager.getActiveNetwork();

        if (network == null) {
            Log.d(TAG, "No active internet connection");
            return;
        }

        NetworkCapabilities capabilities =
            manager.getNetworkCapabilities(network);

        if (capabilities == null) return;

        boolean hasInternet =
            capabilities.hasCapability(
                NetworkCapabilities.NET_CAPABILITY_INTERNET
            );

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

        if (hasInternet && validated) {

            if (wifi) {
                Log.d(TAG, "Internet connected through Wi-Fi");
            } else if (mobile) {
                Log.d(TAG, "Internet connected through mobile data");
            } else {
                Log.d(TAG, "Internet connected through another network");
            }

        } else {
            Log.d(TAG, "Internet connection unavailable");
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // No user interface interaction at this stage.
    }

    @Override
    public void onInterrupt() {
        Log.d(TAG, "Monitoring interrupted");
    }

    @Override
    public void onDestroy() {
        monitoring = false;

        if (handler != null) {
            handler.removeCallbacks(monitorTask);
        }

        super.onDestroy();
    }
}
