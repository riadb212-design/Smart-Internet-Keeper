
package com.smart.internetkeeper;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.Locale;

public class InternetAccessibilityService extends AccessibilityService
        implements SharedPreferences.OnSharedPreferenceChangeListener {

    public static final String ACTION_WAKE_AND_CHECK =
            "com.smart.internetkeeper.ACTION_WAKE_AND_CHECK";

    private static final String PREFS_NAME = "InternetKeeperSettings";

    private static final String KEY_MONITOR = "monitor_enabled";
    private static final String KEY_INTERVAL = "interval_minutes";
    private static final String KEY_PAUSE = "pause_minutes";

    private static final int DEFAULT_INTERVAL = 1;
    private static final int DEFAULT_PAUSE = 30;
    private static final int MAX_FAILED_ATTEMPTS = 10;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private SharedPreferences preferences;
    private ConnectivityManager connectivityManager;
    private ConnectivityManager.NetworkCallback networkCallback;

    private BroadcastReceiver wakeCheckReceiver;
    private boolean wakeReceiverRegistered = false;

    private int failedAttempts = 0;

    private boolean checkInProgress = false;
    private boolean panelOpenedByUs = false;
    private boolean paused = false;

    private final Runnable monitoringRunnable = this::runMonitoring;

    private final Runnable pauseFinishedRunnable = () -> {
        paused = false;
        failedAttempts = 0;

        if (isMonitoringEnabled()) {
            handler.post(monitoringRunnable);
        }
    };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();

        preferences = getSharedPreferences(
                PREFS_NAME, MODE_PRIVATE
        );

        preferences.registerOnSharedPreferenceChangeListener(this);

        connectivityManager = (ConnectivityManager)
                getSystemService(CONNECTIVITY_SERVICE);

        AccessibilityServiceInfo info = getServiceInfo();

        if (info != null) {
            info.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
            setServiceInfo(info);
        }

        registerWakeCheckReceiver();
        registerNetworkCallback();

        if (isMonitoringEnabled()) {
            handler.post(monitoringRunnable);
        }
    }

    private void registerWakeCheckReceiver() {

        wakeCheckReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {

                if (intent == null
                        || !ACTION_WAKE_AND_CHECK.equals(intent.getAction())) {
                    return;
                }

                handler.post(() -> {

                    if (!isMonitoringEnabled()) return;
                    if (paused || checkInProgress) return;

                    handler.removeCallbacks(monitoringRunnable);
                    runMonitoring();
                });
            }
        };

        IntentFilter filter = new IntentFilter(ACTION_WAKE_AND_CHECK);

        try {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(
                        wakeCheckReceiver,
                        filter,
                        Context.RECEIVER_NOT_EXPORTED
                );
            } else {
                registerReceiver(wakeCheckReceiver, filter);
            }

            wakeReceiverRegistered = true;

        } catch (Exception ignored) {
            wakeReceiverRegistered = false;
        }
    }

    private void registerNetworkCallback() {

        if (connectivityManager == null) return;

        networkCallback = new ConnectivityManager.NetworkCallback() {

            @Override
            public void onCapabilitiesChanged(
                    Network network,
                    NetworkCapabilities capabilities) {

                if (isValidated(capabilities)) {
                    handler.post(() -> onInternetRestored());
                }
            }

            @Override
            public void onAvailable(Network network) {

                handler.post(() -> {
                    if (hasValidatedInternet()) {
                        onInternetRestored();
                    }
                });
            }
        };

        try {
            connectivityManager.registerDefaultNetworkCallback(
                    networkCallback
            );
        } catch (Exception ignored) {
            networkCallback = null;
        }
    }

    private boolean isValidated(NetworkCapabilities capabilities) {
        return capabilities != null
                && capabilities.hasCapability(
                NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && capabilities.hasCapability(
                NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    private void onInternetRestored() {

        if (!isMonitoringEnabled()) return;
        if (!hasValidatedInternet()) return;

        failedAttempts = 0;
        paused = false;

        handler.removeCallbacks(pauseFinishedRunnable);

        if (panelOpenedByUs) {
            closeQuickSettings();
        }

        checkInProgress = false;

        handler.removeCallbacks(monitoringRunnable);
        handler.postDelayed(monitoringRunnable, 1000);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // لا حاجة إلى تسجيل أحداث الواجهة.
    }

    @Override
    public void onInterrupt() {
        // لا توجد عملية إضافية عند المقاطعة.
    }

    @Override
    public void onSharedPreferenceChanged(
            SharedPreferences sharedPreferences,
            String key) {

        if (KEY_MONITOR.equals(key)) {

            handler.removeCallbacks(monitoringRunnable);
            handler.removeCallbacks(pauseFinishedRunnable);

            checkInProgress = false;
            failedAttempts = 0;
            paused = false;

            if (isMonitoringEnabled()) {
                handler.post(monitoringRunnable);
            } else {
                closeQuickSettings();
            }

        } else if (KEY_INTERVAL.equals(key)) {

            if (isMonitoringEnabled() && !paused
                    && !checkInProgress) {

                handler.removeCallbacks(monitoringRunnable);
                handler.post(monitoringRunnable);
            }

        } else if (KEY_PAUSE.equals(key)) {

            if (paused && isMonitoringEnabled()) {
                handler.removeCallbacks(pauseFinishedRunnable);
                startBatteryPause();
            }
        }
    }

    private boolean isMonitoringEnabled() {
        return preferences != null
                && preferences.getBoolean(KEY_MONITOR, false);
    }

    private int getIntervalMinutes() {

        int value = preferences.getInt(
                KEY_INTERVAL, DEFAULT_INTERVAL
        );

        return Math.max(1, Math.min(15, value));
    }

    private int getPauseMinutes() {

        int value = preferences.getInt(
                KEY_PAUSE, DEFAULT_PAUSE
        );

        if (value == 45 || value == 60) {
            return value;
        }

        return 30;
    }

    private void runMonitoring() {

        if (!isMonitoringEnabled()) return;
        if (paused || checkInProgress) return;

        if (hasValidatedInternet()) {
            failedAttempts = 0;
            scheduleNextCheck();
            return;
        }

        checkInProgress = true;
        openQuickSettings();
    }

    private void scheduleNextCheck() {

        if (!isMonitoringEnabled() || paused) return;

        handler.removeCallbacks(monitoringRunnable);

        long delay = getIntervalMinutes() * 60L * 1000L;

        handler.postDelayed(monitoringRunnable, delay);
    }

    private boolean hasValidatedInternet() {

        if (connectivityManager == null) return false;

        try {
            Network activeNetwork =
                    connectivityManager.getActiveNetwork();

            if (activeNetwork == null) return false;

            NetworkCapabilities capabilities =
                    connectivityManager.getNetworkCapabilities(
                            activeNetwork
                    );

            return isValidated(capabilities);

        } catch (Exception ignored) {
            return false;
        }
    }

    private void openQuickSettings() {

        boolean opened = performGlobalAction(
                GLOBAL_ACTION_QUICK_SETTINGS
        );

        if (!opened) {
            finishFailedAttempt();
            return;
        }

        panelOpenedByUs = true;

        handler.postDelayed(
                () -> inspectNetworkSwitches(0),
                1200
        );
    }

    private void inspectNetworkSwitches(int retry) {

        if (!isMonitoringEnabled()) {
            finishMonitoringCycle();
            return;
        }

        if (hasValidatedInternet()) {
            onInternetRestored();
            return;
        }

        AccessibilityNodeInfo root = getRootInActiveWindow();

        if (root == null || !isSystemUi(root)) {
            retryOrFinish(retry);
            return;
        }

        AccessibilityNodeInfo wifiSwitch =
                findNetworkSwitch(root, NetworkType.WIFI);

        AccessibilityNodeInfo mobileSwitch =
                findNetworkSwitch(root, NetworkType.MOBILE);

        if (wifiSwitch == null && mobileSwitch == null) {
            retryOrFinish(retry);
            return;
        }

        boolean wifiIsOn =
                wifiSwitch != null && wifiSwitch.isChecked();

        boolean mobileIsOn =
                mobileSwitch != null && mobileSwitch.isChecked();

        // تشغيل Wi-Fi أولاً إذا كان متوقفاً.
        if (wifiSwitch != null && !wifiIsOn) {

            boolean clicked = clickSwitch(wifiSwitch);

            if (clicked) {
                handler.postDelayed(
                        this::checkMobileAfterWifi,
                        3000
                );
            } else {
                retryOrFinish(retry);
            }

            return;
        }

        // إذا كان Wi-Fi يعمل أو لم يتم العثور عليه،
        // يتم التحقق من بيانات الهاتف وتشغيلها عند توقفها.
        if (mobileSwitch != null && !mobileIsOn) {

            boolean clicked = clickSwitch(mobileSwitch);

            if (clicked) {
                handler.postDelayed(
                        this::finishMonitoringCycle,
                        2500
                );
            } else {
                retryOrFinish(retry);
            }

            return;
        }

        finishMonitoringCycle();
    }

    private void checkMobileAfterWifi() {

        if (!isMonitoringEnabled()) {
            finishMonitoringCycle();
            return;
        }

        if (hasValidatedInternet()) {
            onInternetRestored();
            return;
        }

        AccessibilityNodeInfo root = getRootInActiveWindow();

        if (root == null || !isSystemUi(root)) {
            finishMonitoringCycle();
            return;
        }

        AccessibilityNodeInfo mobileSwitch =
                findNetworkSwitch(root, NetworkType.MOBILE);

        if (mobileSwitch != null && !mobileSwitch.isChecked()) {
            clickSwitch(mobileSwitch);
        }

        handler.postDelayed(
                this::finishMonitoringCycle,
                2500
        );
    }

    private void retryOrFinish(int retry) {

        if (retry < 3) {
            handler.postDelayed(
                    () -> inspectNetworkSwitches(retry + 1),
                    700
            );
        } else {
            finishMonitoringCycle();
        }
    }

    private void finishMonitoringCycle() {

        if (panelOpenedByUs) {
            closeQuickSettings();
        }

        handler.postDelayed(
                this::finishFailedAttempt,
                1500
        );
    }

    private void finishFailedAttempt() {

        checkInProgress = false;

        if (!isMonitoringEnabled()) return;

        if (hasValidatedInternet()) {
            failedAttempts = 0;
            scheduleNextCheck();
            return;
        }

        failedAttempts++;

        if (failedAttempts >= MAX_FAILED_ATTEMPTS) {
            startBatteryPause();
        } else {
            scheduleNextCheck();
        }
    }

    private void startBatteryPause() {

        if (!isMonitoringEnabled()) return;

        paused = true;
        checkInProgress = false;

        handler.removeCallbacks(monitoringRunnable);
        handler.removeCallbacks(pauseFinishedRunnable);

        long delay = getPauseMinutes() * 60L * 1000L;

        handler.postDelayed(
                pauseFinishedRunnable,
                delay
        );
    }

    private boolean isSystemUi(AccessibilityNodeInfo root) {

        CharSequence packageName = root.getPackageName();

        return packageName != null
                && "com.android.systemui".contentEquals(packageName);
    }

    private enum NetworkType {
        WIFI,
        MOBILE
    }

    /*
     * البحث عن مفتاح الشبكة:
     * لا نعتمد حصراً على أن نص الشبكة موجود داخل Switch نفسه.
     * نسمح أيضاً بأن يكون النص في العنصر الأب أو أحد العناصر
     * المحيطة بالمفتاح.
     */
    private AccessibilityNodeInfo findNetworkSwitch(
            AccessibilityNodeInfo node,
            NetworkType type) {

        return findNetworkSwitchRecursive(node, type, "", 0);
    }

    private AccessibilityNodeInfo findNetworkSwitchRecursive(
            AccessibilityNodeInfo node,
            NetworkType type,
            String inheritedText,
            int depth) {

        if (node == null || depth > 20) return null;

        String ownText = getNodeText(node);

        String combinedText = (inheritedText + " " + ownText)
                .toLowerCase(Locale.ROOT);

        boolean networkMatched =
                matchesNetworkType(combinedText, type);

        CharSequence className = node.getClassName();

        boolean isSwitch = className != null
                && className.toString().contains("Switch");

        if (networkMatched
                && isSwitch
                && node.isCheckable()
                && node.isEnabled()) {

            return node;
        }

        // بعض إصدارات Android تضع النص في العنصر الأب.
        // لذلك نفحص العناصر الأبناء مع الاحتفاظ بالنص.
        for (int i = 0; i < node.getChildCount(); i++) {

            AccessibilityNodeInfo child = node.getChild(i);

            if (child == null) continue;

            AccessibilityNodeInfo result =
                    findNetworkSwitchRecursive(
                            child,
                            type,
                            combinedText,
                            depth + 1
                    );

            if (result != null) return result;
        }

        return null;
    }

    private String getNodeText(AccessibilityNodeInfo node) {

        StringBuilder result = new StringBuilder();

        CharSequence text = node.getText();
        CharSequence description = node.getContentDescription();

        if (text != null) {
            result.append(text).append(" ");
        }

        if (description != null) {
            result.append(description);
        }

        return result.toString().toLowerCase(Locale.ROOT);
    }

    private boolean matchesNetworkType(
            String value,
            NetworkType type) {

        if (type == NetworkType.WIFI) {

            return value.contains("wi-fi")
                    || value.contains("wifi")
                    || value.contains("wlan")
                    || value.contains("wireless")
                    || value.contains("واي فاي")
                    || value.contains("وايفاي")
                    || value.contains("الواي فاي")
                    || value.contains("شبكة لاسلكية");
        }

        return value.contains("بيانات الهاتف")
                || value.contains("بيانات الجوال")
                || value.contains("البيانات الخلوية")
                || value.contains("بيانات الموبايل")
                || value.contains("mobile data")
                || value.contains("cellular data")
                || value.contains("mobile network")
                || value.contains("données mobiles")
                || value.contains("donnees mobiles")
                || value.contains("datos móviles")
                || value.contains("datos moviles");
    }

    /*
     * الضغط على المفتاح نفسه أولاً.
     * إذا لم يكن قابلاً للنقر، نجرب العنصر الأب القابل للنقر.
     */
    private boolean clickSwitch(
            AccessibilityNodeInfo networkSwitch) {

        if (networkSwitch == null
                || !networkSwitch.isEnabled()) {
            return false;
        }

        if (networkSwitch.isClickable()
                && networkSwitch.performAction(
                AccessibilityNodeInfo.ACTION_CLICK)) {
            return true;
        }

        AccessibilityNodeInfo parent =
                networkSwitch.getParent();

        int attempts = 0;

        while (parent != null && attempts < 5) {

            if (parent.isEnabled()
                    && parent.isClickable()
                    && parent.performAction(
                    AccessibilityNodeInfo.ACTION_CLICK)) {

                return true;
            }

            AccessibilityNodeInfo nextParent =
                    parent.getParent();

            parent = nextParent;
            attempts++;
        }

        return false;
    }

    private void closeQuickSettings() {

        if (!panelOpenedByUs) return;

        panelOpenedByUs = false;

        handler.postDelayed(
                () -> performGlobalAction(GLOBAL_ACTION_BACK),
                300
        );
    }

    @Override
    public void onDestroy() {

        handler.removeCallbacksAndMessages(null);

        if (preferences != null) {
            preferences.unregisterOnSharedPreferenceChangeListener(this);
        }

        if (wakeReceiverRegistered && wakeCheckReceiver != null) {
            try {
                unregisterReceiver(wakeCheckReceiver);
            } catch (Exception ignored) {
            }
        }

        if (connectivityManager != null && networkCallback != null) {
            try {
                connectivityManager.unregisterNetworkCallback(
                        networkCallback
                );
            } catch (Exception ignored) {
            }
        }

        super.onDestroy();
    }
}
