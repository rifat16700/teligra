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
import org.telegram.ui.Cells.ShadowSectionCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.SlideChooseView;
import org.telegram.ui.Components.voip.VoIPHelper;

import java.util.ArrayList;

/**
 * Max-level Telegram-native Settings UI modeled after Telegram's Chat Settings (ThemeActivity)
 * & Chat Folders (FiltersSetupActivity):
 * - Top LIVE Interactive Call & Live-Translate Preview with clickable 🌐 Original toggle
 * - Official Telegram SlideChooseView for Ring Delay
 * - Edge-to-edge white sections separated by Telegram ShadowSectionCell dividers & info footers
 * - Gemini 3.5 Live Transcribe & Live Translate language selector
 */
public class AiCallSettingsActivity extends BaseFragment {

    private static final int REQUEST_CODE_RECORD_AUDIO = 9002;
    private static final int[] RING_DELAY_STEPS = { 0, 5, 10, 15, 30, 60 };
    private static final String[] RING_DELAY_LABELS = { "0s", "5s", "10s", "15s", "30s", "60s" };

    // Live Preview Views
    private TextView previewStatusPill;
    private TextView previewVideoBadge;
    private TextView previewCallerHeader;
    private TextView previewCallerText;
    private LinearLayout previewTranslatePill;
    private TextView previewTranslateBtnLabel;
    private TextView previewAiHeader;
    private TextView previewAiText;
    private boolean previewShowOriginal = false;

    private LinearLayout pendingSuggestionSection;
    private TextView pendingSuggestionTextView;
    private LinearLayout busyChipsRow;
    private TextCheckCell autoAnswerCheckCell;
    private TextView callFilterValueView;
    private SlideChooseView delaySlideView;
    private TextView delayCaptionView;
    private TextView transcriptLangValueView;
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
        scrollView.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // --- 1. LIVE Interactive Call & Translation Preview (Chat Settings style) ---
        root.addView(buildLivePreviewBox(context, config),
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // --- Pending Owner Update Suggestion ---
        pendingSuggestionSection = buildPendingSuggestionSection(context, config);
        root.addView(pendingSuggestionSection,
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        refreshPendingSuggestionCard(config);

        // --- 2. Quick Busy Status (1-Tap) ---
        LinearLayout busySection = createEdgeSection(context);
        root.addView(busySection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addHeader(busySection, context, "Quick Busy Status (Auto-Expires)");
        HorizontalScrollView busyScroll = new HorizontalScrollView(context);
        busyScroll.setHorizontalScrollBarEnabled(false);
        busyScroll.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(2), AndroidUtilities.dp(16), AndroidUtilities.dp(14));
        busyChipsRow = new LinearLayout(context);
        busyChipsRow.setOrientation(LinearLayout.HORIZONTAL);
        busyScroll.addView(busyChipsRow);
        busySection.addView(busyScroll, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        rebuildBusyChips(context, config);

        addShadowSection(root, context);

        // --- 3. Activation, Call Filter & Telegram SlideChooseView Ring Delay ---
        LinearLayout generalSection = createEdgeSection(context);
        root.addView(generalSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addHeader(generalSection, context, "Activation & Ring Delay");

        autoAnswerCheckCell = new TextCheckCell(context);
        autoAnswerCheckCell.setTextAndCheck("AI Auto-Answer Calls", config.isAutoAnswerEnabled(), true);
        autoAnswerCheckCell.setOnClickListener(v -> {
            boolean next = !config.isAutoAnswerEnabled();
            if (next && !hasAudioPermission(context)) {
                requestAudioPermission();
            }
            config.setAutoAnswerEnabled(next);
            autoAnswerCheckCell.setChecked(next);
            refreshLivePreview(config);
        });
        generalSection.addView(autoAnswerCheckCell,
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        callFilterValueView = addSquircleRow(generalSection, context, R.drawable.msg_info, 0xFF0EA5E9, 0xFF0369A1,
                "Who Can Trigger Auto-Answer", formatFilterBadge(config), true,
                () -> showCallFilterDialog(context, config));

        LinearLayout delayWrap = new LinearLayout(context);
        delayWrap.setOrientation(LinearLayout.VERTICAL);
        delayWrap.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(10), AndroidUtilities.dp(20),
                AndroidUtilities.dp(4));

        LinearLayout delayTop = new LinearLayout(context);
        delayTop.setOrientation(LinearLayout.HORIZONTAL);
        TextView delayTitle = new TextView(context);
        delayTitle.setText("Ring Wait Before AI Answers");
        delayTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        delayTitle.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        delayTop.addView(delayTitle, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));

        delayCaptionView = new TextView(context);
        delayCaptionView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
        delayCaptionView.setTypeface(AndroidUtilities.bold());
        delayCaptionView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader));
        delayTop.addView(delayCaptionView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        delayWrap.addView(delayTop, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 2));

        delaySlideView = new SlideChooseView(context);
        delaySlideView.setOptions(nearestDelayIndex(config.getRingDelaySeconds()), RING_DELAY_LABELS);
        delaySlideView.setCallback(index -> {
            if (index >= 0 && index < RING_DELAY_STEPS.length) {
                int sec = RING_DELAY_STEPS[index];
                config.setRingDelaySeconds(sec);
                updateDelayLabel(sec);
                refreshLivePreview(config);
            }
        });
        delayWrap.addView(delaySlideView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 44));
        updateDelayLabel(config.getRingDelaySeconds());
        generalSection.addView(delayWrap, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addInfo(root, context, "Slide to set how long the phone rings normally before AI picks up. 0s answers immediately.");

        // --- 4. Live Transcribe & Live Translation (Gemini 3.5) ---
        LinearLayout translateSection = createEdgeSection(context);
        root.addView(translateSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addHeader(translateSection, context, "Live Transcribe & Translation (Gemini 3.5)");

        transcriptLangValueView = addSquircleRow(translateSection, context, R.drawable.msg_translate, 0xFF2AABEE, 0xFF1D74D2,
                "Caller Speech Language", config.getTranscriptLanguageLabel(), false,
                () -> showTranscriptLanguageDialog(context, config));

        addInfo(root, context,
                "No matter what language the caller speaks, Gemini 3.5 Live Translate converts it live into your chosen language. Tap 🌐 Original inside the live chat preview above or during a call to see their exact words.");

        // --- 5. Mode Profile, Voice, Emotion & Video Avatar ---
        LinearLayout personaSection = createEdgeSection(context);
        root.addView(personaSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addHeader(personaSection, context, "AI Persona, Voice & Video Avatar");

        TextView chipsLabel = new TextView(context);
        chipsLabel.setText("1-Tap Mode Preset");
        chipsLabel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        chipsLabel.setTypeface(AndroidUtilities.bold());
        chipsLabel.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        chipsLabel.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(4), AndroidUtilities.dp(20), AndroidUtilities.dp(6));
        personaSection.addView(chipsLabel);

        HorizontalScrollView chipsScroll = new HorizontalScrollView(context);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        chipsScroll.setPadding(AndroidUtilities.dp(16), 0, AndroidUtilities.dp(16), AndroidUtilities.dp(12));
        profileChipsRow = new LinearLayout(context);
        profileChipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsScroll.addView(profileChipsRow);
        personaSection.addView(chipsScroll, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        rebuildProfileChips(context, config);

        addInsetDivider(personaSection, context);

        modeInstructionValueView = addSquircleRow(personaSection, context, R.drawable.msg_edit, 0xFF6366F1, 0xFF4338CA,
                "Mode / Custom Instruction", formatModeInstructionBadge(config), true,
                () -> showProfileInstructionDialog(context, config));

        voiceValueView = addSquircleRow(personaSection, context, R.drawable.msg_voicechat, 0xFF38BDF8, 0xFF0284C7,
                "Studio Voice (Tap ▶ Preview)", config.getVoiceDisplayLabel(config.getVoiceName()), true,
                () -> showVoiceDialog(context, config));

        emotionValueView = addSquircleRow(personaSection, context, R.drawable.msg_callback, 0xFFA855F7, 0xFF7C3AED,
                "Emotion & Speaking Style", config.getEmotionLabel(), true,
                () -> showEmotionDialog(context, config));

        ownerDataValueView = addSquircleRow(personaSection, context, R.drawable.msg_edit, 0xFF10B981, 0xFF059669,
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
            refreshLivePreview(config);
        });
        personaSection.addView(videoAvatarCheckCell,
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addInfo(root, context,
                "In AI video calls, your real camera stays off—callers see an animated female cartoon avatar while AI answers questions about their video.");

        // --- 6. Gemini Live Engine (BYOK) ---
        LinearLayout engineSection = createEdgeSection(context);
        root.addView(engineSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addHeader(engineSection, context, "Gemini Live Connection (BYOK)");

        apiKeyValueView = addSquircleRow(engineSection, context, R.drawable.msg_info, 0xFFF59E0B, 0xFFD97706,
                "Google AI Studio Key", config.getApiKey().isEmpty() ? "Tap to add key" : "Saved locally", true,
                () -> showApiKeyDialog(context, config));

        modelValueView = addSquircleRow(engineSection, context, R.drawable.call, 0xFF6366F1, 0xFF4338CA,
                "Live AI Model", config.getPresetLabelForModel(config.getModelId()), true,
                () -> showModelDialog(context, config));

        dualModelCheckCell = new TextCheckCell(context);
        dualModelCheckCell.setTextAndCheck("Fast Live Pipeline (Owner Takeover Sync)", config.isDualModelEnabled(),
                true);
        dualModelCheckCell.setOnClickListener(v -> {
            boolean next = !config.isDualModelEnabled();
            config.setDualModelEnabled(next);
            dualModelCheckCell.setChecked(next);
        });
        engineSection.addView(dualModelCheckCell,
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        apiVersionValueView = addSquircleRow(engineSection, context, R.drawable.msg_info, 0xFF06B6D4, 0xFF0E7490,
                "WebSocket API Version", config.getApiVersion(), false,
                () -> showApiVersionDialog(context, config));

        addInfo(root, context,
                "Your API key stays strictly on this device. Offline/failed call summaries retry automatically once internet returns.");

        // --- 7. Recording, Actions & Saved Messages Cloud Archive ---
        LinearLayout toolsSection = createEdgeSection(context);
        root.addView(toolsSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addHeader(toolsSection, context, "Recording, Actions & Cloud Archive");

        autoRecordCheckCell = new TextCheckCell(context);
        autoRecordCheckCell.setTextAndCheck("Auto-Save Audio & Summary", config.isAutoRecordToSavedMessages(), true);
        autoRecordCheckCell.setOnClickListener(v -> {
            boolean next = !config.isAutoRecordToSavedMessages();
            config.setAutoRecordToSavedMessages(next);
            autoRecordCheckCell.setChecked(next);
        });
        toolsSection.addView(autoRecordCheckCell,
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        anonymousListenCheckCell = new TextCheckCell(context);
        anonymousListenCheckCell.setTextAndCheck("Listen Live by Default", config.isAnonymousListenDefault(), true);
        anonymousListenCheckCell.setOnClickListener(v -> {
            boolean next = !config.isAnonymousListenDefault();
            config.setAnonymousListenDefault(next);
            anonymousListenCheckCell.setChecked(next);
        });
        toolsSection.addView(anonymousListenCheckCell,
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        backgroundTranscriptCheckCell = new TextCheckCell(context);
        backgroundTranscriptCheckCell.setTextAndCheck("Handover Context Listener",
                config.isBackgroundTranscriptEnabled(), true);
        backgroundTranscriptCheckCell.setOnClickListener(v -> {
            boolean next = !config.isBackgroundTranscriptEnabled();
            config.setBackgroundTranscriptEnabled(next);
            backgroundTranscriptCheckCell.setChecked(next);
        });
        toolsSection.addView(backgroundTranscriptCheckCell,
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addSquircleRow(toolsSection, context, R.drawable.msg_callback, 0xFF22C55E, 0xFF15803D,
                "Place AI Outgoing Call", "Select Contact", true,
                () -> showOutgoingGoalDialog(context));

        int count = AiCallHistoryStore.loadAllRecords().size();
        historyValueView = addSquircleRow(toolsSection, context, R.drawable.call, 0xFFEC4899, 0xFFBE185D,
                "AI Call Archive (Saved Messages Sync)", count > 0 ? count + " calls" : "Sync Cloud", false,
                () -> presentFragment(new AiCallHistoryActivity()));

        addInfo(root, context,
                "Call recordings, transcripts, and Bengali summaries sync with Telegram Saved Messages across new devices. Open any contact's profile for Caller Data & History.");

        refreshLivePreview(config);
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
            historyValueView.setText(count > 0 ? count + " calls" : "Sync Cloud");
        }
        if (callFilterValueView != null) {
            callFilterValueView.setText(formatFilterBadge(config));
        }
        if (transcriptLangValueView != null) {
            transcriptLangValueView.setText(config.getTranscriptLanguageLabel());
        }
        if (ownerDataValueView != null) {
            ownerDataValueView.setText(formatOwnerDataBadge(config.getOwnerData()));
        }
        if (modeInstructionValueView != null) {
            modeInstructionValueView.setText(formatModeInstructionBadge(config));
        }
        if (delaySlideView != null) {
            delaySlideView.setOptions(nearestDelayIndex(config.getRingDelaySeconds()), RING_DELAY_LABELS);
        }
        updateDelayLabel(config.getRingDelaySeconds());
        if (getContext() != null) {
            rebuildBusyChips(getContext(), config);
        }
        refreshPendingSuggestionCard(config);
        refreshLivePreview(config);
    }

    // ---- LIVE Interactive Preview (Telegram Chat Settings Wallpaper Style) ----

    private LinearLayout buildLivePreviewBox(final Context context, final AiCallConfig config) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(AndroidUtilities.dp(14), AndroidUtilities.dp(14), AndroidUtilities.dp(14), AndroidUtilities.dp(16));
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF0F172A, 0xFF172554, 0xFF0F2942}
        );
        box.setBackground(bg);

        // Top live status strip
        LinearLayout topStrip = new LinearLayout(context);
        topStrip.setOrientation(LinearLayout.HORIZONTAL);
        topStrip.setGravity(Gravity.CENTER_VERTICAL);

        previewStatusPill = new TextView(context);
        previewStatusPill.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
        previewStatusPill.setTypeface(AndroidUtilities.bold());
        previewStatusPill.setTextColor(Color.WHITE);
        previewStatusPill.setPadding(AndroidUtilities.dp(10), AndroidUtilities.dp(4), AndroidUtilities.dp(10), AndroidUtilities.dp(4));
        GradientDrawable p1Bg = new GradientDrawable();
        p1Bg.setCornerRadius(AndroidUtilities.dp(12));
        p1Bg.setColor(0x33FFFFFF);
        previewStatusPill.setBackground(p1Bg);
        topStrip.addView(previewStatusPill, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 8, 0));

        previewVideoBadge = new TextView(context);
        previewVideoBadge.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
        previewVideoBadge.setTypeface(AndroidUtilities.bold());
        previewVideoBadge.setTextColor(0xFFBAE6FD);
        previewVideoBadge.setPadding(AndroidUtilities.dp(10), AndroidUtilities.dp(4), AndroidUtilities.dp(10), AndroidUtilities.dp(4));
        GradientDrawable p2Bg = new GradientDrawable();
        p2Bg.setCornerRadius(AndroidUtilities.dp(12));
        p2Bg.setColor(0x2838BDF8);
        previewVideoBadge.setBackground(p2Bg);
        topStrip.addView(previewVideoBadge, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

        box.addView(topStrip, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // Incoming Caller Bubble (Left) with Interactive 🌐 Original toggle
        LinearLayout callerRow = new LinearLayout(context);
        callerRow.setGravity(Gravity.START);
        LinearLayout callerBubble = new LinearLayout(context);
        callerBubble.setOrientation(LinearLayout.VERTICAL);
        callerBubble.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(8), AndroidUtilities.dp(12), AndroidUtilities.dp(8));
        GradientDrawable cBg = new GradientDrawable();
        cBg.setColor(0xFF1E293B);
        cBg.setCornerRadii(new float[]{
                AndroidUtilities.dp(16), AndroidUtilities.dp(16),
                AndroidUtilities.dp(16), AndroidUtilities.dp(16),
                AndroidUtilities.dp(16), AndroidUtilities.dp(16),
                AndroidUtilities.dp(4), AndroidUtilities.dp(4)
        });
        callerBubble.setBackground(cBg);

        previewCallerHeader = new TextView(context);
        previewCallerHeader.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
        previewCallerHeader.setTypeface(AndroidUtilities.bold());
        previewCallerHeader.setTextColor(0xFF60A5FA);
        callerBubble.addView(previewCallerHeader, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 2));

        previewCallerText = new TextView(context);
        previewCallerText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        previewCallerText.setTextColor(Color.WHITE);
        previewCallerText.setMaxWidth(AndroidUtilities.dp(260));
        callerBubble.addView(previewCallerText);

        previewTranslatePill = new LinearLayout(context);
        previewTranslatePill.setOrientation(LinearLayout.HORIZONTAL);
        previewTranslatePill.setGravity(Gravity.CENTER_VERTICAL);
        previewTranslatePill.setPadding(AndroidUtilities.dp(8), AndroidUtilities.dp(3), AndroidUtilities.dp(9), AndroidUtilities.dp(3));
        GradientDrawable trBg = new GradientDrawable();
        trBg.setCornerRadius(AndroidUtilities.dp(10));
        trBg.setColor(0x2860A5FA);
        previewTranslatePill.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), trBg, trBg));

        ImageView trIc = new ImageView(context);
        trIc.setImageResource(R.drawable.msg_translate);
        trIc.setColorFilter(0xFF60A5FA);
        previewTranslatePill.addView(trIc, LayoutHelper.createLinear(13, 13, 0, 0, 5, 0));

        previewTranslateBtnLabel = new TextView(context);
        previewTranslateBtnLabel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
        previewTranslateBtnLabel.setTypeface(AndroidUtilities.bold());
        previewTranslateBtnLabel.setTextColor(0xFF60A5FA);
        previewTranslatePill.addView(previewTranslateBtnLabel);

        previewTranslatePill.setOnClickListener(v -> {
            previewShowOriginal = !previewShowOriginal;
            refreshLivePreview(AiCallConfig.getInstance());
        });
        callerBubble.addView(previewTranslatePill, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 5, 0, 0));

        callerRow.addView(callerBubble, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        box.addView(callerRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 8));

        // Outgoing AI Assistant Bubble (Right)
        LinearLayout aiRow = new LinearLayout(context);
        aiRow.setGravity(Gravity.END);
        LinearLayout aiBubble = new LinearLayout(context);
        aiBubble.setOrientation(LinearLayout.VERTICAL);
        aiBubble.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(8), AndroidUtilities.dp(12), AndroidUtilities.dp(8));
        GradientDrawable aBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF2B5278, 0xFF346796}
        );
        aBg.setCornerRadii(new float[]{
                AndroidUtilities.dp(16), AndroidUtilities.dp(16),
                AndroidUtilities.dp(16), AndroidUtilities.dp(16),
                AndroidUtilities.dp(4), AndroidUtilities.dp(4),
                AndroidUtilities.dp(16), AndroidUtilities.dp(16)
        });
        aiBubble.setBackground(aBg);

        previewAiHeader = new TextView(context);
        previewAiHeader.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
        previewAiHeader.setTypeface(AndroidUtilities.bold());
        previewAiHeader.setTextColor(0xFFBAE6FD);
        aiBubble.addView(previewAiHeader, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 2));

        previewAiText = new TextView(context);
        previewAiText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        previewAiText.setTextColor(Color.WHITE);
        previewAiText.setMaxWidth(AndroidUtilities.dp(275));
        aiBubble.addView(previewAiText);

        aiRow.addView(aiBubble, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        box.addView(aiRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        return box;
    }

    private void refreshLivePreview(AiCallConfig config) {
        if (previewStatusPill == null || config == null) {
            return;
        }
        if (config.isBusyModeActive()) {
            previewStatusPill.setText("● Busy " + config.getBusyRemainingMinutes() + "m · " + config.getCallFilterLabel());
        } else if (config.isAutoAnswerEnabled()) {
            previewStatusPill.setText("● Auto-Answer · " + config.getRingDelaySeconds() + "s · " + config.getCallFilterLabel());
        } else {
            previewStatusPill.setText("Standby · \"Answer with AI\" on ring screen");
        }
        previewVideoBadge.setText(config.isAiVideoAvatarEnabled() ? "👧 Cartoon Video" : "🎙 Voice Call");

        String lang = config.getTranscriptLanguageCode();
        boolean translateEnabled = !"auto".equalsIgnoreCase(lang);
        previewCallerHeader.setText(translateEnabled
                ? ("Caller · Translated to " + lang.toUpperCase())
                : "Caller · Original Speech");

        String origSample = "\"Hello, is the owner available right now?\"";
        String translatedSample;
        if ("bn".equalsIgnoreCase(lang)) {
            translatedSample = "\"হ্যালো, উনি কি এখন ফ্রি আছেন?\"";
        } else if ("hi".equalsIgnoreCase(lang)) {
            translatedSample = "\"नमस्ते, क्या वे अभी बात कर सकते हैं?\"";
        } else if ("ar".equalsIgnoreCase(lang)) {
            translatedSample = "\"مرحباً، هل هو متاح للتحدث الآن؟\"";
        } else if ("ur".equalsIgnoreCase(lang)) {
            translatedSample = "\"ہیلو، کیا وہ ابھی بات کر سکتے ہیں؟\"";
        } else if ("es".equalsIgnoreCase(lang)) {
            translatedSample = "\"Hola, ¿está disponible en este momento?\"";
        } else if ("fr".equalsIgnoreCase(lang)) {
            translatedSample = "\"Bonjour, est-il disponible maintenant ?\"";
        } else {
            translatedSample = origSample;
        }

        boolean showOrigButton = translateEnabled && !"en".equalsIgnoreCase(lang);
        previewTranslatePill.setVisibility(showOrigButton ? View.VISIBLE : View.GONE);
        if (showOrigButton && previewShowOriginal) {
            previewCallerText.setText(origSample);
            previewTranslateBtnLabel.setText("Show Translated (" + lang + ")");
        } else {
            previewCallerText.setText(translateEnabled ? translatedSample : origSample);
            previewTranslateBtnLabel.setText("Original (en)");
        }

        previewAiHeader.setText("AI · " + config.getVoiceName() + " · " + config.getProfileLabel());
        String live = config.getActiveLiveOwnerStatus();
        if (!live.isEmpty()) {
            previewAiText.setText("\"আসসালামু আলাইকুম! " + live + "\"");
        } else if ("business".equals(config.getProfileId())) {
            previewAiText.setText("\"আসসালামু আলাইকুম, আমি ওনার অ্যাসিস্ট্যান্ট বলছি। কী বিষয়ে সাহায্য করতে পারি?\"");
        } else if ("busy".equals(config.getProfileId())) {
            previewAiText.setText("\"আসসালামু আলাইকুম, উনি এখন ব্যস্ত আছেন। জরুরি কোনো মেসেজ থাকলে আমাকে বলুন।\"");
        } else {
            previewAiText.setText("\"আসসালামু আলাইকুম! উনি এখন ফ্রি নেই, আমি কি আপনার মেসেজটা পৌঁছে দেবো?\"");
        }
    }

    private LinearLayout buildPendingSuggestionSection(final Context context, final AiCallConfig config) {
        LinearLayout wrap = createEdgeSection(context);
        wrap.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(14), AndroidUtilities.dp(16),
                AndroidUtilities.dp(14));

        TextView title = new TextView(context);
        title.setText("New Owner Update Learned From Your Call");
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
        title.setTypeface(AndroidUtilities.bold());
        title.setTextColor(0xFF10B981);
        wrap.addView(title);

        pendingSuggestionTextView = new TextView(context);
        pendingSuggestionTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        pendingSuggestionTextView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        pendingSuggestionTextView.setLineSpacing(AndroidUtilities.dp(3), 1f);
        wrap.addView(pendingSuggestionTextView,
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 6, 0, 10));

        LinearLayout btnRow = new LinearLayout(context);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        wrap.addView(btnRow);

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

        TextView dismissBtn = createActionChip(context, "Dismiss", 0x2264748B,
                Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        dismissBtn.setOnClickListener(v -> {
            config.setPendingOwnerSuggestion("");
            refreshPendingSuggestionCard(config);
        });
        btnRow.addView(dismissBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 34));
        return wrap;
    }

    private void refreshPendingSuggestionCard(AiCallConfig config) {
        if (pendingSuggestionSection == null || pendingSuggestionTextView == null)
            return;
        String pending = config.getPendingOwnerSuggestion();
        if (pending.isEmpty()) {
            pendingSuggestionSection.setVisibility(View.GONE);
        } else {
            pendingSuggestionTextView.setText(pending);
            pendingSuggestionSection.setVisibility(View.VISIBLE);
        }
    }

    private void rebuildBusyChips(final Context context, final AiCallConfig config) {
        if (busyChipsRow == null)
            return;
        busyChipsRow.removeAllViews();

        if (config.isBusyModeActive()) {
            TextView clearChip = createActionChip(context,
                    "● Busy (" + config.getBusyRemainingMinutes() + "m left) · Turn Off",
                    0xFFEF4444, Color.WHITE);
            clearChip.setOnClickListener(v -> {
                config.clearBusyMode();
                rebuildBusyChips(context, config);
                refreshLivePreview(config);
                BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, "Busy mode cleared").show();
            });
            busyChipsRow.addView(clearChip, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 36, 0, 0, 8, 0));
        }

        final String[] labels = { "Driving · 30m", "Meeting · 1h", "Busy · 2h", "Sleeping · 8h" };
        final String[] statuses = {
                "Owner is currently driving and cannot pick up calls right now.",
                "Owner is in a meeting for about 1 hour; take a message unless urgent.",
                "Owner is busy for the next 2 hours and will call back later.",
                "Owner is sleeping and unavailable until morning; take a message."
        };
        final long[] durations = { 30L * 60_000L, 60L * 60_000L, 120L * 60_000L, 8L * 3600_000L };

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
                refreshLivePreview(config);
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
                refreshLivePreview(config);
            }
        });
        showDialog(builder.create());
    }

    private void showTranscriptLanguageDialog(Context context, final AiCallConfig config) {
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("Live Translate Caller Speech To:");
        builder.setItems(AiCallConfig.TRANSCRIPT_LANG_LABELS, (dialog, which) -> {
            if (which >= 0 && which < AiCallConfig.TRANSCRIPT_LANG_CODES.length) {
                config.setTranscriptLanguageCode(AiCallConfig.TRANSCRIPT_LANG_CODES[which]);
                previewShowOriginal = false;
                if (transcriptLangValueView != null) {
                    transcriptLangValueView.setText(config.getTranscriptLanguageLabel());
                }
                refreshLivePreview(config);
                BulletinFactory.of(this)
                        .createSimpleBulletin(R.raw.contact_check, "Transcript language: " + config.getTranscriptLanguageLabel())
                        .show();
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
        if (profileChipsRow == null)
            return;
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
            chip.setPadding(AndroidUtilities.dp(14), AndroidUtilities.dp(7), AndroidUtilities.dp(14),
                    AndroidUtilities.dp(7));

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
                refreshLivePreview(config);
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
            LinearLayout section,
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
        row.setPadding(AndroidUtilities.dp(18), AndroidUtilities.dp(11), AndroidUtilities.dp(18),
                AndroidUtilities.dp(11));

        FrameLayout badge = new FrameLayout(context);
        GradientDrawable sq = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { topColor, bottomColor });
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
        value.setMaxWidth(AndroidUtilities.dp(155));
        row.addView(value, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

        row.setOnClickListener(v -> onClick.run());
        section.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        if (dividerAfter) {
            addInsetDivider(section, context);
        }
        return value;
    }

    private static void addInsetDivider(LinearLayout section, Context context) {
        View div = new View(context);
        div.setBackgroundColor(Theme.getColor(Theme.key_divider));
        LinearLayout.LayoutParams lp = LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1);
        lp.leftMargin = AndroidUtilities.dp(64);
        section.addView(div, lp);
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
                refreshLivePreview(config);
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
            BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check,
                    val.isEmpty() ? "API key cleared" : "API key saved locally").show();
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
                refreshLivePreview(config);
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
                refreshLivePreview(config);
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
                VoIPHelper.startCall(target, false, false, getParentActivity(), null,
                        AccountInstance.getInstance(currentAccount));
            }
        });
        showDialog(builder.create());
    }

    // ---- Native Telegram Section & Divider Helpers ----

    private static int nearestDelayIndex(int seconds) {
        int bestIdx = 2;
        int bestDiff = Integer.MAX_VALUE;
        for (int i = 0; i < RING_DELAY_STEPS.length; i++) {
            int d = Math.abs(RING_DELAY_STEPS[i] - seconds);
            if (d < bestDiff) {
                bestDiff = d;
                bestIdx = i;
            }
        }
        return bestIdx;
    }

    private static String formatOwnerDataBadge(String data) {
        if (data == null || data.trim().isEmpty())
            return "Not set";
        return data.trim().length() + " chars";
    }

    private void updateDelayLabel(int seconds) {
        if (delayCaptionView == null)
            return;
        if (seconds == 0)
            delayCaptionView.setText("0s (Instant)");
        else if (seconds == 60)
            delayCaptionView.setText("60s (1 min)");
        else
            delayCaptionView.setText(seconds + "s");
    }

    private static LinearLayout createEdgeSection(Context context) {
        LinearLayout section = new LinearLayout(context);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        return section;
    }

    private static void addHeader(LinearLayout section, Context context, String title) {
        HeaderCell header = new HeaderCell(context);
        header.setText(title);
        section.addView(header, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private static void addShadowSection(LinearLayout root, Context context) {
        ShadowSectionCell shadow = new ShadowSectionCell(context);
        shadow.setBackgroundDrawable(Theme.getThemedDrawableByKey(context, R.drawable.greydivider, Theme.key_windowBackgroundGrayShadow));
        root.addView(shadow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private static void addInfo(LinearLayout root, Context context, String text) {
        TextInfoPrivacyCell info = new TextInfoPrivacyCell(context);
        info.setText(text);
        Drawable d = Theme.getThemedDrawableByKey(context, R.drawable.greydivider_bottom, Theme.key_windowBackgroundGrayShadow);
        if (d != null) {
            info.setBackground(d);
        }
        root.addView(info, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private static EditTextBoldCursor createDialogInput(Context context, String hint, String initial,
            boolean multiline) {
        EditTextBoldCursor input = new EditTextBoldCursor(context);
        input.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        input.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        input.setHintColor(Theme.getColor(Theme.key_dialogTextHint));
        input.setCursorColor(Theme.getColor(Theme.key_dialogTextBlack));
        input.setCursorSize(AndroidUtilities.dp(20));
        input.setLineColors(
                Theme.getColor(Theme.key_windowBackgroundWhiteInputField),
                Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated),
                Theme.getColor(Theme.key_text_RedRegular));
        input.setHint(hint);
        if (multiline) {
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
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
        box.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(6), AndroidUtilities.dp(20),
                AndroidUtilities.dp(6));
        box.addView(input, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return box;
    }

    private static boolean hasAudioPermission(Context context) {
        return ContextCompat.checkSelfPermission(context,
                Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestAudioPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && getParentActivity() != null) {
            getParentActivity().requestPermissions(new String[] { Manifest.permission.RECORD_AUDIO },
                    REQUEST_CODE_RECORD_AUDIO);
        }
    }
}
