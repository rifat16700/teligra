package org.telegram.custom.aicall;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.AccountInstance;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.voip.VoIPHelper;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Unified per-caller AI Hub:
 * 1. "Call by AI" (Audio / Video Avatar) + VIP Exemption toggle.
 * 2. Layer 1 — Pinned Manual Rules (AI strictly obeys, never overwrites).
 * 3. Layer 2 — Auto-Learned Profile (synthesized by AI from History Data).
 * 4. Call History & Records for this contact.
 */
public class AiCallerProfileActivity extends BaseFragment {

    private static final int[] AVATAR_TOP = {
            0xFF549DF6, 0xFF8E63F5, 0xFF1DBA86, 0xFFF29C38, 0xFFEC5794, 0xFF29B6D8
    };
    private static final int[] AVATAR_BOTTOM = {
            0xFF2D6CE0, 0xFF6B3FD4, 0xFF0A8F63, 0xFFD97218, 0xFFC2326D, 0xFF0D83A8
    };

    private final long peerUserId;
    private final String peerName;
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("dd MMM, HH:mm", Locale.US);

    private LinearLayout rootContent;

    public AiCallerProfileActivity(long peerUserId, String peerName) {
        this.peerUserId = peerUserId;
        this.peerName = (peerName == null || peerName.trim().isEmpty()) ? "Caller" : peerName.trim();
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle(peerName);
        actionBar.setSubtitle("Caller Data & Call History");
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        ScrollView scrollView = new ScrollView(context);
        scrollView.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        scrollView.setFillViewport(true);

        rootContent = new LinearLayout(context);
        rootContent.setOrientation(LinearLayout.VERTICAL);
        rootContent.setPadding(AndroidUtilities.dp(14), AndroidUtilities.dp(12), AndroidUtilities.dp(14), AndroidUtilities.dp(24));
        scrollView.addView(rootContent, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        rebuildContent(context);
        fragmentView = scrollView;
        return fragmentView;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (getContext() != null && rootContent != null) {
            rebuildContent(getContext());
        }
    }

    private void rebuildContent(final Context context) {
        rootContent.removeAllViews();

        final AiCallConfig config = AiCallConfig.getInstance();
        final CallerProfileStore profileStore = CallerProfileStore.getInstance();
        final List<AiCallHistoryStore.CallRecord> allRecords = AiCallHistoryStore.loadAllRecords();
        final List<AiCallHistoryStore.CallRecord> callerRecords = new ArrayList<>();
        long totalSec = 0L;
        for (AiCallHistoryStore.CallRecord r : allRecords) {
            if (matchesCaller(r)) {
                callerRecords.add(r);
                totalSec += Math.max(0L, r.durationSec);
            }
        }

        // --- 1. Hero Profile & Call by AI Card ---
        LinearLayout heroCard = createCard(context);
        heroCard.setOrientation(LinearLayout.VERTICAL);
        heroCard.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(16), AndroidUtilities.dp(16), AndroidUtilities.dp(16));

        LinearLayout topHero = new LinearLayout(context);
        topHero.setOrientation(LinearLayout.HORIZONTAL);
        topHero.setGravity(Gravity.CENTER_VERTICAL);
        heroCard.addView(topHero, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextView avatar = new TextView(context);
        avatar.setText(getInitials(peerName));
        avatar.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 22);
        avatar.setTypeface(AndroidUtilities.bold());
        avatar.setTextColor(Color.WHITE);
        avatar.setGravity(Gravity.CENTER);
        int idx = Math.abs(peerName.hashCode()) % AVATAR_TOP.length;
        GradientDrawable avatarBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{AVATAR_TOP[idx], AVATAR_BOTTOM[idx]});
        avatarBg.setShape(GradientDrawable.OVAL);
        avatar.setBackground(avatarBg);
        topHero.addView(avatar, LayoutHelper.createLinear(58, 58, 0, 0, 14, 0));

        LinearLayout heroInfo = new LinearLayout(context);
        heroInfo.setOrientation(LinearLayout.VERTICAL);
        topHero.addView(heroInfo, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));

        TextView heroName = new TextView(context);
        heroName.setText(peerName);
        heroName.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        heroName.setTypeface(AndroidUtilities.bold());
        heroName.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        heroInfo.addView(heroName);

        TextView heroStats = new TextView(context);
        heroStats.setText(callerRecords.size() + (callerRecords.size() == 1 ? " call" : " calls")
                + (totalSec > 0 ? " · Total " + formatDuration(totalSec) : ""));
        heroStats.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        heroStats.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        heroInfo.addView(heroStats, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 3, 0, 0));

        if (peerUserId != 0L) {
            LinearLayout callBtnsRow = new LinearLayout(context);
            callBtnsRow.setOrientation(LinearLayout.HORIZONTAL);
            heroCard.addView(callBtnsRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 14, 0, 0));

            TextView voiceCallBtn = createSolidButton(context, "Call by AI (Voice)", 0xFF2AABEE, 0xFF1D8ED1);
            voiceCallBtn.setOnClickListener(v -> launchAiCallDialog(context, false));
            callBtnsRow.addView(voiceCallBtn, LayoutHelper.createLinear(0, 42, 1f, 0, 0, 8, 0));

            TextView videoCallBtn = createSolidButton(context, "AI Video Call", 0xFF7C3AED, 0xFF5B21B6);
            videoCallBtn.setOnClickListener(v -> launchAiCallDialog(context, true));
            callBtnsRow.addView(videoCallBtn, LayoutHelper.createLinear(0, 42, 1f));

            boolean isVip = config.isVipUser(peerUserId);
            TextView vipPill = createPillButton(context,
                    isVip ? "★ VIP Contact (AI Skips Auto-Answer)" : "☆ Mark as VIP (Skip Auto-Answer)",
                    isVip ? 0xFFF59E0B : 0xFF64748B);
            vipPill.setOnClickListener(v -> {
                boolean next = !config.isVipUser(peerUserId);
                config.setVipUser(peerUserId, next);
                BulletinFactory.of(this).createSimpleBulletin(
                        R.raw.contact_check,
                        next ? "Marked VIP — AI won't auto-answer in Except-VIP mode" : "Removed VIP mark").show();
                rebuildContent(context);
            });
            heroCard.addView(vipPill, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 34, 0, 10, 0, 0));
        }

        rootContent.addView(heroCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // --- 2. Layer 1: Pinned Manual Rules (AI Never Overwrites) ---
        LinearLayout pinnedCard = createCard(context);
        pinnedCard.setOrientation(LinearLayout.VERTICAL);

        HeaderCell pinHeader = new HeaderCell(context);
        pinHeader.setText("Pinned Rules (Manual · AI Never Overwrites)");
        pinnedCard.addView(pinHeader);

        final String pinnedRules = profileStore.getCallerData(peerUserId);
        TextView pinnedTv = new TextView(context);
        pinnedTv.setText(pinnedRules.isEmpty()
                ? "No strict manual rules yet. Add rules AI must always follow for this caller."
                : pinnedRules);
        pinnedTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        pinnedTv.setTextColor(pinnedRules.isEmpty()
                ? Theme.getColor(Theme.key_windowBackgroundWhiteGrayText)
                : Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        pinnedTv.setLineSpacing(AndroidUtilities.dp(3.5f), 1f);
        pinnedTv.setTextIsSelectable(true);
        pinnedTv.setPadding(AndroidUtilities.dp(18), AndroidUtilities.dp(2), AndroidUtilities.dp(18), AndroidUtilities.dp(10));
        pinnedCard.addView(pinnedTv);

        LinearLayout pinBtnRow = new LinearLayout(context);
        pinBtnRow.setPadding(AndroidUtilities.dp(18), 0, AndroidUtilities.dp(18), AndroidUtilities.dp(14));
        TextView editPinnedBtn = createPillButton(context, "Edit Pinned Rules", 0xFF2AABEE);
        editPinnedBtn.setOnClickListener(v -> showEditCallerDataDialog(context));
        pinBtnRow.addView(editPinnedBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 34));
        pinnedCard.addView(pinBtnRow);

        rootContent.addView(pinnedCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // --- 3. Layer 2: Auto-Learned Profile (Synthesized from History Data) ---
        LinearLayout autoCard = createCard(context);
        autoCard.setOrientation(LinearLayout.VERTICAL);

        HeaderCell autoHeader = new HeaderCell(context);
        autoHeader.setText("Auto-Learned Profile (Updated After Calls)");
        autoCard.addView(autoHeader);

        final String autoProfile = profileStore.getAutoProfile(peerUserId);
        TextView autoTv = new TextView(context);
        autoTv.setText(autoProfile.isEmpty()
                ? "Empty yet. After calls finish (or when you click Update), AI extracts schedules & facts from History Data here without touching Pinned Rules."
                : autoProfile);
        autoTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        autoTv.setTextColor(autoProfile.isEmpty()
                ? Theme.getColor(Theme.key_windowBackgroundWhiteGrayText)
                : Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        autoTv.setLineSpacing(AndroidUtilities.dp(3.5f), 1f);
        autoTv.setTextIsSelectable(true);
        autoTv.setPadding(AndroidUtilities.dp(18), AndroidUtilities.dp(2), AndroidUtilities.dp(18), AndroidUtilities.dp(10));
        autoCard.addView(autoTv);

        LinearLayout autoBtnsRow = new LinearLayout(context);
        autoBtnsRow.setOrientation(LinearLayout.HORIZONTAL);
        autoBtnsRow.setPadding(AndroidUtilities.dp(18), 0, AndroidUtilities.dp(18), AndroidUtilities.dp(14));

        final TextView mergeBtn = createPillButton(context, "Create / Update Now", 0xFF10B981);
        mergeBtn.setOnClickListener(v -> {
            if (peerUserId == 0L) {
                BulletinFactory.of(this).createErrorBulletin("Caller ID unavailable for this record").show();
                return;
            }
            mergeBtn.setEnabled(false);
            mergeBtn.setText("Updating with AI...");
            PostCallSummaryGenerator.mergeCallerDataWithAiAsync(peerUserId, peerName, (merged, usedAi) -> {
                mergeBtn.setEnabled(true);
                mergeBtn.setText("Create / Update Now");
                if (!merged.isEmpty()) {
                    BulletinFactory.of(this).createSimpleBulletin(
                            R.raw.contact_check,
                            usedAi ? "Auto-Learned Profile updated!" : "Saved local profile merge").show();
                    rebuildContent(context);
                } else {
                    BulletinFactory.of(this).createErrorBulletin("No history facts available yet").show();
                }
            });
        });
        autoBtnsRow.addView(mergeBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 34, 0, 0, 8, 0));

        if (!autoProfile.isEmpty()) {
            TextView clearAutoBtn = createPillButton(context, "Clear Auto Profile", 0xFFEF4444);
            clearAutoBtn.setOnClickListener(v -> {
                profileStore.setAutoProfile(peerUserId, "");
                rebuildContent(context);
            });
            autoBtnsRow.addView(clearAutoBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 34));
        }

        autoCard.addView(autoBtnsRow);
        rootContent.addView(autoCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // --- 4. History Data (Learned Call Facts) ---
        LinearLayout historyDataCard = createCard(context);
        historyDataCard.setOrientation(LinearLayout.VERTICAL);

        HeaderCell hdHeader = new HeaderCell(context);
        hdHeader.setText("History Data (Facts From Past Calls)");
        historyDataCard.addView(hdHeader);

        List<CallerProfileStore.HistoryNote> notes = profileStore.getHistoryNotes(peerUserId);
        if (notes.isEmpty()) {
            TextView emptyNotes = new TextView(context);
            emptyNotes.setText("No learned facts yet. Key facts from calls accumulate here automatically.");
            emptyNotes.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
            emptyNotes.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
            emptyNotes.setPadding(AndroidUtilities.dp(18), AndroidUtilities.dp(2), AndroidUtilities.dp(18), AndroidUtilities.dp(14));
            historyDataCard.addView(emptyNotes);
        } else {
            for (int i = 0; i < notes.size(); i++) {
                CallerProfileStore.HistoryNote n = notes.get(i);
                TextView noteTv = new TextView(context);
                String dateLabel = n.timestampMs > 0 ? timeFmt.format(new Date(n.timestampMs)) + " · " : "";
                noteTv.setText("• " + dateLabel + n.note);
                noteTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
                noteTv.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
                noteTv.setLineSpacing(AndroidUtilities.dp(2.5f), 1f);
                noteTv.setPadding(AndroidUtilities.dp(18), AndroidUtilities.dp(4), AndroidUtilities.dp(18), AndroidUtilities.dp(6));
                historyDataCard.addView(noteTv);
            }

            LinearLayout hdActions = new LinearLayout(context);
            hdActions.setPadding(AndroidUtilities.dp(18), AndroidUtilities.dp(6), AndroidUtilities.dp(18), AndroidUtilities.dp(14));
            TextView clearBtn = createPillButton(context, "Clear History Data", 0xFFEF4444);
            clearBtn.setOnClickListener(v -> {
                profileStore.clearHistoryNotes(peerUserId);
                profileStore.clearRollingMemory(peerUserId);
                BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, "Cleared History Data").show();
                rebuildContent(context);
            });
            hdActions.addView(clearBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 34));
            historyDataCard.addView(hdActions);
        }
        rootContent.addView(historyDataCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // --- 5. All Calls With This Contact ---
        LinearLayout callsCard = createCard(context);
        callsCard.setOrientation(LinearLayout.VERTICAL);

        HeaderCell callsHeader = new HeaderCell(context);
        callsHeader.setText("Call Records (" + callerRecords.size() + ")");
        callsCard.addView(callsHeader);

        if (callerRecords.isEmpty()) {
            TextView noCalls = new TextView(context);
            noCalls.setText("No recorded calls for this contact yet.");
            noCalls.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            noCalls.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
            noCalls.setPadding(AndroidUtilities.dp(18), AndroidUtilities.dp(4), AndroidUtilities.dp(18), AndroidUtilities.dp(16));
            callsCard.addView(noCalls);
        } else {
            for (int i = 0; i < callerRecords.size(); i++) {
                final AiCallHistoryStore.CallRecord r = callerRecords.get(i);
                LinearLayout row = new LinearLayout(context);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setBackground(Theme.getSelectorDrawable(true));
                row.setPadding(AndroidUtilities.dp(18), AndroidUtilities.dp(11), AndroidUtilities.dp(18), AndroidUtilities.dp(11));

                LinearLayout topRow = new LinearLayout(context);
                topRow.setOrientation(LinearLayout.HORIZONTAL);
                topRow.setGravity(Gravity.CENTER_VERTICAL);
                row.addView(topRow);

                TextView dirTitle = new TextView(context);
                dirTitle.setText(("OUTGOING".equalsIgnoreCase(r.direction) ? "Outgoing AI Call" : "Incoming Call")
                        + " · " + formatDuration(r.durationSec));
                dirTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
                dirTitle.setTypeface(AndroidUtilities.bold());
                dirTitle.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
                topRow.addView(dirTitle, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));

                TextView dtView = new TextView(context);
                dtView.setText(timeFmt.format(new Date(r.startedAtMs)));
                dtView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
                dtView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
                topRow.addView(dtView);

                String preview = r.detailedSummary == null ? "" : r.detailedSummary.trim().replace('\n', ' ');
                if (!preview.isEmpty()) {
                    TextView prevTv = new TextView(context);
                    prevTv.setText(preview);
                    prevTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
                    prevTv.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
                    prevTv.setMaxLines(2);
                    prevTv.setEllipsize(TextUtils.TruncateAt.END);
                    row.addView(prevTv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 3, 0, 0));
                }

                row.setOnClickListener(v -> presentFragment(new AiCallDetailActivity(r)));
                row.setOnLongClickListener(v -> {
                    AlertDialog.Builder b = new AlertDialog.Builder(context);
                    b.setTitle("Delete Call Record");
                    b.setMessage("Delete call " + r.serialId + " from archive?");
                    b.setPositiveButton("Delete", (d, w) -> {
                        AiCallHistoryStore.deleteRecord(r.serialId);
                        rebuildContent(context);
                    });
                    b.setNegativeButton("Cancel", null);
                    showDialog(b.create());
                    return true;
                });

                callsCard.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
                if (i < callerRecords.size() - 1) {
                    View div = new View(context);
                    div.setBackgroundColor(Theme.getColor(Theme.key_divider));
                    LinearLayout.LayoutParams dlp = LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1);
                    dlp.leftMargin = AndroidUtilities.dp(18);
                    callsCard.addView(div, dlp);
                }
            }
        }
        rootContent.addView(callsCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private void launchAiCallDialog(Context context, final boolean video) {
        final TLRPC.User user = MessagesController.getInstance(UserConfig.selectedAccount).getUser(peerUserId);
        if (user == null || getParentActivity() == null) {
            BulletinFactory.of(this).createErrorBulletin("Contact unavailable in Telegram cache").show();
            return;
        }
        final EditTextBoldCursor input = new EditTextBoldCursor(context);
        input.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        input.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        input.setHintColor(Theme.getColor(Theme.key_dialogTextHint));
        input.setHint("Optional call goal (e.g. Confirm meeting time)");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setMinLines(2);
        input.setMaxLines(4);

        FrameLayout box = new FrameLayout(context);
        box.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(6), AndroidUtilities.dp(20), AndroidUtilities.dp(6));
        box.addView(input, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle((video ? "AI Video Call · " : "AI Voice Call · ") + peerName);
        b.setView(box);
        b.setPositiveButton("Start Call", (d, w) -> {
            String goal = input.getText() != null ? input.getText().toString().trim() : "";
            AiCallController.getInstance().prepareAiOutgoingCall(user.id, goal, video);
            VoIPHelper.startCall(user, video, video, getParentActivity(), null, AccountInstance.getInstance(UserConfig.selectedAccount));
        });
        b.setNegativeButton("Cancel", null);
        showDialog(b.create());
    }

    private void showEditCallerDataDialog(Context context) {
        final EditTextBoldCursor input = new EditTextBoldCursor(context);
        input.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        input.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        input.setHintColor(Theme.getColor(Theme.key_dialogTextHint));
        input.setHint("Strict rules AI must follow for this caller (never overwritten by AI)");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setMinLines(4);
        input.setMaxLines(8);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setText(CallerProfileStore.getInstance().getCallerData(peerUserId));

        FrameLayout box = new FrameLayout(context);
        box.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(6), AndroidUtilities.dp(20), AndroidUtilities.dp(6));
        box.addView(input, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("Edit Pinned Rules · " + peerName);
        b.setView(box);
        b.setPositiveButton("Save", (d, w) -> {
            String val = input.getText() != null ? input.getText().toString().trim() : "";
            CallerProfileStore.getInstance().setCallerData(peerUserId, val);
            BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, "Pinned rules saved").show();
            rebuildContent(context);
        });
        b.setNegativeButton("Cancel", null);
        showDialog(b.create());
    }

    private boolean matchesCaller(AiCallHistoryStore.CallRecord r) {
        if (peerUserId != 0L && r.peerUserId != 0L) {
            return r.peerUserId == peerUserId;
        }
        String n = r.peerName == null ? "Caller" : r.peerName.trim();
        return peerName.equalsIgnoreCase(n);
    }

    private LinearLayout createCard(Context context) {
        LinearLayout card = new LinearLayout(context);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(AndroidUtilities.dp(14));
        bg.setColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        card.setBackground(bg);
        return card;
    }

    private TextView createSolidButton(Context context, String text, int topColor, int bottomColor) {
        TextView btn = new TextView(context);
        btn.setText(text);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        btn.setTypeface(AndroidUtilities.bold());
        btn.setTextColor(Color.WHITE);
        btn.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{topColor, bottomColor});
        bg.setCornerRadius(AndroidUtilities.dp(12));
        btn.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), bg, bg));
        return btn;
    }

    private TextView createPillButton(Context context, String text, int accentColor) {
        TextView btn = new TextView(context);
        btn.setText(text);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        btn.setTypeface(AndroidUtilities.bold());
        btn.setTextColor(accentColor);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(AndroidUtilities.dp(14), 0, AndroidUtilities.dp(14), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(AndroidUtilities.dp(18));
        bg.setColor((accentColor & 0x00FFFFFF) | 0x1A000000);
        btn.setBackground(new RippleDrawable(ColorStateList.valueOf((accentColor & 0x00FFFFFF) | 0x33000000), bg, bg));
        return btn;
    }

    private static String formatDuration(long durationSec) {
        if (durationSec <= 0L) return "0s";
        long mins = durationSec / 60L;
        long secs = durationSec % 60L;
        return mins > 0 ? String.format(Locale.US, "%dm %02ds", mins, secs) : (secs + "s");
    }

    private static String getInitials(String name) {
        if (name == null || name.trim().isEmpty()) return "?";
        String[] parts = name.trim().split("\\s+");
        if (parts.length == 1) return parts[0].substring(0, 1).toUpperCase(Locale.US);
        return (parts[0].substring(0, 1) + parts[1].substring(0, 1)).toUpperCase(Locale.US);
    }
}
