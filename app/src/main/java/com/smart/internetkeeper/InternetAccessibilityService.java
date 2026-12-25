
package com.smart.internetkeeper;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityEvent;

import java.util.Locale;
import java.util.concurrent.TimeUnit;

public class InternetAccessibilityService extends AccessibilityService {

    private static final String PREFS = "InternetKeeperSettings";
    private static final String LAST_WIFI_ATTEMPT = "last_wifi_attempt";

    private static final long WIFI_ACTION_DELAY = 1200;
    private static final long RETRY_LIMIT = 15 * 60 * 1000L;

    private Handler handler;
    private SharedPreferences preferences;
    private ConnectivityManager connectivityManager;
    private WifiManager wifiManager;

    private boolean running = false;
    private boolean wifiCallbackRegistered = false;
    private boolean mobileCallbackRegistered = false;
    private boolean waitingForQuickSettings = false;

    private ConnectivityManager.NetworkCallback wifiCallback;
    private ConnectivityManager.NetworkCallback mobileCallback;

    private final Runnable monitorTask = new Runnable() {
        @Override
        public void run() {

            if (!running) return;

            if (isMonitoringAllowed()) {
                checkWifi();
            }

            int minutes = preferences.getInt(
                    "interval_minutes", 15
            );

            minutes = Math.max(15, minutes);

            handler.postDelayed(
                    this,
                    TimeUnit.MINUTES.toMillis(minutes)
            );
        }
    };

    private final Runnable wifiActionTask = new Runnable() {
        @Override
        public void run() {

            waitingForQuickSettings = false;

            if (!isMonitoringAllowed()) return;

            if (isWifiEnabled()) return;

            AccessibilityNodeInfo root =
                    getRootInActiveWindow();

            if (root == null) return;

            AccessibilityNodeInfo wifiNode =
                    findWifiToggle(root);

            if (wifiNode == null) return;

            if (!isExplicitlyOff(wifiNode)) return;

            wifiNode.performAction(
                    AccessibilityNodeInfo.ACTION_CLICK
            );

            handler.postDelayed(() -> {

                if (!running) return;

                // No repeated clicks if the result is uncertain.
                // The next monitoring cycle will verify the state.

            }, 2000);
        }
    };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();

        preferences = getSharedPreferences(
                PREFS,
                Context.MODE_PRIVATE
        );

        handler = new Handler(Looper.getMainLooper());

        connectivityManager = (ConnectivityManager)
                getSystemService(Context.CONNECTIVITY_SERVICE);

        wifiManager = (WifiManager)
                getApplicationContext().getSystemService(
                        Context.WIFI_SERVICE
                );

        running = true;

        registerNetworkMonitoring();

        if (isMonitoringAllowed()) {
            handler.post(monitorTask);
        }
    }

    private boolean isMonitoringAllowed() {

        return running
                && preferences != null
                && preferences.getBoolean(
                        "monitor_enabled", false)
                && preferences.getBoolean(
                        "accessibility_consent", false);
    }

    private boolean isWifiEnabled() {

        if (wifiManager == null) return true;

        try {
            return wifiManager.isWifiEnabled();
        } catch (Exception ignored) {
            // Unknown state: never attempt a toggle.
            return true;
        }
    }

    private void checkWifi() {

        if (!isMonitoringAllowed()) return;

        if (connectivityManager == null) return;

        // Do not interfere with a working Wi-Fi connection.
        if (hasValidatedWifi()) return;

        // Only attempt restoration when Wi-Fi is confirmed OFF.
        if (isWifiEnabled()) return;

        long lastAttempt = preferences.getLong(
                LAST_WIFI_ATTEMPT, 0
        );

        long now = System.currentTimeMillis();

        if (now - lastAttempt < RETRY_LIMIT) {
            return;
        }

        preferences.edit()
                .putLong(LAST_WIFI_ATTEMPT, now)
                .apply();

        openQuickSettings();
    }

    private boolean hasValidatedWifi() {

        if (connectivityManager == null) return false;

        try {
            for (Network network :
                    connectivityManager.getAllNetworks()) {

                NetworkCapabilities capabilities =
                        connectivityManager.getNetworkCapabilities(
                                network
                        );

                if (capabilities == null) continue;

                boolean wifi = capabilities.hasTransport(
                        NetworkCapabilities.TRANSPORT_WIFI
                );

                boolean internet = capabilities.hasCapability(
                        NetworkCapabilities.NET_CAPABILITY_INTERNET
                );

                boolean validated = capabilities.hasCapability(
                        NetworkCapabilities.NET_CAPABILITY_VALIDATED
                );

                if (wifi && internet && validated) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }

        return false;
    }

    private void openQuickSettings() {

        if (!isMonitoringAllowed()) return;

        if (waitingForQuickSettings) return;

        waitingForQuickSettings = true;

        boolean opened = performGlobalAction(
                GLOBAL_ACTION_QUICK_SETTINGS
        );

        if (!opened) {
            waitingForQuickSettings = false;
            return;
        }

        handler.postDelayed(
                wifiActionTask,
                WIFI_ACTION_DELAY
        );
    }

    private AccessibilityNodeInfo findWifiToggle(
            AccessibilityNodeInfo node) {

        if (node == null) return null;

        if (isWifiNode(node) && isExplicitlyOff(node)) {
            return node;
        }

        for (int i = 0; i < node.getChildCount(); i++) {

            AccessibilityNodeInfo child = node.getChild(i);

            AccessibilityNodeInfo result =
                    findWifiToggle(child);

            if (result != null) {
                return result;
            }
        }

        return null;
    }

    private boolean isWifiNode(AccessibilityNodeInfo node) {

        String viewId = node.getViewIdResourceName();

        if (viewId != null &&
                viewId.toLowerCase(Locale.ROOT).contains("wifi")) {
            return true;
        }

        String text = getNodeText(node);

        if (text.isEmpty()) return false;

        String value = text.toLowerCase(Locale.ROOT);

        return value.contains("wi-fi")
                || value.contains("wifi")
                || value.contains("wlan")
                || value.contains("واي فاي")
                || value.contains("وايفاي")
                || value.contains("لاسلكي")
                || value.contains("sans fil")
                || value.contains("inalambrico")
                || value.contains("inálambrico")
                || value.contains("drahtlos");
    }

    private String getNodeText(AccessibilityNodeInfo node) {

        StringBuilder result = new StringBuilder();

        CharSequence text = node.getText();
        CharSequence description = node.getContentDescription();

        if (text != null) {
            result.append(text).append(" ");
        }

        if (description != null) {
            result.append(description);
        }

        return result.toString();
    }

    private boolean isExplicitlyOff(
            AccessibilityNodeInfo node) {

        if (node.isCheckable()) {
            return !node.isChecked();
        }

        if (Build.VERSION.SDK_INT >= 30) {

            CharSequence state = node.getStateDescription();

            if (state != null) {

                String value = state.toString()
                        .toLowerCase(Locale.ROOT);

                return value.equals("off")
                        || value.equals("disabled")
                        || value.equals("desactivé")
                        || value.equals("aus")
                        || value.equals("desligado")
                        || value.equals("مغلق")
                        || value.equals("متوقف")
                        || value.equals("غير مفعل");
            }
        }

        // Unknown state: do not click.
        return false;
    }

    private void registerNetworkMonitoring() {

        if (connectivityManager == null) return;

        NetworkRequest wifiRequest =
                new NetworkRequest.Builder()
                        .addCapability(
                                NetworkCapabilities.NET_CAPABILITY_INTERNET
                        )
                        .addTransportType(
                                NetworkCapabilities.TRANSPORT_WIFI
                        )
                        .build();

        NetworkRequest mobileRequest =
                new NetworkRequest.Builder()
                        .addCapability(
                                NetworkCapabilities.NET_CAPABILITY_INTERNET
                        )
                        .addTransportType(
                                NetworkCapabilities.TRANSPORT_CELLULAR
                        )
                        .build();

        wifiCallback = new ConnectivityManager.NetworkCallback() {

            @Override
            public void onAvailable(Network network) {
                // Network monitoring only.
            }

            @Override
            public void onLost(Network network) {
                // The next scheduled check evaluates connectivity.
            }
        };

        mobileCallback = new ConnectivityManager.NetworkCallback() {

            @Override
            public void onAvailable(Network network) {
                // Network monitoring only.
            }

            @Override
            public void onLost(Network network) {
                // The next scheduled check evaluates connectivity.
            }
        };

        try {
            connectivityManager.registerNetworkCallback(
                    wifiRequest,
                    wifiCallback
            );

            wifiCallbackRegistered = true;

        } catch (Exception ignored) {
        }

        try {
            connectivityManager.registerNetworkCallback(
                    mobileRequest,
                    mobileCallback
            );

            mobileCallbackRegistered = true;

        } catch (Exception ignored) {
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // No screen content is displayed or stored.
    }

    @Override
    public void onInterrupt() {
        // Stop pending UI interactions when interrupted.
        if (handler != null) {
            handler.removeCallbacks(wifiActionTask);
        }

        waitingForQuickSettings = false;
    }

    @Override
    public void onDestroy() {

        running = false;

        if (handler != null) {
            handler.removeCallbacks(monitorTask);
            handler.removeCallbacks(wifiActionTask);
        }

        if (connectivityManager != null) {

            if (wifiCallbackRegistered && wifiCallback != null) {
                try {
                    connectivityManager.unregisterNetworkCallback(
                            wifiCallback
                    );
                } catch (Exception ignored) {
                }
            }

            if (mobileCallbackRegistered && mobileCallback != null) {
                try {
                    connectivityManager.unregisterNetworkCallback(
                            mobileCallback
                    );
                } catch (Exception ignored) {
                }
            }
        }

        super.onDestroy();
    }
}
