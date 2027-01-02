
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
import android.widget.ScrollView;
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
    private static final int FIELD = Color.rgb(31, 54, 78);
    private static final int MUTED = Color.rgb(169, 190, 215);
    private static final int WHITE = Color.WHITE;
    private static final int CYAN = Color.rgb(86, 200, 255);
    private static final int GREEN = Color.rgb(67, 217, 163);
    private static final int ORANGE = Color.rgb(255, 170, 110);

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
            1, 2, 3, 4, 5, 6, 7, 8,
            9, 10, 11, 12, 13, 14, 15
    };

    private final int[] pauseValues = {30, 45, 60};

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        preferences = getSharedPreferences(
                PREFS_NAME,
                MODE_PRIVATE
        );

        isArabic = Locale.getDefault()
                .getLanguage()
                .equals("ar");

        buildInterface();
    }

    private void buildInterface() {

        // MAIN SCROLL VIEW
        ScrollView scrollView = new ScrollView(this);

        scrollView.setFillViewport(true);
        scrollView.setBackgroundColor(NAVY);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setClipToPadding(false);

        scrollView.setPadding(
                0, 0, 0, dp(24)
        );

        // ROOT
        LinearLayout root = new LinearLayout(this);

        root.setOrientation(LinearLayout.VERTICAL);

        root.setPadding(
                dp(20),
                dp(24),
                dp(20),
                dp(48)
        );

        root.setLayoutDirection(
                isArabic
                        ? View.LAYOUT_DIRECTION_RTL
                        : View.LAYOUT_DIRECTION_LTR
        );

        scrollView.addView(
                root,
                new ScrollView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                )
        );

        // HEADER
        LinearLayout header = new LinearLayout(this);

        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, dp(20));

        TextView logo = makeText("✓", 30, CYAN, true);

        logo.setGravity(Gravity.CENTER);

        logo.setBackground(roundBackground(
                Color.rgb(24, 59, 101),
                dp(15),
                0
        ));

        LinearLayout.LayoutParams logoParams =
                new LinearLayout.LayoutParams(
                        dp(60),
                        dp(60)
                );

        if (isArabic) {
            logoParams.setMarginStart(dp(12));
        } else {
            logoParams.setMarginEnd(dp(12));
        }

        header.addView(logo, logoParams);

        LinearLayout titleGroup = new LinearLayout(this);

        titleGroup.setOrientation(LinearLayout.VERTICAL);

        TextView title = makeText(
                "Smart Internet Keeper",
                20,
                WHITE,
                true
        );

        TextView subtitle = makeText(
                tr(
                        "Smart Network Protection",
                        "حماية ذكية للإنترنت"
                ),
                13,
                MUTED,
                false
        );

        titleGroup.addView(title);
        titleGroup.addView(subtitle);

        header.addView(
                titleGroup,
                new LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        1
                )
        );

        root.addView(header);

        // PROTECTION STATUS CARD
        LinearLayout statusCard = createCard();

        statusCard.setGravity(Gravity.CENTER);
        statusCard.setPadding(
                dp(16),
                dp(24),
                dp(16),
                dp(24)
        );

        TextView shield = makeText(
                "✓",
                42,
                GREEN,
                true
        );

        shield.setGravity(Gravity.CENTER);

        statusCard.addView(shield);

        protectionStatus = makeText(
                "",
                21,
                GREEN,
                true
        );

        protectionStatus.setGravity(Gravity.CENTER);

        LinearLayout.LayoutParams statusParams =
                matchWrap();

        statusParams.topMargin = dp(8);

        statusCard.addView(
                protectionStatus,
                statusParams
        );

        monitorDescription = makeText(
                "",
                14,
                MUTED,
                false
        );

        monitorDescription.setGravity(Gravity.CENTER);

        LinearLayout.LayoutParams descriptionParams =
                matchWrap();

        descriptionParams.topMargin = dp(5);

        statusCard.addView(
                monitorDescription,
                descriptionParams
        );

        root.addView(statusCard);

        // MONITORING SETTINGS
        addSectionTitle(
                root,
                tr(
                        "MONITORING SETTINGS",
                        "إعدادات المراقبة"
                )
        );

        LinearLayout settingsCard = createCard();

        addLabel(
                settingsCard,
                tr(
                        "Monitoring interval",
                        "مدة الفحص"
                )
        );

        intervalSpinner = createSpinner();

        String[] intervalLabels = new String[15];

        for (int i = 0; i < intervalLabels.length; i++) {

            int minutes = i + 1;

            intervalLabels[i] = isArabic
                    ? minutes + (
                            minutes == 1
                                    ? " دقيقة"
                                    : " دقائق"
                    )
                    : minutes + (
                            minutes == 1
                                    ? " minute"
                                    : " minutes"
                    );
        }

        intervalSpinner.setAdapter(
                createSpinnerAdapter(intervalLabels)
        );

        int savedInterval = preferences.getInt(
                KEY_INTERVAL,
                1
        );

        intervalSpinner.setSelection(
                Math.max(
                        0,
                        Math.min(14, savedInterval - 1)
                )
        );

        settingsCard.addView(
                intervalSpinner,
                matchWrap()
        );

        addDivider(settingsCard);

        addLabel(
                settingsCard,
                tr(
                        "Battery saving pause",
                        "مدة توفير البطارية"
                )
        );

        pauseSpinner = createSpinner();

        String[] pauseLabels = {
                tr("30 minutes", "30 دقيقة"),
                tr("45 minutes", "45 دقيقة"),
                tr("1 hour", "ساعة واحدة")
        };

        pauseSpinner.setAdapter(
                createSpinnerAdapter(pauseLabels)
        );

        int savedPause = preferences.getInt(
                KEY_PAUSE,
                30
        );

        pauseSpinner.setSelection(
                savedPause == 45
                        ? 1
                        : savedPause == 60
                        ? 2
                        : 0
        );

        settingsCard.addView(
                pauseSpinner,
                matchWrap()
        );

        root.addView(settingsCard);

        // SAVE MONITORING INTERVAL
        intervalSpinner.setOnItemSelectedListener(
                new AdapterView.OnItemSelectedListener() {

                    @Override
                    public void onItemSelected(
                            AdapterView<?> parent,
                            View view,
                            int position,
                            long id) {

                        preferences.edit()
                                .putInt(
                                        KEY_INTERVAL,
                                        intervalValues[position]
                                )
                                .apply();
                    }

                    @Override
                    public void onNothingSelected(
                            AdapterView<?> parent) {
                    }
                }
        );

        // SAVE BATTERY PAUSE VALUE
        pauseSpinner.setOnItemSelectedListener(
                new AdapterView.OnItemSelectedListener() {

                    @Override
                    public void onItemSelected(
                            AdapterView<?> parent,
                            View view,
                            int position,
                            long id) {

                        preferences.edit()
                                .putInt(
                                        KEY_PAUSE,
                                        pauseValues[position]
                                )
                                .apply();
                    }

                    @Override
                    public void onNothingSelected(
                            AdapterView<?> parent) {
                    }
                }
        );

        // AUTOMATIC MONITORING
        addSectionTitle(
                root,
                tr(
                        "AUTOMATIC MONITORING",
                        "المراقبة التلقائية"
                )
        );

        LinearLayout monitorCard = createCard();

        monitorCard.setPadding(
                dp(16),
                dp(20),
                dp(16),
                dp(20)
        );

        monitorSwitch = new Switch(this);

        monitorSwitch.setText(
                tr(
                        "Enable protection",
                        "تفعيل الحماية"
                )
        );

        monitorSwitch.setTextColor(WHITE);
        monitorSwitch.setTextSize(17);

        monitorSwitch.setPadding(
                0,
                dp(5),
                0,
                dp(5)
        );

        monitorSwitch.setLayoutDirection(
                isArabic
                        ? View.LAYOUT_DIRECTION_RTL
                        : View.LAYOUT_DIRECTION_LTR
        );

        monitorCard.addView(
                monitorSwitch,
                matchWrap()
        );

        root.addView(monitorCard);

        // ACCESSIBILITY SECTION
        addSectionTitle(
                root,
                tr(
                        "ACCESSIBILITY PERMISSION",
                        "صلاحية إمكانية الوصول"
                )
        );

        LinearLayout accessibilityCard = createCard();

        accessibilityCard.setPadding(
                dp(16),
                dp(18),
                dp(16),
                dp(18)
        );

        // ACCESSIBILITY TITLE ROW
        LinearLayout accessibilityRow = new LinearLayout(this);

        accessibilityRow.setGravity(Gravity.CENTER_VERTICAL);
        accessibilityRow.setOrientation(LinearLayout.HORIZONTAL);

        TextView accessibilityIcon = makeText(
                "♿",
                27,
                CYAN,
                true
        );

        accessibilityRow.addView(accessibilityIcon);

        TextView accessibilityTitle = makeText(
                tr(
                        "Accessibility Service",
                        "خدمة إمكانية الوصول"
                ),
                16,
                WHITE,
                true
        );

        LinearLayout.LayoutParams accessTitleParams =
                new LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        1
                );

        accessTitleParams.setMarginStart(dp(12));

        accessibilityRow.addView(
                accessibilityTitle,
                accessTitleParams
        );

        accessibilityCard.addView(accessibilityRow);

        // ACCESSIBILITY STATUS
        accessibilityStatus = makeText(
                "",
                14,
                GREEN,
                true
        );

        accessibilityStatus.setPadding(
                0,
                dp(14),
                0,
                dp(6)
        );

        accessibilityCard.addView(accessibilityStatus);

        // DISCLOSURE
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
                12,
                MUTED,
                false
        );

        disclosure.setLineSpacing(dp(3), 1.0f);

        disclosure.setPadding(
                0,
                dp(8),
                0,
                dp(12)
        );

        accessibilityCard.addView(disclosure);

        // CONSENT CHECKBOX
        consentCheckBox = new CheckBox(this);

        consentCheckBox.setText(
                tr(
                        "I agree to Accessibility service use",
                        "أوافق على استخدام خدمة إمكانية الوصول"
                )
        );

        consentCheckBox.setTextColor(WHITE);
        consentCheckBox.setTextSize(13);

        consentCheckBox.setButtonTintList(
                ColorStateList.valueOf(CYAN)
        );

        consentCheckBox.setLayoutDirection(
                isArabic
                        ? View.LAYOUT_DIRECTION_RTL
                        : View.LAYOUT_DIRECTION_LTR
        );

        boolean consentGiven = preferences.getBoolean(
                KEY_CONSENT,
                false
        );

        consentCheckBox.setChecked(consentGiven);

        accessibilityCard.addView(
                consentCheckBox,
                matchWrap()
        );

        // ACCESSIBILITY SETTINGS BUTTON
        TextView accessibilityButton = makeText(
                tr(
                        "OPEN ACCESSIBILITY SETTINGS",
                        "فتح إعدادات إمكانية الوصول"
                ),
                13,
                Color.rgb(32, 32, 32),
                true
        );

        accessibilityButton.setGravity(Gravity.CENTER);

        accessibilityButton.setPadding(
                dp(12),
                dp(15),
                dp(12),
                dp(15)
        );

        accessibilityButton.setBackground(
                roundBackground(
                        Color.rgb(213, 216, 215),
                        dp(8),
                        0
                )
        );

        accessibilityButton.setElevation(dp(3));

        LinearLayout.LayoutParams buttonParams =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                );

        buttonParams.topMargin = dp(16);

        accessibilityCard.addView(
                accessibilityButton,
                buttonParams
        );

        root.addView(accessibilityCard);

        // CONSENT LISTENER
        consentCheckBox.setOnCheckedChangeListener(
                (button, checked) -> {

                    preferences.edit()
                            .putBoolean(KEY_CONSENT, checked)
                            .apply();

                    if (!checked
                            && monitorSwitch != null
                            && monitorSwitch.isChecked()) {

                        monitorSwitch.setChecked(false);
                    }
                }
        );

        // ACCESSIBILITY BUTTON ACTION
        accessibilityButton.setOnClickListener(view -> {

            if (!consentCheckBox.isChecked()) {

                Toast.makeText(
                        this,
                        tr(
                                "Please accept the consent first.",
                                "يرجى الموافقة أولاً."
                        ),
                        Toast.LENGTH_SHORT
                ).show();

                return;
            }

            try {

                startActivity(
                        new Intent(
                                Settings.ACTION_ACCESSIBILITY_SETTINGS
                        )
                );

            } catch (Exception e) {

                Toast.makeText(
                        this,
                        tr(
                                "Unable to open Accessibility settings.",
                                "تعذر فتح إعدادات إمكانية الوصول."
                        ),
                        Toast.LENGTH_SHORT
                ).show();
            }
        });

        // MONITOR SWITCH INITIAL STATE
        boolean enabled = preferences.getBoolean(
                KEY_MONITOR,
                false
        );

        monitorSwitch.setChecked(enabled);

        // MONITOR SWITCH LISTENER
        monitorSwitch.setOnCheckedChangeListener(
                (button, checked) -> {

                    if (updatingInterface) {
                        return;
                    }

                    if (checked) {

                        if (!consentCheckBox.isChecked()) {

                            monitorSwitch.setChecked(false);

                            Toast.makeText(
                                    this,
                                    tr(
                                            "Please accept the consent first.",
                                            "يرجى الموافقة أولاً."
                                    ),
                                    Toast.LENGTH_SHORT
                            ).show();

                            return;
                        }

                        if (!isAccessibilityEnabled()) {

                            monitorSwitch.setChecked(false);

                            Toast.makeText(
                                    this,
                                    tr(
                                            "Enable Accessibility first.",
                                            "يجب تفعيل إمكانية الوصول أولاً."
                                    ),
                                    Toast.LENGTH_LONG
                            ).show();

                            updateAccessibilityStatus();

                            return;
                        }
                    }

                    preferences.edit()
                            .putBoolean(KEY_MONITOR, checked)
                            .apply();

                    updateStatus(checked);
                }
        );

        // INITIAL STATUS
        updateStatus(enabled);
        updateAccessibilityStatus();

        // DISPLAY INTERFACE
        setContentView(scrollView);
    }

    // UPDATE PROTECTION STATUS
    private void updateStatus(boolean enabled) {

        if (protectionStatus == null
                || monitorDescription == null) {
            return;
        }

        protectionStatus.setText(
                enabled
                        ? tr(
                                "Protection Active",
                                "الحماية مفعّلة"
                        )
                        : tr(
                                "Protection Inactive",
                                "الحماية متوقفة"
                        )
        );

        protectionStatus.setTextColor(
                enabled ? GREEN : MUTED
        );

        monitorDescription.setText(
                enabled
                        ? tr(
                                "Automatic monitoring is running",
                                "المراقبة التلقائية تعمل"
                        )
                        : tr(
                                "Automatic monitoring is disabled",
                                "المراقبة التلقائية متوقفة"
                        )
        );
    }

    // UPDATE ACCESSIBILITY STATUS
    private void updateAccessibilityStatus() {

        if (accessibilityStatus == null) {
            return;
        }

        boolean enabled = isAccessibilityEnabled();

        accessibilityStatus.setText(
                enabled
                        ? tr(
                                "● ENABLED",
                                "● مفعّلة"
                        )
                        : tr(
                                "● NOT ENABLED",
                                "● غير مفعّلة"
                        )
        );

        accessibilityStatus.setTextColor(
                enabled ? GREEN : ORANGE
        );
    }

    // CHECK ACCESSIBILITY SERVICE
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

        if (enabledServices == null) {
            return false;
        }

        ComponentName component = new ComponentName(
                this,
                InternetAccessibilityService.class
        );

        String expectedFull = component.flattenToString();
        String expectedShort = component.flattenToShortString();

        for (String service : enabledServices.split(":")) {

            if (expectedFull.equalsIgnoreCase(service)
                    || expectedShort.equalsIgnoreCase(service)) {

                return true;
            }
        }

        return false;
    }

    // CREATE CARD
    private LinearLayout createCard() {

        LinearLayout card = new LinearLayout(this);

        card.setOrientation(LinearLayout.VERTICAL);

        card.setPadding(
                dp(16),
                dp(16),
                dp(16),
                dp(16)
        );

        card.setBackground(
                roundBackground(
                        CARD,
                        dp(18),
                        0
                )
        );

        LinearLayout.LayoutParams params =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                );

        params.bottomMargin = dp(8);

        card.setLayoutParams(params);

        return card;
    }

    // SECTION TITLE
    private void addSectionTitle(
            LinearLayout parent,
            String text) {

        TextView title = makeText(
                text,
                14,
                MUTED,
                true
        );

        title.setGravity(
                isArabic
                        ? Gravity.RIGHT
                        : Gravity.LEFT
        );

        title.setPadding(
                0,
                dp(20),
                0,
                dp(10)
        );

        parent.addView(title);
    }

    // LABEL
    private void addLabel(
            LinearLayout parent,
            String text) {

        TextView label = makeText(
                text,
                15,
                WHITE,
                true
        );

        label.setGravity(
                isArabic
                        ? Gravity.RIGHT
                        : Gravity.LEFT
        );

        label.setPadding(
                0,
                dp(4),
                0,
                dp(10)
        );

        parent.addView(label);
    }

    // DIVIDER
    private void addDivider(LinearLayout parent) {

        View divider = new View(this);

        divider.setBackgroundColor(
                Color.rgb(52, 68, 90)
        );

        LinearLayout.LayoutParams params =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        dp(1)
                );

        params.topMargin = dp(15);
        params.bottomMargin = dp(15);

        parent.addView(divider, params);
    }

    // SPINNER
    private Spinner createSpinner() {

        Spinner spinner = new Spinner(this);

        spinner.setBackground(
                roundBackground(
                        FIELD,
                        dp(10),
                        0
                )
        );

        spinner.setPadding(
                dp(12),
                dp(5),
                dp(12),
                dp(5)
        );

        spinner.setLayoutDirection(
                isArabic
                        ? View.LAYOUT_DIRECTION_RTL
                        : View.LAYOUT_DIRECTION_LTR
        );

        return spinner;
    }

    // SPINNER ADAPTER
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
                text.setTextSize(16);

                text.setGravity(
                        isArabic
                                ? Gravity.RIGHT | Gravity.CENTER_VERTICAL
                                : Gravity.LEFT | Gravity.CENTER_VERTICAL
                );

                text.setLayoutDirection(
                        isArabic
                                ? View.LAYOUT_DIRECTION_RTL
                                : View.LAYOUT_DIRECTION_LTR
                );

                text.setPadding(
                        dp(8),
                        dp(12),
                        dp(8),
                        dp(12)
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
                text.setTextSize(15);

                text.setGravity(
                        isArabic
                                ? Gravity.RIGHT | Gravity.CENTER_VERTICAL
                                : Gravity.LEFT | Gravity.CENTER_VERTICAL
                );

                text.setLayoutDirection(
                        isArabic
                                ? View.LAYOUT_DIRECTION_RTL
                                : View.LAYOUT_DIRECTION_LTR
                );

                text.setPadding(
                        dp(16),
                        dp(14),
                        dp(16),
                        dp(14)
                );

                text.setBackgroundColor(CARD);

                return text;
            }
        };
    }

    // TEXT VIEW
    private TextView makeText(
            String value,
            float size,
            int color,
            boolean bold) {

        TextView text = new TextView(this);

        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);

        text.setGravity(
                isArabic
                        ? Gravity.RIGHT
                        : Gravity.LEFT
        );

        text.setLayoutDirection(
                isArabic
                        ? View.LAYOUT_DIRECTION_RTL
                        : View.LAYOUT_DIRECTION_LTR
        );

        if (bold) {
            text.setTypeface(
                    null,
                    Typeface.BOLD
            );
        }

        return text;
    }

    // ROUNDED BACKGROUND
    private GradientDrawable roundBackground(
            int color,
            int radius,
            int strokeColor) {

        GradientDrawable drawable = new GradientDrawable();

        drawable.setColor(color);
        drawable.setCornerRadius(radius);

        if (strokeColor != 0) {
            drawable.setStroke(
                    dp(1),
                    strokeColor
            );
        }

        return drawable;
    }

    // MATCH PARENT / WRAP CONTENT
    private LinearLayout.LayoutParams matchWrap() {

        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
    }

    // DP CONVERSION
    private int dp(float value) {

        return (int) (
                value * getResources()
                        .getDisplayMetrics()
                        .density + 0.5f
        );
    }

    // LANGUAGE
    private String tr(
            String english,
            String arabic) {

        return isArabic
                ? arabic
                : english;
    }

    // REFRESH WHEN RETURNING FROM SETTINGS
    @Override
    protected void onResume() {
        super.onResume();

        if (preferences == null) {
            return;
        }

        updateAccessibilityStatus();

        if (monitorSwitch != null) {

            boolean enabled = preferences.getBoolean(
                    KEY_MONITOR,
                    false
            );

            updatingInterface = true;

            monitorSwitch.setChecked(enabled);

            updatingInterface = false;

            updateStatus(enabled);
        }
    }
}
