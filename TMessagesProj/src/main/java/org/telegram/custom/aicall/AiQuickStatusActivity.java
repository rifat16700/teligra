package org.telegram.custom.aicall;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sleek dark-Telegram floating input dialog launched from the Home Widget
 * so the owner can dictate (voice-to-text) or type a temporary busy status
 * (e.g., "Next 5 minit ami besto thakbo") with automatic duration parsing.
 */
public class AiQuickStatusActivity extends Activity {

    public static final String EXTRA_START_VOICE = "start_voice";
    private static final int REQ_VOICE_INPUT = 9301;

    private static final Pattern HOUR_PATTERN = Pattern.compile(
            "(\\d+)\\s*(hours?|hrs?|hr|ghonta|ghonto|ঘণ্টা|ঘন্টা)", Pattern.CASE_INSENSITIVE);
    private static final Pattern MIN_PATTERN = Pattern.compile(
            "(\\d+)\\s*(minutes?|minits?|mins?|min|মিনিট)", Pattern.CASE_INSENSITIVE);

    private EditText inputEdit;
    private long selectedDurationMs = -1L; // -1 = Auto-detect from spoken/typed text (fallback 15m)
    private LinearLayout chipsRow;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setGravity(Gravity.CENTER);
        outer.setBackgroundColor(0x99000000);
        outer.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(24), AndroidUtilities.dp(20), AndroidUtilities.dp(24));
        outer.setOnClickListener(v -> finish());

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClickable(true);
        card.setPadding(AndroidUtilities.dp(18), AndroidUtilities.dp(18), AndroidUtilities.dp(18), AndroidUtilities.dp(16));
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setCornerRadius(AndroidUtilities.dp(20));
        cardBg.setColor(0xFF17212B);
        cardBg.setStroke(AndroidUtilities.dp(1), 0x332AABEE);
        card.setBackground(cardBg);

        TextView title = new TextView(this);
        title.setText("Temporary AI Status");
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        title.setTypeface(AndroidUtilities.bold());
        title.setTextColor(Color.WHITE);
        card.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Speak or type how long you're busy. AI will tell callers automatically until time expires.");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        sub.setTextColor(0xFF9FB2C6);
        card.addView(sub, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 4, 0, 12));

        inputEdit = new EditText(this);
        inputEdit.setHint("e.g. Next 5 minit ami besto thakbo");
        inputEdit.setHintTextColor(0xFF6B7F93);
        inputEdit.setTextColor(Color.WHITE);
        inputEdit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        inputEdit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        inputEdit.setMinLines(2);
        inputEdit.setMaxLines(4);
        inputEdit.setGravity(Gravity.TOP | Gravity.START);
        inputEdit.setPadding(AndroidUtilities.dp(14), AndroidUtilities.dp(10), AndroidUtilities.dp(14), AndroidUtilities.dp(10));
        GradientDrawable edBg = new GradientDrawable();
        edBg.setCornerRadius(AndroidUtilities.dp(12));
        edBg.setColor(0xFF0E1621);
        edBg.setStroke(AndroidUtilities.dp(1), 0x26FFFFFF);
        inputEdit.setBackground(edBg);
        String existing = AiCallConfig.getInstance().getActiveLiveOwnerStatus();
        if (!existing.isEmpty()) {
            inputEdit.setText(existing);
            inputEdit.setSelection(existing.length());
        }
        card.addView(inputEdit, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        chipsRow = new LinearLayout(this);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        card.addView(chipsRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 12, 0, 14));
        rebuildDurationChips();

        LinearLayout actionsRow = new LinearLayout(this);
        actionsRow.setOrientation(LinearLayout.HORIZONTAL);
        card.addView(actionsRow);

        TextView voiceBtn = createButton("🎤 Speak", 0xFF243447, Color.WHITE);
        voiceBtn.setOnClickListener(v -> startVoiceRecognition());
        actionsRow.addView(voiceBtn, LayoutHelper.createLinear(0, 42, 0.9f, 0, 0, 8, 0));

        TextView saveBtn = createButton("Save & Activate", 0xFF2AABEE, Color.WHITE);
        saveBtn.setOnClickListener(v -> saveAndClose());
        actionsRow.addView(saveBtn, LayoutHelper.createLinear(0, 42, 1.3f));

        outer.addView(card, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        setContentView(outer);

        if (getIntent() != null && getIntent().getBooleanExtra(EXTRA_START_VOICE, false)) {
            startVoiceRecognition();
        }
    }

    private void rebuildDurationChips() {
        chipsRow.removeAllViews();
        final String[] labels = {"Auto", "5m", "15m", "30m", "1h", "2h"};
        final long[] values = {-1L, 5L * 60_000L, 15L * 60_000L, 30L * 60_000L, 60L * 60_000L, 120L * 60_000L};

        for (int i = 0; i < labels.length; i++) {
            final long val = values[i];
            boolean selected = (selectedDurationMs == val);
            TextView chip = new TextView(this);
            chip.setText(labels[i]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
            chip.setTypeface(selected ? AndroidUtilities.bold() : null);
            chip.setTextColor(selected ? Color.WHITE : 0xFFB3C7DB);
            chip.setGravity(Gravity.CENTER);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(AndroidUtilities.dp(15));
            bg.setColor(selected ? 0xFF2AABEE : 0xFF243447);
            chip.setBackground(bg);
            chip.setOnClickListener(v -> {
                selectedDurationMs = val;
                rebuildDurationChips();
            });
            chipsRow.addView(chip, LayoutHelper.createLinear(0, 30, 1f, 0, 0, i < labels.length - 1 ? 6 : 0, 0));
        }
    }

    private void startVoiceRecognition() {
        try {
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-BD");
            intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak temporary status (e.g. Next 5 minit ami besto)");
            startActivityForResult(intent, REQ_VOICE_INPUT);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Voice input unavailable on this device; please type instead.", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_VOICE_INPUT && resultCode == RESULT_OK && data != null) {
            ArrayList<String> matches = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (matches != null && !matches.isEmpty()) {
                String spoken = matches.get(0);
                inputEdit.setText(spoken);
                inputEdit.setSelection(spoken.length());
            }
        }
    }

    private void saveAndClose() {
        String text = inputEdit.getText() != null ? inputEdit.getText().toString().trim() : "";
        if (text.isEmpty()) {
            Toast.makeText(this, "Please speak or type a temporary status.", Toast.LENGTH_SHORT).show();
            return;
        }
        long durMs = selectedDurationMs > 0L ? selectedDurationMs : parseDurationMsFromText(text);
        AiCallConfig.getInstance().setBusyMode(text, durMs);
        AiStatusWidgetProvider.refreshAll(this);

        long mins = Math.max(1L, durMs / 60_000L);
        Toast.makeText(this, "AI Busy active for " + mins + " min", Toast.LENGTH_SHORT).show();
        finish();
    }

    static long parseDurationMsFromText(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return 15L * 60_000L;
        }
        String norm = normalizeBengaliDigits(raw).toLowerCase(Locale.US);
        if (norm.contains("আধা ঘণ্টা") || norm.contains("আধা ঘন্টা") || norm.contains("half hour")) {
            return 30L * 60_000L;
        }
        Matcher hm = HOUR_PATTERN.matcher(norm);
        if (hm.find()) {
            try {
                int h = Integer.parseInt(hm.group(1));
                if (h > 0 && h <= 24) {
                    return h * 3600_000L;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        Matcher mm = MIN_PATTERN.matcher(norm);
        if (mm.find()) {
            try {
                int m = Integer.parseInt(mm.group(1));
                if (m > 0 && m <= 1440) {
                    return m * 60_000L;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return 15L * 60_000L;
    }

    private static String normalizeBengaliDigits(String s) {
        char[] out = s.toCharArray();
        for (int i = 0; i < out.length; i++) {
            char c = out[i];
            if (c >= '\u09E6' && c <= '\u09EF') {
                out[i] = (char) ('0' + (c - '\u09E6'));
            }
        }
        return new String(out);
    }

    private TextView createButton(String text, int bgColor, int textColor) {
        TextView btn = new TextView(this);
        btn.setText(text);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        btn.setTypeface(AndroidUtilities.bold());
        btn.setTextColor(textColor);
        btn.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(AndroidUtilities.dp(12));
        bg.setColor(bgColor);
        btn.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), bg, bg));
        return btn;
    }
}
