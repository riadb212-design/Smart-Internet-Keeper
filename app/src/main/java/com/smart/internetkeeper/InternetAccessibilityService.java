
package com.smart.internetkeeper;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityEvent;

import android.app.AlarmManager;
import android.app.PendingIntent;

import java.util.Locale;

public class InternetAccessibilityService extends AccessibilityService
        implements SharedPreferences.OnSharedPreferenceChangeListener {

    private static final String PREFS_NAME = "InternetKeeperSettings";

    private static final String KEY_MONITOR = "monitor_enabled";
    private static final String KEY_INTERVAL = "interval_minutes";
    private static final String KEY_PAUSE = "pause_minutes";

    // بيانات حفظ حالة المحاولات والتوقف
    private static final String KEY_FAILURE_COUNT = "recovery_failure_count";
    private static final String KEY_PAUSE_UNTIL = "recovery_pause_until";

    public static final String ACTION_WAKE_AND_CHECK =
            "com.smart.internetkeeper.WAKE_AND_CHECK";

    private static final int DEFAULT_INTERVAL = 1;
    private static final int MIN_INTERVAL = 1;
    private static final int MAX_INTERVAL = 15;

    private static final int DEFAULT_PAUSE_MINUTES = 30;

    private static final int MAX_RECOVERY_FAILURES = 10;

    private static final long WAKE_WAIT = 1200;
    private static final long SCREEN_READY_RETRY = 300;
    private static final int MAX_SCREEN_READY_ATTEMPTS = 10;
    private static final long SCREEN_STABLE_WAIT = 500;

    private static final long PANEL_READY_RETRY = 400;
    private static final int MAX_PANEL_READY_ATTEMPTS = 30;

    private static final long CLICK_WAIT = 700;

    private static final long CONNECTION_POLL_WAIT = 1000;
    private static final int MAX_CONNECTION_ATTEMPTS = 5;

    private static final int MAX_WIFI_ENABLE_ATTEMPTS = 3;

    private static final int MAX_MOBILE_ENABLE_ATTEMPTS = 3;
    private static final long MOBILE_VERIFY_WAIT = 700;

    private static final long CLOSE_WAIT = 700;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private SharedPreferences preferences;
    private ConnectivityManager connectivityManager;
    private WifiManager wifiManager;
    private PowerManager powerManager;
    private AlarmManager alarmManager;

    private PowerManager.WakeLock screenWakeLock;

    private boolean serviceReady = false;
    private boolean wifiHasInternet = false;
    private boolean mobileHasInternet = false;

    private boolean panelOpenedByApp = false;
    private boolean waitingForConnection = false;
    private boolean wakeReceiverRegistered = false;

    private boolean networkSettingsStarted = false;

    // تمنع احتساب دورة الاستعادة أكثر من مرة
    private boolean recoveryCycleActive = false;
    private boolean closeInProgress = false;

    private int panelReadyAttempts = 0;

    private BroadcastReceiver wakeReceiver;

    private final Runnable monitoringRunnable = this::runMonitoring;

    private final Runnable panelWaitRunnable =
            this::waitForPanelReady;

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

        alarmManager = (AlarmManager)
                getSystemService(ALARM_SERVICE);

        if (powerManager != null) {
            screenWakeLock = powerManager.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                            | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "SmartInternetKeeper:ScreenWake"
            );

            screenWakeLock.setReferenceCounted(false);
        }

        registerWakeReceiver();

        serviceReady = true;

        if (isMonitoringEnabled()) {
            scheduleWakeAlarm();
            handler.post(monitoringRunnable);
        } else {
            cancelWakeAlarm();
        }
    }

    private void registerWakeReceiver() {

        wakeReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {

                if (!ACTION_WAKE_AND_CHECK.equals(intent.getAction())) {
                    return;
                }

                if (!isMonitoringEnabled() || !serviceReady) {
                    return;
                }

                if (waitingForConnection) {
                    return;
                }

                handler.removeCallbacks(monitoringRunnable);
                handler.post(monitoringRunnable);
            }
        };

        IntentFilter filter = new IntentFilter(ACTION_WAKE_AND_CHECK);

        try {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(
                        wakeReceiver,
                        filter,
                        Context.RECEIVER_NOT_EXPORTED
                );
            } else {
                registerReceiver(wakeReceiver, filter);
            }

            wakeReceiverRegistered = true;

        } catch (Exception ignored) {
            wakeReceiverRegistered = false;
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {

        if (!panelOpenedByApp
                || !waitingForConnection
                || networkSettingsStarted) {
            return;
        }

        if (event == null) {
            return;
        }

        int eventType = event.getEventType();

        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED
                || eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {

            handler.removeCallbacks(panelWaitRunnable);
            handler.postDelayed(panelWaitRunnable, 100);
        }
    }

    @Override
    public void onInterrupt() {
        handler.removeCallbacks(monitoringRunnable);
        handler.removeCallbacks(panelWaitRunnable);
    }

    @Override
    public void onSharedPreferenceChanged(
            SharedPreferences sharedPreferences, String key) {

        if (KEY_MONITOR.equals(key)
                || KEY_INTERVAL.equals(key)
                || KEY_PAUSE.equals(key)) {

            handler.removeCallbacksAndMessages(null);

            releaseScreenWakeLock();

            waitingForConnection = false;
            panelOpenedByApp = false;
            networkSettingsStarted = false;
            panelReadyAttempts = 0;

            recoveryCycleActive = false;
            closeInProgress = false;

            if (isMonitoringEnabled() && serviceReady) {
                scheduleWakeAlarm();
                handler.post(monitoringRunnable);
            } else {
                cancelWakeAlarm();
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

    private int getPauseMinutes() {

        int value = preferences.getInt(
                KEY_PAUSE, DEFAULT_PAUSE_MINUTES);

        if (value != 30 && value != 45 && value != 60) {
            return DEFAULT_PAUSE_MINUTES;
        }

        return value;
    }

    private int getFailureCount() {

        if (preferences == null) return 0;

        return preferences.getInt(KEY_FAILURE_COUNT, 0);
    }

    private long getPauseUntil() {

        if (preferences == null) return 0;

        return preferences.getLong(KEY_PAUSE_UNTIL, 0);
    }

    private boolean isRecoveryPaused() {
        return System.currentTimeMillis() < getPauseUntil();
    }

    /*
     * تصفير حالة الإخفاقات عند عودة الإنترنت.
     */
    private void resetRecoveryState() {

        if (preferences == null) return;

        preferences.edit()
                .putInt(KEY_FAILURE_COUNT, 0)
                .putLong(KEY_PAUSE_UNTIL, 0)
                .apply();
    }

    /*
     * تسجيل إخفاق واحد فقط بعد انتهاء دورة الاستعادة.
     */
    private void registerRecoveryFailure() {

        if (preferences == null) return;

        int failures = getFailureCount() + 1;

        if (failures >= MAX_RECOVERY_FAILURES) {

            long pauseDuration =
                    getPauseMinutes() * 60L * 1000L;

            long pauseUntil =
                    System.currentTimeMillis() + pauseDuration;

            preferences.edit()
                    .putInt(KEY_FAILURE_COUNT, MAX_RECOVERY_FAILURES)
                    .putLong(KEY_PAUSE_UNTIL, pauseUntil)
                    .apply();

        } else {

            preferences.edit()
                    .putInt(KEY_FAILURE_COUNT, failures)
                    .apply();
        }
    }

    /*
     * إنهاء دورة الاستعادة.
     * يتم فحص الإنترنت فعلياً قبل تسجيل النجاح أو الإخفاق.
     */
    private void finishRecoveryCycle() {

        if (!recoveryCycleActive) {
            return;
        }

        recoveryCycleActive = false;

        inspectNetworks();

        if (wifiHasInternet || mobileHasInternet) {
            resetRecoveryState();
        } else {
            registerRecoveryFailure();
        }

        waitingForConnection = false;
        panelOpenedByApp = false;
        networkSettingsStarted = false;
        panelReadyAttempts = 0;
        closeInProgress = false;

        releaseScreenWakeLock();

        scheduleNextCheck();
    }

    private void scheduleWakeAlarm() {

        if (alarmManager == null || !isMonitoringEnabled()) {
            return;
        }

        try {
            Intent intent = new Intent(
                    this,
                    ScreenWakeTestReceiver.class
            );

            PendingIntent pendingIntent = PendingIntent.getBroadcast(
                    this,
                    7101,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT
                            | PendingIntent.FLAG_IMMUTABLE
            );

            long delay = getIntervalMinutes() * 60L * 1000L;

            long triggerAt = android.os.SystemClock.elapsedRealtime()
                    + delay;

            alarmManager.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    triggerAt,
                    pendingIntent
            );

        } catch (Exception ignored) {
        }
    }

    private void cancelWakeAlarm() {

        try {
            Intent intent = new Intent(
                    this,
                    ScreenWakeTestReceiver.class
            );

            PendingIntent pendingIntent = PendingIntent.getBroadcast(
                    this,
                    7101,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT
                            | PendingIntent.FLAG_IMMUTABLE
            );

            if (alarmManager != null) {
                alarmManager.cancel(pendingIntent);
            }

            pendingIntent.cancel();

        } catch (Exception ignored) {
        }
    }

    private void runMonitoring() {

        if (!serviceReady || !isMonitoringEnabled()) {
            return;
        }

        if (waitingForConnection) {
            return;
        }

        inspectNetworks();

        // إذا عاد الإنترنت، نصفر الإخفاقات ونلغي أي توقف.
        if (wifiHasInternet || mobileHasInternet) {

            resetRecoveryState();

            if (panelOpenedByApp) {
                closeQuickSettings();
            } else {
                scheduleNextCheck();
            }

            return;
        }

        /*
         * أثناء فترة التوقف:
         * نفحص الإنترنت فقط، ولا نفتح Quick Settings
         * ولا ننفذ أي تبديل للشبكات.
         */
        if (isRecoveryPaused()) {
            scheduleNextCheck();
            return;
        }

        /*
         * انتهت فترة التوقف وما زال الإنترنت مقطوعاً.
         * نبدأ دورة جديدة من المحاولات.
         */
        if (getPauseUntil() > 0) {
            preferences.edit()
                    .putInt(KEY_FAILURE_COUNT, 0)
                    .putLong(KEY_PAUSE_UNTIL, 0)
                    .apply();
        }

        // بداية دورة استعادة واحدة.
        recoveryCycleActive = true;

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

    /*
     * إيقاظ الشاشة أولاً، ثم انتظار استقرارها،
     * وبعد ذلك فتح Quick Settings.
     */
    private void wakeScreenAndOpenPanel() {

        if (screenWakeLock == null) {
            finishRecoveryCycle();
            return;
        }

        try {
            screenWakeLock.acquire(60000);

            waitingForConnection = true;
            panelOpenedByApp = false;
            networkSettingsStarted = false;
            panelReadyAttempts = 0;
            closeInProgress = false;

            handler.postDelayed(
                    () -> waitForScreenReady(0),
                    WAKE_WAIT
            );

        } catch (Exception ignored) {

            waitingForConnection = false;
            releaseScreenWakeLock();
            finishRecoveryCycle();
        }
    }

    private void waitForScreenReady(int attempt) {

        if (!isMonitoringEnabled()) {
            waitingForConnection = false;
            releaseScreenWakeLock();
            recoveryCycleActive = false;
            scheduleNextCheck();
            return;
        }

        boolean screenReady = powerManager == null
                || Build.VERSION.SDK_INT < 20
                || powerManager.isInteractive();

        if (!screenReady) {

            if (attempt < MAX_SCREEN_READY_ATTEMPTS) {
                handler.postDelayed(
                        () -> waitForScreenReady(attempt + 1),
                        SCREEN_READY_RETRY
                );
            } else {
                waitingForConnection = false;
                releaseScreenWakeLock();
                finishRecoveryCycle();
            }

            return;
        }

        handler.postDelayed(
                this::openQuickSettingsAfterScreenReady,
                SCREEN_STABLE_WAIT
        );
    }

    private void openQuickSettingsAfterScreenReady() {

        if (!isMonitoringEnabled() || !waitingForConnection) {
            waitingForConnection = false;
            releaseScreenWakeLock();
            finishRecoveryCycle();
            return;
        }

        boolean screenReady = powerManager == null
                || Build.VERSION.SDK_INT < 20
                || powerManager.isInteractive();

        if (!screenReady) {
            handler.postDelayed(
                    () -> waitForScreenReady(0),
                    SCREEN_READY_RETRY
            );
            return;
        }

        boolean opened = performGlobalAction(
                GLOBAL_ACTION_QUICK_SETTINGS
        );

        if (opened) {

            panelOpenedByApp = true;
            panelReadyAttempts = 0;

            handler.removeCallbacks(panelWaitRunnable);
            handler.postDelayed(
                    panelWaitRunnable,
                    PANEL_READY_RETRY
            );

        } else {

            waitingForConnection = false;
            panelOpenedByApp = false;
            releaseScreenWakeLock();
            finishRecoveryCycle();
        }
    }

    private void waitForPanelReady() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        if (!panelOpenedByApp
                || !waitingForConnection
                || networkSettingsStarted) {
            return;
        }

        AccessibilityNodeInfo root = getRootInActiveWindow();

        if (root == null) {

            if (panelReadyAttempts < MAX_PANEL_READY_ATTEMPTS) {

                panelReadyAttempts++;

                handler.postDelayed(
                        panelWaitRunnable,
                        PANEL_READY_RETRY
                );

                return;
            }

            closeQuickSettings();
            return;
        }

        networkSettingsStarted = true;

        handler.removeCallbacks(panelWaitRunnable);

        applyNetworkSettings();
    }

    private void applyNetworkSettings() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        setSwitchState(SwitchType.WIFI, true);

        handler.postDelayed(
                () -> verifyWifiEnabled(0),
                CLICK_WAIT
        );
    }

    private void verifyWifiEnabled(int attempt) {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        boolean enabled = isWifiEnabled();

        if (enabled) {

            handler.postDelayed(
                    () -> verifyWifiConnection(0),
                    CONNECTION_POLL_WAIT
            );

            return;
        }

        if (attempt < MAX_WIFI_ENABLE_ATTEMPTS - 1) {

            setSwitchState(SwitchType.WIFI, true);

            handler.postDelayed(
                    () -> verifyWifiEnabled(attempt + 1),
                    CLICK_WAIT
            );

            return;
        }

        activateMobileData();
    }

    private boolean isWifiEnabled() {

        if (wifiManager == null) return false;

        try {
            return wifiManager.isWifiEnabled();
        } catch (Exception ignored) {
            return false;
        }
    }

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

    private void activateMobileData() {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

        verifyMobileData(0);
    }

    private void verifyMobileData(int attempt) {

        if (!isMonitoringEnabled()) {
            closeQuickSettings();
            return;
        }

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

        if (target.isChecked()) {
            closeQuickSettings();
            return;
        }

        clickNodeOrParent(target);

        if (attempt < MAX_MOBILE_ENABLE_ATTEMPTS - 1) {

            handler.postDelayed(
                    () -> verifyMobileData(attempt + 1),
                    MOBILE_VERIFY_WAIT
            );

        } else {

            handler.postDelayed(
                    this::verifyMobileDataFinalCheck,
                    MOBILE_VERIFY_WAIT
            );
        }
    }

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

        closeQuickSettings();
    }

    private enum SwitchType {
        WIFI,
        MOBILE
    }

    private void setSwitchState(
            SwitchType type,
            boolean desiredState) {

        if (type == SwitchType.WIFI) {

            if (isWifiEnabled() == desiredState) {
                return;
            }
        }

        AccessibilityNodeInfo root = getRootInActiveWindow();

        if (root == null) return;

        AccessibilityNodeInfo target =
                findNetworkSwitch(root, type);

        if (target == null || !target.isCheckable()) return;

        if (type == SwitchType.MOBILE) {

            if (target.isChecked() != desiredState) {
                clickNodeOrParent(target);
            }

        } else {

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

        handler.removeCallbacks(panelWaitRunnable);

        if (closeInProgress) {
            return;
        }

        if (!panelOpenedByApp) {

            waitingForConnection = false;
            networkSettingsStarted = false;

            if (recoveryCycleActive) {
                finishRecoveryCycle();
            } else {
                releaseScreenWakeLock();
                scheduleNextCheck();
            }

            return;
        }

        closeInProgress = true;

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

            if (recoveryCycleActive) {
                finishRecoveryCycle();
            } else {

                panelOpenedByApp = false;
                waitingForConnection = false;
                networkSettingsStarted = false;
                panelReadyAttempts = 0;
                closeInProgress = false;

                releaseScreenWakeLock();
                scheduleNextCheck();
            }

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

            long delay = getIntervalMinutes() * 60L * 1000L;

            handler.postDelayed(monitoringRunnable, delay);

            scheduleWakeAlarm();

        } else {
            cancelWakeAlarm();
        }
    }

    @Override
    public void onDestroy() {

        serviceReady = false;

        handler.removeCallbacksAndMessages(null);

        releaseScreenWakeLock();

        cancelWakeAlarm();

        if (wakeReceiverRegistered && wakeReceiver != null) {
            try {
                unregisterReceiver(wakeReceiver);
            } catch (Exception ignored) {
            }
        }

        if (preferences != null) {
            preferences.unregisterOnSharedPreferenceChangeListener(this);
        }

        super.onDestroy();
    }
}
