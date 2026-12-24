
package com.smart.internetkeeper;

import android.app.Activity;
import android.os.Bundle;
import android.content.Intent;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.*;

public class MainActivity extends Activity {

    private TextView statusText;
    private Switch monitorSwitch;
    private Spinner intervalSpinner;

    private SharedPreferences preferences;

    private final String[] intervals = {
        "1 minute",
        "2 minutes",
        "5 minutes",
        "10 minutes",
        "15 minutes",
        "30 minutes"
    };

    private final int[] intervalValues = {
        1, 2, 5, 10, 15, 30
    };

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
            "interval_minutes", 5
        );

        int selectedIndex = 2;

        for (int i = 0; i < intervalValues.length; i++) {
            if (intervalValues[i] == savedInterval) {
                selectedIndex = i;
                break;
            }
        }

        intervalSpinner.setSelection(selectedIndex);
        layout.addView(intervalSpinner);

        Button accessibilityButton = new Button(this);
        accessibilityButton.setText("Accessibility Settings");
        layout.addView(accessibilityButton);

        accessibilityButton.setOnClickListener(v ->
            startActivity(
                new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            )
        );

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
                    long id
                ) {
                    preferences.edit()
                        .putInt(
                            "interval_minutes",
                            intervalValues[position]
                        )
                        .apply();
                }

                @Override
                public void onNothingSelected(
                    android.widget.AdapterView<?> parent
                ) {}
            }
        );

        setContentView(layout);
    }

    private void updateStatus(boolean enabled) {
        statusText.setText(
            enabled ? "Monitoring is ON" : "Monitoring is OFF"
        );
    }
}
