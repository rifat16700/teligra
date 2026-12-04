package org.telegram.custom.familysafety.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;
import org.telegram.custom.familysafety.FamilySafetyConfig;
import org.telegram.custom.familysafety.admin.FamilyDeviceAdminReceiver;
import org.telegram.custom.familysafety.model.SafetyProtocolMessage;
import org.telegram.custom.familysafety.notifications.ChildNotificationMonitorService;
import org.telegram.custom.familysafety.notifications.SafetyAlertStore;
import org.telegram.custom.familysafety.policy.ChildPolicyProfile;
import org.telegram.custom.familysafety.policy.ChildPolicyStore;
import org.telegram.custom.familysafety.reports.DailyUsageReporter;
import org.telegram.custom.familysafety.transport.TelegramSafetyTransceiver;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.ShadowSectionCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Telegram Settings UI for Daily Usage Reports, Notification Safety Alerts, and Uninstall Protection.
 */
public class ActivityReportsActivity extends BaseFragment
        implements DailyUsageReporter.ReportUpdateListener, SafetyAlertStore.AlertUpdateListener {
    private static final int REQ_DEVICE_ADMIN = 9644;

    private TextView reportActionValueView;
    private TextView notifAccessValueView;
    private TextView deviceAdminValueView;
    private TextCheckCell notifAlertsSwitch;
    private LinearLayout usageListSection;
    private LinearLayout alertsListSection;

    @Override
    public boolean onFragmentCreate() {
        DailyUsageReporter.getInstance().addListener(this);
        SafetyAlertStore.getInstance().addListener(this);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        DailyUsageReporter.getInstance().removeListener(this);
        SafetyAlertStore.getInstance().removeListener(this);
        super.onFragmentDestroy();
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle("Reports, Alerts & Protection");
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

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        scrollView.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        addInfo(root, context, ChildPolicyProfile.PLAN_BADGE
                + " · Daily activity reports, age-tiered notification safety alerts, and Device Admin uninstall lock.");

        // --- Daily Activity Report Section ---
        usageListSection = createEdgeSection(context);
        HeaderCell usageHeader = new HeaderCell(context);
        usageHeader.setText("Daily Activity Report (" + ChildPolicyProfile.PLAN_BADGE + ")");
        usageListSection.addView(usageHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        boolean isParent = FamilySafetyConfig.getInstance().isParentDevice();
        reportActionValueView = addIconRow(
                usageListSection, context, R.drawable.msg_log,
                isParent ? "Request Child Usage Report" : "Refresh Local Usage Report",
                isParent ? "Request" : "Refresh",
                true,
                () -> onUsageActionTapped(context)
        );
        root.addView(usageListSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addShadowSection(root, context);

        // --- Notification Safety Alerts Section ---
        alertsListSection = createEdgeSection(context);
        HeaderCell alertsHeader = new HeaderCell(context);
        alertsHeader.setText("Notification Safety Alerts");
        alertsListSection.addView(alertsHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        notifAlertsSwitch = new TextCheckCell(context);
        notifAlertsSwitch.setTextAndCheck("Notification Safety Alerts",
                ChildPolicyStore.getInstance().getPolicy().notificationAlertsEnabled, true);
        notifAlertsSwitch.setOnClickListener(v -> {
            ChildPolicyProfile cur = ChildPolicyStore.getInstance().getPolicy();
            boolean next = !cur.notificationAlertsEnabled;
            ChildPolicyStore.getInstance().applyNotificationAlerts(next);
            notifAlertsSwitch.setChecked(next);
            syncPolicyIfParent();
        });
        alertsListSection.addView(notifAlertsSwitch, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        notifAccessValueView = addIconRow(
                alertsListSection, context, R.drawable.msg_notifications,
                "Notification Access Permission",
                "Grant",
                true,
                () -> ChildNotificationMonitorService.openNotificationListenerSettings(context)
        );

        addIconRow(
                alertsListSection, context, R.drawable.msg_delete,
                "Clear Alert History",
                "Clear",
                true,
                () -> {
                    SafetyAlertStore.getInstance().clearAlerts();
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.info, "Alert history cleared").show();
                    refreshUi(context);
                }
        );

        root.addView(alertsListSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addShadowSection(root, context);

        // --- Uninstall Protection (Device Admin) ---
        LinearLayout adminSection = createEdgeSection(context);
        HeaderCell adminHeader = new HeaderCell(context);
        adminHeader.setText("Uninstall Protection (Device Admin)");
        adminSection.addView(adminHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        deviceAdminValueView = addIconRow(
                adminSection, context, R.drawable.msg_secret,
                "Device Admin Uninstall Lock",
                "Enable",
                false,
                () -> toggleDeviceAdmin(context)
        );
        root.addView(adminSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addInfo(root, context, "When enabled on a Child device, Android prevents uninstalling this app until Device Admin is disabled with Parent consent.");

        refreshUi(context);
        fragmentView = scrollView;
        return fragmentView;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (getParentActivity() != null) {
            refreshUi(getParentActivity());
        }
    }

    @Override
    public void onUsageReportUpdated(DailyUsageReporter.UsageReport report) {
        AndroidUtilities.runOnUIThread(() -> {
            if (getParentActivity() != null) {
                refreshUi(getParentActivity());
            }
        });
    }

    @Override
    public void onAlertsUpdated() {
        AndroidUtilities.runOnUIThread(() -> {
            if (getParentActivity() != null) {
                refreshUi(getParentActivity());
            }
        });
    }

    @Override
    public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        super.onActivityResultFragment(requestCode, resultCode, data);
        if (requestCode == REQ_DEVICE_ADMIN && getParentActivity() != null) {
            refreshUi(getParentActivity());
            if (resultCode == Activity.RESULT_OK) {
                BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, "Uninstall protection enabled").show();
            }
        }
    }

    private void onUsageActionTapped(Context context) {
        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        if (cfg.isParentDevice() && cfg.getPairedPeerUserId() != 0L) {
            SafetyProtocolMessage req = new SafetyProtocolMessage(
                    SafetyProtocolMessage.TAG_USAGE,
                    SafetyProtocolMessage.newRequestId(),
                    SafetyProtocolMessage.ACTION_GET_USAGE_SUMMARY,
                    cfg.getDeviceId(),
                    "",
                    System.currentTimeMillis(),
                    new JSONObject()
            );
            TelegramSafetyTransceiver.getInstance().sendProtocolMessage(cfg.getPairedPeerUserId(), req, true, false, true);
            if (reportActionValueView != null) {
                reportActionValueView.setText("Requested");
            }
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info, "Usage report request sent to Child").show();
            return;
        }
        DailyUsageReporter.UsageReport local = DailyUsageReporter.collectTodayReport(context);
        DailyUsageReporter.getInstance().saveLastReport(local);
        refreshUi(context);
        BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check,
                "Updated: " + local.totalMinutes + " min total today").show();
    }

    private void toggleDeviceAdmin(Context context) {
        if (FamilyDeviceAdminReceiver.isAdminActive(context)) {
            AlertDialog.Builder b = new AlertDialog.Builder(context);
            b.setTitle("Disable Uninstall Lock?");
            b.setMessage("Removing Device Admin allows this app to be uninstalled normally.");
            b.setPositiveButton("Disable", (d, w) -> {
                FamilyDeviceAdminReceiver.disableAdmin(context);
                refreshUi(context);
                BulletinFactory.of(this).createSimpleBulletin(R.raw.info, "Device Admin disabled").show();
            });
            b.setNegativeButton("Cancel", null);
            showDialog(b.create());
            return;
        }
        Activity activity = getParentActivity();
        if (activity != null) {
            startActivityForResult(FamilyDeviceAdminReceiver.buildEnableAdminIntent(activity), REQ_DEVICE_ADMIN);
        }
    }

    private void syncPolicyIfParent() {
        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        if (!cfg.isParentDevice() || cfg.getPairedPeerUserId() == 0L) {
            return;
        }
        JSONObject payload = new JSONObject();
        try {
            payload.put("policy", ChildPolicyStore.getInstance().getPolicy().toJson());
        } catch (Throwable ignored) {
        }
        SafetyProtocolMessage req = new SafetyProtocolMessage(
                SafetyProtocolMessage.TAG_POLICY,
                SafetyProtocolMessage.newRequestId(),
                SafetyProtocolMessage.ACTION_POLICY_SYNC,
                cfg.getDeviceId(),
                "",
                System.currentTimeMillis(),
                payload
        );
        TelegramSafetyTransceiver.getInstance().sendProtocolMessage(cfg.getPairedPeerUserId(), req, true, false, true);
    }

    private void refreshUi(Context context) {
        if (notifAlertsSwitch != null) {
            notifAlertsSwitch.setChecked(ChildPolicyStore.getInstance().getPolicy().notificationAlertsEnabled);
        }
        if (notifAccessValueView != null) {
            boolean granted = ChildNotificationMonitorService.hasNotificationListenerPermission(context);
            notifAccessValueView.setText(granted ? "Granted ✓" : "Grant");
            notifAccessValueView.setTextColor(granted ? 0xFF16A34A
                    : Theme.getColor(Theme.key_windowBackgroundWhiteValueText));
        }
        if (deviceAdminValueView != null) {
            boolean active = FamilyDeviceAdminReceiver.isAdminActive(context);
            deviceAdminValueView.setText(active ? "Active ✓" : "Enable");
            deviceAdminValueView.setTextColor(active ? 0xFF16A34A
                    : Theme.getColor(Theme.key_windowBackgroundWhiteValueText));
        }
        renderUsageList(context);
        renderAlertsList(context);
    }

    private void renderUsageList(Context context) {
        if (usageListSection == null) {
            return;
        }
        // Keep header (0) and action row (1)
        while (usageListSection.getChildCount() > 2) {
            usageListSection.removeViewAt(2);
        }
        DailyUsageReporter.UsageReport report = DailyUsageReporter.getInstance().getLastReport();
        if (report == null) {
            TextInfoPrivacyCell empty = new TextInfoPrivacyCell(context);
            empty.setText("No usage report captured yet.");
            usageListSection.addView(empty, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            return;
        }
        String ts = new SimpleDateFormat("HH:mm", Locale.US).format(new Date(report.generatedAtMs));
        TextInfoPrivacyCell summary = new TextInfoPrivacyCell(context);
        summary.setText("Total Today: " + report.totalMinutes + " min (" + report.deviceName + " · " + ts + ")");
        usageListSection.addView(summary, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        for (int i = 0; i < report.topApps.size(); i++) {
            DailyUsageReporter.AppUsageItem item = report.topApps.get(i);
            addIconRow(usageListSection, context, R.drawable.msg_settings,
                    item.appLabel, item.minutesUsed + "m", i < report.topApps.size() - 1, () -> {});
        }
    }

    private void renderAlertsList(Context context) {
        if (alertsListSection == null) {
            return;
        }
        // Keep header (0), switch (1), permission row (2), clear row (3)
        while (alertsListSection.getChildCount() > 4) {
            alertsListSection.removeViewAt(4);
        }
        List<SafetyAlertStore.NotifAlertItem> alerts = SafetyAlertStore.getInstance().getAlerts();
        if (alerts.isEmpty()) {
            TextInfoPrivacyCell empty = new TextInfoPrivacyCell(context);
            empty.setText("No safety notification alerts recorded.");
            alertsListSection.addView(empty, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            return;
        }
        SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.US);
        int count = Math.min(15, alerts.size());
        for (int i = 0; i < count; i++) {
            SafetyAlertStore.NotifAlertItem a = alerts.get(i);
            String badge = !TextUtils.isEmpty(a.matchedKeyword) ? (" [Risk: " + a.matchedKeyword + "]") : "";
            TextInfoPrivacyCell cell = new TextInfoPrivacyCell(context);
            cell.setText(fmt.format(new Date(a.timestampMs)) + " · " + a.appName + badge + "\n"
                    + (!TextUtils.isEmpty(a.title) ? (a.title + ": ") : "") + a.snippet);
            alertsListSection.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }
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

    private static void addInfo(LinearLayout root, Context context, String text) {
        TextInfoPrivacyCell info = new TextInfoPrivacyCell(context);
        info.setText(text);
        info.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        root.addView(info, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private static TextView addIconRow(
            LinearLayout section,
            Context context,
            int iconRes,
            String title,
            String value,
            boolean withDivider,
            Runnable onClick) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(12), AndroidUtilities.dp(20), AndroidUtilities.dp(12));
        row.setBackground(Theme.getSelectorDrawable(false));
        row.setOnClickListener(v -> onClick.run());

        ImageView iv = new ImageView(context);
        iv.setImageResource(iconRes);
        iv.setColorFilter(Theme.getColor(Theme.key_windowBackgroundWhiteGrayIcon));
        row.addView(iv, LayoutHelper.createLinear(24, 24, 0, 0, 18, 0));

        TextView tvTitle = new TextView(context);
        tvTitle.setText(title);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        tvTitle.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        row.addView(tvTitle, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 8, 0));

        TextView tvVal = new TextView(context);
        tvVal.setText(value);
        tvVal.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        tvVal.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteValueText));
        tvVal.setSingleLine(true);
        row.addView(tvVal, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

        section.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        if (withDivider) {
            View div = new View(context);
            div.setBackgroundColor(Theme.getColor(Theme.key_divider));
            section.addView(div, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1, 62, 0, 0, 0));
        }
        return tvVal;
    }
}
