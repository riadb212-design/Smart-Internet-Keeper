
package com.smart.internetkeeper;

import android.accessibilityservice.AccessibilityService;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.view.accessibility.AccessibilityEvent;

import java.util.List;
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

    // مهلة Wi-Fi الحقيقية: أربع ثوانٍ
    private static final long WIFI_TIMEOUT = 4000;

    // إعادة فحص Wi-Fi كل ثانية
    private static final long WIFI_PRESS_INTERVAL = 1000;

    private static final long SWITCH_CHECK_WAIT = 500;
    private static final long SWITCH_RETRY_WAIT = 1500;
    private static final int MAX_CHECKS_AFTER_CLICK = 4;
    private static final int MAX_SWITCH_ATTEMPTS = 30;

    private static final long CLOSE_WAIT = 700;

    private final Handler handler =
            new Handler(Looper.getMainLooper());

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

    // وقت بداية محاولة تشغيل Wi-Fi
    private long wifiStartTime = 0;

    private final Runnable monitoringRunnable =
            this::runMonitoring;

    private enum SwitchType {
        WIFI,
        MOBILE
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();

        preferences = getSharedPreferences(
                PREFS_NAME, MODE_PRIVATE);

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
    }

    @Override
    public void onInterrupt() {
        handler.removeCallbacksAndMessages(null);

        waitingForConnection = false;
        closingPanel = false;

        releaseScreenWakeLock();
    }

    @Override
    public void onSharedPreferenceChanged(
            SharedPreferences sharedPreferences, String key) {

        if (KEY_MONITOR.equals(key) || KEY_INTERVAL.equals(key)) {

            handler.removeCallbacksAndMessages(null);

            releaseScreenWakeLock();

            waitingForConnection = false;
            closingPanel = false;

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
        int value = preferences.getInt(
                KEY_INTERVAL, DEFAULT_INTERVAL);

        return Math.max(MIN_INTERVAL,
                Math.min(MAX_INTERVAL, value));
    }

    // =========================================
    // مراقبة الإنترنت
    // =========================================

    private void runMonitoring() {

        if (!serviceReady || !isMonitoringEnabled()) return;

        if (waitingForConnection || closingPanel) return;

        inspectNetworks();

        if (wifiHasInternet || mobileHasInternet) {
            scheduleNextCheck();
            return;
        }

        wakeScreenAndOpenPanel();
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

    // =========================================
    // إيقاظ الشاشة وفتح لوحة الاتصال
    // =========================================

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

                    waitingForConnection = false;

                    releaseScreenWakeLock();

                    scheduleNextCheck();
                    return;
                }

                boolean opened = performGlobalAction(
                        GLOBAL_ACTION_QUICK_SETTINGS);

                if (opened) {

                    panelOpenedByApp = true;

                    handler.postDelayed(
                            this::activateWifiFirst,
                            PANEL_WAIT);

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

    // =========================================
    // المرحلة الأولى: تشغيل Wi-Fi
    // =========================================

    private void activateWifiFirst() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        // تسجيل وقت البداية الحقيقي
        wifiStartTime = SystemClock.elapsedRealtime();

        checkWifiDuringFourSeconds();
    }

    // =========================================
    // مراقبة Wi-Fi خلال أربع ثوانٍ
    // =========================================

    private void checkWifiDuringFourSeconds() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        // قراءة حالة المفتاح في كل مرة
        Boolean wifiState = getSwitchState(SwitchType.WIFI);

        // إذا أصبح أزرق نتوقف فوراً وننتقل للهاتف
        if (Boolean.TRUE.equals(wifiState)) {
            activateMobileSecond();
            return;
        }

        // حساب الوقت المنقضي فعلياً
        long elapsed =
                SystemClock.elapsedRealtime() - wifiStartTime;

        // انتهت الأربع ثواني دون نجاح
        if (elapsed >= WIFI_TIMEOUT) {
            closeQuickSettings();
            return;
        }

        // إذا كان أبيض نضغط عليه
        if (Boolean.FALSE.equals(wifiState)) {
            clickNetworkSwitch(SwitchType.WIFI);
        }

        // إعادة الفحص كل ثانية مع احترام المهلة
        long remaining = WIFI_TIMEOUT - elapsed;

        long delay = Math.min(
                WIFI_PRESS_INTERVAL,
                remaining
        );

        handler.postDelayed(
                this::checkWifiDuringFourSeconds,
                delay
        );
    }

    // =========================================
    // المرحلة الثانية: تشغيل بيانات الهاتف
    // بعد التأكد من نجاح Wi-Fi فقط
    // =========================================

    private void activateMobileSecond() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        ensureSwitchEnabled(
                SwitchType.MOBILE,
                this::closeQuickSettings,
                false,
                0,
                0
        );
    }

    // =========================================
    // التأكد من تشغيل بيانات الهاتف
    // =========================================

    private void ensureSwitchEnabled(
            SwitchType type,
            Runnable onComplete,
            boolean clickSent,
            int checksAfterClick,
            int attempts) {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        if (attempts >= MAX_SWITCH_ATTEMPTS) {
            closeQuickSettings();
            return;
        }

        Boolean state = getSwitchState(type);

        if (Boolean.TRUE.equals(state)) {
            onComplete.run();
            return;
        }

        if (state == null) {

            handler.postDelayed(
                    () -> ensureSwitchEnabled(
                            type,
                            onComplete,
                            clickSent,
                            checksAfterClick,
                            attempts + 1),
                    SWITCH_CHECK_WAIT);

            return;
        }

        if (!clickSent) {

            boolean clicked = clickNetworkSwitch(type);

            handler.postDelayed(
                    () -> ensureSwitchEnabled(
                            type,
                            onComplete,
                            clicked,
                            0,
                            attempts + 1),
                    SWITCH_CHECK_WAIT);

            return;
        }

        if (checksAfterClick < MAX_CHECKS_AFTER_CLICK) {

            handler.postDelayed(
                    () -> ensureSwitchEnabled(
                            type,
                            onComplete,
                            true,
                            checksAfterClick + 1,
                            attempts + 1),
                    SWITCH_CHECK_WAIT);

            return;
        }

        handler.postDelayed(
                () -> ensureSwitchEnabled(
                        type,
                        onComplete,
                        false,
                        0,
                        attempts + 1),
                SWITCH_RETRY_WAIT);
    }

    // =========================================
    // قراءة حالة المفتاح
    // =========================================

    private Boolean getSwitchState(SwitchType type) {

        AccessibilityNodeInfo target =
                findNetworkSwitch(type);

        if (target == null || !target.isCheckable()) {
            return null;
        }

        return target.isChecked();
    }

    // =========================================
    // البحث في جميع نوافذ Accessibility
    // =========================================

    private AccessibilityNodeInfo findNetworkSwitch(
            SwitchType type) {

        AccessibilityNodeInfo root =
                getRootInActiveWindow();

        AccessibilityNodeInfo result =
                findNetworkSwitchInTree(root, type);

        if (result != null) return result;

        try {

            List<AccessibilityWindowInfo> windows = getWindows();

            if (windows != null) {

                for (AccessibilityWindowInfo window : windows) {

                    if (window == null) continue;

                    AccessibilityNodeInfo windowRoot =
                            window.getRoot();

                    result = findNetworkSwitchInTree(
                            windowRoot, type);

                    if (result != null) return result;
                }
            }

        } catch (Exception ignored) {
        }

        return null;
    }

    private AccessibilityNodeInfo findNetworkSwitchInTree(
            AccessibilityNodeInfo node,
            SwitchType type) {

        if (node == null) return null;

        if (node.isCheckable() && isSwitchClass(node)) {

            if (type == SwitchType.WIFI
                    && isWifiDescription(node)) {
                return node;
            }

            if (type == SwitchType.MOBILE
                    && matchesMobileDescription(node)) {
                return node;
            }
        }

        for (int i = 0; i < node.getChildCount(); i++) {

            AccessibilityNodeInfo child = node.getChild(i);

            AccessibilityNodeInfo result =
                    findNetworkSwitchInTree(child, type);

            if (result != null) return result;
        }

        return null;
    }

    // =========================================
    // التأكد من نوع المفتاح
    // =========================================

    private boolean isSwitchClass(AccessibilityNodeInfo node) {

        if (node == null || node.getClassName() == null) {
            return false;
        }

        String name = node.getClassName()
                .toString()
                .toLowerCase(Locale.ROOT);

        return name.contains("switch")
                || name.contains("toggle");
    }

    // =========================================
    // التعرف على Wi-Fi
    // =========================================

    private boolean isWifiDescription(
            AccessibilityNodeInfo node) {

        if (node == null) return false;

        String description = normalize(
                node.getContentDescription());

        return description.contains("wi-fi")
                || description.contains("wifi")
                || description.contains("واي فاي")
                || description.contains("واي-فاي")
                || description.contains("الواي فاي");
    }

    // =========================================
    // التعرف على بيانات الهاتف
    // =========================================

    private boolean matchesMobileDescription(
            AccessibilityNodeInfo node) {

        if (node == null) return false;

        String value =
                normalize(node.getContentDescription())
                + " "
                + normalize(node.getText());

        return value.contains("mobile data")
                || value.contains("cellular data")
                || value.contains("données mobiles")
                || value.contains("donnees mobiles")
                || value.contains("بيانات الهاتف")
                || value.contains("بيانات الجوال")
                || value.contains("بيانات المحمول");
    }

    private String normalize(CharSequence source) {

        if (source == null) return "";

        return source.toString()
                .toLowerCase(Locale.ROOT)
                .replace("\u200e", "")
                .replace("\u200f", "")
                .replace("\u202a", "")
                .replace("\u202b", "")
                .replace("\u202c", "")
                .trim();
    }

    // =========================================
    // الضغط على المفتاح
    // =========================================

    private boolean clickNetworkSwitch(SwitchType type) {

        AccessibilityNodeInfo target =
                findNetworkSwitch(type);

        if (target == null || !target.isCheckable()) {
            return false;
        }

        // لا نضغط إذا كان المفتاح مفعلاً
        if (target.isChecked()) {
            return true;
        }

        if (target.isClickable()) {

            return target.performAction(
                    AccessibilityNodeInfo.ACTION_CLICK);
        }

        return clickNodeOrParent(target);
    }

    private boolean clickNodeOrParent(
            AccessibilityNodeInfo node) {

        AccessibilityNodeInfo current = node;

        for (int i = 0; i < 5 && current != null; i++) {

            if (current.isClickable()) {

                return current.performAction(
                        AccessibilityNodeInfo.ACTION_CLICK);
            }

            current = current.getParent();
        }

        return false;
    }

    // =========================================
    // إغلاق لوحة الاتصال
    // =========================================

    private void closeQuickSettings() {

        if (closingPanel) return;

        closingPanel = true;

        if (!panelOpenedByApp) {

            finishClosingPanel();
            return;
        }

        boolean dismissed = performGlobalAction(
                GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE);

        if (!dismissed) {
            performGlobalAction(GLOBAL_ACTION_BACK);
        }

        handler.postDelayed(() -> {

            if (panelOpenedByApp) {

                performGlobalAction(
                        GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE);
            }

            finishClosingPanel();

        }, CLOSE_WAIT);
    }

    // =========================================
    // فحص الإنترنت بعد إغلاق اللوحة
    // =========================================

    private void finishClosingPanel() {

        panelOpenedByApp = false;

        waitingForConnection = false;
        closingPanel = false;

        releaseScreenWakeLock();

        inspectNetworks();

        scheduleNextCheck();
    }

    // =========================================
    // تحرير WakeLock
    // =========================================

    private void releaseScreenWakeLock() {

        try {

            if (screenWakeLock != null
                    && screenWakeLock.isHeld()) {

                screenWakeLock.release();
            }

        } catch (Exception ignored) {
        }
    }

    // =========================================
    // جدولة الفحص القادم
    // =========================================

    private void scheduleNextCheck() {

        handler.removeCallbacks(monitoringRunnable);

        if (serviceReady && isMonitoringEnabled()) {

            handler.postDelayed(
                    monitoringRunnable,
                    getIntervalMinutes() * 60L * 1000L);
        }
    }

    // =========================================
    // إنهاء الخدمة
    // =========================================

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
