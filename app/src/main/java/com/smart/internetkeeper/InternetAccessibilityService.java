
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

        if (wifiHasInternet || mobileHasInternet) {
            scheduleNextCheck();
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
                        GLOBAL_ACTION_QUICK_SETTINGS
                );

                if (opened) {

                    panelOpenedByApp = true;

                    handler.postDelayed(
                            this::activateWifiFirst,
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
    // المرحلة الأولى: Wi-Fi
    // =========================================

    private void activateWifiFirst() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        ensureSwitchEnabled(
                SwitchType.WIFI,
                this::activateMobileSecond,
                false,
                0,
                0
        );
    }

    // =========================================
    // المرحلة الثانية: بيانات الهاتف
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
    // التأكد من تشغيل المفتاح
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

        // المفتاح مفعّل بالفعل: لا نضغط عليه.
        if (Boolean.TRUE.equals(state)) {
            onComplete.run();
            return;
        }

        // لم يتم العثور على المفتاح.
        if (state == null) {

            handler.postDelayed(
                    () -> ensureSwitchEnabled(
                            type,
                            onComplete,
                            clickSent,
                            checksAfterClick,
                            attempts + 1
                    ),
                    SWITCH_CHECK_WAIT
            );

            return;
        }

        // المفتاح مغلق: نضغط عليه.
        if (!clickSent) {

            clickNetworkSwitch(type);

            handler.postDelayed(
                    () -> ensureSwitchEnabled(
                            type,
                            onComplete,
                            true,
                            0,
                            attempts + 1
                    ),
                    SWITCH_CHECK_WAIT
            );

            return;
        }

        // التحقق من تغير الحالة بعد الضغط.
        if (checksAfterClick < MAX_CHECKS_AFTER_CLICK) {

            handler.postDelayed(
                    () -> ensureSwitchEnabled(
                            type,
                            onComplete,
                            true,
                            checksAfterClick + 1,
                            attempts + 1
                    ),
                    SWITCH_CHECK_WAIT
            );

            return;
        }

        // إذا لم يتغير المفتاح نعيد المحاولة.
        handler.postDelayed(
                () -> ensureSwitchEnabled(
                        type,
                        onComplete,
                        false,
                        0,
                        attempts + 1
                ),
                SWITCH_RETRY_WAIT
        );
    }

    // =========================================
    // قراءة حالة المفتاح
    // =========================================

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

    // =========================================
    // الضغط على المفتاح
    // =========================================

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

        if (target.isChecked()) {
            return true;
        }

        // الضغط مباشرة على مفتاح Wi-Fi أو بيانات الهاتف.
        if (target.isClickable()) {

            return target.performAction(
                    AccessibilityNodeInfo.ACTION_CLICK
            );
        }

        return clickNodeOrParent(target);
    }

    // =========================================
    // التعرف على عنصر Switch
    // =========================================

    private boolean isSwitchClass(
            AccessibilityNodeInfo node) {

        if (node == null || node.getClassName() == null) {
            return false;
        }

        String className = node.getClassName()
                .toString()
                .toLowerCase(Locale.ROOT);

        return className.contains("switch")
                || className.contains("toggle");
    }

    // =========================================
    // البحث عن المفتاح
    // =========================================

    private AccessibilityNodeInfo findNetworkSwitch(
            AccessibilityNodeInfo node,
            SwitchType type) {

        if (node == null) {
            return null;
        }

        // Wi-Fi: نبحث عن Switch نفسه ووصفه يحتوي Wi-Fi.
        if (type == SwitchType.WIFI) {

            if (node.isCheckable()
                    && isSwitchClass(node)
                    && isWifiDescription(node)) {

                return node;
            }

        } else {

            boolean possibleSwitch =
                    node.isCheckable() || isSwitchClass(node);

            if (possibleSwitch
                    && matchesNetworkLabel(node, SwitchType.MOBILE)) {

                return node;
            }
        }

        for (int i = 0; i < node.getChildCount(); i++) {

            AccessibilityNodeInfo child = node.getChild(i);

            AccessibilityNodeInfo result =
                    findNetworkSwitch(child, type);

            if (result != null) {
                return result;
            }
        }

        return null;
    }

    // =========================================
    // تحديد مفتاح Wi-Fi من الوصف
    // =========================================

    private boolean isWifiDescription(
            AccessibilityNodeInfo node) {

        if (node == null) {
            return false;
        }

        String description =
                node.getContentDescription() == null
                        ? ""
                        : node.getContentDescription()
                        .toString()
                        .toLowerCase(Locale.ROOT)
                        .replace("\u200e", "")
                        .replace("\u200f", "")
                        .replace("\u202a", "")
                        .replace("\u202b", "")
                        .replace("\u202c", "")
                        .trim();

        return description.contains("wi-fi")
                || description.contains("wifi")
                || description.contains("واي فاي")
                || description.contains("واي-فاي")
                || description.contains("الواي فاي");
    }

    // =========================================
    // مطابقة اسم المفتاح
    // =========================================

    private boolean matchesNetworkLabel(
            AccessibilityNodeInfo node,
            SwitchType type) {

        if (node == null) {
            return false;
        }

        if (containsNetworkLabel(getNodeText(node), type)) {
            return true;
        }

        for (int i = 0; i < node.getChildCount(); i++) {

            AccessibilityNodeInfo child = node.getChild(i);

            if (containsNetworkLabel(getNodeText(child), type)) {
                return true;
            }
        }

        AccessibilityNodeInfo parent = node.getParent();

        if (parent != null) {

            if (containsNetworkLabel(getNodeText(parent), type)) {
                return true;
            }

            int childCount = parent.getChildCount();

            if (childCount > 0 && childCount <= 3) {

                for (int i = 0; i < childCount; i++) {

                    AccessibilityNodeInfo sibling =
                            parent.getChild(i);

                    if (sibling == null || sibling.equals(node)) {
                        continue;
                    }

                    if (containsNetworkLabel(
                            getNodeText(sibling), type)) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    // =========================================
    // جمع النص والوصف
    // =========================================

    private String getNodeText(
            AccessibilityNodeInfo node) {

        if (node == null) {
            return "";
        }

        String text = node.getText() == null
                ? ""
                : node.getText().toString();

        String description =
                node.getContentDescription() == null
                        ? ""
                        : node.getContentDescription().toString();

        return text + " " + description;
    }

    // =========================================
    // أسماء المفاتيح بلغات مختلفة
    // =========================================

    private boolean containsNetworkLabel(
            String source,
            SwitchType type) {

        if (source == null || source.isEmpty()) {
            return false;
        }

        String value = source
                .toLowerCase(Locale.ROOT)
                .replace('–', '-')
                .replace('—', '-')
                .replace("\u200e", "")
                .replace("\u200f", "")
                .replace("\u202a", "")
                .replace("\u202b", "")
                .replace("\u202c", "")
                .trim();

        if (type == SwitchType.WIFI) {

            return value.contains("wi-fi")
                    || value.contains("wifi")
                    || value.contains("واي فاي")
                    || value.contains("واي-فاي")
                    || value.contains("الواي فاي");
        }

        return value.contains("mobile data")
                || value.contains("cellular data")
                || value.contains("données mobiles")
                || value.contains("donnees mobiles")
                || value.contains("بيانات الهاتف")
                || value.contains("بيانات الجوال")
                || value.contains("بيانات المحمول");
    }

    // =========================================
    // الضغط على العنصر الأب عند الضرورة
    // =========================================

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

    // =========================================
    // بعد إغلاق اللوحة: فحص الإنترنت
    // =========================================

    private void finishClosingPanel() {

        panelOpenedByApp = false;
        waitingForConnection = false;
        closingPanel = false;

        releaseScreenWakeLock();

        inspectNetworks();

        if (wifiHasInternet || mobileHasInternet) {
            scheduleNextCheck();
        } else {
            scheduleNextCheck();
        }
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
