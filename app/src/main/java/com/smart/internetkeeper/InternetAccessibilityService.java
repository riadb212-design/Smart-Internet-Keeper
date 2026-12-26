
package com.smart.internetkeeper;

import android.accessibilityservice.AccessibilityService;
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

    private static final long WAKE_WAIT = 1200;
    private static final long PANEL_WAIT = 900;
    private static final long STATE_POLL_WAIT = 1000;
    private static final long CLOSE_WAIT = 700;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private SharedPreferences preferences;
    private ConnectivityManager connectivityManager;
    private PowerManager powerManager;
    private PowerManager.WakeLock screenWakeLock;

    private boolean serviceReady = false;
    private boolean wifiHasInternet = false;
    private boolean mobileHasInternet = false;

    private boolean panelOpenedByApp = false;
    private boolean waitingForConnection = false;
    private boolean closingPanel = false;

    private int wifiClickCount = 0;
    private int mobileClickCount = 0;

    private final Runnable monitoringRunnable = this::runMonitoring;

    private enum SwitchType {
        WIFI,
        MOBILE
    }

    private enum SwitchState {
        ON,
        OFF,
        UNKNOWN
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();

        preferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        preferences.registerOnSharedPreferenceChangeListener(this);

        connectivityManager = (ConnectivityManager)
                getSystemService(CONNECTIVITY_SERVICE);

        powerManager = (PowerManager)
                getSystemService(POWER_SERVICE);

        if (powerManager != null) {
            screenWakeLock = powerManager.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                            | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "SmartInternetKeeper:ScreenWake"
            );

            screenWakeLock.setReferenceCounted(false);
        }

        serviceReady = true;

        if (isMonitoringEnabled()) {
            handler.post(monitoringRunnable);
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // لا نعالج أحداثاً غير ضرورية.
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
            releaseScreenWakeLock();

            if (isMonitoringEnabled() && serviceReady) {
                waitingForConnection = false;
                handler.post(monitoringRunnable);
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

    private void runMonitoring() {

        if (!serviceReady || !isMonitoringEnabled()) {
            return;
        }

        inspectNetworks();

        if (wifiHasInternet || mobileHasInternet) {
            waitingForConnection = false;

            if (panelOpenedByApp) {
                closeQuickSettings();
            } else {
                scheduleNextCheck();
            }

            return;
        }

        if (waitingForConnection) {
            return;
        }

        wifiClickCount = 0;
        mobileClickCount = 0;

        wakeScreenAndOpenPanel();
    }

    private void inspectNetworks() {

        wifiHasInternet = false;
        mobileHasInternet = false;

        if (connectivityManager == null) return;

        try {
            for (Network network :
                    connectivityManager.getAllNetworks()) {

                NetworkCapabilities caps =
                        connectivityManager.getNetworkCapabilities(network);

                if (caps == null) continue;

                boolean validated =
                        caps.hasCapability(
                                NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        && caps.hasCapability(
                                NetworkCapabilities.NET_CAPABILITY_VALIDATED);

                if (!validated) continue;

                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    wifiHasInternet = true;
                }

                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                    mobileHasInternet = true;
                }
            }

        } catch (Exception ignored) {
            wifiHasInternet = false;
            mobileHasInternet = false;
        }
    }

    private void wakeScreenAndOpenPanel() {

        if (screenWakeLock == null) {
            scheduleNextCheck();
            return;
        }

        try {
            screenWakeLock.acquire(40000);
            waitingForConnection = true;

            handler.postDelayed(() -> {

                if (!isMonitoringEnabled()) {
                    releaseScreenWakeLock();
                    waitingForConnection = false;
                    scheduleNextCheck();
                    return;
                }

                boolean opened = performGlobalAction(
                        GLOBAL_ACTION_QUICK_SETTINGS
                );

                if (opened) {
                    panelOpenedByApp = true;

                    handler.postDelayed(
                            this::applyNetworkSettings,
                            PANEL_WAIT
                    );

                } else {
                    waitingForConnection = false;
                    releaseScreenWakeLock();
                    scheduleNextCheck();
                }

            }, WAKE_WAIT);

        } catch (Exception ignored) {
            waitingForConnection = false;
            releaseScreenWakeLock();
            scheduleNextCheck();
        }
    }

    // يبدأ بفحص Wi-Fi دون إطفاء بيانات الهاتف.
    private void applyNetworkSettings() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        ensureWifiEnabled();
    }

    // لا ننتقل إلى بيانات الهاتف حتى تصبح حالة Wi-Fi مؤكدة ON.
    private void ensureWifiEnabled() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        SwitchState state = readSwitchState(SwitchType.WIFI);

        if (state == SwitchState.ON) {
            ensureMobileEnabled();
            return;
        }

        if (state == SwitchState.OFF) {
            boolean clicked = clickSwitch(SwitchType.WIFI);

            if (clicked) {
                wifiClickCount++;
            }
        }

        // OFF أو UNKNOWN: نعيد الفحص بعد ثانية.
        // لا توجد مهلة نهائية ولا انتقال إلى بيانات الهاتف.
        handler.postDelayed(
                this::ensureWifiEnabled,
                STATE_POLL_WAIT
        );
    }

    // تفعيل بيانات الهاتف بعد التأكد من تشغيل Wi-Fi.
    private void ensureMobileEnabled() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        SwitchState state = readSwitchState(SwitchType.MOBILE);

        if (state == SwitchState.ON) {
            closeQuickSettings();
            return;
        }

        if (state == SwitchState.OFF) {
            boolean clicked = clickSwitch(SwitchType.MOBILE);

            if (clicked) {
                mobileClickCount++;
            }
        }

        // نتحقق من حالة بيانات الهاتف قبل إغلاق اللوحة.
        handler.postDelayed(
                this::ensureMobileEnabled,
                STATE_POLL_WAIT
        );
    }

    // قراءة حالة المفتاح: ON أو OFF أو UNKNOWN.
    private SwitchState readSwitchState(SwitchType type) {

        AccessibilityNodeInfo root = getRootInActiveWindow();

        if (root == null) {
            return SwitchState.UNKNOWN;
        }

        AccessibilityNodeInfo target =
                findNetworkSwitch(root, type);

        if (target == null || !target.isCheckable()) {
            return SwitchState.UNKNOWN;
        }

        return target.isChecked()
                ? SwitchState.ON
                : SwitchState.OFF;
    }

    // الضغط على المفتاح المطلوب فقط.
    private boolean clickSwitch(SwitchType type) {

        AccessibilityNodeInfo root = getRootInActiveWindow();

        if (root == null) {
            return false;
        }

        AccessibilityNodeInfo target =
                findNetworkSwitch(root, type);

        if (target == null || !target.isCheckable()) {
            return false;
        }

        return clickNodeOrParent(target);
    }

    private AccessibilityNodeInfo findNetworkSwitch(
            AccessibilityNodeInfo node,
            SwitchType type) {

        if (node == null) return null;

        CharSequence className = node.getClassName();

        boolean isSwitch =
                node.isCheckable()
                || (className != null
                && className.toString()
                .toLowerCase(Locale.ROOT)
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
                    || value.contains("wi‑fi")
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

    private boolean clickNodeOrParent(
            AccessibilityNodeInfo node) {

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

        if (closingPanel) return;

        if (!panelOpenedByApp) {
            waitingForConnection = false;
            releaseScreenWakeLock();
            scheduleNextCheck();
            return;
        }

        closingPanel = true;

        boolean dismissed = performGlobalAction(
                GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE
        );

        if (!dismissed) {
            performGlobalAction(GLOBAL_ACTION_BACK);
        }

        handler.postDelayed(() -> {

            panelOpenedByApp = false;
            closingPanel = false;
            waitingForConnection = false;

            releaseScreenWakeLock();

            // الفحص التالي سيكون في موعد المراقبة القادم.
            scheduleNextCheck();

        }, CLOSE_WAIT);
    }

    private void releaseScreenWakeLock() {

        try {
            if (screenWakeLock != null
                    && screenWakeLock.isHeld()) {

                screenWakeLock.release();
            }
        } catch (Exception ignored) {
        }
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

        releaseScreenWakeLock();

        if (preferences != null) {
            preferences.unregisterOnSharedPreferenceChangeListener(this);
        }

        super.onDestroy();
    }
}
