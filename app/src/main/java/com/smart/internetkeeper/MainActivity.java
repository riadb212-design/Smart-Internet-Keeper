
package com.smart.internetkeeper;

import android.app.Activity;
import android.os.Bundle;
import android.content.Intent;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.*;

import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.view.accessibility.AccessibilityManager;

import java.util.List;
import java.util.concurrent.TimeUnit;

public class MainActivity extends Activity {

    private TextView statusText;
    private Switch monitorSwitch;
    private Spinner intervalSpinner;
    private CheckBox consentCheckBox;
    private Button accessibilityButton;

    private SharedPreferences preferences;

    private final String[] intervals = {
            "15 minutes",
            "30 minutes",
            "1 hour",
            "2 hours",
            "6 hours",
            "12 hours"
    };

    private final int[] intervalValues = {
            15, 30, 60, 120, 360, 720
    };

    private static final String WORK_NAME =
            "SmartInternetMonitoring";

    private static final String INITIAL_CHECK_NAME =
            "SmartInternetInitialCheck";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        preferences = getSharedPreferences(
                "InternetKeeperSettings",
                MODE_PRIVATE
        );

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(32, 40, 32, 32);
        layout.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView title = new TextView(this);
        title.setText("Smart Internet Keeper");
        title.setTextSize(25);
        title.setGravity(Gravity.CENTER);
        layout.addView(title);

        TextView disclosure = new TextView(this);
        disclosure.setText(
                "ACCESSIBILITY SERVICE DISCLOSURE\n\n" +
                "This app can use Android Accessibility to attempt " +
                "to interact with visible network controls when " +
                "automatic monitoring is enabled and you have " +
                "given your consent.\n\n" +
                "The service may inspect visible screen text and " +
                "interface elements to identify network controls. " +
                "It may open the Quick Settings panel temporarily " +
                "and attempt to interact with Wi-Fi or mobile " +
                "network controls when the required conditions " +
                "are met.\n\n" +
                "The service does not send screen content to our " +
                "servers. Network monitoring information is stored " +
                "locally on this device.\n\n" +
                "You can revoke your consent here or disable the " +
                "Accessibility service at any time in Android Settings.\n\n" +
                "Android may restrict or prevent some actions."
        );
        disclosure.setTextSize(15);
        disclosure.setPadding(0, 30, 0, 20);
        layout.addView(disclosure);

        consentCheckBox = new CheckBox(this);
        consentCheckBox.setText(
                "I have read and agree to the Accessibility service use."
        );

        boolean consentGiven = preferences.getBoolean(
                "accessibility_consent", false
        );

        consentCheckBox.setChecked(consentGiven);
        layout.addView(consentCheckBox);

        accessibilityButton = new Button(this);
        accessibilityButton.setText(
                "Open Accessibility Settings"
        );
        layout.addView(accessibilityButton);

        accessibilityButton.setOnClickListener(view -> {

            if (!consentCheckBox.isChecked()) {
                Toast.makeText(
                        this,
                        "Please accept the disclosure first.",
                        Toast.LENGTH_LONG
                ).show();
                return;
            }

            preferences.edit()
                    .putBoolean("accessibility_consent", true)
                    .apply();

            startActivity(
                    new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            );
        });

        consentCheckBox.setOnCheckedChangeListener(
                (button, checked) -> {

                    preferences.edit()
                            .putBoolean(
                                    "accessibility_consent",
                                    checked
                            )
                            .apply();

                    if (!checked) {
                        monitorSwitch.setChecked(false);
                        stopMonitoring();
                    }
                }
        );

        TextView separator = new TextView(this);
        separator.setText(
                "--------------------------------"
        );
        separator.setPadding(0, 20, 0, 20);
        layout.addView(separator);

        statusText = new TextView(this);
        statusText.setTextSize(18);
        statusText.setPadding(0, 15, 0, 25);
        layout.addView(statusText);

        monitorSwitch = new Switch(this);
        monitorSwitch.setText("Enable automatic monitoring");
        layout.addView(monitorSwitch);

        TextView intervalLabel = new TextView(this);
        intervalLabel.setText("Monitoring interval");
        intervalLabel.setTextSize(18);
        intervalLabel.setPadding(0, 30, 0, 10);
        layout.addView(intervalLabel);

        intervalSpinner = new Spinner(this);

        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this,
                android.R.layout.simple_spinner_item,
                intervals
        );

        adapter.setDropDownViewResource(
                android.R.layout.simple_spinner_dropdown_item
        );

        intervalSpinner.setAdapter(adapter);

        int savedInterval = preferences.getInt(
                "interval_minutes", 15
        );

        int selectedIndex = 0;

        for (int i = 0; i < intervalValues.length; i++) {
            if (intervalValues[i] == savedInterval) {
                selectedIndex = i;
                break;
            }
        }

        intervalSpinner.setSelection(selectedIndex);

        boolean enabled = preferences.getBoolean(
                "monitor_enabled", false
        );

        if (!consentGiven) {
            enabled = false;

            preferences.edit()
                    .putBoolean("monitor_enabled", false)
                    .apply();
        }

        monitorSwitch.setChecked(enabled);
        updateStatus(enabled);

        monitorSwitch.setOnCheckedChangeListener(
                (button, isEnabled) -> {

                    if (isEnabled &&
                            !preferences.getBoolean(
                                    "accessibility_consent",
                                    false)) {

                        monitorSwitch.setChecked(false);

                        Toast.makeText(
                                this,
                                "Please accept the Accessibility disclosure first.",
                                Toast.LENGTH_LONG
                        ).show();

                        return;
                    }

                    preferences.edit()
                            .putBoolean("monitor_enabled", isEnabled)
                            .apply();

                    if (isEnabled) {
                        scheduleMonitoring();
                    } else {
                        stopMonitoring();
                    }

                    updateStatus(isEnabled);
                }
        );

        intervalSpinner.setOnItemSelectedListener(
                new android.widget.AdapterView.OnItemSelectedListener() {

                    @Override
                    public void onItemSelected(
                            android.widget.AdapterView<?> parent,
                            android.view.View view,
                            int position,
                            long id) {

                        int minutes = intervalValues[position];

                        preferences.edit()
                                .putInt("interval_minutes", minutes)
                                .apply();

                        if (monitorSwitch.isChecked()) {
                            scheduleMonitoring();
                        }
                    }

                    @Override
                    public void onNothingSelected(
                            android.widget.AdapterView<?> parent) {
                    }
                }
        );

        setContentView(layout);

        if (enabled) {
            scheduleMonitoring();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();

        if (monitorSwitch != null) {
            boolean enabled = preferences.getBoolean(
                    "monitor_enabled", false
            );

            monitorSwitch.setChecked(enabled);
            updateStatus(enabled);
        }
    }

    private void scheduleMonitoring() {

        int minutes = preferences.getInt(
                "interval_minutes", 15
        );

        Constraints constraints =
                new Constraints.Builder()
                        .setRequiredNetworkType(
                                NetworkType.NOT_REQUIRED
                        )
                        .build();

        PeriodicWorkRequest periodicRequest =
                new PeriodicWorkRequest.Builder(
                        InternetMonitorWorker.class,
                        minutes,
                        TimeUnit.MINUTES
                )
                        .setConstraints(constraints)
                        .build();

        WorkManager.getInstance(this)
                .enqueueUniquePeriodicWork(
                        WORK_NAME,
                        ExistingPeriodicWorkPolicy.UPDATE,
                        periodicRequest
                );

        OneTimeWorkRequest initialCheck =
                new OneTimeWorkRequest.Builder(
                        InternetMonitorWorker.class
                )
                        .setConstraints(constraints)
                        .build();

        WorkManager.getInstance(this)
                .enqueueUniqueWork(
                        INITIAL_CHECK_NAME,
                        ExistingWorkPolicy.REPLACE,
                        initialCheck
                );
    }

    private void stopMonitoring() {

        WorkManager.getInstance(this)
                .cancelUniqueWork(WORK_NAME);

        WorkManager.getInstance(this)
                .cancelUniqueWork(INITIAL_CHECK_NAME);
    }

    private void updateStatus(boolean enabled) {

        statusText.setText(
                enabled
                        ? "Monitoring is ON"
                        : "Monitoring is OFF"
        );
    }
}
