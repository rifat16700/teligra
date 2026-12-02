package org.telegram.custom.aicall;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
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
import org.telegram.ui.Cells.ShadowSectionCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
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
 * Max-level Telegram ProfileActivity style per-caller AI Hub:
 * - Centered 74dp Avatar Hero + 3 Telegram Profile Quick-Action Tiles (AI Voice, AI Video, VIP)
 * - Edge-to-edge white sections separated by Telegram ShadowSectionCell (greydivider)
 * - Layer 1 Pinned Manual Rules + Layer 2 Auto-Learned Profile + History Facts + Call Records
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

        // --- 1. Telegram Profile-Style Centered Hero + 3 Quick Action Tiles ---
        LinearLayout heroSection = createEdgeSection(context);
        heroSection.setGravity(Gravity.CENTER_HORIZONTAL);
        heroSection.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(18), AndroidUtilities.dp(16), AndroidUtilities.dp(16));

        TextView avatar = new TextView(context);
        avatar.setText(getInitials(peerName));
        avatar.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 26);
        avatar.setTypeface(AndroidUtilities.bold());
        avatar.setTextColor(Color.WHITE);
        avatar.setGravity(Gravity.CENTER);
        int idx = Math.abs(peerName.hashCode()) % AVATAR_TOP.length;
        GradientDrawable avatarBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{AVATAR_TOP[idx], AVATAR_BOTTOM[idx]});
        avatarBg.setShape(GradientDrawable.OVAL);
        avatar.setBackground(avatarBg);
        heroSection.addView(avatar, LayoutHelper.createLinear(74, 74, 0, 0, 0, 10));

        TextView heroName = new TextView(context);
        heroName.setText(peerName);
        heroName.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        heroName.setTypeface(AndroidUtilities.bold());
        heroName.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        heroName.setGravity(Gravity.CENTER);
        heroSection.addView(heroName);

        boolean isVip = peerUserId != 0L && config.isVipUser(peerUserId);
        TextView heroStats = new TextView(context);
        heroStats.setText(callerRecords.size() + (callerRecords.size() == 1 ? " call" : " calls")
                + (totalSec > 0 ? " · " + formatDuration(totalSec) : "")
                + (isVip ? " · ★ VIP" : ""));
        heroStats.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        heroStats.setTextColor(isVip ? 0xFFD97706 : Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        heroStats.setGravity(Gravity.CENTER);
        heroSection.addView(heroStats, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 3, 0, 14));

        if (peerUserId != 0L) {
            LinearLayout tilesRow = new LinearLayout(context);
            tilesRow.setOrientation(LinearLayout.HORIZONTAL);

            LinearLayout voiceTile = createProfileActionTile(
                    context, R.drawable.call, "AI Voice", 0xFF2AABEE, false);
            voiceTile.setOnClickListener(v -> launchAiCallDialog(context, false));
            tilesRow.addView(voiceTile, LayoutHelper.createLinear(0, 66, 1f, 0, 0, 8, 0));

            LinearLayout videoTile = createProfileActionTile(
                    context, R.drawable.msg_videocall, "AI Video", 0xFF7C3AED, false);
            videoTile.setOnClickListener(v -> launchAiCallDialog(context, true));
            tilesRow.addView(videoTile, LayoutHelper.createLinear(0, 66, 1f, 0, 0, 8, 0));

            LinearLayout vipTile = createProfileActionTile(
                    context, R.drawable.msg_pin, isVip ? "VIP On ★" : "Mark VIP",
                    isVip ? 0xFFF59E0B : 0xFF64748B, isVip);
            vipTile.setOnClickListener(v -> {
                boolean next = !config.isVipUser(peerUserId);
                config.setVipUser(peerUserId, next);
                BulletinFactory.of(this).createSimpleBulletin(
                        R.raw.contact_check,
                        next ? "Marked VIP — AI won't auto-answer in Except-VIP mode" : "Removed VIP mark").show();
                rebuildContent(context);
            });
            tilesRow.addView(vipTile, LayoutHelper.createLinear(0, 66, 1f));

            heroSection.addView(tilesRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }

        rootContent.addView(heroSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addShadowSection(rootContent, context);

        // --- 2. Layer 1: Pinned Manual Rules (AI Never Overwrites) ---
        LinearLayout pinnedSection = createEdgeSection(context);
        HeaderCell pinHeader = new HeaderCell(context);
        pinHeader.setText("Pinned Rules (Manual · AI Never Overwrites)");
        pinnedSection.addView(pinHeader);

        final String pinnedRules = profileStore.getCallerData(peerUserId);
        TextView pinnedTv = new TextView(context);
        pinnedTv.setText(pinnedRules.isEmpty()
                ? "No strict manual rules yet. Add rules AI must always follow for this caller."
                : pinnedRules);
        pinnedTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
        pinnedTv.setTextColor(pinnedRules.isEmpty()
                ? Theme.getColor(Theme.key_windowBackgroundWhiteGrayText)
                : Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        pinnedTv.setLineSpacing(AndroidUtilities.dp(3.5f), 1f);
        pinnedTv.setTextIsSelectable(true);
        pinnedTv.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(2), AndroidUtilities.dp(20), AndroidUtilities.dp(10));
        pinnedSection.addView(pinnedTv);

        LinearLayout pinBtnRow = new LinearLayout(context);
        pinBtnRow.setPadding(AndroidUtilities.dp(20), 0, AndroidUtilities.dp(20), AndroidUtilities.dp(14));
        TextView editPinnedBtn = createPillButton(context, "Edit Pinned Rules", 0xFF2AABEE);
        editPinnedBtn.setOnClickListener(v -> showEditCallerDataDialog(context));
        pinBtnRow.addView(editPinnedBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 34));
        pinnedSection.addView(pinBtnRow);

        rootContent.addView(pinnedSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addShadowSection(rootContent, context);

        // --- 3. Layer 2: Auto-Learned Profile ---
        LinearLayout autoSection = createEdgeSection(context);
        HeaderCell autoHeader = new HeaderCell(context);
        autoHeader.setText("Auto-Learned Profile (Updated After Calls)");
        autoSection.addView(autoHeader);

        final String autoProfile = profileStore.getAutoProfile(peerUserId);
        TextView autoTv = new TextView(context);
        autoTv.setText(autoProfile.isEmpty()
                ? "Empty yet. After calls finish (or when you tap Update), AI extracts schedules & facts from History Data without touching Pinned Rules."
                : autoProfile);
        autoTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
        autoTv.setTextColor(autoProfile.isEmpty()
                ? Theme.getColor(Theme.key_windowBackgroundWhiteGrayText)
                : Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        autoTv.setLineSpacing(AndroidUtilities.dp(3.5f), 1f);
        autoTv.setTextIsSelectable(true);
        autoTv.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(2), AndroidUtilities.dp(20), AndroidUtilities.dp(10));
        autoSection.addView(autoTv);

        LinearLayout autoBtnsRow = new LinearLayout(context);
        autoBtnsRow.setOrientation(LinearLayout.HORIZONTAL);
        autoBtnsRow.setPadding(AndroidUtilities.dp(20), 0, AndroidUtilities.dp(20), AndroidUtilities.dp(14));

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

        autoSection.addView(autoBtnsRow);
        rootContent.addView(autoSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addShadowSection(rootContent, context);

        // --- 4. History Data (Learned Call Facts) ---
        LinearLayout historyDataSection = createEdgeSection(context);
        HeaderCell hdHeader = new HeaderCell(context);
        hdHeader.setText("History Data (Facts From Past Calls)");
        historyDataSection.addView(hdHeader);

        List<CallerProfileStore.HistoryNote> notes = profileStore.getHistoryNotes(peerUserId);
        if (notes.isEmpty()) {
            TextView emptyNotes = new TextView(context);
            emptyNotes.setText("No learned facts yet. Key facts from calls accumulate here automatically.");
            emptyNotes.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
            emptyNotes.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
            emptyNotes.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(2), AndroidUtilities.dp(20), AndroidUtilities.dp(14));
            historyDataSection.addView(emptyNotes);
        } else {
            for (int i = 0; i < notes.size(); i++) {
                CallerProfileStore.HistoryNote n = notes.get(i);
                TextView noteTv = new TextView(context);
                String dateLabel = n.timestampMs > 0 ? timeFmt.format(new Date(n.timestampMs)) + " · " : "";
                noteTv.setText("• " + dateLabel + n.note);
                noteTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
                noteTv.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
                noteTv.setLineSpacing(AndroidUtilities.dp(2.5f), 1f);
                noteTv.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(4), AndroidUtilities.dp(20), AndroidUtilities.dp(6));
                historyDataSection.addView(noteTv);
            }

            LinearLayout hdActions = new LinearLayout(context);
            hdActions.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(6), AndroidUtilities.dp(20), AndroidUtilities.dp(14));
            TextView clearBtn = createPillButton(context, "Clear History Data", 0xFFEF4444);
            clearBtn.setOnClickListener(v -> {
                profileStore.clearHistoryNotes(peerUserId);
                profileStore.clearRollingMemory(peerUserId);
                BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, "Cleared History Data").show();
                rebuildContent(context);
            });
            hdActions.addView(clearBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 34));
            historyDataSection.addView(hdActions);
        }
        rootContent.addView(historyDataSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addShadowSection(rootContent, context);

        // --- 5. All Calls With This Contact ---
        LinearLayout callsSection = createEdgeSection(context);
        HeaderCell callsHeader = new HeaderCell(context);
        callsHeader.setText("Call Records (" + callerRecords.size() + ")");
        callsSection.addView(callsHeader);

        if (callerRecords.isEmpty()) {
            TextView noCalls = new TextView(context);
            noCalls.setText("No recorded calls for this contact yet.");
            noCalls.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            noCalls.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
            noCalls.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(4), AndroidUtilities.dp(20), AndroidUtilities.dp(16));
            callsSection.addView(noCalls);
        } else {
            for (int i = 0; i < callerRecords.size(); i++) {
                final AiCallHistoryStore.CallRecord r = callerRecords.get(i);
                LinearLayout row = new LinearLayout(context);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setBackground(Theme.getSelectorDrawable(true));
                row.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(11), AndroidUtilities.dp(20), AndroidUtilities.dp(11));

                LinearLayout topRow = new LinearLayout(context);
                topRow.setOrientation(LinearLayout.HORIZONTAL);
                topRow.setGravity(Gravity.CENTER_VERTICAL);
                row.addView(topRow);

                TextView dirTitle = new TextView(context);
                dirTitle.setText(("OUTGOING".equalsIgnoreCase(r.direction) ? "↗ Outgoing AI Call" : "↙ Incoming Call")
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

                callsSection.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
                if (i < callerRecords.size() - 1) {
                    View div = new View(context);
                    div.setBackgroundColor(Theme.getColor(Theme.key_divider));
                    LinearLayout.LayoutParams dlp = LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1);
                    dlp.leftMargin = AndroidUtilities.dp(20);
                    callsSection.addView(div, dlp);
                }
            }
        }
        rootContent.addView(callsSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextInfoPrivacyCell bottomInfo = new TextInfoPrivacyCell(context);
        bottomInfo.setText("Long-press any call record to delete it locally. Cloud copies remain safely in your Telegram Saved Messages.");
        Drawable d = Theme.getThemedDrawableByKey(context, R.drawable.greydivider_bottom, Theme.key_windowBackgroundGrayShadow);
        if (d != null) {
            bottomInfo.setBackground(d);
        }
        rootContent.addView(bottomInfo, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private LinearLayout createProfileActionTile(Context context, int iconRes, String label, int accentColor, boolean activeFill) {
        LinearLayout tile = new LinearLayout(context);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(AndroidUtilities.dp(14));
        bg.setColor(activeFill ? ((accentColor & 0x00FFFFFF) | 0x26000000) : ((accentColor & 0x00FFFFFF) | 0x14000000));
        tile.setBackground(new RippleDrawable(ColorStateList.valueOf((accentColor & 0x00FFFFFF) | 0x33000000), bg, bg));

        ImageView iv = new ImageView(context);
        iv.setImageResource(iconRes);
        iv.setColorFilter(accentColor);
        tile.addView(iv, LayoutHelper.createLinear(24, 24, 0, 0, 0, 4));

        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        tv.setTypeface(AndroidUtilities.bold());
        tv.setTextColor(accentColor);
        tv.setSingleLine(true);
        tile.addView(tv);
        return tile;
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

    private static LinearLayout createEdgeSection(Context context) {
        LinearLayout section = new LinearLayout(context);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        return section;
    }

    private static void addShadowSection(LinearLayout root, Context context) {
        ShadowSectionCell shadow = new ShadowSectionCell(context);
        shadow.setBackgroundDrawable(Theme.getThemedDrawableByKey(context, R.drawable.greydivider, Theme.key_windowBackgroundGrayShadow));
        root.addView(shadow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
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
