
package com.smart.internetkeeper;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityEvent;

import java.util.Locale;

public class InternetAccessibilityService extends AccessibilityService
        implements SharedPreferences.OnSharedPreferenceChangeListener {

    private static final String PREFS_NAME = "InternetKeeperSettings";
    private static final String KEY_MONITOR = "monitor_enabled";
    private static final String KEY_INTERVAL = "interval_minutes";

    private static final int DEFAULT_INTERVAL = 1;
    private static final int MIN_INTERVAL = 1;
    private static final int MAX_INTERVAL = 15;

    private static final long PANEL_WAIT = 900;
    private static final long CLICK_WAIT = 500;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private SharedPreferences preferences;
    private ConnectivityManager connectivityManager;
    private PowerManager powerManager;
    private KeyguardManager keyguardManager;

    private boolean serviceReady = false;
    private boolean wifiHasInternet = false;
    private boolean mobileHasInternet = false;

    private boolean panelOpenedByApp = false;
    private boolean waitingForConnection = false;

    private final Runnable monitoringRunnable = this::runMonitoring;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();

        preferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        preferences.registerOnSharedPreferenceChangeListener(this);

        connectivityManager = (ConnectivityManager)
                getSystemService(CONNECTIVITY_SERVICE);

        powerManager = (PowerManager)
                getSystemService(POWER_SERVICE);

        keyguardManager = (KeyguardManager)
                getSystemService(KEYGUARD_SERVICE);

        serviceReady = true;

        if (isMonitoringEnabled()) {
            handler.post(monitoringRunnable);
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // لا ننفذ أي ضغط من أحداث الشاشة أو القفل.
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

            if (isMonitoringEnabled() && serviceReady) {
                handler.post(monitoringRunnable);
            }
        }
    }

    private boolean isMonitoringEnabled() {
        return preferences != null
                && preferences.getBoolean(KEY_MONITOR, false);
    }

    private int getIntervalMinutes() {
        int value = preferences.getInt(KEY_INTERVAL, DEFAULT_INTERVAL);

        return Math.max(
                MIN_INTERVAL,
                Math.min(MAX_INTERVAL, value)
        );
    }

    private boolean isScreenUnlockedAndInteractive() {
        if (powerManager == null || keyguardManager == null) {
            return false;
        }

        return powerManager.isInteractive()
                && !keyguardManager.isKeyguardLocked();
    }

    private void runMonitoring() {

        if (!serviceReady || !isMonitoringEnabled()) {
            return;
        }

        inspectNetworks();

        // إذا توفر الإنترنت، لا نفتح لوحة الاتصال.
        if (wifiHasInternet || mobileHasInternet) {

            waitingForConnection = false;

            if (panelOpenedByApp) {
                closeQuickSettings();
            } else {
                scheduleNextCheck();
            }

            return;
        }

        // لا نحاول فتح اللوحة أثناء إطفاء الشاشة أو قفل الهاتف.
        if (!isScreenUnlockedAndInteractive()) {
            scheduleNextCheck();
            return;
        }

        if (waitingForConnection) {
            scheduleNextCheck();
            return;
        }

        // لا يوجد إنترنت والشاشة مفتوحة والهاتف غير مقفل.
        boolean opened = performGlobalAction(
                GLOBAL_ACTION_QUICK_SETTINGS
        );

        if (opened) {
            panelOpenedByApp = true;
            waitingForConnection = true;

            handler.postDelayed(
                    this::applyNetworkSettings,
                    PANEL_WAIT
            );

        } else {
            scheduleNextCheck();
        }
    }

    private void inspectNetworks() {

        wifiHasInternet = false;
        mobileHasInternet = false;

        if (connectivityManager == null) return;

        try {
            for (Network network : connectivityManager.getAllNetworks()) {

                NetworkCapabilities caps =
                        connectivityManager.getNetworkCapabilities(network);

                if (caps == null) continue;

                boolean validated =
                        caps.hasCapability(
                                NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        && caps.hasCapability(
                                NetworkCapabilities.NET_CAPABILITY_VALIDATED);

                if (!validated) continue;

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

    private void applyNetworkSettings() {

        if (!isMonitoringEnabled()
                || !isScreenUnlockedAndInteractive()) {
            closeQuickSettings();
            return;
        }

        setSwitchState(SwitchType.WIFI, true);

        handler.postDelayed(() -> {

            if (!isScreenUnlockedAndInteractive()) {
                closeQuickSettings();
                return;
            }

            setSwitchState(SwitchType.MOBILE, true);

            handler.postDelayed(
                    this::closeQuickSettings,
                    CLICK_WAIT
            );

        }, CLICK_WAIT);
    }

    private enum SwitchType {
        WIFI,
        MOBILE
    }

    private void setSwitchState(
            SwitchType type,
            boolean desiredState) {

        AccessibilityNodeInfo root = getRootInActiveWindow();

        if (root == null) return;

        AccessibilityNodeInfo target =
                findNetworkSwitch(root, type);

        if (target == null || !target.isCheckable()) return;

        if (target.isChecked() != desiredState) {
            clickNodeOrParent(target);
        }
    }

    private AccessibilityNodeInfo findNetworkSwitch(
            AccessibilityNodeInfo node,
            SwitchType type) {

        if (node == null) return null;

        CharSequence className = node.getClassName();

        boolean isSwitch =
                node.isCheckable()
                || (className != null
                && className.toString().toLowerCase(Locale.ROOT)
                .contains("switch"));

        if (isSwitch && matchesNetworkLabel(node, type)) {
            return node;
        }

        for (int i = 0; i < node.getChildCount(); i++) {

            AccessibilityNodeInfo result =
                    findNetworkSwitch(node.getChild(i), type);

            if (result != null) return result;
        }

        return null;
    }

    private boolean matchesNetworkLabel(
            AccessibilityNodeInfo node,
            SwitchType type) {

        String text = node.getText() == null
                ? ""
                : node.getText().toString();

        String description =
                node.getContentDescription() == null
                ? ""
                : node.getContentDescription().toString();

        String value = (text + " " + description)
                .toLowerCase(Locale.ROOT);

        if (type == SwitchType.WIFI) {
            return value.contains("wi-fi")
                    || value.contains("wifi")
                    || value.contains("واي فاي");
        }

        return value.contains("mobile data")
                || value.contains("cellular data")
                || value.contains("données mobiles")
                || value.contains("donnees mobiles")
                || value.contains("بيانات الهاتف")
                || value.contains("بيانات الجوال")
                || value.contains("بيانات المحمول");
    }

    private boolean clickNodeOrParent(AccessibilityNodeInfo node) {

        AccessibilityNodeInfo current = node;

        for (int i = 0; i < 5 && current != null; i++) {

            if (current.isClickable()) {
                return current.performAction(
                        AccessibilityNodeInfo.ACTION_CLICK
                );
            }

            current = current.getParent();
        }

        return false;
    }

    private void closeQuickSettings() {

        if (panelOpenedByApp) {
            performGlobalAction(GLOBAL_ACTION_BACK);
            panelOpenedByApp = false;
        }

        waitingForConnection = false;

        scheduleNextCheck();
    }

    private void scheduleNextCheck() {

        handler.removeCallbacks(monitoringRunnable);

        if (serviceReady && isMonitoringEnabled()) {
            handler.postDelayed(
                    monitoringRunnable,
                    getIntervalMinutes() * 60L * 1000L
            );
        }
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
