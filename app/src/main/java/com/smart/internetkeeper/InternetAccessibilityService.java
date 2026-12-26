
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
    private static final long CLICK_WAIT = 600;

    // التحقق من مفتاح Wi-Fi كل ثانية لمدة أربع ثوانٍ.
    private static final long WIFI_CHECK_INTERVAL = 1000;
    private static final long WIFI_TIMEOUT = 4000;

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

    private long wifiStartTime = 0;

    private final Runnable monitoringRunnable = this::runMonitoring;
    private final Runnable wifiCheckRunnable = this::checkWifiActivation;

    private enum SwitchType {
        WIFI,
        MOBILE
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
        handler.removeCallbacks(wifiCheckRunnable);
    }

    @Override
    public void onSharedPreferenceChanged(
            SharedPreferences sharedPreferences, String key) {

        if (KEY_MONITOR.equals(key) || KEY_INTERVAL.equals(key)) {

            handler.removeCallbacksAndMessages(null);
            releaseScreenWakeLock();

            if (isMonitoringEnabled() && serviceReady) {
                waitingForConnection = false;

                if (panelOpenedByApp) {
                    closeQuickSettings();
                } else {
                    handler.post(monitoringRunnable);
                }
            } else {
                waitingForConnection = false;

                if (panelOpenedByApp) {
                    closeQuickSettings();
                }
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

        // إذا كان الإنترنت موجوداً فلا نفتح لوحة الاتصال.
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

        // لا يوجد إنترنت: نبدأ محاولة تشغيل Wi-Fi.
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

    // المرحلة الأولى: فحص Wi-Fi وتشغيله عند الحاجة.
    private void applyNetworkSettings() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        // إذا كان Wi-Fi مفعلاً بالفعل ننتقل مباشرة لبيانات الهاتف.
        if (isSwitchEnabled(SwitchType.WIFI)) {
            activateMobileData();
            return;
        }

        // بدء مهلة الأربع ثواني.
        wifiStartTime = SystemClock.elapsedRealtime();

        // محاولة تشغيل Wi-Fi بالطريقة الموجودة في الكود المرجعي.
        setSwitchState(SwitchType.WIFI, true);

        // أول تحقق بعد ثانية واحدة.
        handler.postDelayed(
                wifiCheckRunnable,
                WIFI_CHECK_INTERVAL
        );
    }

    // التحقق من حالة مفتاح Wi-Fi كل ثانية.
    private void checkWifiActivation() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        if (!panelOpenedByApp) {
            return;
        }

        // قراءة حالة المفتاح من لوحة الاتصال.
        boolean wifiEnabled = isSwitchEnabled(SwitchType.WIFI);

        if (wifiEnabled) {

            // أصبح Wi-Fi مفعلاً.
            // نتوقف عن محاولة الضغط وننتقل إلى بيانات الهاتف.
            handler.removeCallbacks(wifiCheckRunnable);

            activateMobileData();
            return;
        }

        long elapsed =
                SystemClock.elapsedRealtime() - wifiStartTime;

        if (elapsed >= WIFI_TIMEOUT) {

            // انتهت الأربع ثواني ولم يتفعل Wi-Fi.
            // لا نشغّل بيانات الهاتف.
            handler.removeCallbacks(wifiCheckRunnable);

            closeQuickSettings();
            return;
        }

        // ما دام المفتاح مغلقاً نحاول تشغيله مرة أخرى.
        setSwitchState(SwitchType.WIFI, true);

        long remaining = WIFI_TIMEOUT - elapsed;

        handler.postDelayed(
                wifiCheckRunnable,
                Math.min(WIFI_CHECK_INTERVAL, remaining)
        );
    }

    // المرحلة الثانية: تشغيل بيانات الهاتف بعد نجاح Wi-Fi.
    private void activateMobileData() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        handler.removeCallbacks(wifiCheckRunnable);

        // إذا كانت بيانات الهاتف مغلقة نشغّلها.
        // إذا كانت مفعّلة نتركها كما هي.
        if (!isSwitchEnabled(SwitchType.MOBILE)) {
            setSwitchState(SwitchType.MOBILE, true);
        }

        // لا نطفئ Wi-Fi ولا بيانات الهاتف.
        handler.postDelayed(
                this::closeQuickSettings,
                CLICK_WAIT
        );
    }

    private enum Dummy {
        UNUSED
    }

    // قراءة حالة المفتاح باستخدام طريقة البحث المرجعية.
    private boolean isSwitchEnabled(SwitchType type) {

        AccessibilityNodeInfo root = getRootInActiveWindow();

        if (root == null) {
            return false;
        }

        AccessibilityNodeInfo target =
                findNetworkSwitch(root, type);

        boolean enabled =
                target != null && target.isChecked();

        if (target != null) {
            target.recycle();
        }

        root.recycle();

        return enabled;
    }

    private void setSwitchState(
            SwitchType type,
            boolean desiredState) {

        AccessibilityNodeInfo root = getRootInActiveWindow();

        if (root == null) return;

        AccessibilityNodeInfo target =
                findNetworkSwitch(root, type);

        if (target == null) {
            root.recycle();
            return;
        }

        if (!target.isCheckable()) {
            target.recycle();
            root.recycle();
            return;
        }

        if (target.isChecked() != desiredState) {
            clickNodeOrParent(target);
        }

        target.recycle();
        root.recycle();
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
            return AccessibilityNodeInfo.obtain(node);
        }

        for (int i = 0; i < node.getChildCount(); i++) {

            AccessibilityNodeInfo child = node.getChild(i);

            if (child == null) continue;

            AccessibilityNodeInfo result =
                    findNetworkSwitch(child, type);

            child.recycle();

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

        AccessibilityNodeInfo current =
                AccessibilityNodeInfo.obtain(node);

        for (int i = 0; i < 5 && current != null; i++) {

            if (current.isClickable()) {

                boolean clicked = current.performAction(
                        AccessibilityNodeInfo.ACTION_CLICK
                );

                current.recycle();

                return clicked;
            }

            AccessibilityNodeInfo parent = current.getParent();

            current.recycle();

            current = parent;
        }

        if (current != null) {
            current.recycle();
        }

        return false;
    }

    private void closeQuickSettings() {

        handler.removeCallbacks(wifiCheckRunnable);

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

            // فحص الإنترنت بعد إغلاق لوحة الاتصال فقط.
            inspectNetworks();

            // سواء وجد الإنترنت أو لم يجده،
            // ننتظر موعد المراقبة القادم.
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
