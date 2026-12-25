
package com.smart.internetkeeper;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.Locale;

public class InternetAccessibilityService extends AccessibilityService
        implements SharedPreferences.OnSharedPreferenceChangeListener {

    private static final String PREFS_NAME = "InternetKeeperSettings";
    private static final String KEY_MONITOR = "monitor_enabled";
    private static final String KEY_INTERVAL = "interval_minutes";

    private static final int DEFAULT_INTERVAL = 15;
    private static final int MIN_INTERVAL = 1;
    private static final int MAX_INTERVAL = 15;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private SharedPreferences preferences;
    private ConnectivityManager connectivityManager;

    private boolean checkInProgress = false;
    private boolean panelOpenedByUs = false;

    private final Runnable monitoringRunnable = this::runMonitoring;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();

        preferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        preferences.registerOnSharedPreferenceChangeListener(this);

        connectivityManager =
                (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);

        AccessibilityServiceInfo info = getServiceInfo();

        if (info != null) {
            info.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
            setServiceInfo(info);
        }

        if (isMonitoringEnabled()) {
            handler.post(monitoringRunnable);
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // لا توجد سجلات أو معلومات ظاهرة.
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onSharedPreferenceChanged(
            SharedPreferences sharedPreferences, String key) {

        if (KEY_MONITOR.equals(key)) {
            handler.removeCallbacks(monitoringRunnable);
            checkInProgress = false;

            if (isMonitoringEnabled()) {
                handler.post(monitoringRunnable);
            } else {
                closeQuickSettings();
            }

        } else if (KEY_INTERVAL.equals(key)) {
            if (isMonitoringEnabled() && !checkInProgress) {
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
        int value = preferences.getInt(KEY_INTERVAL, DEFAULT_INTERVAL);

        return Math.max(MIN_INTERVAL, Math.min(MAX_INTERVAL, value));
    }

    private void runMonitoring() {
        if (!isMonitoringEnabled()) {
            return;
        }

        if (checkInProgress) {
            scheduleNextCheck();
            return;
        }

        if (hasValidatedInternet()) {
            scheduleNextCheck();
            return;
        }

        checkInProgress = true;
        openQuickSettings();
    }

    private void scheduleNextCheck() {
        handler.removeCallbacks(monitoringRunnable);

        if (isMonitoringEnabled()) {
            long delay = getIntervalMinutes() * 60L * 1000L;
            handler.postDelayed(monitoringRunnable, delay);
        }
    }

    private boolean hasValidatedInternet() {
        if (connectivityManager == null) {
            return false;
        }

        try {
            Network activeNetwork =
                    connectivityManager.getActiveNetwork();

            if (activeNetwork == null) {
                return false;
            }

            NetworkCapabilities capabilities =
                    connectivityManager.getNetworkCapabilities(activeNetwork);

            return capabilities != null
                    && capabilities.hasCapability(
                    NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && capabilities.hasCapability(
                    NetworkCapabilities.NET_CAPABILITY_VALIDATED);

        } catch (Exception ignored) {
            return false;
        }
    }

    private void openQuickSettings() {
        boolean opened = performGlobalAction(
                GLOBAL_ACTION_QUICK_SETTINGS);

        if (!opened) {
            finishMonitoringCycle();
            return;
        }

        panelOpenedByUs = true;

        handler.postDelayed(
                () -> inspectNetworkSwitches(0),
                1200
        );
    }

    private void inspectNetworkSwitches(int retry) {
        if (!isMonitoringEnabled() || hasValidatedInternet()) {
            finishMonitoringCycle();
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

        // تشغيل Wi-Fi إذا كان متوقفاً.
        if (wifiSwitch != null && !wifiIsOn) {

            if (clickSwitch(wifiSwitch)) {
                handler.postDelayed(
                        this::checkMobileAfterWifi,
                        3000
                );
            } else {
                retryOrFinish(retry);
            }

            return;
        }

        // تشغيل بيانات الهاتف إذا كان Wi-Fi لا يوفر الإنترنت.
        if (mobileSwitch != null && !mobileIsOn) {

            if (clickSwitch(mobileSwitch)) {
                handler.postDelayed(
                        this::finishMonitoringCycle,
                        1500
                );
            } else {
                retryOrFinish(retry);
            }

            return;
        }

        finishMonitoringCycle();
    }

    private void checkMobileAfterWifi() {
        if (!isMonitoringEnabled() || hasValidatedInternet()) {
            finishMonitoringCycle();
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
                1500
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

    private boolean isSystemUi(AccessibilityNodeInfo root) {
        CharSequence packageName = root.getPackageName();

        return packageName != null
                && "com.android.systemui".contentEquals(packageName);
    }

    private enum NetworkType {
        WIFI,
        MOBILE
    }

    private AccessibilityNodeInfo findNetworkSwitch(
            AccessibilityNodeInfo node, NetworkType type) {

        if (node == null) {
            return null;
        }

        CharSequence className = node.getClassName();

        boolean isSwitch = className != null
                && className.toString().contains("Switch");

        // لم نعد نشترط أن يكون المفتاح نفسه قابلاً للنقر.
        if (isSwitch && node.isCheckable() && node.isEnabled()) {

            String text = getNodeText(node);

            if (matchesNetworkType(text, type)) {
                return node;
            }
        }

        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);

            if (child == null) {
                continue;
            }

            AccessibilityNodeInfo result =
                    findNetworkSwitch(child, type);

            if (result != null) {
                return result;
            }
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
            String value, NetworkType type) {

        if (type == NetworkType.WIFI) {
            return value.contains("wi-fi")
                    || value.contains("wifi")
                    || value.contains("واي فاي")
                    || value.contains("وايفاي")
                    || value.contains("wlan")
                    || value.contains("беспровод");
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
                || value.contains("données cellulaires")
                || value.contains("donnees cellulaires")
                || value.contains("datos móviles")
                || value.contains("datos moviles")
                || value.contains("dati mobili")
                || value.contains("モバイルデータ")
                || value.contains("移动数据")
                || value.contains("셀룰러 데이터");
    }

    // الضغط على المفتاح نفسه ثم تجربة العناصر الأب القابلة للنقر.
    private boolean clickSwitch(AccessibilityNodeInfo networkSwitch) {

        if (networkSwitch == null || !networkSwitch.isEnabled()) {
            return false;
        }

        // المحاولة الأولى: المفتاح نفسه.
        if (networkSwitch.isClickable()
                && networkSwitch.performAction(
                AccessibilityNodeInfo.ACTION_CLICK)) {
            return true;
        }

        // المحاولات التالية: العناصر الأب.
        AccessibilityNodeInfo parent = networkSwitch.getParent();

        int attempts = 0;

        while (parent != null && attempts < 5) {

            if (parent.isEnabled() && parent.isClickable()) {

                if (parent.performAction(
                        AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true;
                }
            }

            AccessibilityNodeInfo next = parent.getParent();

            parent.recycle();
            parent = next;
            attempts++;
        }

        if (parent != null) {
            parent.recycle();
        }

        return false;
    }

    private void finishMonitoringCycle() {
        if (panelOpenedByUs) {
            closeQuickSettings();
        }

        checkInProgress = false;
        scheduleNextCheck();
    }

    private void closeQuickSettings() {
        if (panelOpenedByUs) {
            panelOpenedByUs = false;

            handler.postDelayed(
                    () -> performGlobalAction(GLOBAL_ACTION_BACK),
                    300
            );
        }
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);

        if (preferences != null) {
            preferences.unregisterOnSharedPreferenceChangeListener(this);
        }

        super.onDestroy();
    }
}
