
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
    private static final long PANEL_WAIT = 700;
    private static final long CLICK_WAIT = 700;

    // اختبار Wi-Fi كل نصف ثانية لمدة 7 ثوانٍ.
    private static final long WIFI_POLL_WAIT = 500;
    private static final int WIFI_MAX_ATTEMPTS = 14;

    // اختبار بيانات الهاتف كل ثانية لمدة 7 ثوانٍ.
    private static final long MOBILE_POLL_WAIT = 1000;
    private static final int MOBILE_MAX_ATTEMPTS = 7;

    // إعادة التحقق من حالة المفتاح بعد الضغط.
    private static final long SWITCH_VERIFY_WAIT = 350;
    private static final int SWITCH_MAX_ATTEMPTS = 3;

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

    private final Runnable monitoringRunnable =
            this::runMonitoring;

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
        // لا نعالج أحداثاً غير ضرورية.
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
            SharedPreferences sharedPreferences,
            String key) {

        if (KEY_MONITOR.equals(key)
                || KEY_INTERVAL.equals(key)) {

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

        return Math.max(
                MIN_INTERVAL,
                Math.min(MAX_INTERVAL, value)
        );
    }

    // =========================================
    // مراقبة الإنترنت
    // =========================================

    private void runMonitoring() {

        if (!serviceReady || !isMonitoringEnabled()) {
            return;
        }

        if (waitingForConnection || closingPanel) {
            return;
        }

        inspectNetworks();

        // إذا كان الإنترنت يعمل بالفعل فلا نفتح اللوحة.
        if (wifiHasInternet || mobileHasInternet) {

            if (panelOpenedByApp) {
                closeQuickSettings();
            } else {
                scheduleNextCheck();
            }

            return;
        }

        wakeScreenAndOpenPanel();
    }

    private void inspectNetworks() {

        wifiHasInternet = false;
        mobileHasInternet = false;

        if (connectivityManager == null) {
            return;
        }

        try {

            for (Network network :
                    connectivityManager.getAllNetworks()) {

                NetworkCapabilities caps =
                        connectivityManager.getNetworkCapabilities(network);

                if (caps == null) {
                    continue;
                }

                boolean validated =
                        caps.hasCapability(
                                NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        && caps.hasCapability(
                                NetworkCapabilities.NET_CAPABILITY_VALIDATED);

                if (!validated) {
                    continue;
                }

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
    // إيقاظ الشاشة وفتح Quick Settings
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

    // =========================================
    // المرحلة الأولى: تشغيل Wi-Fi
    // =========================================

    private void applyNetworkSettings() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        // تشغيل Wi-Fi مباشرة بعد انتظار اللوحة.
        ensureSwitchState(
                SwitchType.WIFI,
                true,
                SWITCH_MAX_ATTEMPTS,
                () -> {

                    if (!isMonitoringEnabled()) {
                        closeQuickSettings();
                        return;
                    }

                    // بداية اختبار Wi-Fi بعد نصف ثانية.
                    handler.postDelayed(
                            () -> verifyWifiConnection(0),
                            WIFI_POLL_WAIT
                    );
                }
        );
    }

    // =========================================
    // اختبار Wi-Fi كل نصف ثانية
    // =========================================

    private void verifyWifiConnection(int attempt) {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        inspectNetworks();

        if (wifiHasInternet) {

            // نجح Wi-Fi: نبقيه مفعلاً ونطفئ بيانات الهاتف.
            ensureSwitchState(
                    SwitchType.MOBILE,
                    false,
                    SWITCH_MAX_ATTEMPTS,
                    this::closeQuickSettings
            );

            return;
        }

        if (attempt + 1 < WIFI_MAX_ATTEMPTS) {

            handler.postDelayed(
                    () -> verifyWifiConnection(attempt + 1),
                    WIFI_POLL_WAIT
            );

            return;
        }

        // فشل Wi-Fi بعد 7 ثوانٍ.
        switchToMobileData();
    }

    // =========================================
    // الانتقال إلى بيانات الهاتف
    // =========================================

    private void switchToMobileData() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        // إطفاء Wi-Fi أولاً.
        ensureSwitchState(
                SwitchType.WIFI,
                false,
                SWITCH_MAX_ATTEMPTS,
                () -> {

                    if (!isMonitoringEnabled()) {
                        closeQuickSettings();
                        return;
                    }

                    // بعد إطفاء Wi-Fi نشغل بيانات الهاتف.
                    ensureSwitchState(
                            SwitchType.MOBILE,
                            true,
                            SWITCH_MAX_ATTEMPTS,
                            () -> {

                                if (!isMonitoringEnabled()) {
                                    closeQuickSettings();
                                    return;
                                }

                                // بداية اختبار بيانات الهاتف بعد ثانية.
                                handler.postDelayed(
                                        () -> verifyMobileConnection(0),
                                        MOBILE_POLL_WAIT
                                );
                            }
                    );
                }
        );
    }

    // =========================================
    // اختبار بيانات الهاتف كل ثانية
    // =========================================

    private void verifyMobileConnection(int attempt) {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        inspectNetworks();

        if (mobileHasInternet) {

            // نجحت بيانات الهاتف: نضمن إطفاء Wi-Fi.
            ensureSwitchState(
                    SwitchType.WIFI,
                    false,
                    SWITCH_MAX_ATTEMPTS,
                    this::closeQuickSettings
            );

            return;
        }

        if (attempt + 1 < MOBILE_MAX_ATTEMPTS) {

            handler.postDelayed(
                    () -> verifyMobileConnection(attempt + 1),
                    MOBILE_POLL_WAIT
            );

            return;
        }

        // فشل الاتصال ببيانات الهاتف أيضاً.
        closeQuickSettings();
    }

    // =========================================
    // التحكم بمفاتيح Wi-Fi وبيانات الهاتف
    // =========================================

    private enum SwitchType {
        WIFI,
        MOBILE
    }

    /*
     * لا نكتفي بإرسال أمر الضغط.
     * نعيد قراءة حالة المفتاح بعد الضغط،
     * ونعيد المحاولة إذا لم تتغير حالته.
     */

    private void ensureSwitchState(
            SwitchType type,
            boolean desiredState,
            int attemptsRemaining,
            Runnable onComplete) {

        if (!isMonitoringEnabled()) {
            onComplete.run();
            return;
        }

        Boolean currentState = getSwitchState(type);

        if (currentState != null
                && currentState == desiredState) {

            onComplete.run();
            return;
        }

        if (attemptsRemaining <= 0) {

            onComplete.run();
            return;
        }

        boolean clicked = clickNetworkSwitch(type);

        handler.postDelayed(() -> {

            Boolean newState = getSwitchState(type);

            if (newState != null
                    && newState == desiredState) {

                onComplete.run();

            } else {

                ensureSwitchState(
                        type,
                        desiredState,
                        attemptsRemaining - 1,
                        onComplete
                );
            }

        }, SWITCH_VERIFY_WAIT);
    }

    private Boolean getSwitchState(SwitchType type) {

        AccessibilityNodeInfo root =
                getRootInActiveWindow();

        if (root == null) {
            return null;
        }

        AccessibilityNodeInfo target =
                findNetworkSwitch(root, type);

        if (target == null || !target.isCheckable()) {
            return null;
        }

        return target.isChecked();
    }

    private boolean clickNetworkSwitch(SwitchType type) {

        AccessibilityNodeInfo root =
                getRootInActiveWindow();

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

        if (node == null) {
            return null;
        }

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

            if (result != null) {
                return result;
            }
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
                .toLowerCase(Locale.ROOT)
                .replace('–', '-')
                .replace('—', '-');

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

    // =========================================
    // إغلاق لوحة الاتصال
    // =========================================

    private void closeQuickSettings() {

        if (closingPanel) {
            return;
        }

        closingPanel = true;

        if (!panelOpenedByApp) {

            finishClosingPanel();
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

            finishClosingPanel();

        }, CLOSE_WAIT);
    }

    private void finishClosingPanel() {

        panelOpenedByApp = false;
        waitingForConnection = false;
        closingPanel = false;

        releaseScreenWakeLock();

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
                    getIntervalMinutes() * 60L * 1000L
            );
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
