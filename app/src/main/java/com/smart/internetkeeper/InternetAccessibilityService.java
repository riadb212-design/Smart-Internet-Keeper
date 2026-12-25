
package com.smart.internetkeeper;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.Locale;
import java.util.concurrent.TimeUnit;

public class InternetAccessibilityService extends AccessibilityService {

    private static final String PREFS = "InternetKeeperSettings";

    private static final String LAST_WIFI_ATTEMPT = "last_wifi_attempt";
    private static final String LAST_MOBILE_ATTEMPT = "last_mobile_attempt";

    private static final long RETRY_LIMIT =
            TimeUnit.MINUTES.toMillis(15);

    private static final long PANEL_DELAY = 1500;

    private Handler handler;
    private SharedPreferences preferences;
    private ConnectivityManager connectivityManager;
    private WifiManager wifiManager;

    private boolean running;
    private boolean waitingForQuickSettings;

    private boolean wifiCallbackRegistered;
    private boolean mobileCallbackRegistered;

    private ConnectivityManager.NetworkCallback wifiCallback;
    private ConnectivityManager.NetworkCallback mobileCallback;

    private final Runnable monitorTask = new Runnable() {
        @Override
        public void run() {

            if (!running) return;

            if (isMonitoringAllowed()) {
                checkWifi();
                checkMobileData();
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

            if (!isMonitoringAllowed()) {
                closeQuickSettings();
                return;
            }

            AccessibilityNodeInfo root =
                    getRootInActiveWindow();

            if (root == null) {
                closeQuickSettings();
                return;
            }

            // First preference: restore Wi-Fi if confirmed OFF.
            if (!hasValidatedWifi() && isWifiConfirmedOff()) {

                AccessibilityNodeInfo wifiNode =
                        findNetworkToggle(root, false);

                if (wifiNode != null &&
                        isExplicitlyOff(wifiNode)) {

                    boolean clicked = wifiNode.performAction(
                            AccessibilityNodeInfo.ACTION_CLICK
                    );

                    if (clicked) {
                        closeQuickSettingsDelayed();
                        return;
                    }
                }
            }

            // Second preference: mobile data, only when neither
            // Wi-Fi nor mobile data currently has validated internet.
            if (!hasValidatedWifi() && !hasValidatedMobile()) {

                AccessibilityNodeInfo mobileNode =
                        findNetworkToggle(root, true);

                if (mobileNode != null &&
                        isExplicitlyOff(mobileNode)) {

                    mobileNode.performAction(
                            AccessibilityNodeInfo.ACTION_CLICK
                    );
                }
            }

            closeQuickSettingsDelayed();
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

        handler.post(monitorTask);
    }

    private boolean isMonitoringAllowed() {

        return running
                && preferences != null
                && preferences.getBoolean(
                        "monitor_enabled", false)
                && preferences.getBoolean(
                        "accessibility_consent", false);
    }

    private boolean isWifiConfirmedOff() {

        if (wifiManager == null) return false;

        try {
            return !wifiManager.isWifiEnabled();
        } catch (Exception ignored) {
            return false;
        }
    }

    private void checkWifi() {

        if (!isMonitoringAllowed()) return;

        if (hasValidatedWifi()) return;

        if (!isWifiConfirmedOff()) return;

        if (wasRecentlyAttempted(LAST_WIFI_ATTEMPT)) return;

        saveAttempt(LAST_WIFI_ATTEMPT);

        openQuickSettings();
    }

    private void checkMobileData() {

        if (!isMonitoringAllowed()) return;

        // Never interfere with a working Wi-Fi connection.
        if (hasValidatedWifi()) return;

        // Do not interfere with working mobile data.
        if (hasValidatedMobile()) return;

        if (wasRecentlyAttempted(LAST_MOBILE_ATTEMPT)) return;

        saveAttempt(LAST_MOBILE_ATTEMPT);

        openQuickSettings();
    }

    private boolean wasRecentlyAttempted(String key) {

        long last = preferences.getLong(key, 0);

        return System.currentTimeMillis() - last < RETRY_LIMIT;
    }

    private void saveAttempt(String key) {

        preferences.edit()
                .putLong(key, System.currentTimeMillis())
                .apply();
    }

    private boolean hasValidatedWifi() {
        return hasValidatedTransport(
                NetworkCapabilities.TRANSPORT_WIFI
        );
    }

    private boolean hasValidatedMobile() {
        return hasValidatedTransport(
                NetworkCapabilities.TRANSPORT_CELLULAR
        );
    }

    private boolean hasValidatedTransport(int transport) {

        if (connectivityManager == null) return false;

        try {
            for (Network network :
                    connectivityManager.getAllNetworks()) {

                NetworkCapabilities capabilities =
                        connectivityManager.getNetworkCapabilities(
                                network
                        );

                if (capabilities == null) continue;

                boolean correctTransport =
                        capabilities.hasTransport(transport);

                boolean internet =
                        capabilities.hasCapability(
                                NetworkCapabilities.NET_CAPABILITY_INTERNET
                        );

                boolean validated =
                        capabilities.hasCapability(
                                NetworkCapabilities.NET_CAPABILITY_VALIDATED
                        );

                if (correctTransport && internet && validated) {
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
                PANEL_DELAY
        );
    }

    private void closeQuickSettingsDelayed() {

        handler.postDelayed(
                this::closeQuickSettings,
                800
        );
    }

    private void closeQuickSettings() {

        if (waitingForQuickSettings) {
            performGlobalAction(GLOBAL_ACTION_BACK);
        }

        waitingForQuickSettings = false;
    }

    private AccessibilityNodeInfo findNetworkToggle(
            AccessibilityNodeInfo node,
            boolean mobile) {

        if (node == null) return null;

        if (isNetworkNode(node, mobile)
                && isExplicitlyOff(node)
                && node.isClickable()) {

            return node;
        }

        for (int i = 0; i < node.getChildCount(); i++) {

            AccessibilityNodeInfo child = node.getChild(i);

            AccessibilityNodeInfo result =
                    findNetworkToggle(child, mobile);

            if (result != null) {
                return result;
            }
        }

        return null;
    }

    private boolean isNetworkNode(
            AccessibilityNodeInfo node,
            boolean mobile) {

        String id = node.getViewIdResourceName();

        if (id != null) {

            String lowerId = id.toLowerCase(Locale.ROOT);

            if (mobile &&
                    (lowerId.contains("mobile_data")
                    || lowerId.contains("mobiledata")
                    || lowerId.contains("cellular_data")
                    || lowerId.contains("cellulardata"))) {
                return true;
            }

            if (!mobile &&
                    (lowerId.contains("wifi")
                    || lowerId.contains("wi_fi"))) {
                return true;
            }
        }

        String value = getNodeText(node)
                .toLowerCase(Locale.ROOT);

        if (mobile) {

            return value.contains("mobile data")
                    || value.contains("cellular data")
                    || value.contains("mobile network")
                    || value.contains("données mobiles")
                    || value.contains("données cellulaires")
                    || value.contains("بيانات الهاتف")
                    || value.contains("بيانات الجوال")
                    || value.contains("بيانات المحمول")
                    || value.contains("datos móviles")
                    || value.contains("datos celulares")
                    || value.contains("dados móveis")
                    || value.contains("mobilfunkdaten")
                    || value.contains("mobiele gegevens")
                    || value.contains("dati mobili");
        }

        return value.contains("wi-fi")
                || value.contains("wifi")
                || value.contains("wlan")
                || value.contains("واي فاي")
                || value.contains("وايفاي")
                || value.contains("sans fil");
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

        if (android.os.Build.VERSION.SDK_INT >= 30) {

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
                        || value.equals("غير مفعل")
                        || value.equals("desactivado");
            }
        }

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

        wifiCallback = new ConnectivityManager.NetworkCallback() {};

        mobileCallback = new ConnectivityManager.NetworkCallback() {};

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
    public void onAccessibilityEvent(
            android.view.accessibility.AccessibilityEvent event) {
        // No screen content is displayed or uploaded.
    }

    @Override
    public void onInterrupt() {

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
