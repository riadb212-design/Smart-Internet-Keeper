
package com.smart.internetkeeper;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

public class MainActivity extends Activity {

    private static final String PREFS_NAME = "InternetKeeperSettings";
    private static final String KEY_MONITOR = "monitor_enabled";
    private static final String KEY_INTERVAL = "interval_minutes";
    private static final String KEY_PAUSE = "pause_minutes";
    private static final String KEY_CONSENT = "accessibility_consent";

    private static final int NAVY = Color.rgb(13, 23, 40);
    private static final int CARD = Color.rgb(23, 42, 64);
    private static final int MUTED = Color.rgb(169, 190, 215);
    private static final int WHITE = Color.WHITE;
    private static final int CYAN = Color.rgb(86, 200, 255);
    private static final int GREEN = Color.rgb(67, 217, 163);

    private SharedPreferences preferences;

    private Switch monitorSwitch;
    private CheckBox consentCheckBox;
    private TextView protectionStatus;
    private TextView accessibilityStatus;
    private TextView monitorDescription;

    private Spinner intervalSpinner;
    private Spinner pauseSpinner;

    private boolean updatingInterface = false;
    private boolean isArabic;

    private final int[] intervalValues = {
            1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15
    };

    private final int[] pauseValues = {30, 45, 60};

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        preferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        isArabic = Locale.getDefault().getLanguage().equals("ar");

        buildInterface();
    }

    private void buildInterface() {

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(10), dp(16), dp(10));
        root.setBackgroundColor(NAVY);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);

        // HEADER
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, dp(10));

        TextView logo = new TextView(this);
        logo.setText("✓");
        logo.setTextSize(30);
        logo.setTextColor(CYAN);
        logo.setGravity(Gravity.CENTER);
        logo.setTypeface(null, Typeface.BOLD);
        logo.setBackground(roundBackground(
                Color.rgb(24, 59, 101), dp(13), 0
        ));

        LinearLayout.LayoutParams logoParams =
                new LinearLayout.LayoutParams(dp(46), dp(46));
        logoParams.setMarginEnd(dp(10));
        header.addView(logo, logoParams);

        LinearLayout titleGroup = new LinearLayout(this);
        titleGroup.setOrientation(LinearLayout.VERTICAL);

        TextView title = makeText(
                "Smart Internet Keeper", 20, WHITE, true
        );

        TextView subtitle = makeText(
                tr("Smart Network Protection",
                        "حماية ذكية للإنترنت"),
                12, MUTED, false
        );

        titleGroup.addView(title);
        titleGroup.addView(subtitle);

        header.addView(titleGroup,
                new LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        1
                ));

        root.addView(header);

        // PROTECTION STATUS
        LinearLayout statusCard = createCard();

        TextView shield = makeText("✓", 30, GREEN, true);
        shield.setGravity(Gravity.CENTER);
        statusCard.addView(shield);

        protectionStatus = makeText("", 19, WHITE, true);
        protectionStatus.setGravity(Gravity.CENTER);

        LinearLayout.LayoutParams statusParams =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                );

        statusParams.topMargin = dp(2);
        statusCard.addView(protectionStatus, statusParams);

        monitorDescription = makeText("", 12, MUTED, false);
        monitorDescription.setGravity(Gravity.CENTER);
        statusCard.addView(monitorDescription);

        root.addView(statusCard);

        // MONITORING SETTINGS
        addSectionTitle(root,
                tr("MONITORING SETTINGS", "إعدادات المراقبة"));

        LinearLayout settingsCard = createCard();

        LinearLayout settingsRow = new LinearLayout(this);
        settingsRow.setOrientation(LinearLayout.HORIZONTAL);
        settingsRow.setGravity(Gravity.CENTER_VERTICAL);

        // INTERVAL COLUMN
        LinearLayout intervalColumn = new LinearLayout(this);
        intervalColumn.setOrientation(LinearLayout.VERTICAL);

        addLabel(intervalColumn,
                tr("Monitoring interval", "مدة الفحص"));

        intervalSpinner = createSpinner();

        String[] intervalLabels = new String[15];

        for (int i = 0; i < intervalLabels.length; i++) {
            int minutes = i + 1;

            intervalLabels[i] = isArabic
                    ? minutes + (minutes == 1 ? " دقيقة" : " دقائق")
                    : minutes + (minutes == 1 ? " minute" : " minutes");
        }

        intervalSpinner.setAdapter(createSpinnerAdapter(intervalLabels));

        int savedInterval = preferences.getInt(KEY_INTERVAL, 1);

        intervalSpinner.setSelection(
                Math.max(0, Math.min(14, savedInterval - 1))
        );

        intervalColumn.addView(intervalSpinner, matchWrap());

        // PAUSE COLUMN
        LinearLayout pauseColumn = new LinearLayout(this);
        pauseColumn.setOrientation(LinearLayout.VERTICAL);

        addLabel(pauseColumn,
                tr("Battery saving pause", "توفير البطارية"));

        pauseSpinner = createSpinner();

        String[] pauseLabels = {
                tr("30 minutes", "30 دقيقة"),
                tr("45 minutes", "45 دقيقة"),
                tr("1 hour", "ساعة واحدة")
        };

        pauseSpinner.setAdapter(createSpinnerAdapter(pauseLabels));

        int savedPause = preferences.getInt(KEY_PAUSE, 30);

        pauseSpinner.setSelection(
                savedPause == 45 ? 1 : savedPause == 60 ? 2 : 0
        );

        pauseColumn.addView(pauseSpinner, matchWrap());

        LinearLayout.LayoutParams columnParams =
                new LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        1
                );

        columnParams.setMarginEnd(dp(8));
        settingsRow.addView(intervalColumn, columnParams);

        LinearLayout.LayoutParams pauseParams =
                new LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        1
                );

        settingsRow.addView(pauseColumn, pauseParams);

        settingsCard.addView(settingsRow);
        root.addView(settingsCard);

        intervalSpinner.setOnItemSelectedListener(
                new AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(
                            AdapterView<?> parent,
                            View view,
                            int position,
                            long id) {

                        preferences.edit()
                                .putInt(KEY_INTERVAL,
                                        intervalValues[position])
                                .apply();
                    }

                    @Override
                    public void onNothingSelected(
                            AdapterView<?> parent) {
                    }
                }
        );

        pauseSpinner.setOnItemSelectedListener(
                new AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(
                            AdapterView<?> parent,
                            View view,
                            int position,
                            long id) {

                        preferences.edit()
                                .putInt(KEY_PAUSE,
                                        pauseValues[position])
                                .apply();
                    }

                    @Override
                    public void onNothingSelected(
                            AdapterView<?> parent) {
                    }
                }
        );

        // AUTOMATIC MONITORING
        addSectionTitle(root,
                tr("AUTOMATIC MONITORING", "المراقبة التلقائية"));

        LinearLayout monitorCard = createCard();

        monitorSwitch = new Switch(this);
        monitorSwitch.setText(
                tr("Enable protection", "تفعيل الحماية")
        );
        monitorSwitch.setTextColor(WHITE);
        monitorSwitch.setTextSize(15);
        monitorSwitch.setPadding(0, dp(2), 0, dp(2));

        monitorCard.addView(monitorSwitch, matchWrap());

        root.addView(monitorCard);

        // ACCESSIBILITY
        addSectionTitle(root,
                tr("ACCESSIBILITY PERMISSION",
                        "صلاحية إمكانية الوصول"));

        LinearLayout accessibilityCard = createCard();

        LinearLayout accessibilityRow = new LinearLayout(this);
        accessibilityRow.setGravity(Gravity.CENTER_VERTICAL);
        accessibilityRow.setOrientation(LinearLayout.HORIZONTAL);

        TextView accessibilityIcon = makeText("♿", 24, CYAN, true);
        accessibilityRow.addView(accessibilityIcon);

        TextView accessibilityTitle = makeText(
                tr("Accessibility Service",
                        "خدمة إمكانية الوصول"),
                15, WHITE, true
        );

        LinearLayout.LayoutParams accessTitleParams =
                new LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        1
                );

        accessTitleParams.setMarginStart(dp(10));

        accessibilityRow.addView(
                accessibilityTitle, accessTitleParams
        );

        accessibilityCard.addView(accessibilityRow);

        accessibilityStatus = makeText("", 13, GREEN, true);
        accessibilityStatus.setPadding(0, dp(6), 0, dp(2));
        accessibilityCard.addView(accessibilityStatus);

        TextView disclosure = makeText(
                tr(
                        "Required for automatic network recovery. " +
                        "The service may open Quick Settings and interact " +
                        "with visible network controls. Information stays " +
                        "on this device.",
                        "مطلوبة لاستعادة اتصال الإنترنت تلقائياً. " +
                        "قد تفتح الخدمة الإعدادات السريعة وتتفاعل مع " +
                        "مفاتيح الشبكة الظاهرة. تبقى المعلومات على الهاتف."
                ),
                12, MUTED, false
        );

        disclosure.setLineSpacing(dp(2), 1.0f);
        disclosure.setPadding(0, dp(4), 0, dp(4));
        accessibilityCard.addView(disclosure);

        consentCheckBox = new CheckBox(this);
        consentCheckBox.setText(
                tr("I agree to Accessibility service use",
                        "أوافق على استخدام خدمة إمكانية الوصول")
        );
        consentCheckBox.setTextColor(WHITE);
        consentCheckBox.setTextSize(13);
        consentCheckBox.setPadding(0, 0, 0, 0);

        consentCheckBox.setButtonTintList(
                ColorStateList.valueOf(CYAN)
        );

        boolean consentGiven =
                preferences.getBoolean(KEY_CONSENT, false);

        consentCheckBox.setChecked(consentGiven);
        accessibilityCard.addView(consentCheckBox);

        // SMALL ACCESSIBILITY BUTTON
        TextView accessibilityButton = makeText(
                tr("OPEN ACCESSIBILITY SETTINGS",
                        "فتح إعدادات إمكانية الوصول"),
                13, Color.rgb(32, 32, 32), true
        );

        accessibilityButton.setGravity(Gravity.CENTER);

        // Reduced button padding
        accessibilityButton.setPadding(
                dp(10), dp(7), dp(10), dp(7)
        );

        accessibilityButton.setBackground(roundBackground(
                Color.rgb(213, 216, 215), dp(5), 0
        ));

        accessibilityButton.setElevation(dp(2));

        LinearLayout.LayoutParams buttonParams =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                );

        buttonParams.topMargin = dp(7);

        accessibilityCard.addView(
                accessibilityButton, buttonParams
        );

        root.addView(accessibilityCard);

        // CONSENT LISTENER
        consentCheckBox.setOnCheckedChangeListener(
                (button, checked) -> {

                    preferences.edit()
                            .putBoolean(KEY_CONSENT, checked)
                            .apply();

                    if (!checked && monitorSwitch.isChecked()) {
                        monitorSwitch.setChecked(false);
                    }
                }
        );

        accessibilityButton.setOnClickListener(view -> {

            if (!consentCheckBox.isChecked()) {
                Toast.makeText(
                        this,
                        tr("Please accept the consent first.",
                                "يرجى الموافقة أولاً."),
                        Toast.LENGTH_SHORT
                ).show();
                return;
            }

            try {
                startActivity(new Intent(
                        Settings.ACTION_ACCESSIBILITY_SETTINGS
                ));
            } catch (Exception e) {
                Toast.makeText(
                        this,
                        tr("Unable to open Accessibility settings.",
                                "تعذر فتح إعدادات إمكانية الوصول."),
                        Toast.LENGTH_SHORT
                ).show();
            }
        });

        // MONITOR SWITCH
        boolean enabled =
                preferences.getBoolean(KEY_MONITOR, false);

        monitorSwitch.setChecked(enabled);

        monitorSwitch.setOnCheckedChangeListener(
                (button, checked) -> {

                    if (updatingInterface) return;

                    if (checked) {

                        if (!consentCheckBox.isChecked()) {
                            monitorSwitch.setChecked(false);

                            Toast.makeText(
                                    this,
                                    tr("Please accept the consent first.",
                                            "يرجى الموافقة أولاً."),
                                    Toast.LENGTH_SHORT
                            ).show();
                            return;
                        }

                        if (!isAccessibilityEnabled()) {
                            monitorSwitch.setChecked(false);

                            Toast.makeText(
                                    this,
                                    tr("Enable Accessibility first.",
                                            "يجب تفعيل إمكانية الوصول أولاً."),
                                    Toast.LENGTH_LONG
                            ).show();
                            return;
                        }
                    }

                    preferences.edit()
                            .putBoolean(KEY_MONITOR, checked)
                            .apply();

                    updateStatus(checked);
                }
        );

        updateStatus(enabled);
        updateAccessibilityStatus();

        setContentView(root);
    }

    private void updateStatus(boolean enabled) {

        protectionStatus.setText(
                enabled
                        ? tr("Protection Active", "الحماية مفعّلة")
                        : tr("Protection Inactive", "الحماية متوقفة")
        );

        protectionStatus.setTextColor(
                enabled ? GREEN : MUTED
        );

        monitorDescription.setText(
                enabled
                        ? tr("Automatic monitoring is running",
                             "المراقبة التلقائية تعمل")
                        : tr("Automatic monitoring is disabled",
                             "المراقبة التلقائية متوقفة")
        );
    }

    private void updateAccessibilityStatus() {

        boolean enabled = isAccessibilityEnabled();

        accessibilityStatus.setText(
                enabled
                        ? tr("● ENABLED", "● مفعّلة")
                        : tr("● NOT ENABLED", "● غير مفعّلة")
        );

        accessibilityStatus.setTextColor(
                enabled ? GREEN : Color.rgb(255, 170, 110)
        );
    }

    private boolean isAccessibilityEnabled() {

        String enabledServices;

        try {
            enabledServices = Settings.Secure.getString(
                    getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            );
        } catch (Exception e) {
            return false;
        }

        if (enabledServices == null) return false;

        ComponentName component = new ComponentName(
                this,
                InternetAccessibilityService.class
        );

        String expected = component.flattenToString();

        for (String service : enabledServices.split(":")) {
            if (expected.equalsIgnoreCase(service)) {
                return true;
            }
        }

        return false;
    }

    private LinearLayout createCard() {

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);

        card.setPadding(
                dp(13), dp(9), dp(13), dp(9)
        );

        card.setBackground(roundBackground(
                CARD, dp(15), 0
        ));

        LinearLayout.LayoutParams params =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                );

        params.bottomMargin = dp(5);
        card.setLayoutParams(params);

        return card;
    }

    private void addSectionTitle(
            LinearLayout parent, String text) {

        TextView title = makeText(text, 13, MUTED, true);

        title.setPadding(
                0, dp(7), 0, dp(4)
        );

        parent.addView(title);
    }

    private void addLabel(
            LinearLayout parent, String text) {

        TextView label = makeText(text, 14, WHITE, true);

        label.setPadding(
                0, dp(2), 0, dp(5)
        );

        parent.addView(label);
    }

    private Spinner createSpinner() {

        Spinner spinner = new Spinner(this);

        spinner.setBackground(roundBackground(
                Color.rgb(31, 54, 78), dp(8), 0
        ));

        spinner.setPadding(
                dp(7), dp(1), dp(7), dp(1)
        );

        return spinner;
    }

    private ArrayAdapter<String> createSpinnerAdapter(
            String[] values) {

        return new ArrayAdapter<String>(
                this,
                android.R.layout.simple_spinner_item,
                values
        ) {
            @Override
            public View getView(
                    int position,
                    View convertView,
                    ViewGroup parent) {

                TextView text = new TextView(MainActivity.this);

                text.setText(getItem(position));
                text.setTextColor(WHITE);
                text.setTextSize(14);
                text.setPadding(
                        dp(5), dp(5), dp(5), dp(5)
                );

                return text;
            }

            @Override
            public View getDropDownView(
                    int position,
                    View convertView,
                    ViewGroup parent) {

                TextView text = new TextView(MainActivity.this);

                text.setText(getItem(position));
                text.setTextColor(WHITE);
                text.setTextSize(14);
                text.setPadding(
                        dp(14), dp(10), dp(14), dp(10)
                );

                text.setBackgroundColor(CARD);

                return text;
            }
        };
    }

    private TextView makeText(
            String value,
            float size,
            int color,
            boolean bold) {

        TextView text = new TextView(this);

        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);

        if (bold) {
            text.setTypeface(null, Typeface.BOLD);
        }

        return text;
    }

    private GradientDrawable roundBackground(
            int color, int radius, int strokeColor) {

        GradientDrawable drawable = new GradientDrawable();

        drawable.setColor(color);
        drawable.setCornerRadius(radius);

        if (strokeColor != 0) {
            drawable.setStroke(dp(1), strokeColor);
        }

        return drawable;
    }

    private LinearLayout.LayoutParams matchWrap() {

        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
    }

    private int dp(float value) {

        return (int) (value * getResources()
                .getDisplayMetrics().density + 0.5f);
    }

    private String tr(String english, String arabic) {
        return isArabic ? arabic : english;
    }

    @Override
    protected void onResume() {
        super.onResume();

        if (preferences == null) return;

        updateAccessibilityStatus();

        if (monitorSwitch != null) {

            boolean enabled =
                    preferences.getBoolean(KEY_MONITOR, false);

            updatingInterface = true;
            monitorSwitch.setChecked(enabled);
            updatingInterface = false;

            updateStatus(enabled);
        }
    }
}
