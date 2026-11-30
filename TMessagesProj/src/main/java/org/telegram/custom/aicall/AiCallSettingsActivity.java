package org.telegram.custom.aicall;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import org.telegram.messenger.AccountInstance;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ContactsController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.SeekBarView;
import org.telegram.ui.Components.voip.VoIPHelper;

import java.util.ArrayList;

/**
 * Aesthetic, cool Telegram-native Settings UI for AI Voice & Video Auto-Answer Calls.
 * Features a gradient AI Hero Card, 1-tap use-case profile chips, Telegram-style
 * colorful squircle icon rows, full 30 studio voice & emotion customization, and BYOK Gemini Live setup.
 */
public class AiCallSettingsActivity extends BaseFragment {

    private static final int REQUEST_CODE_RECORD_AUDIO = 9002;

    private TextView heroStatusPill;
    private TextView heroMetaChips;
    private LinearLayout pendingSuggestionCard;
    private TextView pendingSuggestionTextView;
    private LinearLayout busyChipsRow;
    private TextCheckCell autoAnswerCheckCell;
    private TextView callFilterValueView;
    private TextView delayValueView;
    private LinearLayout profileChipsRow;
    private TextView modeInstructionValueView;
    private TextView voiceValueView;
    private TextView emotionValueView;
    private TextView ownerDataValueView;
    private TextCheckCell videoAvatarCheckCell;
    private TextView apiKeyValueView;
    private TextView modelValueView;
    private TextCheckCell dualModelCheckCell;
    private TextView apiVersionValueView;
    private TextCheckCell autoRecordCheckCell;
    private TextCheckCell anonymousListenCheckCell;
    private TextCheckCell backgroundTranscriptCheckCell;
    private TextView historyValueView;

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle("AI Auto-Answer Call");
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        final AiCallConfig config = AiCallConfig.getInstance();

        ScrollView scrollView = new ScrollView(context);
        scrollView.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        scrollView.setFillViewport(true);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(12), AndroidUtilities.dp(12), AndroidUtilities.dp(24));
        scrollView.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // --- Hero Gradient Banner Card ---
        root.addView(buildHeroCard(context, config),
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // --- Pending Owner Update Card (shown when AI learns a new rule from Owner's calls) ---
        pendingSuggestionCard = buildPendingSuggestionCard(context, config);
        root.addView(pendingSuggestionCard,
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));
        refreshPendingSuggestionCard(config);

        // --- Quick Busy Timer Card (1-Tap Temporary Auto-Answer) ---
        LinearLayout busyCard = createCard(context);
        root.addView(busyCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));
        addHeader(busyCard, context, "Quick Busy Mode (Auto-Expires)");
        HorizontalScrollView busyScroll = new HorizontalScrollView(context);
        busyScroll.setHorizontalScrollBarEnabled(false);
        busyScroll.setPadding(AndroidUtilities.dp(16), 0, AndroidUtilities.dp(16), AndroidUtilities.dp(14));
        busyChipsRow = new LinearLayout(context);
        busyChipsRow.setOrientation(LinearLayout.HORIZONTAL);
        busyScroll.addView(busyChipsRow);
        busyCard.addView(busyScroll, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        rebuildBusyChips(context, config);

        // --- Card 1: Auto-Answer & Use-Case Profile Chips ---
        LinearLayout generalCard = createCard(context);
        root.addView(generalCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addHeader(generalCard, context, "Activation & Call Filter");

        autoAnswerCheckCell = new TextCheckCell(context);
        autoAnswerCheckCell.setTextAndCheck("AI Auto-Answer Calls", config.isAutoAnswerEnabled(), true);
        autoAnswerCheckCell.setOnClickListener(v -> {
            boolean next = !config.isAutoAnswerEnabled();
            if (next && !hasAudioPermission(context)) {
                requestAudioPermission();
            }
            config.setAutoAnswerEnabled(next);
            autoAnswerCheckCell.setChecked(next);
            refreshHeroCard(config);
        });
        generalCard.addView(autoAnswerCheckCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        callFilterValueView = addSquircleRow(generalCard, context, R.drawable.msg_info, 0xFF0EA5E9, 0xFF0369A1,
                "Who Can Trigger Auto-Answer", formatFilterBadge(config), true,
                () -> showCallFilterDialog(context, config));

        LinearLayout delayRow = new LinearLayout(context);
        delayRow.setOrientation(LinearLayout.VERTICAL);
        delayRow.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(10), AndroidUtilities.dp(20), AndroidUtilities.dp(10));
        generalCard.addView(delayRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        LinearLayout delayLabelRow = new LinearLayout(context);
        delayLabelRow.setOrientation(LinearLayout.HORIZONTAL);
        delayRow.addView(delayLabelRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextView delayTitle = new TextView(context);
        delayTitle.setText("Ring Wait Before AI Answers");
        delayTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        delayTitle.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        delayLabelRow.addView(delayTitle, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));

        delayValueView = new TextView(context);
        delayValueView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
        delayValueView.setTypeface(AndroidUtilities.bold());
        delayValueView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader));
        delayLabelRow.addView(delayValueView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        updateDelayLabel(config.getRingDelaySeconds());

        SeekBarView delaySeekBar = new SeekBarView(context);
        delaySeekBar.setReportChanges(true);
        delaySeekBar.setProgress(config.getRingDelaySeconds() / (float) AiCallConfig.MAX_RING_DELAY_SECONDS);
        delaySeekBar.setDelegate(new SeekBarView.SeekBarViewDelegate() {
            @Override
            public void onSeekBarDrag(boolean stop, float progress) {
                int sec = AiCallConfig.clampRingDelay(Math.round(progress * AiCallConfig.MAX_RING_DELAY_SECONDS));
                updateDelayLabel(sec);
                if (stop) {
                    config.setRingDelaySeconds(sec);
                    refreshHeroCard(config);
                }
            }
        });
        delayRow.addView(delaySeekBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 36, 0, 6, 0, 0));

        addInsetDivider(generalCard, context);

        TextView chipsLabel = new TextView(context);
        chipsLabel.setText("1-Tap Preset Vibe");
        chipsLabel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        chipsLabel.setTypeface(AndroidUtilities.bold());
        chipsLabel.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        chipsLabel.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(10), AndroidUtilities.dp(20), AndroidUtilities.dp(6));
        generalCard.addView(chipsLabel);

        HorizontalScrollView chipsScroll = new HorizontalScrollView(context);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        chipsScroll.setPadding(AndroidUtilities.dp(16), 0, AndroidUtilities.dp(16), AndroidUtilities.dp(14));
        profileChipsRow = new LinearLayout(context);
        profileChipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsScroll.addView(profileChipsRow);
        generalCard.addView(chipsScroll, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        rebuildProfileChips(context, config);

        addInsetDivider(generalCard, context);

        modeInstructionValueView = addSquircleRow(generalCard, context, R.drawable.msg_edit, 0xFF6366F1, 0xFF4338CA,
                "Mode / Custom Instruction", formatModeInstructionBadge(config), false,
                () -> showProfileInstructionDialog(context, config));

        addInfo(root, context, "Each mode has its own customizable instruction. Pick Custom Profile or tap Mode Instruction to make the AI reply any way you want.");

        // --- Card 2: Voice, Emotion, Video Avatar & Owner Knowledge ---
        LinearLayout personaCard = createCard(context);
        root.addView(personaCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addHeader(personaCard, context, "Persona, Voice & Video Avatar");

        voiceValueView = addSquircleRow(personaCard, context, R.drawable.msg_voicechat, 0xFF38BDF8, 0xFF0284C7,
                "Studio Voice", config.getVoiceDisplayLabel(config.getVoiceName()), true,
                () -> showVoiceDialog(context, config));

        emotionValueView = addSquircleRow(personaCard, context, R.drawable.msg_callback, 0xFFA855F7, 0xFF7C3AED,
                "Emotion & Speaking Style", config.getEmotionLabel(), true,
                () -> showEmotionDialog(context, config));

        ownerDataValueView = addSquircleRow(personaCard, context, R.drawable.msg_edit, 0xFF10B981, 0xFF059669,
                "Owner Data & Rules", formatOwnerDataBadge(config.getOwnerData()), true,
                () -> showOwnerDataDialog(context, config));

        videoAvatarCheckCell = new TextCheckCell(context);
        videoAvatarCheckCell.setTextAndValueAndCheck(
                "Video Call Cartoon Avatar",
                "Show animated female cartoon instead of camera",
                config.isAiVideoAvatarEnabled(), true, false);
        videoAvatarCheckCell.setOnClickListener(v -> {
            boolean next = !config.isAiVideoAvatarEnabled();
            config.setAiVideoAvatarEnabled(next);
            videoAvatarCheckCell.setChecked(next);
        });
        personaCard.addView(videoAvatarCheckCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addInfo(root, context, "In AI video calls, your real camera stays off—callers see an animated female cartoon avatar while AI answers questions about their video.");

        // --- Card 3: Gemini Live Engine (BYOK) ---
        LinearLayout engineCard = createCard(context);
        root.addView(engineCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addHeader(engineCard, context, "Gemini Live Connection (BYOK)");

        apiKeyValueView = addSquircleRow(engineCard, context, R.drawable.msg_info, 0xFFF59E0B, 0xFFD97706,
                "Google AI Studio Key", config.getApiKey().isEmpty() ? "Tap to add key" : "Saved locally", true,
                () -> showApiKeyDialog(context, config));

        modelValueView = addSquircleRow(engineCard, context, R.drawable.call, 0xFF6366F1, 0xFF4338CA,
                "Live AI Model", config.getPresetLabelForModel(config.getModelId()), true,
                () -> showModelDialog(context, config));

        dualModelCheckCell = new TextCheckCell(context);
        dualModelCheckCell.setTextAndCheck("Fast Live Pipeline (Owner Takeover Sync)", config.isDualModelEnabled(), true);
        dualModelCheckCell.setOnClickListener(v -> {
            boolean next = !config.isDualModelEnabled();
            config.setDualModelEnabled(next);
            dualModelCheckCell.setChecked(next);
        });
        engineCard.addView(dualModelCheckCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        apiVersionValueView = addSquircleRow(engineCard, context, R.drawable.msg_info, 0xFF06B6D4, 0xFF0E7490,
                "WebSocket API Version", config.getApiVersion(), false,
                () -> showApiVersionDialog(context, config));

        addInfo(root, context, "Your API key stays strictly on this device. Offline/failed call summaries retry automatically once internet returns.");

        // --- Card 4: Recording, Actions & Archive ---
        LinearLayout toolsCard = createCard(context);
        root.addView(toolsCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addHeader(toolsCard, context, "Recording, Actions & Call Archive");

        autoRecordCheckCell = new TextCheckCell(context);
        autoRecordCheckCell.setTextAndCheck("Auto-Save Audio & Summary", config.isAutoRecordToSavedMessages(), true);
        autoRecordCheckCell.setOnClickListener(v -> {
            boolean next = !config.isAutoRecordToSavedMessages();
            config.setAutoRecordToSavedMessages(next);
            autoRecordCheckCell.setChecked(next);
        });
        toolsCard.addView(autoRecordCheckCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        anonymousListenCheckCell = new TextCheckCell(context);
        anonymousListenCheckCell.setTextAndCheck("Listen Live by Default", config.isAnonymousListenDefault(), true);
        anonymousListenCheckCell.setOnClickListener(v -> {
            boolean next = !config.isAnonymousListenDefault();
            config.setAnonymousListenDefault(next);
            anonymousListenCheckCell.setChecked(next);
        });
        toolsCard.addView(anonymousListenCheckCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        backgroundTranscriptCheckCell = new TextCheckCell(context);
        backgroundTranscriptCheckCell.setTextAndCheck("Handover Context Listener", config.isBackgroundTranscriptEnabled(), true);
        backgroundTranscriptCheckCell.setOnClickListener(v -> {
            boolean next = !config.isBackgroundTranscriptEnabled();
            config.setBackgroundTranscriptEnabled(next);
            backgroundTranscriptCheckCell.setChecked(next);
        });
        toolsCard.addView(backgroundTranscriptCheckCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addSquircleRow(toolsCard, context, R.drawable.msg_callback, 0xFF22C55E, 0xFF15803D,
                "Place AI Outgoing Call", "Select Contact", true,
                () -> showOutgoingGoalDialog(context));

        int count = AiCallHistoryStore.loadAllRecords().size();
        historyValueView = addSquircleRow(toolsCard, context, R.drawable.call, 0xFFEC4899, 0xFFBE185D,
                "AI Call Archive (Grouped)", count > 0 ? count + " calls" : "Empty", false,
                () -> presentFragment(new AiCallHistoryActivity()));

        addInfo(root, context, "Open any contact's Telegram Profile for Call by AI, Caller Data, and learned History Data.");

        fragmentView = scrollView;
        return fragmentView;
    }

    @Override
    public void onResume() {
        super.onResume();
        PostCallSummaryGenerator.retryPendingJobsAsync();
        AiCallConfig config = AiCallConfig.getInstance();
        if (historyValueView != null) {
            int count = AiCallHistoryStore.loadAllRecords().size();
            historyValueView.setText(count > 0 ? count + " calls" : "Empty");
        }
        if (callFilterValueView != null) {
            callFilterValueView.setText(formatFilterBadge(config));
        }
        if (ownerDataValueView != null) {
            ownerDataValueView.setText(formatOwnerDataBadge(config.getOwnerData()));
        }
        if (modeInstructionValueView != null) {
            modeInstructionValueView.setText(formatModeInstructionBadge(config));
        }
        if (getContext() != null) {
            rebuildBusyChips(getContext(), config);
        }
        refreshPendingSuggestionCard(config);
        refreshHeroCard(config);
    }

    private LinearLayout buildHeroCard(Context context, AiCallConfig config) {
        LinearLayout hero = new LinearLayout(context);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setPadding(AndroidUtilities.dp(18), AndroidUtilities.dp(18), AndroidUtilities.dp(18), AndroidUtilities.dp(18));
        GradientDrawable grad = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF1D4ED8, 0xFF4338CA, 0xFF6D28D9});
        grad.setCornerRadius(AndroidUtilities.dp(18));
        hero.setBackground(grad);

        LinearLayout topRow = new LinearLayout(context);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        hero.addView(topRow);

        FrameLayout emblem = new FrameLayout(context);
        GradientDrawable emblemBg = new GradientDrawable();
        emblemBg.setShape(GradientDrawable.OVAL);
        emblemBg.setColor(0x2EFFFFFF);
        emblem.setBackground(emblemBg);
        ImageView icon = new ImageView(context);
        icon.setImageResource(R.drawable.msg_voicechat);
        icon.setColorFilter(Color.WHITE);
        emblem.addView(icon, LayoutHelper.createFrame(26, 26, Gravity.CENTER));
        topRow.addView(emblem, LayoutHelper.createLinear(48, 48, 0, 0, 14, 0));

        LinearLayout titleCol = new LinearLayout(context);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        topRow.addView(titleCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));

        TextView title = new TextView(context);
        title.setText("AI Voice & Video Assistant");
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17.5f);
        title.setTypeface(AndroidUtilities.bold());
        title.setTextColor(Color.WHITE);
        titleCol.addView(title);

        heroStatusPill = new TextView(context);
        heroStatusPill.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        heroStatusPill.setTextColor(0xFFE0E7FF);
        titleCol.addView(heroStatusPill, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 0));

        heroMetaChips = new TextView(context);
        heroMetaChips.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        heroMetaChips.setTextColor(Color.WHITE);
        heroMetaChips.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(7), AndroidUtilities.dp(12), AndroidUtilities.dp(7));
        GradientDrawable chipBg = new GradientDrawable();
        chipBg.setCornerRadius(AndroidUtilities.dp(10));
        chipBg.setColor(0x24FFFFFF);
        heroMetaChips.setBackground(chipBg);
        hero.addView(heroMetaChips, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 14, 0, 0));

        refreshHeroCard(config);
        return hero;
    }

    private void refreshHeroCard(AiCallConfig config) {
        if (heroStatusPill == null || heroMetaChips == null) return;
        String status;
        if (config.isBusyModeActive()) {
            status = "Busy Mode (" + config.getBusyRemainingMinutes() + "m left) · " + config.getCallFilterLabel();
        } else if (config.isAutoAnswerEnabled()) {
            status = "Auto-Answer ON (" + config.getRingDelaySeconds() + "s) · " + config.getCallFilterLabel();
        } else {
            status = "Standby · 1-tap \"Answer with AI\" ready on ringing calls";
        }
        heroStatusPill.setText(status);
        String live = config.getActiveLiveOwnerStatus();
        String meta = "Voice: " + config.getVoiceName()
                + "  •  Style: " + config.getProfileLabel()
                + "  •  Model: " + config.getModelId();
        if (!live.isEmpty()) {
            meta = meta + "\nLive Status: " + live;
        }
        heroMetaChips.setText(meta);
    }

    private LinearLayout buildPendingSuggestionCard(final Context context, final AiCallConfig config) {
        LinearLayout card = createCard(context);
        card.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(14), AndroidUtilities.dp(16), AndroidUtilities.dp(14));

        TextView title = new TextView(context);
        title.setText("New Owner Update Learned From Your Call");
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
        title.setTypeface(AndroidUtilities.bold());
        title.setTextColor(0xFF10B981);
        card.addView(title);

        pendingSuggestionTextView = new TextView(context);
        pendingSuggestionTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        pendingSuggestionTextView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        pendingSuggestionTextView.setLineSpacing(AndroidUtilities.dp(3), 1f);
        card.addView(pendingSuggestionTextView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 6, 0, 10));

        LinearLayout btnRow = new LinearLayout(context);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        card.addView(btnRow);

        TextView approveBtn = createActionChip(context, "Approve & Add", 0xFF10B981, Color.WHITE);
        approveBtn.setOnClickListener(v -> {
            config.approvePendingOwnerSuggestion();
            if (ownerDataValueView != null) {
                ownerDataValueView.setText(formatOwnerDataBadge(config.getOwnerData()));
            }
            refreshPendingSuggestionCard(config);
            BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, "Added to Owner Data").show();
        });
        btnRow.addView(approveBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 34, 0, 0, 8, 0));

        TextView dismissBtn = createActionChip(context, "Dismiss", 0x2264748B, Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        dismissBtn.setOnClickListener(v -> {
            config.setPendingOwnerSuggestion("");
            refreshPendingSuggestionCard(config);
        });
        btnRow.addView(dismissBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 34));
        return card;
    }

    private void refreshPendingSuggestionCard(AiCallConfig config) {
        if (pendingSuggestionCard == null || pendingSuggestionTextView == null) return;
        String pending = config.getPendingOwnerSuggestion();
        if (pending.isEmpty()) {
            pendingSuggestionCard.setVisibility(View.GONE);
        } else {
            pendingSuggestionTextView.setText(pending);
            pendingSuggestionCard.setVisibility(View.VISIBLE);
        }
    }

    private void rebuildBusyChips(final Context context, final AiCallConfig config) {
        if (busyChipsRow == null) return;
        busyChipsRow.removeAllViews();

        if (config.isBusyModeActive()) {
            TextView clearChip = createActionChip(context,
                    "● Busy (" + config.getBusyRemainingMinutes() + "m left) · Turn Off",
                    0xFFEF4444, Color.WHITE);
            clearChip.setOnClickListener(v -> {
                config.clearBusyMode();
                rebuildBusyChips(context, config);
                refreshHeroCard(config);
                BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, "Busy mode cleared").show();
            });
            busyChipsRow.addView(clearChip, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 36, 0, 0, 8, 0));
        }

        final String[] labels = {"Driving · 30m", "Meeting · 1h", "Busy · 2h", "Sleeping · 8h"};
        final String[] statuses = {
                "Owner is currently driving and cannot pick up calls right now.",
                "Owner is in a meeting for about 1 hour; take a message unless urgent.",
                "Owner is busy for the next 2 hours and will call back later.",
                "Owner is sleeping and unavailable until morning; take a message."
        };
        final long[] durations = {30L * 60_000L, 60L * 60_000L, 120L * 60_000L, 8L * 3600_000L};

        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView chip = createActionChip(context, labels[i], Theme.getColor(Theme.key_windowBackgroundGray),
                    Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
            chip.setOnClickListener(v -> {
                if (!hasAudioPermission(context)) {
                    requestAudioPermission();
                }
                config.setBusyMode(statuses[idx], durations[idx]);
                rebuildBusyChips(context, config);
                refreshHeroCard(config);
                BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, labels[idx] + " active").show();
            });
            busyChipsRow.addView(chip, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 36, 0, 0, 8, 0));
        }
    }

    private TextView createActionChip(Context context, String text, int fillColor, int textColor) {
        TextView chip = new TextView(context);
        chip.setText(text);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        chip.setTypeface(AndroidUtilities.bold());
        chip.setTextColor(textColor);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(AndroidUtilities.dp(13), 0, AndroidUtilities.dp(13), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(AndroidUtilities.dp(18));
        bg.setColor(fillColor);
        chip.setBackground(new RippleDrawable(ColorStateList.valueOf(0x332AABEE), bg, bg));
        return chip;
    }

    private void showCallFilterDialog(Context context, final AiCallConfig config) {
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("Who Can Trigger AI Auto-Answer?");
        builder.setItems(AiCallConfig.FILTER_LABELS, (dialog, which) -> {
            if (which >= 0 && which < AiCallConfig.FILTER_IDS.length) {
                config.setCallFilterMode(AiCallConfig.FILTER_IDS[which]);
                callFilterValueView.setText(formatFilterBadge(config));
                refreshHeroCard(config);
            }
        });
        showDialog(builder.create());
    }

    private static String formatFilterBadge(AiCallConfig config) {
        String mode = config.getCallFilterMode();
        if (AiCallConfig.FILTER_UNKNOWN_ONLY.equals(mode)) {
            return "Unknown Only";
        }
        if (AiCallConfig.FILTER_EXCEPT_VIP.equals(mode)) {
            return "Except VIPs (" + config.getVipCount() + ")";
        }
        return "Everyone";
    }

    private void rebuildProfileChips(Context context, AiCallConfig config) {
        if (profileChipsRow == null) return;
        profileChipsRow.removeAllViews();
        String activeId = config.getProfileId();

        for (int i = 0; i < AiCallConfig.PROFILE_IDS.length; i++) {
            final String pId = AiCallConfig.PROFILE_IDS[i];
            final String label = AiCallConfig.PROFILE_LABELS[i];
            boolean selected = pId.equals(activeId);

            TextView chip = new TextView(context);
            chip.setText(label);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            chip.setTypeface(selected ? AndroidUtilities.bold() : null);
            chip.setTextColor(selected ? Color.WHITE : Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(AndroidUtilities.dp(14), AndroidUtilities.dp(7), AndroidUtilities.dp(14), AndroidUtilities.dp(7));

            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(AndroidUtilities.dp(18));
            if (selected) {
                bg.setColor(0xFF2AABEE);
            } else {
                bg.setColor(Theme.getColor(Theme.key_windowBackgroundGray));
            }
            chip.setBackground(new RippleDrawable(ColorStateList.valueOf(0x332AABEE), bg, bg));
            chip.setOnClickListener(v -> {
                config.applyUseCaseProfile(pId);
                voiceValueView.setText(config.getVoiceDisplayLabel(config.getVoiceName()));
                emotionValueView.setText(config.getEmotionLabel());
                if (modeInstructionValueView != null) {
                    modeInstructionValueView.setText(formatModeInstructionBadge(config));
                }
                rebuildProfileChips(context, config);
                refreshHeroCard(config);
                if ("custom".equals(pId) && !config.hasCustomProfileInstruction("custom")) {
                    showProfileInstructionDialog(context, config);
                } else {
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, "Profile: " + config.getProfileLabel()).show();
                }
            });
            profileChipsRow.addView(chip, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 36, 0, 0, 8, 0));
        }
    }

    private TextView addSquircleRow(
            LinearLayout card,
            Context context,
            int iconRes,
            int topColor,
            int bottomColor,
            String titleText,
            String initialValue,
            boolean dividerAfter,
            Runnable onClick) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Theme.getSelectorDrawable(true));
        row.setPadding(AndroidUtilities.dp(18), AndroidUtilities.dp(11), AndroidUtilities.dp(18), AndroidUtilities.dp(11));

        FrameLayout badge = new FrameLayout(context);
        GradientDrawable sq = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{topColor, bottomColor});
        sq.setCornerRadius(AndroidUtilities.dp(9));
        badge.setBackground(sq);
        ImageView iv = new ImageView(context);
        iv.setImageResource(iconRes);
        iv.setColorFilter(Color.WHITE);
        badge.addView(iv, LayoutHelper.createFrame(18, 18, Gravity.CENTER));
        row.addView(badge, LayoutHelper.createLinear(32, 32, 0, 0, 14, 0));

        TextView title = new TextView(context);
        title.setText(titleText);
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        title.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(title, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 8, 0));

        TextView value = new TextView(context);
        value.setText(initialValue);
        value.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        value.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader));
        value.setSingleLine(true);
        value.setEllipsize(TextUtils.TruncateAt.END);
        value.setMaxWidth(AndroidUtilities.dp(150));
        row.addView(value, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

        row.setOnClickListener(v -> onClick.run());
        card.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        if (dividerAfter) {
            addInsetDivider(card, context);
        }
        return value;
    }

    private static void addInsetDivider(LinearLayout card, Context context) {
        View div = new View(context);
        div.setBackgroundColor(Theme.getColor(Theme.key_divider));
        LinearLayout.LayoutParams lp = LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1);
        lp.leftMargin = AndroidUtilities.dp(64);
        card.addView(div, lp);
    }

    // ---- Native Dialog Pickers ----

    private static String formatModeInstructionBadge(AiCallConfig config) {
        String id = config.getProfileId();
        if ("custom".equals(id)) {
            return config.hasCustomProfileInstruction("custom") ? "Custom Saved" : "Tap to Write";
        }
        return config.hasCustomProfileInstruction(id) ? "Edited" : "Default";
    }

    private void showProfileInstructionDialog(final Context context, final AiCallConfig config) {
        final String activeId = config.getProfileId();
        final String currentPrompt = config.getProfileInstruction(activeId);
        final EditTextBoldCursor input = createDialogInput(context,
                "Write exact instructions for this mode (tone, rules, language, what to say or avoid)...",
                currentPrompt, true);

        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(config.getProfileLabel() + " · Instruction");
        builder.setView(wrapDialogInput(context, input));
        builder.setPositiveButton("Save", (d, w) -> {
            String val = input.getText() != null ? input.getText().toString().trim() : "";
            config.setProfileInstruction(activeId, val);
            if (modeInstructionValueView != null) {
                modeInstructionValueView.setText(formatModeInstructionBadge(config));
            }
            BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, "Mode instruction saved").show();
        });
        if (!"custom".equals(activeId)) {
            builder.setNeutralButton("Reset Default", (d, w) -> {
                config.resetProfileInstruction(activeId);
                if (modeInstructionValueView != null) {
                    modeInstructionValueView.setText(formatModeInstructionBadge(config));
                }
                BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, "Restored default mode instruction").show();
            });
        }
        builder.setNegativeButton("Cancel", null);
        showDialog(builder.create());
    }

    private void showVoiceDialog(final Context context, final AiCallConfig config) {
        ScrollView scroll = new ScrollView(context);
        LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(AndroidUtilities.dp(8), AndroidUtilities.dp(6), AndroidUtilities.dp(8), AndroidUtilities.dp(6));
        scroll.addView(list, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final String selectedVoice = config.getVoiceName();
        final TextView[] activePlayBtn = new TextView[]{null};
        final AlertDialog[] dialogHolder = new AlertDialog[]{null};

        for (int i = 0; i < AiCallConfig.VOICE_NAMES.length; i++) {
            final int idx = i;
            final String vName = AiCallConfig.VOICE_NAMES[i];
            final String vLabel = AiCallConfig.VOICE_LABELS[i];
            boolean isCurrent = vName.equals(selectedVoice);

            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(Theme.getSelectorDrawable(false));
            row.setPadding(AndroidUtilities.dp(14), AndroidUtilities.dp(9), AndroidUtilities.dp(12), AndroidUtilities.dp(9));

            TextView radio = new TextView(context);
            radio.setText(isCurrent ? "●" : "○");
            radio.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
            radio.setTextColor(isCurrent ? 0xFF2AABEE : Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
            row.addView(radio, LayoutHelper.createLinear(24, LayoutHelper.WRAP_CONTENT, 0, 0, 8, 0));

            TextView title = new TextView(context);
            title.setText(vLabel);
            title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            title.setTypeface(isCurrent ? AndroidUtilities.bold() : null);
            title.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(title, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 8, 0));

            final TextView playBtn = new TextView(context);
            playBtn.setText("▶");
            playBtn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            playBtn.setTextColor(Color.WHITE);
            playBtn.setGravity(Gravity.CENTER);
            GradientDrawable pBg = new GradientDrawable();
            pBg.setShape(GradientDrawable.OVAL);
            pBg.setColor(0xFF2AABEE);
            playBtn.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), pBg, pBg));

            playBtn.setOnClickListener(v -> {
                if (activePlayBtn[0] == playBtn && "■".equals(playBtn.getText().toString())) {
                    VoicePreviewPlayer.stopCurrent();
                    playBtn.setText("▶");
                    activePlayBtn[0] = null;
                    return;
                }
                if (activePlayBtn[0] != null) {
                    activePlayBtn[0].setText("▶");
                }
                activePlayBtn[0] = playBtn;
                VoicePreviewPlayer.previewVoice(context, vName, (loading, playing, error) -> {
                    if (activePlayBtn[0] != playBtn) {
                        playBtn.setText("▶");
                        return;
                    }
                    if (loading) {
                        playBtn.setText("…");
                    } else if (playing) {
                        playBtn.setText("■");
                    } else {
                        playBtn.setText("▶");
                        activePlayBtn[0] = null;
                        if (error != null && !error.isEmpty()) {
                            BulletinFactory.of(this).createErrorBulletin(error).show();
                        }
                    }
                });
            });
            row.addView(playBtn, LayoutHelper.createLinear(34, 34));

            row.setOnClickListener(v -> {
                VoicePreviewPlayer.stopCurrent();
                config.setVoiceName(vName);
                voiceValueView.setText(vLabel);
                refreshHeroCard(config);
                if (dialogHolder[0] != null) {
                    dialogHolder[0].dismiss();
                }
            });

            list.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("Select AI Voice (Tap ▶ to Preview)");
        builder.setView(scroll);
        builder.setNegativeButton("Close", null);
        AlertDialog dialog = builder.create();
        dialog.setOnDismissListener(d -> VoicePreviewPlayer.stopCurrent());
        dialogHolder[0] = dialog;
        showDialog(dialog);
    }

    private void showEmotionDialog(Context context, final AiCallConfig config) {
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("Emotion & Speaking Style");
        builder.setItems(AiCallConfig.EMOTION_LABELS, (dialog, which) -> {
            if (which >= 0 && which < AiCallConfig.EMOTION_IDS.length) {
                String id = AiCallConfig.EMOTION_IDS[which];
                if ("custom".equals(id)) {
                    showCustomEmotionInputDialog(context, config);
                } else {
                    config.setEmotionId(id);
                    emotionValueView.setText(config.getEmotionLabel());
                }
            }
        });
        showDialog(builder.create());
    }

    private void showCustomEmotionInputDialog(Context context, final AiCallConfig config) {
        final EditTextBoldCursor input = createDialogInput(context,
                "e.g. Speak softly with empathy, pause naturally, and laugh lightly when appropriate",
                config.getCustomEmotion(), true);
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("Custom Emotion & Tone");
        builder.setView(wrapDialogInput(context, input));
        builder.setPositiveButton("Save", (d, w) -> {
            String val = input.getText() != null ? input.getText().toString().trim() : "";
            config.setCustomEmotion(val);
            config.setEmotionId("custom");
            emotionValueView.setText(config.getEmotionLabel());
        });
        builder.setNegativeButton("Cancel", null);
        showDialog(builder.create());
    }

    private void showOwnerDataDialog(Context context, final AiCallConfig config) {
        final EditTextBoldCursor input = createDialogInput(context,
                "Write your name, availability, schedule, or rules for answering callers...",
                config.getOwnerData(), true);
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("Owner Data & Instructions");
        builder.setView(wrapDialogInput(context, input));
        builder.setPositiveButton("Save", (d, w) -> {
            String val = input.getText() != null ? input.getText().toString().trim() : "";
            config.setOwnerData(val);
            ownerDataValueView.setText(formatOwnerDataBadge(val));
            BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, "Owner data saved").show();
        });
        builder.setNegativeButton("Cancel", null);
        showDialog(builder.create());
    }

    private void showApiKeyDialog(Context context, final AiCallConfig config) {
        final EditTextBoldCursor input = createDialogInput(context, "AIzaSy...", config.getApiKey(), false);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("Google AI Studio API Key (Local)");
        builder.setView(wrapDialogInput(context, input));
        builder.setPositiveButton("Save", (d, w) -> {
            String val = input.getText() != null ? input.getText().toString().trim() : "";
            config.setApiKey(val);
            apiKeyValueView.setText(val.isEmpty() ? "Tap to add key" : "Saved locally");
            BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, val.isEmpty() ? "API key cleared" : "API key saved locally").show();
        });
        builder.setNeutralButton("Clear", (d, w) -> {
            config.setApiKey("");
            apiKeyValueView.setText("Tap to add key");
        });
        builder.setNegativeButton("Cancel", null);
        showDialog(builder.create());
    }

    private void showModelDialog(Context context, final AiCallConfig config) {
        String[] options = new String[AiCallConfig.MODEL_LABELS.length + 1];
        System.arraycopy(AiCallConfig.MODEL_LABELS, 0, options, 0, AiCallConfig.MODEL_LABELS.length);
        options[options.length - 1] = "Custom Model ID...";

        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("Select Gemini Live Model");
        builder.setItems(options, (dialog, which) -> {
            if (which >= 0 && which < AiCallConfig.MODEL_IDS.length) {
                config.applyModelPreset(AiCallConfig.MODEL_IDS[which]);
                modelValueView.setText(config.getPresetLabelForModel(config.getModelId()));
                apiVersionValueView.setText(config.getApiVersion());
                refreshHeroCard(config);
            } else if (which == options.length - 1) {
                showCustomModelIdDialog(context, config);
            }
        });
        showDialog(builder.create());
    }

    private void showCustomModelIdDialog(Context context, final AiCallConfig config) {
        final EditTextBoldCursor input = createDialogInput(context, "e.g. gemini-3.8-live", config.getModelId(), false);
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("Custom Model ID");
        builder.setView(wrapDialogInput(context, input));
        builder.setPositiveButton("Save", (d, w) -> {
            String val = input.getText() != null ? input.getText().toString().trim() : "";
            if (!val.isEmpty()) {
                config.setModelId(val);
                modelValueView.setText(config.getPresetLabelForModel(val));
                refreshHeroCard(config);
            }
        });
        builder.setNegativeButton("Cancel", null);
        showDialog(builder.create());
    }

    private void showApiVersionDialog(Context context, final AiCallConfig config) {
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("WebSocket API Version");
        builder.setItems(AiCallConfig.API_VERSIONS, (dialog, which) -> {
            if (which >= 0 && which < AiCallConfig.API_VERSIONS.length) {
                String ver = AiCallConfig.API_VERSIONS[which];
                config.setApiVersion(ver);
                apiVersionValueView.setText(ver);
            }
        });
        showDialog(builder.create());
    }

    private void showOutgoingGoalDialog(Context context) {
        if (!hasAudioPermission(context)) {
            requestAudioPermission();
            return;
        }
        final EditTextBoldCursor input = createDialogInput(context,
                "Optional call goal (e.g. Tell them I'll call back in 15 mins)", "", true);
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("AI Outgoing Call Goal");
        builder.setView(wrapDialogInput(context, input));
        builder.setPositiveButton("Choose Contact", (d, w) -> {
            String goal = input.getText() != null ? input.getText().toString().trim() : "";
            showOutgoingContactPicker(context, goal);
        });
        builder.setNegativeButton("Cancel", null);
        showDialog(builder.create());
    }

    private void showOutgoingContactPicker(Context context, final String goal) {
        ArrayList<TLRPC.TL_contact> rawContacts = ContactsController.getInstance(currentAccount).contacts;
        final ArrayList<TLRPC.User> users = new ArrayList<>();
        ArrayList<CharSequence> names = new ArrayList<>();
        if (rawContacts != null) {
            for (TLRPC.TL_contact c : rawContacts) {
                TLRPC.User u = MessagesController.getInstance(currentAccount).getUser(c.user_id);
                if (u != null && !u.bot && !u.self) {
                    users.add(u);
                    names.add(ContactsController.formatName(u.first_name, u.last_name));
                }
            }
        }
        if (users.isEmpty()) {
            BulletinFactory.of(this).createErrorBulletin("No contacts found to call").show();
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("Start AI Outgoing Call");
        builder.setItems(names.toArray(new CharSequence[0]), (dialog, which) -> {
            if (which >= 0 && which < users.size() && getParentActivity() != null) {
                TLRPC.User target = users.get(which);
                AiCallController.getInstance().prepareAiOutgoingCall(target.id, goal, false);
                VoIPHelper.startCall(target, false, false, getParentActivity(), null, AccountInstance.getInstance(currentAccount));
            }
        });
        showDialog(builder.create());
    }

    // ---- UI Helpers ----

    private static String formatOwnerDataBadge(String data) {
        if (data == null || data.trim().isEmpty()) return "Not set";
        return data.trim().length() + " chars";
    }

    private void updateDelayLabel(int seconds) {
        if (delayValueView == null) return;
        if (seconds == 0) delayValueView.setText("0s (Instant)");
        else if (seconds == 60) delayValueView.setText("60s (1 min)");
        else delayValueView.setText(seconds + "s");
    }

    private static LinearLayout createCard(Context context) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(AndroidUtilities.dp(16));
        bg.setColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        card.setBackground(bg);
        return card;
    }

    private static void addHeader(LinearLayout card, Context context, String title) {
        HeaderCell header = new HeaderCell(context);
        header.setText(title);
        card.addView(header, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private static void addInfo(LinearLayout root, Context context, String text) {
        TextInfoPrivacyCell info = new TextInfoPrivacyCell(context);
        info.setText(text);
        root.addView(info, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private static EditTextBoldCursor createDialogInput(Context context, String hint, String initial, boolean multiline) {
        EditTextBoldCursor input = new EditTextBoldCursor(context);
        input.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        input.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        input.setHintColor(Theme.getColor(Theme.key_dialogTextHint));
        input.setCursorColor(Theme.getColor(Theme.key_dialogTextBlack));
        input.setCursorSize(AndroidUtilities.dp(20));
        input.setLineColors(
                Theme.getColor(Theme.key_windowBackgroundWhiteInputField),
                Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated),
                Theme.getColor(Theme.key_text_RedRegular)
        );
        input.setHint(hint);
        if (multiline) {
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            input.setMinLines(3);
            input.setMaxLines(8);
            input.setGravity(Gravity.TOP | Gravity.START);
        } else {
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            input.setSingleLine(true);
        }
        if (initial != null) {
            input.setText(initial);
        }
        return input;
    }

    private static FrameLayout wrapDialogInput(Context context, View input) {
        FrameLayout box = new FrameLayout(context);
        box.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(6), AndroidUtilities.dp(20), AndroidUtilities.dp(6));
        box.addView(input, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return box;
    }

    private static boolean hasAudioPermission(Context context) {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestAudioPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && getParentActivity() != null) {
            getParentActivity().requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQUEST_CODE_RECORD_AUDIO);
        }
    }
}
