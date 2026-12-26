
package com.smart.internetkeeper;

import android.accessibilityservice.AccessibilityService;
import android.content.ContentValues;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityEvent;

import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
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

    // بدء التشخيص ثم محاولة تشغيل Wi-Fi.
    private void applyNetworkSettings() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        // حفظ معلومات عناصر لوحة الاتصال قبل الضغط.
        saveAccessibilityDiagnostic();

        setSwitchState(SwitchType.WIFI, true);

        handler.postDelayed(
                () -> verifyWifiConnection(0),
                CONNECTION_POLL_WAIT
        );
    }

    // فحص الإنترنت عبر Wi-Fi كل ثانية.
    private void verifyWifiConnection(int attempt) {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        inspectNetworks();

        if (wifiHasInternet) {
            activateMobileData();
            return;
        }

        if (attempt >= MAX_CONNECTION_ATTEMPTS - 1) {
            activateMobileData();
            return;
        }

        handler.postDelayed(
                () -> verifyWifiConnection(attempt + 1),
                CONNECTION_POLL_WAIT
        );
    }

    // تشغيل بيانات الهاتف دون إطفاء Wi-Fi.
    private void activateMobileData() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        setSwitchState(SwitchType.MOBILE, true);

        handler.postDelayed(
                this::closeQuickSettings,
                CLICK_WAIT
        );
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

    // إنشاء تقرير تشخيص عناصر لوحة الاتصال.
    private void saveAccessibilityDiagnostic() {

        StringBuilder report = new StringBuilder();

        report.append("SMART INTERNET KEEPER\n");
        report.append("ACCESSIBILITY DIAGNOSTIC\n");

        report.append("Date: ")
                .append(new SimpleDateFormat(
                        "yyyy-MM-dd HH:mm:ss",
                        Locale.US
                ).format(new Date()))
                .append("\n");

        AccessibilityNodeInfo root = getRootInActiveWindow();

        if (root == null) {

            report.append("ROOT_STATUS: UNAVAILABLE\n");

        } else {

            report.append("ROOT_STATUS: AVAILABLE\n");

            report.append("PACKAGE: ")
                    .append(root.getPackageName())
                    .append("\n");

            report.append("\nMATCHED NETWORK ELEMENTS\n");

            appendDiagnosticNodes(root, report, 0);
        }

        try {

            ContentValues values = new ContentValues();

            String fileName = "ACCESSIBILITY_DIAGNOSTIC_"
                    + System.currentTimeMillis() + ".txt";

            values.put(
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    fileName
            );

            values.put(
                    MediaStore.MediaColumns.MIME_TYPE,
                    "text/plain"
            );

            values.put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS
            );

            Uri uri = getContentResolver().insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    values
            );

            if (uri == null) return;

            try (OutputStream output =
                         getContentResolver().openOutputStream(uri)) {

                if (output != null) {
                    output.write(report.toString().getBytes(
                            java.nio.charset.StandardCharsets.UTF_8
                    ));
                    output.flush();
                }
            }

        } catch (Exception ignored) {
        }
    }

    private void appendDiagnosticNodes(
            AccessibilityNodeInfo node,
            StringBuilder report,
            int depth) {

        if (node == null || depth > 20) return;

        CharSequence className = node.getClassName();
        CharSequence text = node.getText();
        CharSequence description = node.getContentDescription();
        CharSequence packageName = node.getPackageName();

        String viewId = "";

        try {
            viewId = node.getViewIdResourceName();
        } catch (Exception ignored) {
        }

        report.append("\n");

        for (int i = 0; i < depth; i++) {
            report.append("  ");
        }

        report.append("ELEMENT\n");

        report.append("CLASS: ")
                .append(className).append("\n");

        report.append("TEXT: ")
                .append(text).append("\n");

        report.append("DESCRIPTION: ")
                .append(description).append("\n");

        report.append("PACKAGE: ")
                .append(packageName).append("\n");

        report.append("VIEW_ID: ")
                .append(viewId).append("\n");

        report.append("CHECKABLE: ")
                .append(node.isCheckable()).append("\n");

        report.append("CHECKED: ")
                .append(node.isChecked()).append("\n");

        report.append("CLICKABLE: ")
                .append(node.isClickable()).append("\n");

        report.append("ENABLED: ")
                .append(node.isEnabled()).append("\n");

        for (int i = 0; i < node.getChildCount(); i++) {
            appendDiagnosticNodes(
                    node.getChild(i),
                    report,
                    depth + 1
            );
        }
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
