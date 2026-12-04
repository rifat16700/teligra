package org.telegram.custom.familysafety.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.custom.familysafety.model.AuditLogEntry;
import org.telegram.custom.familysafety.model.SafetyProtocolMessage;
import org.telegram.custom.familysafety.security.FamilySafetyDatabase;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarMenu;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.ShadowSectionCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Telegram-native Security Audit Log screen displaying every incoming Family Safety request,
 * sender ID, user decision (ALLOWED / DENIED / TIMED_OUT / RATE_LIMITED / STOPPED_BY_USER), and duration.
 */
public class SecurityAuditLogActivity extends BaseFragment {

    private static final int MENU_REFRESH = 1;
    private static final int MENU_CLEAR = 2;

    private LinearLayout listSection;
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("MMM dd, HH:mm:ss", Locale.getDefault());

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle("Security Audit Log");

        ActionBarMenu menu = actionBar.createMenu();
        menu.addItem(MENU_REFRESH, R.drawable.msg_calls).setContentDescription("Refresh");
        menu.addItem(MENU_CLEAR, R.drawable.msg_delete).setContentDescription("Clear Log");

        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                } else if (id == MENU_REFRESH) {
                    reloadLogs(context);
                    BulletinFactory.of(SecurityAuditLogActivity.this)
                            .createSimpleBulletin(R.raw.info, "Audit log refreshed").show();
                } else if (id == MENU_CLEAR) {
                    confirmClear(context);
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

        listSection = new LinearLayout(context);
        listSection.setOrientation(LinearLayout.VERTICAL);
        listSection.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));

        HeaderCell header = new HeaderCell(context);
        header.setText("Recent Consent & Security Events");
        listSection.addView(header, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        root.addView(listSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        ShadowSectionCell shadow = new ShadowSectionCell(context);
        shadow.setBackgroundDrawable(Theme.getThemedDrawableByKey(
                context, R.drawable.greydivider, Theme.key_windowBackgroundGrayShadow));
        root.addView(shadow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextInfoPrivacyCell info = new TextInfoPrivacyCell(context);
        info.setText("Every request, rate-limit block, timeout, unauthorized sender attempt, and explicit user Allow/Deny decision is permanently recorded locally.");
        info.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        root.addView(info, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        reloadLogs(context);
        fragmentView = scrollView;
        return fragmentView;
    }

    private void reloadLogs(Context context) {
        if (listSection == null) {
            return;
        }
        while (listSection.getChildCount() > 1) {
            listSection.removeViewAt(1);
        }

        List<AuditLogEntry> entries = FamilySafetyDatabase.getInstance().getRecentAuditLogs(100);
        if (entries.isEmpty()) {
            TextView empty = new TextView(context);
            empty.setText("No Family Safety requests recorded yet.");
            empty.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2));
            empty.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(32), AndroidUtilities.dp(20), AndroidUtilities.dp(32));
            listSection.addView(empty, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            return;
        }

        for (int i = 0; i < entries.size(); i++) {
            AuditLogEntry e = entries.get(i);
            listSection.addView(buildLogRow(context, e),
                    LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            if (i < entries.size() - 1) {
                View div = new View(context);
                div.setBackgroundColor(Theme.getColor(Theme.key_divider));
                listSection.addView(div, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1, 20, 0, 0, 0));
            }
        }
    }

    private View buildLogRow(Context context, AuditLogEntry e) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(12), AndroidUtilities.dp(20), AndroidUtilities.dp(12));

        LinearLayout top = new LinearLayout(context);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView actionTv = new TextView(context);
        actionTv.setText(SafetyProtocolMessage.describeAction(e.action));
        actionTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        actionTv.setTypeface(AndroidUtilities.bold());
        actionTv.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        top.addView(actionTv, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 8, 0));

        TextView badge = new TextView(context);
        badge.setText(e.decision);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        badge.setTypeface(AndroidUtilities.bold());
        badge.setPadding(AndroidUtilities.dp(8), AndroidUtilities.dp(3), AndroidUtilities.dp(8), AndroidUtilities.dp(3));
        int badgeColor = colorForDecision(e.decision);
        badge.setTextColor(badgeColor);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(AndroidUtilities.dp(8));
        bg.setColor((badgeColor & 0x00FFFFFF) | 0x1F000000);
        badge.setBackground(bg);
        top.addView(badge, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        row.addView(top, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        String durPart = e.sessionDurationMs > 0L ? (" · Dur " + (e.sessionDurationMs / 1000L) + "s") : "";
        String subLine = timeFmt.format(new Date(e.requestedAtMs))
                + " · Sender " + e.senderUserId
                + durPart;
        if (!TextUtils.isEmpty(e.details)) {
            subLine += "\n" + e.details;
        }
        TextView subTv = new TextView(context);
        subTv.setText(subLine);
        subTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        subTv.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2));
        subTv.setLineSpacing(AndroidUtilities.dp(2), 1f);
        row.addView(subTv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 4, 0, 0));

        return row;
    }

    private static int colorForDecision(String decision) {
        if (AuditLogEntry.DECISION_ALLOWED.equals(decision)) {
            return 0xFF16A34A;
        }
        if (AuditLogEntry.DECISION_STOPPED_BY_USER.equals(decision)) {
            return 0xFF2563EB;
        }
        if (AuditLogEntry.DECISION_DENIED.equals(decision) || AuditLogEntry.DECISION_PAUSED.equals(decision)) {
            return 0xFFEA580C;
        }
        if (AuditLogEntry.DECISION_RATE_LIMITED.equals(decision)
                || AuditLogEntry.DECISION_UNAUTHORIZED_SENDER.equals(decision)) {
            return 0xFFDC2626;
        }
        return Color.GRAY;
    }

    private void confirmClear(Context context) {
        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("Clear Audit Log?");
        b.setMessage("This will permanently remove all locally recorded Family Safety request logs.");
        b.setPositiveButton("Clear", (dialog, which) -> {
            FamilySafetyDatabase.getInstance().clearAuditLogs();
            reloadLogs(context);
        });
        b.setNegativeButton("Cancel", null);
        showDialog(b.create());
    }
}
