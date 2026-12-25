
package com.smart.internetkeeper;

import android.app.Activity;
import android.os.Bundle;
import android.content.SharedPreferences;
import android.view.Gravity;
import android.widget.*;

import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import java.util.concurrent.TimeUnit;

public class MainActivity extends Activity {

    private TextView statusText;
    private Switch monitorSwitch;
    private Spinner intervalSpinner;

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

        statusText = new TextView(this);
        statusText.setTextSize(18);
        statusText.setPadding(0, 35, 0, 25);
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

        monitorSwitch.setChecked(enabled);
        updateStatus(enabled);

        monitorSwitch.setOnCheckedChangeListener(
                (button, isEnabled) -> {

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
