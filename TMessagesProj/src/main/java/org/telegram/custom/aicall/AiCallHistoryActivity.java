package org.telegram.custom.aicall;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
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

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarMenu;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.ShadowSectionCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Max-level Telegram Calls + Chat Folders style Call Archive:
 * - Centered Folder-style visual header with live cloud sync pill
 * - Official ShadowSectionCell (greydivider) edge-to-edge white sections
 * - Grouped 1 row per caller with call-count badge, Bengali summary preview, and duration
 */
public class AiCallHistoryActivity extends BaseFragment {

    private static final int[] AVATAR_TOP = {
            0xFF549DF6, 0xFF8E63F5, 0xFF1DBA86, 0xFFF29C38, 0xFFEC5794, 0xFF29B6D8
    };
    private static final int[] AVATAR_BOTTOM = {
            0xFF2D6CE0, 0xFF6B3FD4, 0xFF0A8F63, 0xFFD97218, 0xFFC2326D, 0xFF0D83A8
    };

    private static final class CallerGroup {
        final long peerUserId;
        final String peerName;
        final List<AiCallHistoryStore.CallRecord> records = new ArrayList<>();

        CallerGroup(long peerUserId, String peerName) {
            this.peerUserId = peerUserId;
            this.peerName = peerName;
        }
    }

    private static final int MENU_SYNC_SAVED = 1;
    private TextView headerStatsPill;
    private HeaderCell callersHeaderCell;
    private LinearLayout listContainer;
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("dd MMM, HH:mm", Locale.US);
    private boolean initialCloudSyncTriggered = false;

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle("AI Call Archive");
        ActionBarMenu menu = actionBar.createMenu();
        menu.addItem(MENU_SYNC_SAVED, R.drawable.msg_retry);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                } else if (id == MENU_SYNC_SAVED) {
                    triggerCloudSync(true);
                }
            }
        });

        ScrollView scrollView = new ScrollView(context);
        scrollView.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        scrollView.setFillViewport(true);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        scrollView.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // --- Centered Visual Header (Telegram Chat Folders style) ---
        root.addView(buildVisualHeader(context),
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        ShadowSectionCell shadow = new ShadowSectionCell(context);
        shadow.setBackgroundDrawable(Theme.getThemedDrawableByKey(context, R.drawable.greydivider, Theme.key_windowBackgroundGrayShadow));
        root.addView(shadow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // --- Edge-to-Edge Grouped Callers Section ---
        LinearLayout callersSection = new LinearLayout(context);
        callersSection.setOrientation(LinearLayout.VERTICAL);
        callersSection.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));

        callersHeaderCell = new HeaderCell(context);
        callersHeaderCell.setText("Callers");
        callersSection.addView(callersHeaderCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        listContainer = new LinearLayout(context);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        callersSection.addView(listContainer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        root.addView(callersSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextInfoPrivacyCell info = new TextInfoPrivacyCell(context);
        info.setText("Calls are grouped per contact. Tap any caller for recordings, live translated transcripts, Bengali voice summaries, and Saved Messages cloud restore.");
        Drawable d = Theme.getThemedDrawableByKey(context, R.drawable.greydivider_bottom, Theme.key_windowBackgroundGrayShadow);
        if (d != null) {
            info.setBackground(d);
        }
        root.addView(info, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        reloadList();
        fragmentView = scrollView;
        return fragmentView;
    }

    private LinearLayout buildVisualHeader(Context context) {
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setGravity(Gravity.CENTER_HORIZONTAL);
        header.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        header.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(20), AndroidUtilities.dp(24), AndroidUtilities.dp(20));

        FrameLayout emblem = new FrameLayout(context);
        GradientDrawable emblemBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF2AABEE, 0xFF1D74D2}
        );
        emblemBg.setShape(GradientDrawable.OVAL);
        emblem.setBackground(emblemBg);
        ImageView iv = new ImageView(context);
        iv.setImageResource(R.drawable.call);
        iv.setColorFilter(Color.WHITE);
        emblem.addView(iv, LayoutHelper.createFrame(30, 30, Gravity.CENTER));
        header.addView(emblem, LayoutHelper.createLinear(64, 64, 0, 0, 0, 12));

        TextView title = new TextView(context);
        title.setText("Call Archive & Cloud Sync");
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        title.setTypeface(AndroidUtilities.bold());
        title.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        title.setGravity(Gravity.CENTER);
        header.addView(title, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 6));

        headerStatsPill = new TextView(context);
        headerStatsPill.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        headerStatsPill.setTypeface(AndroidUtilities.bold());
        headerStatsPill.setTextColor(0xFF1D74D2);
        headerStatsPill.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(4), AndroidUtilities.dp(12), AndroidUtilities.dp(4));
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setCornerRadius(AndroidUtilities.dp(12));
        pillBg.setColor(0x182AABEE);
        headerStatsPill.setBackground(pillBg);
        header.addView(headerStatsPill, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 8));

        TextView sub = new TextView(context);
        sub.setText("Recordings, live translations & Bengali summaries synced with Saved Messages.");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        sub.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        sub.setGravity(Gravity.CENTER);
        sub.setLineSpacing(AndroidUtilities.dp(2), 1f);
        header.addView(sub, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        TextView syncBtn = new TextView(context);
        syncBtn.setText("↻ Sync from Saved Messages");
        syncBtn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        syncBtn.setTypeface(AndroidUtilities.bold());
        syncBtn.setTextColor(Color.WHITE);
        syncBtn.setGravity(Gravity.CENTER);
        syncBtn.setPadding(AndroidUtilities.dp(16), 0, AndroidUtilities.dp(16), 0);
        GradientDrawable btnBg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xFF2AABEE, 0xFF1D8ED1}
        );
        btnBg.setCornerRadius(AndroidUtilities.dp(18));
        syncBtn.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), btnBg, btnBg));
        syncBtn.setOnClickListener(v -> triggerCloudSync(true));
        header.addView(syncBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 36));

        return header;
    }

    private void triggerCloudSync(boolean showBulletin) {
        if (showBulletin) {
            BulletinFactory.of(this)
                    .createSimpleBulletin(R.raw.info, "Syncing calls & recordings from Saved Messages...")
                    .show();
        }
        SavedMessagesSyncManager.syncFromSavedMessages(currentAccount, count -> {
            reloadList();
            if (showBulletin) {
                BulletinFactory.of(this)
                        .createSimpleBulletin(R.raw.contact_check, "Synced " + count + " calls from Saved Messages")
                        .show();
            }
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        PostCallSummaryGenerator.retryPendingJobsAsync();
        reloadList();
        if (!initialCloudSyncTriggered) {
            initialCloudSyncTriggered = true;
            triggerCloudSync(false);
        }
    }

    private void reloadList() {
        if (listContainer == null || getContext() == null) {
            return;
        }
        Context context = getContext();
        listContainer.removeAllViews();

        List<AiCallHistoryStore.CallRecord> records = AiCallHistoryStore.loadAllRecords();
        Map<String, CallerGroup> grouped = new LinkedHashMap<>();
        for (AiCallHistoryStore.CallRecord r : records) {
            String key = r.peerUserId != 0L
                    ? ("id_" + r.peerUserId)
                    : ("name_" + (r.peerName == null ? "caller" : r.peerName.trim().toLowerCase(Locale.US)));
            CallerGroup group = grouped.get(key);
            if (group == null) {
                group = new CallerGroup(r.peerUserId, r.peerName != null && !r.peerName.trim().isEmpty() ? r.peerName.trim() : "Caller");
                grouped.put(key, group);
            }
            group.records.add(r);
        }

        List<CallerGroup> groups = new ArrayList<>(grouped.values());
        if (headerStatsPill != null) {
            headerStatsPill.setText(groups.isEmpty()
                    ? "● Cloud Backup Ready"
                    : ("● " + groups.size() + (groups.size() == 1 ? " Contact" : " Contacts") + " · " + records.size() + " Calls"));
        }
        if (callersHeaderCell != null) {
            callersHeaderCell.setText(groups.isEmpty() ? "Callers" : ("Callers (" + groups.size() + ")"));
        }

        if (groups.isEmpty()) {
            LinearLayout emptyWrap = new LinearLayout(context);
            emptyWrap.setOrientation(LinearLayout.VERTICAL);
            emptyWrap.setGravity(Gravity.CENTER);
            emptyWrap.setPadding(AndroidUtilities.dp(32), AndroidUtilities.dp(32), AndroidUtilities.dp(32), AndroidUtilities.dp(36));

            TextView emptyTitle = new TextView(context);
            emptyTitle.setText("No AI Call Summaries Yet");
            emptyTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
            emptyTitle.setTypeface(AndroidUtilities.bold());
            emptyTitle.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
            emptyTitle.setGravity(Gravity.CENTER);
            emptyWrap.addView(emptyTitle);

            TextView emptySub = new TextView(context);
            emptySub.setText("Completed calls appear here grouped per caller. On a new phone, tap 'Sync from Saved Messages' above.");
            emptySub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
            emptySub.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
            emptySub.setGravity(Gravity.CENTER);
            emptySub.setLineSpacing(AndroidUtilities.dp(3), 1f);
            emptyWrap.addView(emptySub, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 6, 0, 0));

            listContainer.addView(emptyWrap, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            return;
        }

        for (int i = 0; i < groups.size(); i++) {
            final CallerGroup group = groups.get(i);
            final AiCallHistoryStore.CallRecord latest = group.records.get(0);
            int callCount = group.records.size();

            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(Theme.getSelectorDrawable(true));
            row.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(12), AndroidUtilities.dp(16), AndroidUtilities.dp(12));

            FrameLayout avatarWrap = new FrameLayout(context);
            TextView avatar = new TextView(context);
            avatar.setText(getInitials(group.peerName));
            avatar.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
            avatar.setTypeface(AndroidUtilities.bold());
            avatar.setTextColor(Color.WHITE);
            avatar.setGravity(Gravity.CENTER);
            int colorIdx = Math.abs(group.peerName.hashCode()) % AVATAR_TOP.length;
            GradientDrawable avatarBg = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{AVATAR_TOP[colorIdx], AVATAR_BOTTOM[colorIdx]});
            avatarBg.setShape(GradientDrawable.OVAL);
            avatar.setBackground(avatarBg);
            avatarWrap.addView(avatar, LayoutHelper.createFrame(50, 50));

            if (callCount > 1) {
                TextView badge = new TextView(context);
                badge.setText(String.valueOf(callCount));
                badge.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10.5f);
                badge.setTypeface(AndroidUtilities.bold());
                badge.setTextColor(Color.WHITE);
                badge.setGravity(Gravity.CENTER);
                badge.setPadding(AndroidUtilities.dp(5), 0, AndroidUtilities.dp(5), 0);
                GradientDrawable bBg = new GradientDrawable();
                bBg.setCornerRadius(AndroidUtilities.dp(9));
                bBg.setColor(0xFF2AABEE);
                bBg.setStroke(AndroidUtilities.dp(1.5f), Theme.getColor(Theme.key_windowBackgroundWhite));
                badge.setBackground(bBg);
                avatarWrap.addView(badge, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, 18, Gravity.END | Gravity.BOTTOM));
            }
            row.addView(avatarWrap, LayoutHelper.createLinear(52, 52, 0, 0, 14, 0));

            LinearLayout col = new LinearLayout(context);
            col.setOrientation(LinearLayout.VERTICAL);
            row.addView(col, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));

            LinearLayout topRow = new LinearLayout(context);
            topRow.setOrientation(LinearLayout.HORIZONTAL);
            topRow.setGravity(Gravity.CENTER_VERTICAL);
            col.addView(topRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            TextView nameView = new TextView(context);
            nameView.setText(group.peerName);
            nameView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
            nameView.setTypeface(AndroidUtilities.bold());
            nameView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
            nameView.setSingleLine(true);
            nameView.setEllipsize(TextUtils.TruncateAt.END);
            topRow.addView(nameView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 8, 0));

            TextView timeView = new TextView(context);
            timeView.setText(timeFmt.format(new Date(latest.startedAtMs)));
            timeView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
            timeView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
            topRow.addView(timeView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

            String preview = latest.detailedSummary == null ? "" : latest.detailedSummary.trim().replace('\n', ' ');
            TextView summaryLine = new TextView(context);
            summaryLine.setText(preview.isEmpty() ? "Tap to open Caller Hub & call summaries" : preview);
            summaryLine.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            summaryLine.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
            summaryLine.setSingleLine(true);
            summaryLine.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(summaryLine, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 0));

            TextView metaLine = new TextView(context);
            metaLine.setText(callCount + (callCount == 1 ? " call" : " calls")
                    + " · Last: " + formatDuration(latest.durationSec)
                    + (latest.handoverCount > 0 ? " · Handovers: " + latest.handoverCount : ""));
            metaLine.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
            metaLine.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader));
            metaLine.setSingleLine(true);
            metaLine.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(metaLine, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 3, 0, 0));

            row.setOnClickListener(v -> presentFragment(new AiCallerProfileActivity(group.peerUserId, group.peerName)));

            listContainer.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            if (i < groups.size() - 1) {
                View div = new View(context);
                div.setBackgroundColor(Theme.getColor(Theme.key_divider));
                LinearLayout.LayoutParams divLp = LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1);
                divLp.leftMargin = AndroidUtilities.dp(80);
                listContainer.addView(div, divLp);
            }
        }
    }

    private static String formatDuration(long durationSec) {
        if (durationSec <= 0L) {
            return "0s";
        }
        long mins = durationSec / 60L;
        long secs = durationSec % 60L;
        return mins > 0 ? String.format(Locale.US, "%dm %02ds", mins, secs) : (secs + "s");
    }

    private static String getInitials(String name) {
        if (name == null || name.trim().isEmpty()) {
            return "?";
        }
        String[] parts = name.trim().split("\\s+");
        if (parts.length == 1) {
            return parts[0].substring(0, 1).toUpperCase(Locale.US);
        }
        return (parts[0].substring(0, 1) + parts[1].substring(0, 1)).toUpperCase(Locale.US);
    }
}
