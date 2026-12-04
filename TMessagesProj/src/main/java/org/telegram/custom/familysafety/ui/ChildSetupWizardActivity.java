package org.telegram.custom.familysafety.ui;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.net.VpnService;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import org.json.JSONObject;
import org.telegram.custom.familysafety.FamilySafetyConfig;
import org.telegram.custom.familysafety.admin.FamilyDeviceAdminReceiver;
import org.telegram.custom.familysafety.blocker.AppMonitorService;
import org.telegram.custom.familysafety.blocker.UsageTimeTracker;
import org.telegram.custom.familysafety.location.SafetyLocationService;
import org.telegram.custom.familysafety.model.SafetyProtocolMessage;
import org.telegram.custom.familysafety.notifications.ChildNotificationMonitorService;
import org.telegram.custom.familysafety.policy.ChildPolicyProfile;
import org.telegram.custom.familysafety.policy.ChildPolicyStore;
import org.telegram.custom.familysafety.policy.ParentPinManager;
import org.telegram.custom.familysafety.transport.TelegramSafetyTransceiver;
import org.telegram.custom.familysafety.webfilter.SafeDnsVpnService;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

/**
 * 2-Step Child Device Setup Wizard (AirDroid Kids style):
 * Step 1: Enter Parent Telegram Phone Number, select Child Age Tier, and set Parent PIN.
 * Step 2: Grant all required Android permissions from a single checklist, then enter Child Panel.
 */
public class ChildSetupWizardActivity extends BaseFragment {
    private static final int REQ_VPN_PREPARE = 9651;
    private static final int REQ_DEVICE_ADMIN = 9652;
    private static final int REQ_NOTIF_PERM = 9653;
    private static final int REQ_LOC_PERM = 9654;

    private int currentStep;
    private String selectedTier = ChildPolicyProfile.TIER_UNDER_12_SANDBOX;

    private ScrollView scrollView;
    private LinearLayout root;

    // Step 1 views
    private EditTextBoldCursor phoneEdit;
    private EditTextBoldCursor pinEdit;
    private TextView tierValueView;

    // Step 2 permission value views
    private TextView notifValView;
    private TextView usageValView;
    private TextView overlayValView;
    private TextView locValView;
    private TextView notifAccessValView;
    private TextView vpnValView;
    private TextView adminValView;
    private TextView batteryValView;

    public ChildSetupWizardActivity() {
        this(false);
    }

    public ChildSetupWizardActivity(boolean startAtPermissions) {
        this.currentStep = startAtPermissions ? 2 : 1;
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle(currentStep == 1 ? "Child Setup (Step 1 of 2)" : "Child Permissions (Step 2 of 2)");
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        scrollView = new ScrollView(context);
        scrollView.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        scrollView.setFillViewport(true);

        root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        scrollView.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        selectedTier = FamilySafetyConfig.getInstance().getAgeTier();
        renderCurrentStep(context);

        fragmentView = scrollView;
        return fragmentView;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (currentStep == 2 && getParentActivity() != null) {
            refreshPermissionsUi(getParentActivity());
        }
    }

    @Override
    public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        super.onActivityResultFragment(requestCode, resultCode, data);
        Context ctx = getParentActivity();
        if (ctx == null) {
            return;
        }
        if (requestCode == REQ_VPN_PREPARE && resultCode == Activity.RESULT_OK) {
            SafeDnsVpnService.startFilter(ctx);
        }
        if (currentStep == 2) {
            refreshPermissionsUi(ctx);
        }
    }

    private void renderCurrentStep(Context context) {
        root.removeAllViews();
        actionBar.setTitle(currentStep == 1 ? "Child Setup (Step 1 of 2)" : "Child Permissions (Step 2 of 2)");
        if (currentStep == 1) {
            buildStep1(context);
        } else {
            buildStep2(context);
            refreshPermissionsUi(context);
        }
    }

    private void buildStep1(Context context) {
        FamilySafetyUiHelpers.addInfo(root, context,
                FamilySafetyConfig.PLAN_TIER_LABEL
                        + " · Connect this Child phone to the Parent's Telegram account. Only requests from that Parent number will be accepted.");

        LinearLayout card = FamilySafetyUiHelpers.createEdgeSection(context);
        HeaderCell header = new HeaderCell(context);
        header.setText("Step 1 · Parent Number, Age Tier & PIN");
        card.addView(header, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();

        phoneEdit = FamilySafetyUiHelpers.createStyledInput(
                context, "Parent Telegram Phone (e.g. +88017XXXXXXXX)", InputType.TYPE_CLASS_PHONE);
        if (!TextUtils.isEmpty(cfg.getPairedPeerPhone())) {
            phoneEdit.setText(cfg.getPairedPeerPhone());
        }
        card.addView(wrapInputRow(phoneEdit), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        tierValueView = FamilySafetyUiHelpers.addIconRow(
                card, context, R.drawable.msg_permissions,
                "Child Age Tier",
                ChildPolicyProfile.TIER_UNDER_12_SANDBOX.equals(selectedTier)
                        ? "Under 12 · Sandbox" : "13–18 · Guided Teen",
                true,
                () -> showTierPicker(context)
        );

        pinEdit = FamilySafetyUiHelpers.createStyledInput(
                context, "Set 4–6 Digit Parent PIN",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        card.addView(wrapInputRow(pinEdit), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextView nextBtn = buildPrimaryButton(context, "Verify Parent & Next →", 0xFF2563EB);
        nextBtn.setOnClickListener(v -> onStep1NextTapped(context));
        LinearLayout btnWrap = new LinearLayout(context);
        btnWrap.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(16), AndroidUtilities.dp(20), AndroidUtilities.dp(20));
        btnWrap.addView(nextBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));
        card.addView(btnWrap, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        root.addView(card, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private void onStep1NextTapped(Context context) {
        String phone = phoneEdit.getText() != null ? phoneEdit.getText().toString().trim() : "";
        String pin = pinEdit.getText() != null ? pinEdit.getText().toString().trim() : "";

        if (!ParentPinManager.getInstance().hasPin() && !ParentPinManager.isValidPinFormat(pin)) {
            BulletinFactory.of(this).createErrorBulletin("Enter a 4 to 6 digit Parent PIN").show();
            return;
        }
        if (!TextUtils.isEmpty(pin) && !ParentPinManager.isValidPinFormat(pin)) {
            BulletinFactory.of(this).createErrorBulletin("Parent PIN must be 4 to 6 digits").show();
            return;
        }

        TelegramSafetyTransceiver.getInstance().resolvePhoneToPeer(
                UserConfig.selectedAccount,
                phone,
                (success, userId, displayName, normalizedPhone, error) -> {
                    if (!success) {
                        BulletinFactory.of(this).createErrorBulletin("Parent lookup failed: " + error).show();
                        return;
                    }
                    FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
                    cfg.setRole(FamilySafetyConfig.ROLE_CHILD);
                    cfg.setPairedPeer(userId, normalizedPhone, displayName);
                    if (!TextUtils.isEmpty(pin)) {
                        ParentPinManager.getInstance().setPin(pin);
                    }
                    ChildPolicyStore.getInstance().resetForTier(selectedTier);
                    TelegramSafetyTransceiver.getInstance().ensureListening();

                    // Send #fs_pair handshake to Parent
                    JSONObject payload = new JSONObject();
                    try {
                        payload.put("isReply", true);
                        payload.put("status", "paired");
                        payload.put("ageTier", selectedTier);
                        payload.put("deviceName", cfg.getDeviceName());
                        payload.put("batteryPercent", SafetyLocationService.getBatteryPercent(context));
                    } catch (Throwable ignored) {
                    }
                    SafetyProtocolMessage pairMsg = new SafetyProtocolMessage(
                            SafetyProtocolMessage.TAG_PAIR,
                            SafetyProtocolMessage.newRequestId(),
                            SafetyProtocolMessage.ACTION_PAIR_HANDSHAKE,
                            cfg.getDeviceId(),
                            "",
                            System.currentTimeMillis(),
                            payload
                    );
                    TelegramSafetyTransceiver.getInstance().sendProtocolMessage(userId, pairMsg, true, true, false);

                    BulletinFactory.of(this).createSimpleBulletin(
                            R.raw.contact_check, "Paired with " + displayName + "! Now grant permissions.").show();
                    currentStep = 2;
                    renderCurrentStep(context);
                }
        );
    }

    private void buildStep2(Context context) {
        FamilySafetyUiHelpers.addInfo(root, context,
                FamilySafetyConfig.PLAN_TIER_LABEL
                        + " · Enable the safety permissions below so this device can enforce limits and reply to Parent tags.");

        LinearLayout permCard = FamilySafetyUiHelpers.createEdgeSection(context);
        HeaderCell header = new HeaderCell(context);
        header.setText("Step 2 · Required Child Permissions");
        permCard.addView(header, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        notifValView = FamilySafetyUiHelpers.addIconRow(
                permCard, context, R.drawable.msg_notifications,
                "1. Notifications", "Grant", true,
                () -> requestNotifPerm(context)
        );
        usageValView = FamilySafetyUiHelpers.addIconRow(
                permCard, context, R.drawable.msg_settings,
                "2. Usage Access (App Blocker)", "Grant", true,
                () -> UsageTimeTracker.openUsageStatsSettings(context)
        );
        overlayValView = FamilySafetyUiHelpers.addIconRow(
                permCard, context, R.drawable.msg_secret,
                "3. Display Over Other Apps", "Grant", true,
                () -> openOverlaySettings(context)
        );
        locValView = FamilySafetyUiHelpers.addIconRow(
                permCard, context, R.drawable.msg_location,
                "4. Location Permission", "Grant", true,
                () -> requestLocationPerm(context)
        );
        notifAccessValView = FamilySafetyUiHelpers.addIconRow(
                permCard, context, R.drawable.msg_notifications,
                "5. Notification Access (Safety Alerts)", "Grant", true,
                () -> ChildNotificationMonitorService.openNotificationListenerSettings(context)
        );
        vpnValView = FamilySafetyUiHelpers.addIconRow(
                permCard, context, R.drawable.msg_link,
                "6. Local DNS Web Filter VPN", "Enable", true,
                () -> prepareVpn(context)
        );
        adminValView = FamilySafetyUiHelpers.addIconRow(
                permCard, context, R.drawable.msg_permissions,
                "7. Uninstall Protection (Device Admin)", "Enable", true,
                () -> enableAdmin(context)
        );
        batteryValView = FamilySafetyUiHelpers.addIconRow(
                permCard, context, R.drawable.msg_calls,
                "8. Unrestricted Battery", "Allow", false,
                () -> openBatteryIgnore(context)
        );

        root.addView(permCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.VERTICAL);
        actions.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(18), AndroidUtilities.dp(20), AndroidUtilities.dp(24));

        TextView finishBtn = buildPrimaryButton(context, "Start Protection & Finish", 0xFF16A34A);
        finishBtn.setOnClickListener(v -> finishSetup(context));
        actions.addView(finishBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        root.addView(actions, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private void finishSetup(Context context) {
        if (UsageTimeTracker.hasUsageStatsPermission(context) && !AppMonitorService.isRunning()) {
            AppMonitorService.startGuard(context);
        }
        ChildPolicyProfile policy = ChildPolicyStore.getInstance().getPolicy();
        if (policy.locationSharingEnabled
                && SafetyLocationService.hasLocationPermission(context)
                && !SafetyLocationService.isRunning()) {
            SafetyLocationService.startSharing(context);
        }
        FamilySafetyConfig.getInstance().setChildSetupDone(true);
        BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, "Child safety setup complete!").show();
        presentFragment(new ChildPanelActivity(), true);
    }

    private void refreshPermissionsUi(Context ctx) {
        setPermStatus(notifValView, hasNotifPerm(ctx), "Granted ✓", "Grant");
        setPermStatus(usageValView, UsageTimeTracker.hasUsageStatsPermission(ctx), "Granted ✓", "Grant");
        setPermStatus(overlayValView, hasOverlayPerm(ctx), "Granted ✓", "Grant");
        setPermStatus(locValView, SafetyLocationService.hasLocationPermission(ctx), "Granted ✓", "Grant");
        setPermStatus(notifAccessValView, ChildNotificationMonitorService.hasNotificationListenerPermission(ctx), "Granted ✓", "Grant");
        setPermStatus(vpnValView, SafeDnsVpnService.isRunning(), "Active ✓", "Enable");
        setPermStatus(adminValView, FamilyDeviceAdminReceiver.isAdminActive(ctx), "Active ✓", "Enable");
        setPermStatus(batteryValView, isBatteryUnrestricted(ctx), "Allowed ✓", "Allow");
    }

    private static void setPermStatus(TextView tv, boolean ok, String okText, String pendingText) {
        if (tv == null) {
            return;
        }
        tv.setText(ok ? okText : pendingText);
        tv.setTextColor(ok ? 0xFF16A34A : Theme.getColor(Theme.key_windowBackgroundWhiteValueText));
    }

    private void showTierPicker(Context context) {
        final String[] labels = { "Under 12 · Sandbox Mode (Strict)", "13–18 · Guided Teen Mode (Balanced)" };
        final String[] tiers = { ChildPolicyProfile.TIER_UNDER_12_SANDBOX, ChildPolicyProfile.TIER_TEEN_13_18_GUIDED };
        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("Select Child Age Tier");
        b.setItems(labels, (d, which) -> {
            selectedTier = tiers[which];
            if (tierValueView != null) {
                tierValueView.setText(which == 0 ? "Under 12 · Sandbox" : "13–18 · Guided Teen");
            }
        });
        showDialog(b.create());
    }

    private void requestNotifPerm(Context ctx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotifPerm(ctx) && getParentActivity() != null) {
            getParentActivity().requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS }, REQ_NOTIF_PERM);
        }
    }

    private void requestLocationPerm(Context ctx) {
        if (!SafetyLocationService.hasLocationPermission(ctx) && getParentActivity() != null) {
            getParentActivity().requestPermissions(new String[] {
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
            }, REQ_LOC_PERM);
        }
    }

    private void openOverlaySettings(Context ctx) {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Throwable ignored) {
        }
    }

    private void prepareVpn(Context ctx) {
        Activity act = getParentActivity();
        if (act == null) {
            return;
        }
        Intent i = VpnService.prepare(act);
        if (i != null) {
            startActivityForResult(i, REQ_VPN_PREPARE);
        } else {
            SafeDnsVpnService.startFilter(act);
            refreshPermissionsUi(act);
        }
    }

    private void enableAdmin(Context ctx) {
        Activity act = getParentActivity();
        if (act != null && !FamilyDeviceAdminReceiver.isAdminActive(ctx)) {
            startActivityForResult(FamilyDeviceAdminReceiver.buildEnableAdminIntent(act), REQ_DEVICE_ADMIN);
        }
    }

    private void openBatteryIgnore(Context ctx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + ctx.getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
            } catch (Throwable ignored) {
            }
        }
    }

    private static boolean hasNotifPerm(Context ctx) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                || ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    private static boolean hasOverlayPerm(Context ctx) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(ctx);
    }

    private static boolean isBatteryUnrestricted(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return true;
        }
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static LinearLayout wrapInputRow(View input) {
        LinearLayout wrap = new LinearLayout(input.getContext());
        wrap.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(10), AndroidUtilities.dp(20), AndroidUtilities.dp(6));
        wrap.addView(input, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return wrap;
    }

    private static TextView buildPrimaryButton(Context context, String label, int color) {
        TextView btn = new TextView(context);
        btn.setText(label);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        btn.setTypeface(AndroidUtilities.bold());
        btn.setTextColor(Color.WHITE);
        btn.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(AndroidUtilities.dp(12));
        btn.setBackground(bg);
        return btn;
    }
}
