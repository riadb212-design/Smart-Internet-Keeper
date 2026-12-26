
package com.smart.internetkeeper;

import android.accessibilityservice.AccessibilityService;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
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

    // فحص اتصال Wi-Fi كل ثانية، بحد أقصى 5 ثوانٍ.
    private static final long CONNECTION_POLL_WAIT = 1000;
    private static final int MAX_CONNECTION_ATTEMPTS = 5;

    // التحقق من تشغيل Wi-Fi قبل متابعة فحص الإنترنت.
    private static final int MAX_WIFI_ENABLE_ATTEMPTS = 3;

    // التحقق من تفعيل بيانات الهاتف وإعادة المحاولة عند الحاجة.
    private static final int MAX_MOBILE_ENABLE_ATTEMPTS = 3;
    private static final long MOBILE_VERIFY_WAIT = 700;

    private static final long CLOSE_WAIT = 700;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private SharedPreferences preferences;
    private ConnectivityManager connectivityManager;
    private WifiManager wifiManager;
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

        wifiManager = (WifiManager)
                getApplicationContext().getSystemService(WIFI_SERVICE);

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

            waitingForConnection = false;
            panelOpenedByApp = false;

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

    // محاولة تشغيل Wi-Fi والتحقق من حالته الحقيقية.
    private void applyNetworkSettings() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        // لا نعتمد على isChecked الخاص بمفتاح Wi-Fi.
        setSwitchState(SwitchType.WIFI, true);

        handler.postDelayed(
                () -> verifyWifiEnabled(0),
                CLICK_WAIT
        );
    }

    // التحقق من تشغيل Wi-Fi بواسطة WifiManager.
    private void verifyWifiEnabled(int attempt) {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        boolean enabled = isWifiEnabled();

        if (enabled) {

            // أصبح Wi-Fi مفعلاً، نبدأ فحص الإنترنت.
            handler.postDelayed(
                    () -> verifyWifiConnection(0),
                    CONNECTION_POLL_WAIT
            );

            return;
        }

        // إذا لم يعمل Wi-Fi، نعيد محاولة الضغط.
        if (attempt < MAX_WIFI_ENABLE_ATTEMPTS - 1) {

            setSwitchState(SwitchType.WIFI, true);

            handler.postDelayed(
                    () -> verifyWifiEnabled(attempt + 1),
                    CLICK_WAIT
            );

            return;
        }

        // تعذر تشغيل Wi-Fi بعد المحاولات.
        // ننتقل إلى بيانات الهاتف دون إطفاء Wi-Fi.
        activateMobileData();
    }

    // قراءة حالة Wi-Fi الحقيقية.
    private boolean isWifiEnabled() {

        if (wifiManager == null) return false;

        try {
            return wifiManager.isWifiEnabled();
        } catch (Exception ignored) {
            return false;
        }
    }

    // فحص الإنترنت عبر Wi-Fi كل ثانية، لمدة أقصاها 5 ثوانٍ.
    private void verifyWifiConnection(int attempt) {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        inspectNetworks();

        // حتى إذا نجح الإنترنت عبر Wi-Fi،
        // يجب تفعيل بيانات الهاتف أيضاً قبل إغلاق اللوحة.
        if (wifiHasInternet) {
            activateMobileData();
            return;
        }

        // إذا لم ينجح الاتصال بعد 5 فحوصات،
        // ننتقل إلى تفعيل بيانات الهاتف.
        if (attempt >= MAX_CONNECTION_ATTEMPTS - 1) {
            activateMobileData();
            return;
        }

        handler.postDelayed(
                () -> verifyWifiConnection(attempt + 1),
                CONNECTION_POLL_WAIT
        );
    }

    // بدء تفعيل بيانات الهاتف والتحقق من نجاح العملية.
    private void activateMobileData() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        verifyMobileData(0);
    }

    // التحقق من حالة بيانات الهاتف وإعادة المحاولة عند الحاجة.
    private void verifyMobileData(int attempt) {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        // نطلب نافذة محدثة في كل محاولة.
        AccessibilityNodeInfo root = getRootInActiveWindow();

        if (root == null) {

            if (attempt < MAX_MOBILE_ENABLE_ATTEMPTS - 1) {
                handler.postDelayed(
                        () -> verifyMobileData(attempt + 1),
                        MOBILE_VERIFY_WAIT
                );
            } else {
                closeQuickSettings();
            }

            return;
        }

        AccessibilityNodeInfo target =
                findNetworkSwitch(root, SwitchType.MOBILE);

        // إذا لم نعثر على مفتاح بيانات الهاتف،
        // نعيد البحث بعد تحديث النافذة.
        if (target == null || !target.isCheckable()) {

            if (attempt < MAX_MOBILE_ENABLE_ATTEMPTS - 1) {
                handler.postDelayed(
                        () -> verifyMobileData(attempt + 1),
                        MOBILE_VERIFY_WAIT
                );
            } else {
                closeQuickSettings();
            }

            return;
        }

        // إذا كانت بيانات الهاتف مفعّلة بالفعل،
        // لا نضغط عليها ونغلق اللوحة.
        if (target.isChecked()) {
            closeQuickSettings();
            return;
        }

        // بيانات الهاتف مغلقة، نحاول تشغيلها.
        clickNodeOrParent(target);

        // ننتظر تحديث المفتاح ثم نتحقق من حالته مجدداً.
        if (attempt < MAX_MOBILE_ENABLE_ATTEMPTS - 1) {

            handler.postDelayed(
                    () -> verifyMobileData(attempt + 1),
                    MOBILE_VERIFY_WAIT
            );

        } else {

            // بعد آخر محاولة نمنح النظام مهلة لتحديث الحالة.
            handler.postDelayed(
                    () -> verifyMobileDataFinalCheck(),
                    MOBILE_VERIFY_WAIT
            );
        }
    }

    // فحص أخير قبل إغلاق لوحة الاتصال.
    private void verifyMobileDataFinalCheck() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        AccessibilityNodeInfo root = getRootInActiveWindow();

        if (root != null) {

            AccessibilityNodeInfo target =
                    findNetworkSwitch(root, SwitchType.MOBILE);

            if (target != null
                    && target.isCheckable()
                    && target.isChecked()) {

                closeQuickSettings();
                return;
            }
        }

        // لا نترك لوحة الاتصال مفتوحة إلى أجل غير محدد.
        closeQuickSettings();
    }

    private enum SwitchType {
        WIFI,
        MOBILE
    }

    private void setSwitchState(
            SwitchType type,
            boolean desiredState) {

        // بالنسبة إلى Wi-Fi نقرأ الحالة الحقيقية
        // ولا نعتمد على Accessibility isChecked().
        if (type == SwitchType.WIFI) {

            if (isWifiEnabled() == desiredState) {
                return;
            }
        }

        AccessibilityNodeInfo root =
                getRootInActiveWindow();

        if (root == null) return;

        AccessibilityNodeInfo target =
                findNetworkSwitch(root, type);

        if (target == null || !target.isCheckable()) return;

        // بيانات الهاتف تبقى على طريقة القراءة الأصلية.
        if (type == SwitchType.MOBILE) {

            if (target.isChecked() != desiredState) {
                clickNodeOrParent(target);
            }

        } else {

            // Wi-Fi: لا نستخدم target.isChecked().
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
