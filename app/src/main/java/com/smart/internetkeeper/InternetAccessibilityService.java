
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
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.Locale;
import java.util.concurrent.TimeUnit;

public class InternetAccessibilityService extends AccessibilityService {

    private static final String PREFS = "InternetKeeperSettings";

    private static final String LAST_WIFI_ATTEMPT =
            "last_wifi_attempt";

    private static final String LAST_MOBILE_ATTEMPT =
            "last_mobile_attempt";

    private static final long PANEL_DELAY = 1500;
    private static final long CLOSE_DELAY = 800;

    private Handler handler;
    private SharedPreferences preferences;

    private ConnectivityManager connectivityManager;
    private WifiManager wifiManager;

    private boolean running = false;
    private boolean waitingForQuickSettings = false;

    private boolean wifiCallbackRegistered = false;
    private boolean mobileCallbackRegistered = false;

    private ConnectivityManager.NetworkCallback wifiCallback;
    private ConnectivityManager.NetworkCallback mobileCallback;

    private enum NetworkAction {
        NONE,
        WIFI,
        MOBILE
    }

    private enum WifiState {
        ON,
        OFF,
        UNKNOWN
    }

    private enum ToggleState {
        ON,
        OFF,
        UNKNOWN
    }

    private NetworkAction pendingAction = NetworkAction.NONE;

    // ------------------------------------
    // Monitoring task
    // ------------------------------------

    private final Runnable monitorTask = new Runnable() {
        @Override
        public void run() {

            if (!running) return;

            if (isMonitoringAllowed()) {
                checkConnections();
            }

            int minutes = preferences.getInt(
                    "interval_minutes", 1
            );

            minutes = Math.max(1, Math.min(15, minutes));

            handler.postDelayed(
                    this,
                    TimeUnit.MINUTES.toMillis(minutes)
            );
        }
    };

    // ------------------------------------
    // Preference changes
    // ------------------------------------

    private final SharedPreferences.OnSharedPreferenceChangeListener
            preferenceListener = (sharedPreferences, key) -> {

        if (handler == null || !running) return;

        if ("interval_minutes".equals(key)
                || "monitor_enabled".equals(key)) {

            handler.removeCallbacks(monitorTask);

            if (isMonitoringAllowed()) {
                handler.post(monitorTask);
            }
        }
    };

    // ------------------------------------
    // Quick Settings action
    // ------------------------------------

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

            // Preserve any working internet connection.
            if (hasValidatedWifi() || hasValidatedMobile()) {
                closeQuickSettings();
                return;
            }

            if (pendingAction == NetworkAction.WIFI) {

                if (getWifiState() != WifiState.OFF) {
                    closeQuickSettings();
                    return;
                }

                AccessibilityNodeInfo wifiNode =
                        findNetworkToggle(root, false);

                clickOnlyIfConfirmedOff(wifiNode);

            } else if (pendingAction == NetworkAction.MOBILE) {

                // Only consider mobile data when Wi-Fi is confirmed ON.
                if (getWifiState() != WifiState.ON) {
                    closeQuickSettings();
                    return;
                }

                AccessibilityNodeInfo mobileNode =
                        findNetworkToggle(root, true);

                clickOnlyIfConfirmedOff(mobileNode);
            }

            closeQuickSettingsDelayed();
        }
    };

    // ------------------------------------
    // Safe click
    // ------------------------------------

    private void clickOnlyIfConfirmedOff(
            AccessibilityNodeInfo clickableNode) {

        if (clickableNode == null) return;

        if (!clickableNode.isClickable()) return;

        // Recheck state immediately before clicking.
        ToggleState state = readNetworkState(clickableNode);

        if (state != ToggleState.OFF) {
            return;
        }

        clickableNode.performAction(
                AccessibilityNodeInfo.ACTION_CLICK
        );
    }

    // ------------------------------------
    // Service connection
    // ------------------------------------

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

        preferences.registerOnSharedPreferenceChangeListener(
                preferenceListener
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

    // ------------------------------------
    // Connection checking
    // ------------------------------------

    private void checkConnections() {

        if (!isMonitoringAllowed()) return;

        if (waitingForQuickSettings) return;

        // Preserve any connection that already has internet.
        if (hasValidatedWifi() || hasValidatedMobile()) {
            return;
        }

        WifiState wifiState = getWifiState();

        if (wifiState == WifiState.OFF) {

            if (wasRecentlyAttempted(LAST_WIFI_ATTEMPT)) {
                return;
            }

            saveAttempt(LAST_WIFI_ATTEMPT);

            openQuickSettings(NetworkAction.WIFI);
            return;
        }

        if (wifiState == WifiState.ON) {

            if (wasRecentlyAttempted(LAST_MOBILE_ATTEMPT)) {
                return;
            }

            saveAttempt(LAST_MOBILE_ATTEMPT);

            openQuickSettings(NetworkAction.MOBILE);
        }

        // UNKNOWN: do not perform any action.
    }

    private WifiState getWifiState() {

        if (wifiManager == null) {
            return WifiState.UNKNOWN;
        }

        try {

            return wifiManager.isWifiEnabled()
                    ? WifiState.ON
                    : WifiState.OFF;

        } catch (RuntimeException ignored) {
            return WifiState.UNKNOWN;
        }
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

        } catch (RuntimeException ignored) {
        }

        return false;
    }

    // ------------------------------------
    // Retry protection
    // ------------------------------------

    private long getRetryLimit() {

        int minutes = preferences.getInt(
                "interval_minutes", 1
        );

        minutes = Math.max(1, Math.min(15, minutes));

        return TimeUnit.MINUTES.toMillis(minutes);
    }

    private boolean wasRecentlyAttempted(String key) {

        long last = preferences.getLong(key, 0);

        return System.currentTimeMillis() - last
                < getRetryLimit();
    }

    private void saveAttempt(String key) {

        preferences.edit()
                .putLong(
                        key,
                        System.currentTimeMillis()
                )
                .apply();
    }

    // ------------------------------------
    // Quick Settings interaction
    // ------------------------------------

    private void openQuickSettings(NetworkAction action) {

        if (!isMonitoringAllowed()) return;

        if (waitingForQuickSettings) return;

        waitingForQuickSettings = true;
        pendingAction = action;

        boolean opened = performGlobalAction(
                GLOBAL_ACTION_QUICK_SETTINGS
        );

        if (!opened) {

            waitingForQuickSettings = false;
            pendingAction = NetworkAction.NONE;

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
                CLOSE_DELAY
        );
    }

    private void closeQuickSettings() {

        if (waitingForQuickSettings) {
            performGlobalAction(GLOBAL_ACTION_BACK);
        }

        waitingForQuickSettings = false;
        pendingAction = NetworkAction.NONE;
    }

    // ------------------------------------
    // Find network toggle
    // ------------------------------------

    private AccessibilityNodeInfo findNetworkToggle(
            AccessibilityNodeInfo root,
            boolean mobile) {

        if (root == null) return null;

        return findNetworkToggleRecursive(root, mobile);
    }

    private AccessibilityNodeInfo findNetworkToggleRecursive(
            AccessibilityNodeInfo node,
            boolean mobile) {

        if (node == null) return null;

        if (isNetworkNode(node, mobile)) {

            AccessibilityNodeInfo clickable =
                    findClickableAncestor(node);

            if (clickable != null
                    && readNetworkState(clickable) == ToggleState.OFF) {

                return clickable;
            }
        }

        for (int i = 0; i < node.getChildCount(); i++) {

            AccessibilityNodeInfo child = node.getChild(i);

            AccessibilityNodeInfo result =
                    findNetworkToggleRecursive(child, mobile);

            if (result != null) {
                return result;
            }
        }

        return null;
    }

    // ------------------------------------
    // Find clickable parent
    // ------------------------------------

    private AccessibilityNodeInfo findClickableAncestor(
            AccessibilityNodeInfo node) {

        AccessibilityNodeInfo current = node;

        // Search the node and a limited number of its parents.
        for (int i = 0; i < 7 && current != null; i++) {

            if (current.isClickable()) {
                return current;
            }

            current = current.getParent();
        }

        return null;
    }

    // ------------------------------------
    // Identify Wi-Fi / Mobile Data
    // ------------------------------------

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

        CharSequence description =
                node.getContentDescription();

        if (text != null) {
            result.append(text).append(" ");
        }

        if (description != null) {
            result.append(description);
        }

        return result.toString();
    }

    // ------------------------------------
    // Read state from node and its parents
    // ------------------------------------

    private ToggleState readNetworkState(
            AccessibilityNodeInfo node) {

        if (node == null) {
            return ToggleState.UNKNOWN;
        }

        boolean foundOn = false;
        boolean foundOff = false;

        AccessibilityNodeInfo current = node;

        // Check the node and its ancestors.
        for (int i = 0; i < 7 && current != null; i++) {

            ToggleState state = readSingleNodeState(current);

            if (state == ToggleState.ON) {
                foundOn = true;
            } else if (state == ToggleState.OFF) {
                foundOff = true;
            }

            current = current.getParent();
        }

        // Conflicting state information is unsafe.
        if (foundOn && foundOff) {
            return ToggleState.UNKNOWN;
        }

        if (foundOff) {
            return ToggleState.OFF;
        }

        if (foundOn) {
            return ToggleState.ON;
        }

        return ToggleState.UNKNOWN;
    }

    private ToggleState readSingleNodeState(
            AccessibilityNodeInfo node) {

        if (node == null) {
            return ToggleState.UNKNOWN;
        }

        if (node.isCheckable()) {

            return node.isChecked()
                    ? ToggleState.ON
                    : ToggleState.OFF;
        }

        CharSequence description = null;

        if (android.os.Build.VERSION.SDK_INT >= 30) {
            description = node.getStateDescription();
        }

        if (description == null) {
            description = node.getContentDescription();
        }

        if (description == null) {
            return ToggleState.UNKNOWN;
        }

        String value = description.toString()
                .trim()
                .toLowerCase(Locale.ROOT);

        if (isOffText(value)) {
            return ToggleState.OFF;
        }

        if (isOnText(value)) {
            return ToggleState.ON;
        }

        return ToggleState.UNKNOWN;
    }

    // ------------------------------------
    // State text recognition
    // ------------------------------------

    private boolean isOffText(String value) {

        return value.equals("off")
                || value.equals("disabled")
                || value.equals("desactivé")
                || value.equals("désactivé")
                || value.equals("aus")
                || value.equals("desligado")
                || value.equals("مغلق")
                || value.equals("متوقف")
                || value.equals("غير مفعل")
                || value.equals("غير مفعّل")
                || value.equals("desactivado")
                || value.equals("uit")
                || value.equals("spento")
                || value.equals("wyłączone");
    }

    private boolean isOnText(String value) {

        return value.equals("on")
                || value.equals("enabled")
                || value.equals("activé")
                || value.equals("aktiv")
                || value.equals("ligado")
                || value.equals("مفعل")
                || value.equals("مفعّل")
                || value.equals("نشط")
                || value.equals("activado")
                || value.equals("aan")
                || value.equals("acceso")
                || value.equals("włączone");
    }

    // ------------------------------------
    // Network callbacks
    // ------------------------------------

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

        wifiCallback =
                new ConnectivityManager.NetworkCallback() {};

        mobileCallback =
                new ConnectivityManager.NetworkCallback() {};

        try {

            connectivityManager.registerNetworkCallback(
                    wifiRequest,
                    wifiCallback
            );

            wifiCallbackRegistered = true;

        } catch (RuntimeException ignored) {
        }

        try {

            connectivityManager.registerNetworkCallback(
                    mobileRequest,
                    mobileCallback
            );

            mobileCallbackRegistered = true;

        } catch (RuntimeException ignored) {
        }
    }

    // ------------------------------------
    // Accessibility lifecycle
    // ------------------------------------

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Screen content is not displayed or uploaded.
    }

    @Override
    public void onInterrupt() {

        if (handler != null) {
            handler.removeCallbacks(wifiActionTask);
        }

        if (waitingForQuickSettings) {
            performGlobalAction(GLOBAL_ACTION_BACK);
        }

        waitingForQuickSettings = false;
        pendingAction = NetworkAction.NONE;
    }

    @Override
    public void onDestroy() {

        running = false;

        if (preferences != null) {
            preferences.unregisterOnSharedPreferenceChangeListener(
                    preferenceListener
            );
        }

        if (handler != null) {

            handler.removeCallbacks(monitorTask);
            handler.removeCallbacks(wifiActionTask);
            handler.removeCallbacksAndMessages(null);
        }

        if (connectivityManager != null) {

            if (wifiCallbackRegistered && wifiCallback != null) {

                try {
                    connectivityManager.unregisterNetworkCallback(
                            wifiCallback
                    );
                } catch (RuntimeException ignored) {
                }
            }

            if (mobileCallbackRegistered && mobileCallback != null) {

                try {
                    connectivityManager.unregisterNetworkCallback(
                            mobileCallback
                    );
                } catch (RuntimeException ignored) {
                }
            }
        }

        super.onDestroy();
    }
}
