package org.telegram.custom.familysafety.ui;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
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

import org.telegram.custom.familysafety.FamilySafetyConfig;
import org.telegram.custom.familysafety.admin.FamilyDeviceAdminReceiver;
import org.telegram.custom.familysafety.blocker.AppMonitorService;
import org.telegram.custom.familysafety.blocker.KidsLauncherActivity;
import org.telegram.custom.familysafety.location.SafetyLocationService;
import org.telegram.custom.familysafety.policy.ChildPolicyProfile;
import org.telegram.custom.familysafety.policy.ChildPolicyStore;
import org.telegram.custom.familysafety.security.ConsentSessionManager;
import org.telegram.custom.familysafety.webfilter.SafeDnsVpnService;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;

/**
 * Dedicated Child Device Panel (AirDroid Kids style):
 * Shows active protection status, Kids Sandbox button, Emergency SOS, and PIN-locked Parent Settings.
 */
public class ChildPanelActivity extends BaseFragment implements ChildPolicyStore.PolicyChangeListener {

    private TextView heroSubView;
    private TextView guardValView;
    private TextView webValView;
    private TextView locValView;
    private TextView adminValView;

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
        actionBar.setTitle("Child Protection Panel");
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

        root.addView(buildHero(context), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        FamilySafetyUiHelpers.addShadowSection(root, context);

        // --- Protection Status ---
        LinearLayout statusSection = FamilySafetyUiHelpers.createEdgeSection(context);
        HeaderCell statusHeader = new HeaderCell(context);
        statusHeader.setText("Active Child Protection (" + FamilySafetyConfig.PLAN_TIER_LABEL + ")");
        statusSection.addView(statusHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        guardValView = FamilySafetyUiHelpers.addIconRow(
                statusSection, context, R.drawable.msg_settings,
                "App Guard & Screen Time", "Checking", true, () -> {});
        webValView = FamilySafetyUiHelpers.addIconRow(
                statusSection, context, R.drawable.msg_link,
                "Safe Web Filter", "Checking", true, () -> {});
        locValView = FamilySafetyUiHelpers.addIconRow(
                statusSection, context, R.drawable.msg_location,
                "Safety Location Sharing", "Checking", true, () -> {});
        adminValView = FamilySafetyUiHelpers.addIconRow(
                statusSection, context, R.drawable.msg_permissions,
                "Uninstall Lock", "Checking", false, () -> {});

        root.addView(statusSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        FamilySafetyUiHelpers.addShadowSection(root, context);

        // --- Quick Actions ---
        LinearLayout actionsSection = FamilySafetyUiHelpers.createEdgeSection(context);
        HeaderCell actionsHeader = new HeaderCell(context);
        actionsHeader.setText("Child Actions & PIN-Locked Settings");
        actionsSection.addView(actionsHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        ChildPolicyProfile policy = ChildPolicyStore.getInstance().getPolicy();
        if (policy.isUnder12Sandbox()) {
            FamilySafetyUiHelpers.addIconRow(
                    actionsSection, context, R.drawable.msg_secret,
                    "Open Kids Sandbox Launcher",
                    "Under 12",
                    true,
                    () -> context.startActivity(new Intent(context, KidsLauncherActivity.class))
            );
        }

        FamilySafetyUiHelpers.addDangerRow(actionsSection, context, "Send Emergency SOS Alert to Parent", () -> {
            SafetyLocationService.sendSosAlert(context);
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info, "SOS alert sent to Parent").show();
        });

        View div = new View(context);
        div.setBackgroundColor(Theme.getColor(Theme.key_divider));
        actionsSection.addView(div, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1, 20, 0, 0, 0));

        FamilySafetyUiHelpers.addIconRow(
                actionsSection, context, R.drawable.msg_settings,
                "Parent Settings (PIN Protected)",
                "Unlock",
                false,
                () -> FamilySafetyUiHelpers.showPinVerificationDialog(this, context, () -> showParentMenu(context))
        );

        root.addView(actionsSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        FamilySafetyUiHelpers.addInfo(root, context,
                "Requests from the paired Parent arrive via #fs_* tags, execute locally, and auto-clean from chat.");

        refreshStatus(context);
        fragmentView = scrollView;
        return fragmentView;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (getParentActivity() != null) {
            refreshStatus(getParentActivity());
        }
    }

    @Override
    public void onPolicyChanged(ChildPolicyProfile policy) {
        AndroidUtilities.runOnUIThread(() -> {
            if (getParentActivity() != null) {
                refreshStatus(getParentActivity());
            }
        });
    }

    private View buildHero(Context context) {
        LinearLayout hero = new LinearLayout(context);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        hero.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(22), AndroidUtilities.dp(20), AndroidUtilities.dp(18));

        FrameLayout badge = new FrameLayout(context);
        GradientDrawable grad = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[] { 0xFF0EA5E9, 0xFF0369A1 }
        );
        grad.setCornerRadius(AndroidUtilities.dp(22));
        badge.setBackground(grad);

        ImageView icon = new ImageView(context);
        icon.setImageResource(R.drawable.msg_secret);
        icon.setColorFilter(Color.WHITE);
        badge.addView(icon, LayoutHelper.createFrame(32, 32, Gravity.CENTER));
        hero.addView(badge, LayoutHelper.createLinear(64, 64, 0, 0, 0, 12));

        TextView title = new TextView(context);
        title.setText("Child Device Protected");
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        title.setTypeface(AndroidUtilities.bold());
        title.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        hero.addView(title, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 6));

        TextView pill = new TextView(context);
        pill.setText(FamilySafetyConfig.PLAN_TIER_LABEL);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        pill.setTypeface(AndroidUtilities.bold());
        pill.setTextColor(0xFF0369A1);
        pill.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(4), AndroidUtilities.dp(12), AndroidUtilities.dp(4));
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(0x1F0EA5E9);
        pillBg.setCornerRadius(AndroidUtilities.dp(12));
        pill.setBackground(pillBg);
        hero.addView(pill, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 8));

        heroSubView = new TextView(context);
        heroSubView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        heroSubView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2));
        heroSubView.setGravity(Gravity.CENTER);
        hero.addView(heroSubView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return hero;
    }

    private void showParentMenu(Context context) {
        final String[] opts = {
                "Permissions Checklist (Setup Step 2)",
                "App Blocker & Screen Time",
                "Safe Web Filter",
                "Location & Safe Zones",
                "Reports & Uninstall Lock",
                "Security Audit Log",
                "Switch Role / Unpair Device"
        };
        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("Parent Controls (Unlocked)");
        b.setItems(opts, (d, which) -> {
            if (which == 0) {
                presentFragment(new ChildSetupWizardActivity(true));
            } else if (which == 1) {
                presentFragment(new AppBlockerActivity());
            } else if (which == 2) {
                presentFragment(new WebFilterActivity());
            } else if (which == 3) {
                presentFragment(new LocationSafetyActivity());
            } else if (which == 4) {
                presentFragment(new ActivityReportsActivity());
            } else if (which == 5) {
                presentFragment(new SecurityAuditLogActivity());
            } else if (which == 6) {
                ConsentSessionManager.getInstance().stopActiveSession(true);
                AppMonitorService.stopGuard(context);
                SafeDnsVpnService.stopFilter(context);
                SafetyLocationService.stopSharing(context);
                FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
                cfg.unpair();
                cfg.setRole(FamilySafetyConfig.ROLE_NONE);
                presentFragment(new FamilySafetySettingsActivity(), true);
            }
        });
        showDialog(b.create());
    }

    private void refreshStatus(Context ctx) {
        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        ChildPolicyProfile policy = ChildPolicyStore.getInstance().getPolicy();
        String parentLabel = !TextUtils.isEmpty(cfg.getPairedPeerName()) ? cfg.getPairedPeerName() : cfg.getPairedPeerPhone();
        String tierLabel = policy.isUnder12Sandbox() ? "Under 12 · Sandbox" : "13–18 · Guided Teen";
        if (heroSubView != null) {
            heroSubView.setText("Connected to Parent: " + parentLabel + "\nMode: " + tierLabel);
        }
        setRow(guardValView, AppMonitorService.isRunning(), "Active ✓", "Off");
        setRow(webValView, SafeDnsVpnService.isRunning(), "Active ✓", "Off");
        setRow(locValView, SafetyLocationService.isRunning(), "Active ✓", "Off");
        setRow(adminValView, FamilyDeviceAdminReceiver.isAdminActive(ctx), "Active ✓", "Off");
    }

    private static void setRow(TextView tv, boolean active, String onText, String offText) {
        if (tv == null) {
            return;
        }
        tv.setText(active ? onText : offText);
        tv.setTextColor(active ? 0xFF16A34A : Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2));
    }
}
