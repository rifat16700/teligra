package org.telegram.custom.familysafety.ui;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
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
import org.telegram.custom.familysafety.blocker.KidsLauncherActivity;
import org.telegram.custom.familysafety.blocker.UsageTimeTracker;
import org.telegram.custom.familysafety.model.SafetyProtocolMessage;
import org.telegram.custom.familysafety.policy.ChildPolicyProfile;
import org.telegram.custom.familysafety.policy.ChildPolicyStore;
import org.telegram.custom.familysafety.transport.TelegramSafetyTransceiver;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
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

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Telegram Settings UI for App Blocker, Daily Screen Time, Downtime Schedule, and Kids Sandbox.
 */
public class AppBlockerActivity extends BaseFragment implements ChildPolicyStore.PolicyChangeListener {

    private static final class LaunchableApp {
        final String packageName;
        final String label;

        LaunchableApp(String packageName, String label) {
            this.packageName = packageName;
            this.label = label;
        }
    }

    private TextView screenTimeLimitValueView;
    private TextView downtimeWindowValueView;
    private TextCheckCell downtimeSwitch;
    private LinearLayout appsSection;
    private final List<LaunchableApp> loadedApps = new ArrayList<>();

    @Override
    public boolean onFragmentCreate() {
        ChildPolicyStore.getInstance().addListener(this);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        ChildPolicyStore.getInstance().removeListener(this);
        super.onFragmentDestroy();
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle("App Blocker & Screen Time");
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
                + " · Today's screen time: " + UsageTimeTracker.getTodayScreenTimeMinutes(context) + " min");

        // --- Screen Time & Downtime Section ---
        LinearLayout rulesSection = createEdgeSection(context);
        HeaderCell rulesHeader = new HeaderCell(context);
        rulesHeader.setText("Screen Time, Downtime & Sandbox (" + ChildPolicyProfile.PLAN_BADGE + ")");
        rulesSection.addView(rulesHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        screenTimeLimitValueView = addIconRow(
                rulesSection, context, R.drawable.msg_settings,
                "Daily Screen Time Limit",
                "120m",
                true,
                () -> showScreenTimeLimitPicker(context)
        );

        downtimeSwitch = new TextCheckCell(context);
        downtimeSwitch.setTextAndCheck("Downtime / Bedtime Lock", ChildPolicyStore.getInstance().getPolicy().downtimeEnabled, true);
        downtimeSwitch.setOnClickListener(v -> {
            ChildPolicyProfile cur = ChildPolicyStore.getInstance().getPolicy();
            boolean next = !cur.downtimeEnabled;
            ChildPolicyStore.getInstance().applyDowntime(next, cur.downtimeStart, cur.downtimeEnd);
            syncDowntimeIfParent(next, cur.downtimeStart, cur.downtimeEnd);
            refreshRulesUi();
        });
        rulesSection.addView(downtimeSwitch, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        downtimeWindowValueView = addIconRow(
                rulesSection, context, R.drawable.msg_notifications,
                "Downtime Schedule",
                "21:00 - 07:00",
                true,
                () -> showDowntimeWindowPicker(context)
        );

        addIconRow(
                rulesSection, context, R.drawable.msg_secret,
                "Open Kids Sandbox Launcher",
                "Preview",
                true,
                () -> {
                    Intent i = new Intent(context, KidsLauncherActivity.class);
                    context.startActivity(i);
                }
        );

        addIconRow(
                rulesSection, context, R.drawable.msg_send,
                "Sync Rules to Child",
                FamilySafetyConfig.getInstance().isParentDevice() ? "Send" : "Parent Only",
                false,
                () -> pushFullPolicyToChild()
        );

        root.addView(rulesSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addShadowSection(root, context);

        // --- Installed Apps Blocklist ---
        appsSection = createEdgeSection(context);
        HeaderCell appsHeader = new HeaderCell(context);
        appsHeader.setText("Installed Apps (Toggle ON to Block)");
        appsSection.addView(appsHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextInfoPrivacyCell loadingRow = new TextInfoPrivacyCell(context);
        loadingRow.setText("Loading installed apps...");
        appsSection.addView(loadingRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        root.addView(appsSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        refreshRulesUi();
        loadInstalledAppsAsync(context);

        fragmentView = scrollView;
        return fragmentView;
    }

    @Override
    public void onPolicyChanged(ChildPolicyProfile policy) {
        AndroidUtilities.runOnUIThread(() -> {
            refreshRulesUi();
            if (getParentActivity() != null && !loadedApps.isEmpty()) {
                renderInstalledApps(getParentActivity());
            }
        });
    }

    private void refreshRulesUi() {
        ChildPolicyProfile policy = ChildPolicyStore.getInstance().getPolicy();
        if (screenTimeLimitValueView != null) {
            screenTimeLimitValueView.setText(policy.dailyScreenTimeLimitMinutes > 0
                    ? (policy.dailyScreenTimeLimitMinutes + "m/day")
                    : "Unlimited");
        }
        if (downtimeSwitch != null) {
            downtimeSwitch.setChecked(policy.downtimeEnabled);
        }
        if (downtimeWindowValueView != null) {
            downtimeWindowValueView.setText(policy.downtimeStart + " - " + policy.downtimeEnd);
        }
    }

    private void showScreenTimeLimitPicker(Context context) {
        final String[] labels = { "Unlimited", "60 minutes", "90 minutes", "120 minutes", "180 minutes", "240 minutes" };
        final int[] minutes = { 0, 60, 90, 120, 180, 240 };

        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("Daily Screen Time Limit");
        b.setItems(labels, (dialog, which) -> {
            ChildPolicyProfile cur = ChildPolicyStore.getInstance().getPolicy();
            ChildPolicyProfile next = new ChildPolicyProfile(
                    cur.ageTier,
                    cur.sandboxLauncherEnabled,
                    cur.webFilterEnabled,
                    cur.strictWebFilter,
                    minutes[which],
                    cur.downtimeEnabled,
                    cur.downtimeStart,
                    cur.downtimeEnd,
                    cur.locationSharingEnabled,
                    cur.notificationAlertsEnabled,
                    cur.allowedPackages,
                    cur.blockedPackages,
                    cur.blockedDomains,
                    cur.alertKeywords,
                    System.currentTimeMillis()
            );
            ChildPolicyStore.getInstance().savePolicy(next);
            refreshRulesUi();
        });
        showDialog(b.create());
    }

    private void showDowntimeWindowPicker(Context context) {
        final String[] labels = { "21:00 - 07:00 (School Night)", "22:00 - 06:30 (Late)", "20:30 - 07:00 (Early)" };
        final String[] starts = { "21:00", "22:00", "20:30" };
        final String[] ends = { "07:00", "06:30", "07:00" };

        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("Downtime Schedule");
        b.setItems(labels, (dialog, which) -> {
            ChildPolicyProfile cur = ChildPolicyStore.getInstance().getPolicy();
            ChildPolicyStore.getInstance().applyDowntime(cur.downtimeEnabled, starts[which], ends[which]);
            syncDowntimeIfParent(cur.downtimeEnabled, starts[which], ends[which]);
            refreshRulesUi();
        });
        showDialog(b.create());
    }

    private void loadInstalledAppsAsync(Context context) {
        Utilities.globalQueue.postRunnable(() -> {
            PackageManager pm = context.getPackageManager();
            Intent query = new Intent(Intent.ACTION_MAIN);
            query.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> resolved = pm.queryIntentActivities(query, 0);
            ArrayList<LaunchableApp> apps = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            String selfPkg = context.getPackageName();

            for (ResolveInfo ri : resolved) {
                if (ri.activityInfo == null || TextUtils.isEmpty(ri.activityInfo.packageName)) {
                    continue;
                }
                String pkg = ri.activityInfo.packageName;
                if (selfPkg.equals(pkg) || seen.contains(pkg)) {
                    continue;
                }
                seen.add(pkg);
                CharSequence labelSeq = ri.loadLabel(pm);
                String label = !TextUtils.isEmpty(labelSeq) ? labelSeq.toString() : pkg;
                apps.add(new LaunchableApp(pkg, label));
            }
            Collections.sort(apps, Comparator.comparing(a -> a.label.toLowerCase()));

            AndroidUtilities.runOnUIThread(() -> {
                loadedApps.clear();
                loadedApps.addAll(apps);
                if (getParentActivity() != null) {
                    renderInstalledApps(getParentActivity());
                }
            });
        });
    }

    private void renderInstalledApps(Context context) {
        if (appsSection == null) {
            return;
        }
        while (appsSection.getChildCount() > 1) {
            appsSection.removeViewAt(1);
        }
        if (loadedApps.isEmpty()) {
            TextInfoPrivacyCell empty = new TextInfoPrivacyCell(context);
            empty.setText("No launchable apps found.");
            appsSection.addView(empty, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            return;
        }
        ChildPolicyProfile policy = ChildPolicyStore.getInstance().getPolicy();
        for (int i = 0; i < loadedApps.size(); i++) {
            LaunchableApp app = loadedApps.get(i);
            boolean blocked = policy.blockedPackages.contains(app.packageName);
            boolean divider = i < loadedApps.size() - 1;
            TextCheckCell cell = new TextCheckCell(context);
            cell.setTextAndValueAndCheck(app.label, app.packageName, blocked, false, divider);
            cell.setOnClickListener(v -> {
                boolean nextBlocked = !cell.isChecked();
                cell.setChecked(nextBlocked);
                ChildPolicyStore.getInstance().applyAppBlockToggle(app.packageName, nextBlocked);
                syncAppToggleIfParent(app.packageName, nextBlocked);
            });
            appsSection.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }
    }

    private void syncAppToggleIfParent(String pkg, boolean blocked) {
        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        if (!cfg.isParentDevice() || cfg.getPairedPeerUserId() == 0L) {
            return;
        }
        JSONObject payload = new JSONObject();
        try {
            payload.put("packageName", pkg);
            payload.put("blocked", blocked);
        } catch (Throwable ignored) {
        }
        SafetyProtocolMessage req = new SafetyProtocolMessage(
                SafetyProtocolMessage.TAG_APP,
                SafetyProtocolMessage.newRequestId(),
                SafetyProtocolMessage.ACTION_APP_BLOCK_TOGGLE,
                cfg.getDeviceId(),
                "",
                System.currentTimeMillis(),
                payload
        );
        TelegramSafetyTransceiver.getInstance().sendProtocolMessage(cfg.getPairedPeerUserId(), req, true, false, true);
    }

    private void syncDowntimeIfParent(boolean enabled, String start, String end) {
        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        if (!cfg.isParentDevice() || cfg.getPairedPeerUserId() == 0L) {
            return;
        }
        JSONObject payload = new JSONObject();
        try {
            payload.put("enabled", enabled);
            payload.put("start", start);
            payload.put("end", end);
        } catch (Throwable ignored) {
        }
        SafetyProtocolMessage req = new SafetyProtocolMessage(
                SafetyProtocolMessage.TAG_DOWNTIME,
                SafetyProtocolMessage.newRequestId(),
                SafetyProtocolMessage.ACTION_DOWNTIME_SYNC,
                cfg.getDeviceId(),
                "",
                System.currentTimeMillis(),
                payload
        );
        TelegramSafetyTransceiver.getInstance().sendProtocolMessage(cfg.getPairedPeerUserId(), req, true, false, true);
    }

    private void pushFullPolicyToChild() {
        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        if (!cfg.isParentDevice() || cfg.getPairedPeerUserId() == 0L) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info, "Pair a Child device as Parent to sync rules").show();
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
        BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, "Rules synced to Child device").show();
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
