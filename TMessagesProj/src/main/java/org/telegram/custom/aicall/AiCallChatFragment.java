package org.telegram.custom.aicall;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Max-level Telegram-native Live Call Chat Fragment:
 * - Authentic asymmetric Telegram chat bubbles with dark/light theme support
 * - Clickable 🌐 Original toggle pill on translated caller messages
 * - Circular VoIP-style bottom control dock (Take Over / Return to AI, Listen Live, End Call)
 */
public class AiCallChatFragment extends BaseFragment implements CallContextMemory.ChatUpdateListener {

    private TextView statusDotView;
    private TextView statusBannerView;
    private ScrollView chatScrollView;
    private LinearLayout messagesContainer;
    private TextView handoverBtn;
    private TextView listenBtn;
    private TextView endCallBtn;

    private final SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm", Locale.US);
    private final Set<Long> showOriginalTimestamps = new HashSet<>();

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle("Live AI Call Chat");
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));

        // --- Live Status Bar ---
        LinearLayout statusBar = new LinearLayout(context);
        statusBar.setOrientation(LinearLayout.HORIZONTAL);
        statusBar.setGravity(Gravity.CENTER_VERTICAL);
        statusBar.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        statusBar.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(10), AndroidUtilities.dp(16), AndroidUtilities.dp(10));

        statusDotView = new TextView(context);
        statusDotView.setText("●");
        statusDotView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        statusBar.addView(statusDotView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 8, 0));

        statusBannerView = new TextView(context);
        statusBannerView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        statusBannerView.setTypeface(AndroidUtilities.bold());
        statusBannerView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        statusBar.addView(statusBannerView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        root.addView(statusBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        View topDivider = new View(context);
        topDivider.setBackgroundColor(Theme.getColor(Theme.key_divider));
        root.addView(topDivider, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1));

        // --- Chat Area ---
        chatScrollView = new ScrollView(context);
        chatScrollView.setFillViewport(true);
        root.addView(chatScrollView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 0, 1f));

        messagesContainer = new LinearLayout(context);
        messagesContainer.setOrientation(LinearLayout.VERTICAL);
        messagesContainer.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(12), AndroidUtilities.dp(12), AndroidUtilities.dp(12));
        chatScrollView.addView(messagesContainer, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View bottomDivider = new View(context);
        bottomDivider.setBackgroundColor(Theme.getColor(Theme.key_divider));
        root.addView(bottomDivider, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1));

        // --- Telegram VoIP-style Pill Dock ---
        LinearLayout controlsBar = new LinearLayout(context);
        controlsBar.setOrientation(LinearLayout.HORIZONTAL);
        controlsBar.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        controlsBar.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(10), AndroidUtilities.dp(12), AndroidUtilities.dp(12));
        root.addView(controlsBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        handoverBtn = createActionButton(context, 0xFF2AABEE, 0xFF1D8ED1);
        handoverBtn.setOnClickListener(v -> {
            AiCallSessionState state = AiCallController.getInstance().getState();
            if (state.getMode() == AiCallSessionState.Mode.IDLE) return;
            if (state.isAiActive()) {
                AiCallActionBus.dispatch(AiCallActionBus.ACTION_TAKE_OVER, null);
            } else {
                AiCallActionBus.dispatch(AiCallActionBus.ACTION_HANDOVER_TO_AI, null);
            }
            refreshUI();
        });
        controlsBar.addView(handoverBtn, LayoutHelper.createLinear(0, 44, 1.3f, 0, 0, 8, 0));

        listenBtn = createActionButton(context, 0xFF64748B, 0xFF475569);
        listenBtn.setOnClickListener(v -> {
            AiCallSessionState state = AiCallController.getInstance().getState();
            if (state.getMode() == AiCallSessionState.Mode.IDLE) return;
            Bundle b = new Bundle();
            b.putBoolean(AiCallActionBus.EXTRA_ENABLED, !state.isAnonymousListenIn());
            AiCallActionBus.dispatch(AiCallActionBus.ACTION_TOGGLE_LISTEN_IN, b);
            refreshUI();
        });
        controlsBar.addView(listenBtn, LayoutHelper.createLinear(0, 44, 1.1f, 0, 0, 8, 0));

        endCallBtn = createActionButton(context, 0xFFE53935, 0xFFC62828);
        endCallBtn.setText("End Call");
        endCallBtn.setOnClickListener(v -> {
            AiCallActionBus.dispatch(AiCallActionBus.ACTION_END_CALL, null);
            finishFragment();
        });
        controlsBar.addView(endCallBtn, LayoutHelper.createLinear(0, 44, 0.9f));

        AiAudioBridge.getInstance().getMemory().addListener(this);
        refreshUI();

        fragmentView = root;
        return fragmentView;
    }

    @Override
    public void onFragmentDestroy() {
        AiAudioBridge.getInstance().getMemory().removeListener(this);
        super.onFragmentDestroy();
    }

    @Override
    public void onChatUpdated() {
        refreshUI();
    }

    private void refreshUI() {
        if (messagesContainer == null || getContext() == null) return;
        Context context = getContext();
        AiCallSessionState state = AiCallController.getInstance().getState();
        CallContextMemory memory = AiAudioBridge.getInstance().getMemory();

        actionBar.setSubtitle(memory.getPeerName() + " · " + memory.getSerialId());

        if (state.getMode() == AiCallSessionState.Mode.IDLE) {
            statusDotView.setTextColor(0xFF94A3B8);
            statusBannerView.setText("No active call — live chat & translation appear here during calls");
            handoverBtn.setText("Idle");
            handoverBtn.setEnabled(false);
            listenBtn.setText("Listen: OFF");
            listenBtn.setEnabled(false);
            endCallBtn.setEnabled(false);
        } else {
            handoverBtn.setEnabled(true);
            endCallBtn.setEnabled(true);
            if (state.isAiActive()) {
                statusDotView.setTextColor(0xFF22C55E);
                statusBannerView.setText("AI Handling (" + AiCallConfig.getInstance().getModelId() + ")"
                        + (state.isAnonymousListenIn() ? " · Listen: ON" : ""));
                handoverBtn.setText("Take Over");
                listenBtn.setEnabled(true);
                listenBtn.setText(state.isAnonymousListenIn() ? "Listen: ON" : "Listen: OFF");
            } else {
                statusDotView.setTextColor(0xFF2AABEE);
                statusBannerView.setText("You Are Speaking · Live Transcript Active");
                handoverBtn.setText("Return to AI");
                listenBtn.setEnabled(false);
                listenBtn.setText("Your Mic");
            }
        }

        messagesContainer.removeAllViews();
        List<CallContextMemory.ChatEntry> entries = memory.getEntriesSnapshot();
        if (entries.isEmpty()) {
            TextView empty = new TextView(context);
            empty.setText("Live translated speech & AI replies will appear here as chat bubbles...");
            empty.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            empty.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(48), AndroidUtilities.dp(24), AndroidUtilities.dp(32));
            messagesContainer.addView(empty, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        } else {
            boolean dark = isDarkTheme();
            String prevRole = "";
            for (CallContextMemory.ChatEntry entry : entries) {
                boolean showSender = !entry.role.equals(prevRole);
                messagesContainer.addView(createBubbleView(context, entry, memory.getPeerName(), dark, showSender),
                        LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, showSender ? 6 : 2, 0, 2));
                prevRole = entry.role;
            }
        }
        chatScrollView.post(() -> chatScrollView.fullScroll(View.FOCUS_DOWN));
    }

    private View createBubbleView(Context context, CallContextMemory.ChatEntry entry, String peerName, boolean dark, boolean showSender) {
        LinearLayout wrapper = new LinearLayout(context);
        wrapper.setOrientation(LinearLayout.VERTICAL);

        if ("SYSTEM".equals(entry.role)) {
            wrapper.setGravity(Gravity.CENTER_HORIZONTAL);
            TextView pill = new TextView(context);
            pill.setText(entry.text);
            pill.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
            pill.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
            pill.setBackground(Theme.createRoundRectDrawable(AndroidUtilities.dp(12), dark ? 0x22FFFFFF : 0x12000000));
            pill.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(5), AndroidUtilities.dp(12), AndroidUtilities.dp(5));
            wrapper.addView(pill, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
            return wrapper;
        }

        boolean isCaller = "CALLER".equals(entry.role);
        boolean isOwner = "OWNER".equals(entry.role);
        wrapper.setGravity(isCaller ? Gravity.START : Gravity.END);

        LinearLayout bubble = new LinearLayout(context);
        bubble.setOrientation(LinearLayout.VERTICAL);
        bubble.setBackground(createBubbleBg(dark, isCaller, isOwner));
        bubble.setPadding(AndroidUtilities.dp(13), AndroidUtilities.dp(8), AndroidUtilities.dp(12), AndroidUtilities.dp(7));

        if (showSender) {
            TextView senderView = new TextView(context);
            if (isCaller) {
                senderView.setText(peerName != null && !peerName.isEmpty() ? peerName : "Caller");
                senderView.setTextColor(dark ? 0xFF64B5F6 : 0xFF1D74D2);
            } else if (isOwner) {
                senderView.setText("You");
                senderView.setTextColor(dark ? 0xFF86EFAC : 0xFF15803D);
            } else {
                senderView.setText("AI Assistant");
                senderView.setTextColor(dark ? 0xFFBAE6FD : 0xFF0369A1);
            }
            senderView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
            senderView.setTypeface(AndroidUtilities.bold());
            bubble.addView(senderView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 2));
        }

        final boolean showOrig = isCaller
                && entry.originalText != null
                && !entry.originalText.isEmpty()
                && !entry.originalText.equalsIgnoreCase(entry.text)
                && showOriginalTimestamps.contains(entry.timestampMs);

        TextView bodyView = new TextView(context);
        bodyView.setText(showOrig ? entry.originalText : entry.text);
        bodyView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        bodyView.setTextColor(dark ? Color.WHITE : 0xFF111827);
        bodyView.setMaxWidth(AndroidUtilities.dp(275));
        bodyView.setLineSpacing(AndroidUtilities.dp(2), 1f);
        bubble.addView(bodyView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

        if (isCaller && entry.originalText != null && !entry.originalText.isEmpty()
                && !entry.originalText.equalsIgnoreCase(entry.text)) {
            LinearLayout origPill = new LinearLayout(context);
            origPill.setOrientation(LinearLayout.HORIZONTAL);
            origPill.setGravity(Gravity.CENTER_VERTICAL);
            origPill.setPadding(AndroidUtilities.dp(8), AndroidUtilities.dp(3), AndroidUtilities.dp(9), AndroidUtilities.dp(3));
            GradientDrawable pBg = new GradientDrawable();
            pBg.setCornerRadius(AndroidUtilities.dp(10));
            pBg.setColor(dark ? 0x2664B5F6 : 0x181D74D2);
            origPill.setBackground(new RippleDrawable(ColorStateList.valueOf(0x332AABEE), pBg, pBg));

            ImageView trIcon = new ImageView(context);
            trIcon.setImageResource(R.drawable.msg_translate);
            trIcon.setColorFilter(dark ? 0xFF64B5F6 : 0xFF1D74D2);
            origPill.addView(trIcon, LayoutHelper.createLinear(13, 13, 0, 0, 5, 0));

            TextView origLbl = new TextView(context);
            String langSuffix = (entry.originalLang != null && !entry.originalLang.isEmpty()) ? (" (" + entry.originalLang + ")") : "";
            origLbl.setText(showOrig ? "Show Translated" : ("Original" + langSuffix));
            origLbl.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
            origLbl.setTypeface(AndroidUtilities.bold());
            origLbl.setTextColor(dark ? 0xFF64B5F6 : 0xFF1D74D2);
            origPill.addView(origLbl);

            final long tsKey = entry.timestampMs;
            origPill.setOnClickListener(v -> {
                if (showOriginalTimestamps.contains(tsKey)) {
                    showOriginalTimestamps.remove(tsKey);
                } else {
                    showOriginalTimestamps.add(tsKey);
                }
                refreshUI();
            });
            bubble.addView(origPill, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 5, 0, 2));
        }

        TextView tsView = new TextView(context);
        tsView.setText(timeFmt.format(new Date(entry.timestampMs)));
        tsView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        tsView.setTextColor(dark ? 0x99DCEBFA : 0xFF64748B);
        tsView.setGravity(Gravity.END);
        bubble.addView(tsView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 0));

        wrapper.addView(bubble, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        return wrapper;
    }

    private static Drawable createBubbleBg(boolean dark, boolean isCaller, boolean isOwner) {
        GradientDrawable gd = new GradientDrawable();
        if (isCaller) {
            gd.setColor(dark ? 0xFF1D2938 : 0xFFFFFFFF);
            gd.setCornerRadii(new float[]{
                    r(18), r(18), r(18), r(18), r(18), r(18), r(5), r(5)
            });
        } else if (isOwner) {
            gd.setColor(dark ? 0xFF1B5E4B : 0xFFDCFCE7);
            gd.setCornerRadii(new float[]{
                    r(18), r(18), r(18), r(18), r(5), r(5), r(18), r(18)
            });
        } else {
            gd.setColor(dark ? 0xFF2B5278 : 0xFFE0F2FE);
            gd.setCornerRadii(new float[]{
                    r(18), r(18), r(18), r(18), r(5), r(5), r(18), r(18)
            });
        }
        return gd;
    }

    private static float r(int dp) {
        return AndroidUtilities.dp(dp);
    }

    private boolean isDarkTheme() {
        int bg = Theme.getColor(Theme.key_windowBackgroundWhite);
        int lum = (Color.red(bg) * 299 + Color.green(bg) * 587 + Color.blue(bg) * 114) / 1000;
        return lum < 128;
    }

    private TextView createActionButton(Context context, int bgColor, int pressedColor) {
        TextView btn = new TextView(context);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        btn.setTypeface(AndroidUtilities.bold());
        btn.setTextColor(0xFFFFFFFF);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(Theme.createSimpleSelectorRoundRectDrawable(AndroidUtilities.dp(22), bgColor, pressedColor));
        btn.setPadding(AndroidUtilities.dp(10), AndroidUtilities.dp(8), AndroidUtilities.dp(10), AndroidUtilities.dp(8));
        return btn;
    }
}
