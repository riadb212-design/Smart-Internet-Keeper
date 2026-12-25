
package com.smart.internetkeeper;

import android.app.Activity;
import android.os.Bundle;
import android.content.Intent;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.*;

import androidx.work.WorkManager;

public class MainActivity extends Activity {

    private TextView statusText;
    private Switch monitorSwitch;
    private Spinner intervalSpinner;
    private CheckBox consentCheckBox;

    private SharedPreferences preferences;

    private final String[] intervals = {
            "1 minute",
            "2 minutes",
            "3 minutes",
            "4 minutes",
            "5 minutes",
            "6 minutes",
            "7 minutes",
            "8 minutes",
            "9 minutes",
            "10 minutes",
            "11 minutes",
            "12 minutes",
            "13 minutes",
            "14 minutes",
            "15 minutes"
    };

    private final int[] intervalValues = {
            1, 2, 3, 4, 5,
            6, 7, 8, 9, 10,
            11, 12, 13, 14, 15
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

        // Cancel old WorkManager tasks.
        WorkManager.getInstance(this)
                .cancelUniqueWork(WORK_NAME);

        WorkManager.getInstance(this)
                .cancelUniqueWork(INITIAL_CHECK_NAME);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(24, 24, 24, 32);

        TextView title = new TextView(this);
        title.setText("Smart Internet Keeper");
        title.setTextSize(25);
        title.setGravity(Gravity.CENTER);
        layout.addView(title);

        TextView intervalLabel = new TextView(this);
        intervalLabel.setText("Monitoring interval");
        intervalLabel.setTextSize(18);
        intervalLabel.setPadding(0, 24, 0, 8);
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
                "interval_minutes", 1
        );

        int selectedIndex = Math.max(
                0, Math.min(14, savedInterval - 1)
        );

        intervalSpinner.setSelection(selectedIndex);

        layout.addView(
                intervalSpinner,
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                )
        );

        intervalSpinner.setOnItemSelectedListener(
                new AdapterView.OnItemSelectedListener() {

                    @Override
                    public void onItemSelected(
                            AdapterView<?> parent,
                            View view,
                            int position,
                            long id) {

                        int minutes = intervalValues[position];

                        preferences.edit()
                                .putInt("interval_minutes", minutes)
                                .apply();
                    }

                    @Override
                    public void onNothingSelected(
                            AdapterView<?> parent) {
                    }
                }
        );

        monitorSwitch = new Switch(this);
        monitorSwitch.setText(
                "Enable automatic monitoring"
        );
        monitorSwitch.setTextSize(16);
        monitorSwitch.setPadding(0, 20, 0, 20);
        layout.addView(monitorSwitch);

        statusText = new TextView(this);
        statusText.setTextSize(16);
        layout.addView(statusText);

        boolean consentGiven = preferences.getBoolean(
                "accessibility_consent", false
        );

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
                                "Please accept the disclosure first.",
                                Toast.LENGTH_LONG
                        ).show();

                        return;
                    }

                    preferences.edit()
                            .putBoolean("monitor_enabled", isEnabled)
                            .apply();

                    updateStatus(isEnabled);
                }
        );

        TextView disclosureTitle = new TextView(this);
        disclosureTitle.setText(
                "ACCESSIBILITY SERVICE DISCLOSURE"
        );
        disclosureTitle.setTextSize(17);
        disclosureTitle.setPadding(0, 24, 0, 12);
        layout.addView(disclosureTitle);

        TextView disclosure = new TextView(this);
        disclosure.setText(
                "This app uses Android Accessibility Service " +
                "to support background internet monitoring " +
                "when monitoring is enabled and you have " +
                "given your consent.\n\n" +

                "The service checks network availability " +
                "at the interval selected in the app.\n\n" +

                "This version does not open Quick Settings " +
                "or interact with visible network controls.\n\n" +

                "Network monitoring information is stored " +
                "locally on this device and is not sent " +
                "to our servers.\n\n" +

                "You can revoke your consent here or disable " +
                "the Accessibility service at any time " +
                "in Android Settings."
        );

        disclosure.setTextSize(15);
        layout.addView(disclosure);

        consentCheckBox = new CheckBox(this);
        consentCheckBox.setText(
                "I have read and agree to the Accessibility service use."
        );
        consentCheckBox.setChecked(consentGiven);
        consentCheckBox.setPadding(0, 16, 0, 16);
        layout.addView(consentCheckBox);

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

                        preferences.edit()
                                .putBoolean("monitor_enabled", false)
                                .apply();

                        updateStatus(false);
                    }
                }
        );

        Button accessibilityButton = new Button(this);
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

            startActivity(
                    new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            );
        });

        ScrollView scrollView = new ScrollView(this);
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(true);
        scrollView.addView(layout);

        setContentView(scrollView);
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

    private void updateStatus(boolean enabled) {

        statusText.setText(
                enabled
                        ? "Monitoring is ON"
                        : "Monitoring is OFF"
        );
    }
}
