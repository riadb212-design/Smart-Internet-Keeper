
package com.smart.internetkeeper;

import android.app.Activity;
import android.os.Bundle;
import android.content.Intent;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.*;

public class MainActivity extends Activity {

    private TextView statusText;
    private TextView intervalText;
    private Switch monitorSwitch;
    private Spinner intervalSpinner;

    private final String[] intervals = {
        "1 minute",
        "2 minutes",
        "5 minutes",
        "10 minutes",
        "15 minutes",
        "30 minutes"
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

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
        statusText.setText("Monitoring is OFF");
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
        intervalSpinner.setSelection(2);
        layout.addView(intervalSpinner);

        Button accessibilityButton = new Button(this);
        accessibilityButton.setText("Accessibility Settings");
        layout.addView(accessibilityButton);

        accessibilityButton.setOnClickListener(v ->
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        );

        monitorSwitch.setOnCheckedChangeListener((button, enabled) -> {
            statusText.setText(enabled
                ? "Monitoring is ON"
                : "Monitoring is OFF");
        });

        setContentView(layout);
    }
}
