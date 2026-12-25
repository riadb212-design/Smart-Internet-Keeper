
package com.smart.internetkeeper;

import android.accessibilityservice.AccessibilityService;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

public class InternetAccessibilityService extends AccessibilityService {

    private static final String PREFS = "InternetKeeperSettings";

    private static final long PANEL_DELAY = 2000;
    private static final long CLOSE_DELAY = 1000;

    private static final String FILE_NAME =
            "InternetKeeper_Diagnostic.txt";

    private Handler handler;
    private SharedPreferences preferences;
    private ConnectivityManager connectivityManager;

    private boolean running = false;
    private boolean waitingForQuickSettings = false;
    private boolean diagnosticSaved = false;

    private boolean wifiCallbackRegistered = false;
    private boolean mobileCallbackRegistered = false;

    private ConnectivityManager.NetworkCallback wifiCallback;
    private ConnectivityManager.NetworkCallback mobileCallback;

    // ------------------------------------
    // Monitoring task
    // ------------------------------------

    private final Runnable monitorTask = new Runnable() {
        @Override
        public void run() {

            if (!running) return;

            if (isMonitoringAllowed()) {
                checkConnections();
            }

            int minutes = preferences.getInt(
                    "interval_minutes", 1
            );

            minutes = Math.max(1, Math.min(15, minutes));

            handler.postDelayed(
                    this,
                    TimeUnit.MINUTES.toMillis(minutes)
            );
        }
    };

    // ------------------------------------
    // Preference changes
    // ------------------------------------

    private final SharedPreferences.OnSharedPreferenceChangeListener
            preferenceListener = (sharedPreferences, key) -> {

        if (handler == null || !running) return;

        if ("interval_minutes".equals(key)
                || "monitor_enabled".equals(key)) {

            handler.removeCallbacks(monitorTask);

            if (isMonitoringAllowed()) {
                handler.post(monitorTask);
            }
        }
    };

    // ------------------------------------
    // Diagnostic task
    // ------------------------------------

    private final Runnable diagnosticTask = new Runnable() {
        @Override
        public void run() {

            if (!isMonitoringAllowed()) {
                closeQuickSettings();
                return;
            }

            AccessibilityNodeInfo root =
                    getRootInActiveWindow();

            String report = createDiagnosticReport(root);

            boolean saved = saveDiagnosticReport(report);

            if (!saved) {
                report += "\n\nREPORT_SAVE_STATUS: FAILED";
            }

            closeQuickSettingsDelayed();
        }
    };

    // ------------------------------------
    // Service connection
    // ------------------------------------

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();

        preferences = getSharedPreferences(
                PREFS,
                Context.MODE_PRIVATE
        );

        handler = new Handler(Looper.getMainLooper());

        connectivityManager = (ConnectivityManager)
                getSystemService(Context.CONNECTIVITY_SERVICE);

        preferences.registerOnSharedPreferenceChangeListener(
                preferenceListener
        );

        running = true;

        registerNetworkMonitoring();

        handler.post(monitorTask);
    }

    private boolean isMonitoringAllowed() {

        return running
                && preferences != null
                && preferences.getBoolean(
                        "monitor_enabled", false)
                && preferences.getBoolean(
                        "accessibility_consent", false);
    }

    // ------------------------------------
    // Connection checking
    // ------------------------------------

    private void checkConnections() {

        if (!isMonitoringAllowed()) return;

        if (waitingForQuickSettings) return;

        if (hasValidatedWifi() || hasValidatedMobile()) {
            return;
        }

        if (wasRecentlyAttempted()) {
            return;
        }

        saveAttempt();

        diagnosticSaved = false;

        openQuickSettings();
    }

    private boolean hasValidatedWifi() {

        return hasValidatedTransport(
                NetworkCapabilities.TRANSPORT_WIFI
        );
    }

    private boolean hasValidatedMobile() {

        return hasValidatedTransport(
                NetworkCapabilities.TRANSPORT_CELLULAR
        );
    }

    private boolean hasValidatedTransport(int transport) {

        if (connectivityManager == null) return false;

        try {

            for (Network network :
                    connectivityManager.getAllNetworks()) {

                NetworkCapabilities capabilities =
                        connectivityManager.getNetworkCapabilities(
                                network
                        );

                if (capabilities == null) continue;

                boolean correctTransport =
                        capabilities.hasTransport(transport);

                boolean internet =
                        capabilities.hasCapability(
                                NetworkCapabilities.NET_CAPABILITY_INTERNET
                        );

                boolean validated =
                        capabilities.hasCapability(
                                NetworkCapabilities.NET_CAPABILITY_VALIDATED
                        );

                if (correctTransport && internet && validated) {
                    return true;
                }
            }

        } catch (RuntimeException ignored) {
        }

        return false;
    }

    // ------------------------------------
    // Retry protection
    // ------------------------------------

    private long getRetryLimit() {

        int minutes = preferences.getInt(
                "interval_minutes", 1
        );

        minutes = Math.max(1, Math.min(15, minutes));

        return TimeUnit.MINUTES.toMillis(minutes);
    }

    private boolean wasRecentlyAttempted() {

        long last = preferences.getLong(
                "last_diagnostic_attempt", 0
        );

        return System.currentTimeMillis() - last
                < getRetryLimit();
    }

    private void saveAttempt() {

        preferences.edit()
                .putLong(
                        "last_diagnostic_attempt",
                        System.currentTimeMillis()
                )
                .apply();
    }

    // ------------------------------------
    // Open Quick Settings
    // ------------------------------------

    private void openQuickSettings() {

        if (!isMonitoringAllowed()) return;

        if (waitingForQuickSettings) return;

        waitingForQuickSettings = true;

        boolean opened = performGlobalAction(
                GLOBAL_ACTION_QUICK_SETTINGS
        );

        if (!opened) {

            waitingForQuickSettings = false;
            return;
        }

        handler.postDelayed(
                diagnosticTask,
                PANEL_DELAY
        );
    }

    private void closeQuickSettingsDelayed() {

        handler.postDelayed(
                this::closeQuickSettings,
                CLOSE_DELAY
        );
    }

    private void closeQuickSettings() {

        if (waitingForQuickSettings) {
            performGlobalAction(GLOBAL_ACTION_BACK);
        }

        waitingForQuickSettings = false;
    }

    // ------------------------------------
    // Create diagnostic report
    // ------------------------------------

    private String createDiagnosticReport(
            AccessibilityNodeInfo root) {

        StringBuilder report = new StringBuilder();

        String date = new SimpleDateFormat(
                "yyyy-MM-dd HH:mm:ss",
                Locale.ROOT
        ).format(new Date());

        report.append("SMART INTERNET KEEPER\n");
        report.append("ACCESSIBILITY DIAGNOSTIC\n");
        report.append("Date: ").append(date).append("\n");
        report.append("--------------------------------\n");

        if (root == null) {

            report.append(
                    "ROOT_STATUS: NULL\n"
            );

            return report.toString();
        }

        report.append("ROOT_STATUS: AVAILABLE\n");

        CharSequence packageName = root.getPackageName();

        if (packageName != null) {
            report.append("PACKAGE: ")
                    .append(packageName)
                    .append("\n");
        }

        report.append("\n");
        report.append("MATCHED NETWORK ELEMENTS\n");
        report.append("--------------------------------\n");

        int count = scanTree(
                root,
                report,
                0
        );

        report.append("\n");
        report.append("--------------------------------\n");
        report.append("MATCHED_ELEMENTS: ")
                .append(count)
                .append("\n");

        if (count == 0) {
            report.append(
                    "No Wi-Fi or Mobile Data elements were identified.\n"
            );
        }

        report.append(
                "\nNo button was clicked during this diagnostic.\n"
        );

        return report.toString();
    }

    // ------------------------------------
    // Scan Accessibility tree
    // ------------------------------------

    private int scanTree(
            AccessibilityNodeInfo node,
            StringBuilder report,
            int depth) {

        if (node == null || depth > 40) {
            return 0;
        }

        int count = 0;

        if (isNetworkElement(node)) {

            count++;

            report.append("\n");
            report.append("NETWORK ELEMENT\n");

            appendNodeDetails(
                    report,
                    node,
                    "MATCH"
            );

            AccessibilityNodeInfo parent = node.getParent();

            for (int i = 1; i <= 3 && parent != null; i++) {

                report.append("\nPARENT LEVEL ")
                        .append(i)
                        .append("\n");

                appendNodeDetails(
                        report,
                        parent,
                        "PARENT"
                );

                parent = parent.getParent();
            }
        }

        for (int i = 0; i < node.getChildCount(); i++) {

            AccessibilityNodeInfo child = node.getChild(i);

            count += scanTree(
                    child,
                    report,
                    depth + 1
            );
        }

        return count;
    }

    // ------------------------------------
    // Identify network elements
    // ------------------------------------

    private boolean isNetworkElement(
            AccessibilityNodeInfo node) {

        String combined = getNodeInformation(node)
                .toLowerCase(Locale.ROOT);

        return containsWifiKeyword(combined)
                || containsMobileKeyword(combined);
    }

    private boolean containsWifiKeyword(String value) {

        return value.contains("wi-fi")
                || value.contains("wifi")
                || value.contains("wlan")
                || value.contains("واي فاي")
                || value.contains("وايفاي")
                || value.contains("sans fil");
    }

    private boolean containsMobileKeyword(String value) {

        return value.contains("mobile data")
                || value.contains("mobile network")
                || value.contains("cellular data")
                || value.contains("cellulardata")
                || value.contains("mobiledata")
                || value.contains("données mobiles")
                || value.contains("données cellulaires")
                || value.contains("بيانات الهاتف")
                || value.contains("بيانات الجوال")
                || value.contains("بيانات المحمول")
                || value.contains("datos móviles")
                || value.contains("datos celulares")
                || value.contains("dados móveis")
                || value.contains("mobilfunkdaten")
                || value.contains("mobiele gegevens")
                || value.contains("dati mobili");
    }

    // ------------------------------------
    // Node information
    // ------------------------------------

    private String getNodeInformation(
            AccessibilityNodeInfo node) {

        StringBuilder result = new StringBuilder();

        CharSequence text = node.getText();

        CharSequence description =
                node.getContentDescription();

        String id = node.getViewIdResourceName();

        if (text != null) {
            result.append(text).append(" ");
        }

        if (description != null) {
            result.append(description).append(" ");
        }

        if (id != null) {
            result.append(id).append(" ");
        }

        return result.toString();
    }

    // ------------------------------------
    // Append node details
    // ------------------------------------

    private void appendNodeDetails(
            StringBuilder report,
            AccessibilityNodeInfo node,
            String type) {

        report.append("TYPE: ")
                .append(type)
                .append("\n");

        report.append("CLASS: ")
                .append(node.getClassName())
                .append("\n");

        report.append("TEXT: ")
                .append(node.getText())
                .append("\n");

        report.append("DESCRIPTION: ")
                .append(node.getContentDescription())
                .append("\n");

        report.append("VIEW_ID: ")
                .append(node.getViewIdResourceName())
                .append("\n");

        report.append("CLICKABLE: ")
                .append(node.isClickable())
                .append("\n");

        report.append("CHECKABLE: ")
                .append(node.isCheckable())
                .append("\n");

        report.append("CHECKED: ")
                .append(node.isChecked())
                .append("\n");

        report.append("SELECTED: ")
                .append(node.isSelected())
                .append("\n");

        report.append("ENABLED: ")
                .append(node.isEnabled())
                .append("\n");

        if (Build.VERSION.SDK_INT >= 30) {

            report.append("STATE_DESCRIPTION: ")
                    .append(node.getStateDescription())
                    .append("\n");
        }
    }

    // ------------------------------------
    // Save report to Downloads
    // ------------------------------------

    private boolean saveDiagnosticReport(String report) {

        if (Build.VERSION.SDK_INT >= 29) {

            return saveToPublicDownloads(report);
        }

        return saveToAppDownloads(report);
    }

    private boolean saveToPublicDownloads(String report) {

        android.content.ContentResolver resolver =
                getContentResolver();

        Uri collection =
                MediaStore.Downloads.EXTERNAL_CONTENT_URI;

        String relativePath =
                Environment.DIRECTORY_DOWNLOADS + "/";

        try {

            // Remove the previous report with the same name.
            String selection =
                    MediaStore.MediaColumns.DISPLAY_NAME + "=? AND "
                    + MediaStore.MediaColumns.RELATIVE_PATH + "=?";

            String[] selectionArgs = {
                    FILE_NAME,
                    relativePath
            };

            try (Cursor cursor = resolver.query(
                    collection,
                    new String[]{
                            MediaStore.MediaColumns._ID
                    },
                    selection,
                    selectionArgs,
                    null)) {

                if (cursor != null) {

                    while (cursor.moveToNext()) {

                        long id = cursor.getLong(0);

                        Uri oldFile = Uri.withAppendedPath(
                                collection,
                                String.valueOf(id)
                        );

                        resolver.delete(
                                oldFile,
                                null,
                                null
                        );
                    }
                }
            }

            ContentValues values = new ContentValues();

            values.put(
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    FILE_NAME
            );

            values.put(
                    MediaStore.MediaColumns.MIME_TYPE,
                    "text/plain"
            );

            values.put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    relativePath
            );

            Uri fileUri = resolver.insert(
                    collection,
                    values
            );

            if (fileUri == null) {
                return false;
            }

            try (OutputStream output =
                         resolver.openOutputStream(fileUri)) {

                if (output == null) {
                    return false;
                }

                output.write(
                        report.getBytes(StandardCharsets.UTF_8)
                );

                output.flush();

                return true;
            }

        } catch (Exception ignored) {

            return false;
        }
    }

    private boolean saveToAppDownloads(String report) {

        try {

            File directory = getExternalFilesDir(
                    Environment.DIRECTORY_DOWNLOADS
            );

            if (directory == null) {
                return false;
            }

            if (!directory.exists() && !directory.mkdirs()) {
                return false;
            }

            File file = new File(
                    directory,
                    FILE_NAME
            );

            try (FileOutputStream output =
                         new FileOutputStream(file)) {

                output.write(
                        report.getBytes(StandardCharsets.UTF_8)
                );

                output.flush();

                return true;
            }

        } catch (Exception ignored) {

            return false;
        }
    }

    // ------------------------------------
    // Network callbacks
    // ------------------------------------

    private void registerNetworkMonitoring() {

        if (connectivityManager == null) return;

        NetworkRequest wifiRequest =
                new NetworkRequest.Builder()
                        .addCapability(
                                NetworkCapabilities.NET_CAPABILITY_INTERNET
                        )
                        .addTransportType(
                                NetworkCapabilities.TRANSPORT_WIFI
                        )
                        .build();

        NetworkRequest mobileRequest =
                new NetworkRequest.Builder()
                        .addCapability(
                                NetworkCapabilities.NET_CAPABILITY_INTERNET
                        )
                        .addTransportType(
                                NetworkCapabilities.TRANSPORT_CELLULAR
                        )
                        .build();

        wifiCallback =
                new ConnectivityManager.NetworkCallback() {};

        mobileCallback =
                new ConnectivityManager.NetworkCallback() {};

        try {

            connectivityManager.registerNetworkCallback(
                    wifiRequest,
                    wifiCallback
            );

            wifiCallbackRegistered = true;

        } catch (RuntimeException ignored) {
        }

        try {

            connectivityManager.registerNetworkCallback(
                    mobileRequest,
                    mobileCallback
            );

            mobileCallbackRegistered = true;

        } catch (RuntimeException ignored) {
        }
    }

    // ------------------------------------
    // Accessibility lifecycle
    // ------------------------------------

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // No screen content is displayed or uploaded.
    }

    @Override
    public void onInterrupt() {

        if (handler != null) {

            handler.removeCallbacks(diagnosticTask);
        }

        if (waitingForQuickSettings) {
            performGlobalAction(GLOBAL_ACTION_BACK);
        }

        waitingForQuickSettings = false;
    }

    @Override
    public void onDestroy() {

        running = false;

        if (preferences != null) {

            preferences.unregisterOnSharedPreferenceChangeListener(
                    preferenceListener
            );
        }

        if (handler != null) {

            handler.removeCallbacks(monitorTask);
            handler.removeCallbacks(diagnosticTask);
            handler.removeCallbacksAndMessages(null);
        }

        if (connectivityManager != null) {

            if (wifiCallbackRegistered && wifiCallback != null) {

                try {
                    connectivityManager.unregisterNetworkCallback(
                            wifiCallback
                    );
                } catch (RuntimeException ignored) {
                }
            }

            if (mobileCallbackRegistered && mobileCallback != null) {

                try {
                    connectivityManager.unregisterNetworkCallback(
                            mobileCallback
                    );
                } catch (RuntimeException ignored) {
                }
            }
        }

        super.onDestroy();
    }
}
