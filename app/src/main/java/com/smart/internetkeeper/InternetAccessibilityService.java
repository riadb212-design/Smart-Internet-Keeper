
package com.smart.internetkeeper;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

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
    private static final long WIFI_CHECK_INTERVAL = 1000;
    private static final long WIFI_TIMEOUT = 4000;
    private static final long CLOSE_WAIT = 700;
    private static final long WAKE_LOCK_DURATION = 40000;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private SharedPreferences preferences;
    private PowerManager.WakeLock wakeLock;

    private boolean isRunning = false;
    private boolean panelOpen = false;
    private long wifiStartTime = 0;

    private enum SwitchType {
        WIFI,
        MOBILE
    }

    private final Runnable monitorTask = new Runnable() {
        @Override
        public void run() {
            runMonitoring();
        }
    };

    private final Runnable wifiCheckTask = new Runnable() {
        @Override
        public void run() {
            checkWifiActivation();
        }
    };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();

        preferences = getSharedPreferences(
                PREFS_NAME,
                MODE_PRIVATE
        );

        preferences.registerOnSharedPreferenceChangeListener(this);

        AccessibilityServiceInfo info = new AccessibilityServiceInfo();

        info.eventTypes =
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                        | AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED;

        info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC;

        info.flags =
                AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                        | AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;

        info.notificationTimeout = 100;

        setServiceInfo(info);

        // بدء المراقبة بعد اتصال خدمة Accessibility.
        handler.post(monitorTask);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // لا توجد عمليات إضافية مطلوبة هنا.
    }

    @Override
    public void onInterrupt() {
        // لا توجد عملية خاصة عند المقاطعة.
    }

    private boolean isMonitoringEnabled() {
        return preferences != null
                && preferences.getBoolean(KEY_MONITOR, false);
    }

    private int getIntervalMinutes() {
        if (preferences == null) {
            return DEFAULT_INTERVAL;
        }

        int interval = preferences.getInt(
                KEY_INTERVAL,
                DEFAULT_INTERVAL
        );

        return Math.max(
                MIN_INTERVAL,
                Math.min(MAX_INTERVAL, interval)
        );
    }

    private void runMonitoring() {

        if (!isMonitoringEnabled()) {
            return;
        }

        if (isRunning) {
            return;
        }

        // الفحص الأول للإنترنت قبل فتح لوحة الاتصال.
        if (isInternetAvailable()) {
            scheduleNextCheck();
            return;
        }

        isRunning = true;

        wakeScreenAndOpenPanel();
    }

    private boolean isInternetAvailable() {

        try {
            ConnectivityManager connectivityManager =
                    (ConnectivityManager) getSystemService(
                            CONNECTIVITY_SERVICE
                    );

            if (connectivityManager == null) {
                return false;
            }

            Network[] networks =
                    connectivityManager.getAllNetworks();

            for (Network network : networks) {

                NetworkCapabilities capabilities =
                        connectivityManager.getNetworkCapabilities(network);

                if (capabilities == null) {
                    continue;
                }

                boolean hasInternet =
                        capabilities.hasCapability(
                                NetworkCapabilities.NET_CAPABILITY_INTERNET
                        );

                boolean validated =
                        capabilities.hasCapability(
                                NetworkCapabilities.NET_CAPABILITY_VALIDATED
                        );

                if (hasInternet && validated) {
                    return true;
                }
            }

        } catch (Exception e) {
            return false;
        }

        return false;
    }

    private void wakeScreenAndOpenPanel() {

        try {
            PowerManager powerManager =
                    (PowerManager) getSystemService(POWER_SERVICE);

            if (powerManager != null) {

                if (wakeLock == null || !wakeLock.isHeld()) {

                    wakeLock = powerManager.newWakeLock(
                            PowerManager.SCREEN_DIM_WAKE_LOCK
                                    | PowerManager.ACQUIRE_CAUSES_WAKEUP
                                    | PowerManager.ON_AFTER_RELEASE,
                            "InternetKeeper:WakeLock"
                    );

                    wakeLock.acquire(WAKE_LOCK_DURATION);
                }
            }

        } catch (Exception ignored) {
        }

        handler.postDelayed(() -> {

            if (!isRunning) {
                return;
            }

            boolean opened = performGlobalAction(
                    GLOBAL_ACTION_QUICK_SETTINGS
            );

            if (!opened) {
                finishWithoutPanel();
                return;
            }

            panelOpen = true;

            handler.postDelayed(
                    this::startWifiActivation,
                    PANEL_WAIT
            );

        }, WAKE_WAIT);
    }

    // المرحلة الأولى: التأكد من تشغيل Wi-Fi.
    private void startWifiActivation() {

        if (!isRunning || !panelOpen) {
            return;
        }

        boolean wifiEnabled = isSwitchEnabled(SwitchType.WIFI);

        if (wifiEnabled) {
            activateMobileData();
            return;
        }

        wifiStartTime = SystemClock.elapsedRealtime();

        // محاولة تشغيل Wi-Fi بالطريقة المرجعية.
        setSwitchState(SwitchType.WIFI, true);

        // التحقق من المفتاح كل ثانية.
        handler.postDelayed(
                wifiCheckTask,
                WIFI_CHECK_INTERVAL
        );
    }

    private void checkWifiActivation() {

        if (!isRunning || !panelOpen) {
            return;
        }

        // إعادة قراءة حالة مفتاح Wi-Fi من لوحة الاتصال.
        boolean wifiEnabled = isSwitchEnabled(SwitchType.WIFI);

        if (wifiEnabled) {

            // أصبح Wi-Fi مفعلاً، نتوقف عن الضغط عليه.
            handler.removeCallbacks(wifiCheckTask);

            activateMobileData();
            return;
        }

        long elapsed =
                SystemClock.elapsedRealtime() - wifiStartTime;

        if (elapsed >= WIFI_TIMEOUT) {

            // انتهت مهلة الأربع ثواني دون نجاح Wi-Fi.
            // لا نشغّل بيانات الهاتف في هذه الحالة.
            handler.removeCallbacks(wifiCheckTask);

            closePanelAndCheckInternet();
            return;
        }

        // ما دام المفتاح مغلقاً، نحاول تشغيله بالطريقة نفسها.
        setSwitchState(SwitchType.WIFI, true);

        long remaining = WIFI_TIMEOUT - elapsed;

        handler.postDelayed(
                wifiCheckTask,
                Math.min(WIFI_CHECK_INTERVAL, remaining)
        );
    }

    // المرحلة الثانية: تشغيل بيانات الهاتف بعد نجاح Wi-Fi فقط.
    private void activateMobileData() {

        if (!isRunning || !panelOpen) {
            return;
        }

        boolean mobileEnabled =
                isSwitchEnabled(SwitchType.MOBILE);

        if (!mobileEnabled) {
            setSwitchState(SwitchType.MOBILE, true);
        }

        // لا نطفئ Wi-Fi ولا بيانات الهاتف.
        // نغلق اللوحة بعد تنفيذ العملية.
        handler.postDelayed(
                this::closePanelAndCheckInternet,
                CLOSE_WAIT
        );
    }

    // إغلاق اللوحة ثم فحص الإنترنت بعد إغلاقها.
    private void closePanelAndCheckInternet() {

        if (!isRunning) {
            return;
        }

        handler.removeCallbacks(wifiCheckTask);

        if (panelOpen) {
            closeQuickSettings();
        }

        handler.postDelayed(() -> {

            panelOpen = false;

            // الفحص هنا فقط بعد إغلاق لوحة الاتصال.
            boolean internetAvailable = isInternetAvailable();

            isRunning = false;

            releaseScreenWakeLock();

            if (internetAvailable) {
                scheduleNextCheck();
            } else {
                // لا نعيد فتح اللوحة مباشرة.
                // ننتظر دورة المراقبة القادمة.
                scheduleNextCheck();
            }

        }, CLOSE_WAIT);
    }

    private void finishWithoutPanel() {

        panelOpen = false;
        isRunning = false;

        releaseScreenWakeLock();

        scheduleNextCheck();
    }

    // طريقة إغلاق لوحة الاتصال.
    private void closeQuickSettings() {

        performGlobalAction(GLOBAL_ACTION_BACK);

        panelOpen = false;
    }

    // قراءة حالة المفتاح باستخدام طريقة الكود المرجعي.
    private boolean isSwitchEnabled(SwitchType type) {

        AccessibilityNodeInfo root = getRootInActiveWindow();

        if (root == null) {
            return false;
        }

        AccessibilityNodeInfo target =
                findNetworkSwitch(root, type);

        boolean enabled =
                target != null && target.isChecked();

        root.recycle();

        return enabled;
    }

    // تشغيل المفتاح فقط إذا كانت حالته مختلفة عن الحالة المطلوبة.
    private void setSwitchState(
            SwitchType type,
            boolean desiredState
    ) {

        AccessibilityNodeInfo root = getRootInActiveWindow();

        if (root == null) {
            return;
        }

        AccessibilityNodeInfo target =
                findNetworkSwitch(root, type);

        if (target != null) {

            boolean currentState = target.isChecked();

            if (currentState != desiredState) {
                clickNodeOrParent(target);
            }

            target.recycle();
        }

        root.recycle();
    }

    // البحث عن مفتاح Wi-Fi أو بيانات الهاتف.
    private AccessibilityNodeInfo findNetworkSwitch(
            AccessibilityNodeInfo node,
            SwitchType type
    ) {

        if (node == null) {
            return null;
        }

        boolean matchingLabel = matchesNetworkLabel(node, type);

        String className = "";

        if (node.getClassName() != null) {
            className = node.getClassName()
                    .toString()
                    .toLowerCase(Locale.ROOT);
        }

        boolean isSwitch =
                node.isCheckable()
                        || className.contains("switch");

        if (matchingLabel && isSwitch) {
            return AccessibilityNodeInfo.obtain(node);
        }

        for (int i = 0; i < node.getChildCount(); i++) {

            AccessibilityNodeInfo child = node.getChild(i);

            if (child == null) {
                continue;
            }

            AccessibilityNodeInfo result =
                    findNetworkSwitch(child, type);

            child.recycle();

            if (result != null) {
                return result;
            }
        }

        return null;
    }

    // مطابقة أسماء المفاتيح بلغات الجهاز المختلفة.
    private boolean matchesNetworkLabel(
            AccessibilityNodeInfo node,
            SwitchType type
    ) {

        String text = "";

        if (node.getText() != null) {
            text += node.getText().toString();
        }

        if (node.getContentDescription() != null) {
            text += " " + node.getContentDescription().toString();
        }

        text = text.toLowerCase(Locale.ROOT);

        if (type == SwitchType.WIFI) {

            return text.contains("wi-fi")
                    || text.contains("wifi")
                    || text.contains("واي فاي");
        }

        return text.contains("mobile data")
                || text.contains("cellular data")
                || text.contains("données mobiles")
                || text.contains("donnees mobiles")
                || text.contains("بيانات الهاتف")
                || text.contains("بيانات الجوال")
                || text.contains("بيانات المحمول");
    }

    // الضغط على المفتاح أو أحد آبائه حتى خمسة مستويات.
    private boolean clickNodeOrParent(
            AccessibilityNodeInfo node
    ) {

        AccessibilityNodeInfo current =
                AccessibilityNodeInfo.obtain(node);

        for (int i = 0; i < 5 && current != null; i++) {

            if (current.isClickable()) {

                boolean clicked = current.performAction(
                        AccessibilityNodeInfo.ACTION_CLICK
                );

                current.recycle();

                if (clicked) {
                    return true;
                }

                return false;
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

    private void releaseScreenWakeLock() {

        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Exception ignored) {
        }
    }

    // جدولة الفحص القادم.
    private void scheduleNextCheck() {

        handler.removeCallbacks(monitorTask);

        if (!isMonitoringEnabled()) {
            return;
        }

        long delay = getIntervalMinutes() * 60L * 1000L;

        handler.postDelayed(
                monitorTask,
                delay
        );
    }

    @Override
    public void onSharedPreferenceChanged(
            SharedPreferences sharedPreferences,
            String key
    ) {

        if (KEY_MONITOR.equals(key)) {

            handler.removeCallbacks(monitorTask);

            if (isMonitoringEnabled() && !isRunning) {
                handler.post(monitorTask);
            }

        } else if (KEY_INTERVAL.equals(key)) {

            if (!isRunning) {
                scheduleNextCheck();
            }
        }
    }

    @Override
    public void onDestroy() {

        handler.removeCallbacksAndMessages(null);

        if (preferences != null) {
            preferences.unregisterOnSharedPreferenceChangeListener(this);
        }

        releaseScreenWakeLock();

        super.onDestroy();
    }
}
