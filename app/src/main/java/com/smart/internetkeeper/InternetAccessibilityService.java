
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
    private static final long CLICK_WAIT = 400;

    private static final long WIFI_TEST_WAIT = 5000;
    private static final long MOBILE_TEST_WAIT = 3000;
    private static final long CONNECTION_POLL_WAIT = 500;

    private static final long SWITCH_RETRY_WAIT = 500;
    private static final int SWITCH_MAX_ATTEMPTS = 6;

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

    private int wifiAttempts = 0;
    private int mobileAttempts = 0;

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

            wifiAttempts = 0;
            mobileAttempts = 0;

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

    // تشغيل Wi-Fi أولاً ثم بيانات الهاتف.
    // يبقى الاتصالان مفعّلين أثناء اختبار Wi-Fi.
    private void applyNetworkSettings() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        setSwitchState(SwitchType.WIFI, true);

        handler.postDelayed(() -> {

            if (!isMonitoringEnabled()) {
                closeQuickSettings();
                return;
            }

            setSwitchState(SwitchType.MOBILE, true);

            wifiAttempts = 0;

            handler.postDelayed(
                    this::verifyWifiConnection,
                    CONNECTION_POLL_WAIT
            );

        }, CLICK_WAIT);
    }

    // فحص Wi-Fi كل نصف ثانية لمدة أقصاها 5 ثوانٍ.
    private void verifyWifiConnection() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        inspectNetworks();

        if (wifiHasInternet) {

            // نجح Wi-Fi: نوقف بيانات الهاتف فقط.
            setSwitchState(SwitchType.MOBILE, false);

            handler.postDelayed(
                    this::closeQuickSettings,
                    CLOSE_WAIT
            );

            return;
        }

        wifiAttempts++;

        if (wifiAttempts < 10) {

            handler.postDelayed(
                    this::verifyWifiConnection,
                    CONNECTION_POLL_WAIT
            );

            return;
        }

        // فشل Wi-Fi: نتركه مفعّلاً ونحتفظ ببيانات الهاتف.
        startMobileFallback();
    }

    private void startMobileFallback() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        mobileAttempts = 0;

        handler.postDelayed(
                this::verifyMobileConnection,
                CONNECTION_POLL_WAIT
        );
    }

    // التحقق من بيانات الهاتف لمدة أقصاها 3 ثوانٍ.
    private void verifyMobileConnection() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        inspectNetworks();

        if (mobileHasInternet) {

            closeQuickSettings();
            return;
        }

        mobileAttempts++;

        if (mobileAttempts < 6) {

            handler.postDelayed(
                    this::verifyMobileConnection,
                    CONNECTION_POLL_WAIT
            );

        } else {

            // فشل الاتصالان: نترك المفتاحين مفعّلين.
            closeQuickSettings();
        }
    }

    private enum SwitchType {
        WIFI,
        MOBILE
    }

    // البحث عن المفتاح ومحاولة ضبط حالته والتحقق منها.
    private void setSwitchState(
            SwitchType type,
            boolean desiredState) {

        trySetSwitchState(type, desiredState, 0);
    }

    private void trySetSwitchState(
            SwitchType type,
            boolean desiredState,
            int attempt) {

        if (!isMonitoringEnabled() || !panelOpenedByApp) {
            return;
        }

        AccessibilityNodeInfo root =
                getRootInActiveWindow();

        if (root == null) {
            retrySwitchState(type, desiredState, attempt);
            return;
        }

        AccessibilityNodeInfo target =
                findNetworkSwitch(root, type);

        if (target == null || !target.isCheckable()) {
            retrySwitchState(type, desiredState, attempt);
            return;
        }

        // إذا كانت الحالة صحيحة فلا نضغط مرة أخرى.
        if (target.isChecked() == desiredState) {
            return;
        }

        // محاولة الضغط على المفتاح أو أحد آبائه.
        clickNodeOrParent(target);

        // إعادة البحث والتحقق بعد انتظار تحديث واجهة النظام.
        retrySwitchState(type, desiredState, attempt);
    }

    private void retrySwitchState(
            SwitchType type,
            boolean desiredState,
            int attempt) {

        if (attempt >= SWITCH_MAX_ATTEMPTS) {
            return;
        }

        handler.postDelayed(
                () -> trySetSwitchState(
                        type,
                        desiredState,
                        attempt + 1
                ),
                SWITCH_RETRY_WAIT
        );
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

    // توحيد النصوص للتعرف على Wi-Fi مهما اختلف شكل الشرطة.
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

        String normalized = value.replaceAll(
                "[^\\p{L}\\p{N}]",
                ""
        );

        if (type == SwitchType.WIFI) {

            return normalized.contains("wifi")
                    || normalized.contains("وايفاي")
                    || normalized.contains("wlan")
                    || value.contains("شبكة لاسلكية");
        }

        return normalized.contains("mobiledata")
                || normalized.contains("cellulardata")
                || normalized.contains("donneesmobiles")
                || normalized.contains("بياناتالهاتف")
                || normalized.contains("بياناتالجوال")
                || normalized.contains("بياناتالمحمول");
    }

    // إذا فشل الضغط على المفتاح نجرب العنصر الأب.
    private boolean clickNodeOrParent(
            AccessibilityNodeInfo node) {

        AccessibilityNodeInfo current = node;

        for (int i = 0; i < 5 && current != null; i++) {

            if (current.isClickable()) {

                boolean clicked = current.performAction(
                        AccessibilityNodeInfo.ACTION_CLICK
                );

                if (clicked) {
                    return true;
                }
            }

            current = current.getParent();
        }

        return false;
    }

    private void closeQuickSettings() {

        if (!panelOpenedByApp) {

            waitingForConnection = false;
            releaseScreenWakeLock();
            scheduleNextCheck();
            return;
        }

        boolean dismissed = performGlobalAction(
                GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE
        );

        if (!dismissed) {
            performGlobalAction(GLOBAL_ACTION_BACK);
        }

        handler.postDelayed(() -> {

            if (panelOpenedByApp) {
                performGlobalAction(
                        GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE
                );
            }

            panelOpenedByApp = false;
            waitingForConnection = false;

            releaseScreenWakeLock();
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
