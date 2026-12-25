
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
    private static final long CLICK_WAIT = 700;

    // فحص الاتصال كل ثانية، لمدة أقصاها 10 ثوانٍ.
    private static final long CONNECTION_POLL_WAIT = 1000;
    private static final int MAX_CONNECTION_ATTEMPTS = 10;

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

        // إذا كان الإنترنت يعمل بالفعل فلا نفتح لوحة الاتصال.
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

    // المرحلة الأولى:
    // إيقاف بيانات الهاتف ثم تشغيل Wi-Fi وحده.
    private void applyNetworkSettings() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        // منع تشغيل الاتصالين معاً أثناء الاختبار.
        setSwitchState(SwitchType.MOBILE, false);

        handler.postDelayed(() -> {

            if (!isMonitoringEnabled()) {
                closeQuickSettings();
                return;
            }

            setSwitchState(SwitchType.WIFI, true);

            // نبدأ التحقق من الإنترنت عبر Wi-Fi.
            handler.postDelayed(
                    () -> verifyWifiConnection(0),
                    CONNECTION_POLL_WAIT
            );

        }, CLICK_WAIT);
    }

    // فحص Wi-Fi كل ثانية.
    private void verifyWifiConnection(int attempt) {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        inspectNetworks();

        if (wifiHasInternet) {

            // نجح Wi-Fi: نبقيه مفعلاً ونوقف بيانات الهاتف.
            setSwitchState(SwitchType.MOBILE, false);

            handler.postDelayed(
                    this::closeQuickSettings,
                    CLICK_WAIT
            );

            return;
        }

        if (attempt < MAX_CONNECTION_ATTEMPTS - 1) {

            handler.postDelayed(
                    () -> verifyWifiConnection(attempt + 1),
                    CONNECTION_POLL_WAIT
            );

            return;
        }

        // فشل Wi-Fi بعد انتهاء مدة الاختبار.
        switchToMobileData();
    }

    // الانتقال إلى بيانات الهاتف بعد فشل Wi-Fi.
    private void switchToMobileData() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        // نوقف Wi-Fi أولاً.
        setSwitchState(SwitchType.WIFI, false);

        handler.postDelayed(() -> {

            if (!isMonitoringEnabled()) {
                closeQuickSettings();
                return;
            }

            // بعد إيقاف Wi-Fi نشغل بيانات الهاتف.
            setSwitchState(SwitchType.MOBILE, true);

            handler.postDelayed(
                    () -> verifyMobileConnection(0),
                    CONNECTION_POLL_WAIT
            );

        }, CLICK_WAIT);
    }

    // فحص بيانات الهاتف كل ثانية.
    private void verifyMobileConnection(int attempt) {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        inspectNetworks();

        if (mobileHasInternet) {

            // نجحت بيانات الهاتف، ونضمن بقاء Wi-Fi مغلقاً.
            setSwitchState(SwitchType.WIFI, false);

            handler.postDelayed(
                    this::closeQuickSettings,
                    CLICK_WAIT
            );

            return;
        }

        if (attempt < MAX_CONNECTION_ATTEMPTS - 1) {

            handler.postDelayed(
                    () -> verifyMobileConnection(attempt + 1),
                    CONNECTION_POLL_WAIT
            );

            return;
        }

        // لم ينجح أي اتصال: ننهي المحاولة.
        // ستتم إعادة المحاولة في موعد الفحص القادم.
        closeQuickSettings();
    }

    private enum SwitchType {
        WIFI,
        MOBILE
    }

    private void setSwitchState(
            SwitchType type,
            boolean desiredState) {

        AccessibilityNodeInfo root =
                getRootInActiveWindow();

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
