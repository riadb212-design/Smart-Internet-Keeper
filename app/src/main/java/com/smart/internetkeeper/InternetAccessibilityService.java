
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

    // المرحلة الأولى لمحاولة تشغيل Wi-Fi.
    private static final long WIFI_INITIAL_WAIT = 4000;

    // إعادة المحاولة والتحقق كل ثانية.
    private static final long WIFI_CHECK_INTERVAL = 1000;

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

    private enum SwitchType {
        WIFI,
        MOBILE
    }

    private final Runnable monitoringRunnable = this::runMonitoring;
    private final Runnable wifiCheckRunnable = this::checkWifiActivation;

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
                            | PowerManager.ACQUIRE_CAUSES_WAKEUP
                            | PowerManager.ON_AFTER_RELEASE,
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

            if (!isMonitoringEnabled()) {

                handler.removeCallbacks(monitoringRunnable);
                handler.removeCallbacks(wifiCheckRunnable);

                if (panelOpenedByApp) {
                    closeQuickSettings();
                } else {
                    waitingForConnection = false;
                    releaseScreenWakeLock();
                }

                return;
            }

            if (KEY_INTERVAL.equals(key) && waitingForConnection) {
                return;
            }

            if (!waitingForConnection && serviceReady) {
                handler.removeCallbacks(monitoringRunnable);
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

    // فحص الإنترنت كل دقيقة.
    private void runMonitoring() {

        if (!serviceReady || !isMonitoringEnabled()) {
            return;
        }

        if (waitingForConnection) {
            return;
        }

        inspectNetworks();

        // إذا وجد الإنترنت لا يفتح لوحة الاتصال.
        if (wifiHasInternet || mobileHasInternet) {
            scheduleNextCheck();
            return;
        }

        // لا يوجد إنترنت: نبدأ عملية الإصلاح.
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

    // إيقاظ الشاشة ثم فتح لوحة الاتصال.
    private void wakeScreenAndOpenPanel() {

        try {
            if (screenWakeLock != null
                    && !screenWakeLock.isHeld()) {

                // يبقى قفل الشاشة فعالاً حتى انتهاء العملية.
                screenWakeLock.acquire();
            }

            waitingForConnection = true;

            handler.postDelayed(() -> {

                if (!isMonitoringEnabled()) {
                    finishWithoutPanel();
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
                    finishWithoutPanel();
                }

            }, WAKE_WAIT);

        } catch (Exception ignored) {
            finishWithoutPanel();
        }
    }

    // بداية تشغيل Wi-Fi.
    private void applyNetworkSettings() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        // إذا كان Wi-Fi مفعلاً بالفعل ننتقل إلى بيانات الهاتف.
        if (isSwitchEnabled(SwitchType.WIFI)) {
            activateMobileData();
            return;
        }

        // بدء حساب الأربع ثواني.
        wifiStartTime = SystemClock.elapsedRealtime();

        // أول محاولة لتشغيل Wi-Fi.
        setSwitchState(SwitchType.WIFI, true);

        // التحقق بعد ثانية.
        handler.postDelayed(
                wifiCheckRunnable,
                WIFI_CHECK_INTERVAL
        );
    }

    // التحقق المتكرر من تفعيل Wi-Fi.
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

            // أصبح المفتاح أزرق.
            // نوقف محاولات Wi-Fi وننتقل لبيانات الهاتف.
            handler.removeCallbacks(wifiCheckRunnable);

            activateMobileData();
            return;
        }

        long elapsed =
                SystemClock.elapsedRealtime() - wifiStartTime;

        if (elapsed < WIFI_INITIAL_WAIT) {

            // خلال الأربع ثواني الأولى:
            // نحاول تشغيل Wi-Fi ونفحصه كل ثانية.
            setSwitchState(SwitchType.WIFI, true);

        } else {

            // بعد الأربع ثواني:
            // لا نغلق اللوحة ولا ننتقل للهاتف.
            // نستمر في محاولة تشغيل Wi-Fi كل ثانية
            // حتى يصبح المفتاح مفعلاً.
            setSwitchState(SwitchType.WIFI, true);
        }

        handler.postDelayed(
                wifiCheckRunnable,
                WIFI_CHECK_INTERVAL
        );
    }

    // تشغيل بيانات الهاتف بعد نجاح Wi-Fi.
    private void activateMobileData() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        handler.removeCallbacks(wifiCheckRunnable);

        // إذا كانت بيانات الهاتف مغلقة يتم تشغيلها.
        // إذا كانت مفعلة تظل كما هي.
        setSwitchState(SwitchType.MOBILE, true);

        // بعد ذلك نغلق لوحة الاتصال.
        handler.postDelayed(
                this::closeQuickSettings,
                CLICK_WAIT
        );
    }

    // قراءة حالة المفتاح.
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

    // طريقة تشغيل المفتاح المرجعية.
    private void setSwitchState(
            SwitchType type,
            boolean desiredState) {

        AccessibilityNodeInfo root = getRootInActiveWindow();

        if (root == null) {
            return;
        }

        AccessibilityNodeInfo target =
                findNetworkSwitch(root, type);

        if (target != null) {

            if (target.isCheckable()
                    && target.isChecked() != desiredState) {

                clickNodeOrParent(target);
            }

            target.recycle();
        }

        root.recycle();
    }

    // البحث عن مفتاح الشبكة.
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

    // التعرف على أسماء المفاتيح.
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

    // الضغط على المفتاح أو العنصر الأب.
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

    // إغلاق لوحة الاتصال بعد تشغيل المفتاحين.
    private void closeQuickSettings() {

        handler.removeCallbacks(wifiCheckRunnable);

        if (!panelOpenedByApp) {
            finishMonitoringCycle();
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

            // ننتظر إغلاق اللوحة ثم نفحص الإنترنت.
            handler.postDelayed(
                    this::finishMonitoringCycle,
                    CLOSE_WAIT
            );

        }, CLOSE_WAIT);
    }

    // إنهاء العملية والفحص بعد إغلاق اللوحة.
    private void finishMonitoringCycle() {

        panelOpenedByApp = false;
        waitingForConnection = false;

        // الفحص لا يتم أثناء ظهور لوحة الاتصال.
        inspectNetworks();

        releaseScreenWakeLock();

        // إذا وجد الإنترنت أو لم يجده،
        // تستمر المراقبة حسب المدة المحددة.
        scheduleNextCheck();
    }

    private void finishWithoutPanel() {

        panelOpenedByApp = false;
        waitingForConnection = false;

        releaseScreenWakeLock();

        scheduleNextCheck();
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

    // موعد الفحص القادم.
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
