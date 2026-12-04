package org.telegram.custom.familysafety.ui;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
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

import androidx.core.content.ContextCompat;

import org.json.JSONObject;
import org.telegram.custom.familysafety.FamilySafetyConfig;
import org.telegram.custom.familysafety.blocker.AppMonitorService;
import org.telegram.custom.familysafety.blocker.UsageTimeTracker;
import org.telegram.custom.familysafety.model.SafetyProtocolMessage;
import org.telegram.custom.familysafety.policy.ChildPolicyProfile;
import org.telegram.custom.familysafety.policy.ChildPolicyStore;
import org.telegram.custom.familysafety.policy.ParentPinManager;
import org.telegram.custom.familysafety.security.ConsentSessionManager;
import org.telegram.custom.familysafety.transport.TelegramSafetyTransceiver;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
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

/**
 * Pure Telegram Android 13.x Settings UI for Consent-Gated Family Safety & Remote Support.
 */
public class FamilySafetySettingsActivity extends BaseFragment implements TelegramSafetyTransceiver.ProtocolEventListener, ChildPolicyStore.PolicyChangeListener {

    private TextView heroPill;
    private TextView heroSub;
    private TextView roleValueView;
    private TextView pairedPeerValueView;
    private TextView ageTierValueView;
    private TextView parentPinValueView;
    private TextView policySummaryValueView;
    private TextView usageAccessValueView;
    private TextCheckCell guardServiceSwitch;
    private TextInfoPrivacyCell policyInfoCell;
    private TextView rateLimitValueView;
    private TextView testStatusValueView;
    private TextView stopActiveSessionRow;
    private TextCheckCell pauseSwitch;

    private String lastPendingRequestId = "";

    @Override
    public boolean onFragmentCreate() {
        TelegramSafetyTransceiver.getInstance().ensureListening();
        TelegramSafetyTransceiver.getInstance().addEventListener(this);
        ChildPolicyStore.getInstance().addListener(this);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        TelegramSafetyTransceiver.getInstance().removeEventListener(this);
        ChildPolicyStore.getInstance().removeListener(this);
        super.onFragmentDestroy();
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle("Family Safety & Support");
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
        addShadowSection(root, context);

        // --- Section 1: Role & Strict Telegram Phone Pairing ---
        LinearLayout pairSection = createEdgeSection(context);
        HeaderCell pairHeader = new HeaderCell(context);
        pairHeader.setText("Device Role & Direct Pairing");
        pairSection.addView(pairHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        roleValueView = addIconRow(
                pairSection, context, R.drawable.msg_contacts,
                "Device Role",
                "Off",
                true,
                () -> requireParentPinIfNeeded(context, () -> showRolePicker(context))
        );

        pairedPeerValueView = addIconRow(
                pairSection, context, R.drawable.msg_calls,
                "Pair by Telegram Phone Number",
                "Not paired",
                false,
                () -> showPhonePairDialog(context)
        );

        root.addView(pairSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addInfo(root, context, "Direct Message Mode uses official Telegram FCM push wake-up. On a Child device, ONLY requests from the paired Parent Telegram phone number are accepted.");

        // --- Section 1B: Child Safety Policy & Parent PIN (Free · Limited) ---
        LinearLayout policySection = createEdgeSection(context);
        HeaderCell policyHeader = new HeaderCell(context);
        policyHeader.setText("Child Safety Policy & Parent PIN (" + FamilySafetyConfig.PLAN_TIER_LABEL + ")");
        policySection.addView(policyHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        ageTierValueView = addIconRow(
                policySection, context, R.drawable.msg_permissions,
                "Age Tier",
                "Under 12 · Sandbox",
                true,
                () -> requireParentPinIfNeeded(context, () -> showAgeTierPicker(context))
        );

        parentPinValueView = addIconRow(
                policySection, context, R.drawable.msg_secret,
                "Parent PIN Protection",
                "Not set",
                true,
                () -> requireParentPinIfNeeded(context, () -> showSetParentPinDialog(context))
        );

        policySummaryValueView = addIconRow(
                policySection, context, R.drawable.msg_log,
                "Policy Summary & Sync",
                "",
                true,
                () -> onPolicySummaryTapped(context)
        );
        policySummaryValueView.setMaxWidth(AndroidUtilities.dp(180));
        policySummaryValueView.setEllipsize(TextUtils.TruncateAt.END);

        addIconRow(
                policySection, context, R.drawable.msg_settings,
                "App Blocker, Screen Time & Sandbox",
                "Open",
                true,
                () -> requireParentPinIfNeeded(context, () -> presentFragment(new AppBlockerActivity()))
        );

        addIconRow(
                policySection, context, R.drawable.msg_link,
                "Safe Web Filter & Site Blocker",
                "Open",
                true,
                () -> requireParentPinIfNeeded(context, () -> presentFragment(new WebFilterActivity()))
        );

        addIconRow(
                policySection, context, R.drawable.msg_location,
                "Location, Safe Zones & SOS",
                "Open",
                true,
                () -> requireParentPinIfNeeded(context, () -> presentFragment(new LocationSafetyActivity()))
        );

        addIconRow(
                policySection, context, R.drawable.msg_log,
                "Activity Reports, Alerts & Uninstall Lock",
                "Open",
                true,
                () -> requireParentPinIfNeeded(context, () -> presentFragment(new ActivityReportsActivity()))
        );

        guardServiceSwitch = new TextCheckCell(context);
        guardServiceSwitch.setTextAndCheck("Child Guard Service", AppMonitorService.isRunning(), false);
        guardServiceSwitch.setOnClickListener(v -> requireParentPinIfNeeded(context, () -> {
            boolean running = AppMonitorService.isRunning();
            if (!running && !UsageTimeTracker.hasUsageStatsPermission(context)) {
                BulletinFactory.of(this).createSimpleBulletin(R.raw.info, "Grant Usage Access first to enable Child Guard").show();
                UsageTimeTracker.openUsageStatsSettings(context);
                return;
            }
            if (running) {
                AppMonitorService.stopGuard(context);
                guardServiceSwitch.setChecked(false);
            } else {
                AppMonitorService.startGuard(context);
                guardServiceSwitch.setChecked(true);
            }
            refreshUi(context);
        }));
        policySection.addView(guardServiceSwitch, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        root.addView(policySection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        policyInfoCell = new TextInfoPrivacyCell(context);
        policyInfoCell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        root.addView(policyInfoCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // --- Section 2: Consent Gate & Testing ---
        LinearLayout gateSection = createEdgeSection(context);
        HeaderCell gateHeader = new HeaderCell(context);
        gateHeader.setText("Explicit Consent Gate & Controls");
        gateSection.addView(gateHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        testStatusValueView = addIconRow(
                gateSection, context, R.drawable.msg_notifications,
                "Send Consent Test Request",
                "Requires Allow",
                true,
                () -> sendTestPing(context)
        );

        pauseSwitch = new TextCheckCell(context);
        pauseSwitch.setTextAndCheck("Pause Incoming Requests", FamilySafetyConfig.getInstance().isPaused(), true);
        pauseSwitch.setOnClickListener(v -> requireParentPinIfNeeded(context, () -> {
            FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
            boolean next = !cfg.isPaused();
            cfg.setPaused(next);
            pauseSwitch.setChecked(next);
            refreshUi(context);
        }));
        gateSection.addView(pauseSwitch, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        stopActiveSessionRow = addIconRow(
                gateSection, context, R.drawable.msg_secret,
                "Stop Active Session Immediately",
                "Active",
                true,
                () -> {
                    ConsentSessionManager.getInstance().stopActiveSession(true);
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.info, "Active session stopped").show();
                    refreshUi(context);
                }
        );

        addIconRow(
                gateSection, context, R.drawable.msg_log,
                "Security Audit Log",
                "View",
                true,
                () -> presentFragment(new SecurityAuditLogActivity())
        );

        rateLimitValueView = addIconRow(
                gateSection, context, R.drawable.msg_settings,
                "Anti-Spam Rate Limit",
                "15s · 4/min",
                false,
                () -> showRateLimitPicker(context)
        );

        root.addView(gateSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addShadowSection(root, context);

        // --- Section 3: Permissions & Unpair ---
        LinearLayout permSection = createEdgeSection(context);
        HeaderCell permHeader = new HeaderCell(context);
        permHeader.setText("Permissions & Pairing Reset");
        permSection.addView(permHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addIconRow(
                permSection, context, R.drawable.msg_notifications,
                "Check Notification Permission",
                hasPostNotifications(context) ? "Granted ✓" : "Grant",
                true,
                () -> requestNotificationPermissionIfNeeded(context)
        );

        usageAccessValueView = addIconRow(
                permSection, context, R.drawable.msg_permissions,
                "Usage Access Permission",
                UsageTimeTracker.hasUsageStatsPermission(context) ? "Granted ✓" : "Grant",
                true,
                () -> UsageTimeTracker.openUsageStatsSettings(context)
        );

        addDangerRow(permSection, context, "Unpair & Revoke Consent", () -> requireParentPinIfNeeded(context, () -> confirmUnpair(context)));

        root.addView(permSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addInfo(root, context, "Device ID: " + FamilySafetyConfig.getInstance().getDeviceId()
                + " (" + FamilySafetyConfig.getInstance().getDeviceName() + "). Zero stealth: every request triggers a visible Allow / Deny notification.");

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

    private View buildHero(Context context) {
        LinearLayout hero = new LinearLayout(context);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        hero.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        hero.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(20), AndroidUtilities.dp(20), AndroidUtilities.dp(16));

        FrameLayout badge = new FrameLayout(context);
        GradientDrawable grad = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[] { 0xFF3390EC, 0xFF1D6FD1 }
        );
        grad.setCornerRadius(AndroidUtilities.dp(22));
        badge.setBackground(grad);

        ImageView icon = new ImageView(context);
        icon.setImageResource(R.drawable.msg_secret);
        icon.setColorFilter(Color.WHITE);
        badge.addView(icon, LayoutHelper.createFrame(32, 32, Gravity.CENTER));
        hero.addView(badge, LayoutHelper.createLinear(64, 64, 0, 0, 0, 12));

        TextView title = new TextView(context);
        title.setText("Family Safety (" + FamilySafetyConfig.PLAN_TIER_LABEL + ")");
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        title.setTypeface(AndroidUtilities.bold());
        title.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        hero.addView(title, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 6));

        heroPill = new TextView(context);
        heroPill.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        heroPill.setTypeface(AndroidUtilities.bold());
        heroPill.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(4), AndroidUtilities.dp(12), AndroidUtilities.dp(4));
        hero.addView(heroPill, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 8));

        heroSub = new TextView(context);
        heroSub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        heroSub.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2));
        heroSub.setGravity(Gravity.CENTER);
        heroSub.setLineSpacing(AndroidUtilities.dp(2), 1f);
        hero.addView(heroSub, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        return hero;
    }

    private void showRolePicker(Context context) {
        final String[] labels = {
                "Off (Disabled)",
                "Parent Device (Requester / Viewer)",
                "Child Device (Explicit Consent Gate)"
        };
        final String[] roles = {
                FamilySafetyConfig.ROLE_NONE,
                FamilySafetyConfig.ROLE_PARENT,
                FamilySafetyConfig.ROLE_CHILD
        };
        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("Select Device Role");
        b.setItems(labels, (dialog, which) -> {
            FamilySafetyConfig.getInstance().setRole(roles[which]);
            TelegramSafetyTransceiver.getInstance().ensureListening();
            refreshUi(context);
        });
        showDialog(b.create());
    }

    private void showPhonePairDialog(Context context) {
        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        String targetRole = cfg.isChildDevice() ? "Parent" : "Child";

        EditTextBoldCursor edit = new EditTextBoldCursor(context);
        edit.setHint("e.g. +88017XXXXXXXX");
        edit.setInputType(InputType.TYPE_CLASS_PHONE);
        edit.setText(cfg.getPairedPeerPhone());
        edit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        edit.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        edit.setHintColor(Theme.getColor(Theme.key_dialogTextHint));
        edit.setCursorColor(Theme.getColor(Theme.key_windowBackgroundWhiteValueText));

        FrameLayout wrap = new FrameLayout(context);
        wrap.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(8), AndroidUtilities.dp(24), 0);
        wrap.addView(edit, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("Pair " + targetRole + " by Telegram Phone");
        b.setMessage("Enter the " + targetRole + " account's Telegram phone number (with country code). Only this user ID can exchange protocol packets with this device.");
        b.setView(wrap);
        b.setPositiveButton("Verify & Pair", (dialog, which) -> {
            String phone = edit.getText() != null ? edit.getText().toString().trim() : "";
            TelegramSafetyTransceiver.getInstance().resolvePhoneToPeer(
                    UserConfig.selectedAccount,
                    phone,
                    (success, userId, displayName, normalizedPhone, error) -> {
                        if (!success) {
                            BulletinFactory.of(this).createErrorBulletin("Pair failed: " + error).show();
                            return;
                        }
                        cfg.setPairedPeer(userId, normalizedPhone, displayName);
                        TelegramSafetyTransceiver.getInstance().ensureListening();
                        BulletinFactory.of(this).createSimpleBulletin(
                                R.raw.contact_check,
                                "Paired with " + displayName + " (" + normalizedPhone + ")"
                        ).show();
                        refreshUi(context);
                    }
            );
        });
        b.setNegativeButton("Cancel", null);
        showDialog(b.create());
    }

    private void sendTestPing(Context context) {
        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        if (!cfg.isParentDevice()) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info, "Switch Device Role to Parent to send a test request").show();
            return;
        }
        if (cfg.getPairedPeerUserId() == 0L) {
            BulletinFactory.of(this).createErrorBulletin("Pair Child Telegram phone number first").show();
            return;
        }
        String reqId = SafetyProtocolMessage.newRequestId();
        lastPendingRequestId = reqId;
        SafetyProtocolMessage req = new SafetyProtocolMessage(
                SafetyProtocolMessage.TAG_REQ,
                reqId,
                SafetyProtocolMessage.ACTION_PING,
                cfg.getDeviceId(),
                "",
                System.currentTimeMillis(),
                new JSONObject()
        );
        TelegramSafetyTransceiver.getInstance().sendProtocolMessage(cfg.getPairedPeerUserId(), req, true, false, true);
        if (testStatusValueView != null) {
            testStatusValueView.setText("Sent · Waiting ACK");
            testStatusValueView.setTextColor(0xFFEA580C);
        }
        BulletinFactory.of(this).createSimpleBulletin(R.raw.info, "Sent Consent Test. Child must tap Allow.").show();
    }

    private void showRateLimitPicker(Context context) {
        final String[] opts = {
                "Strict (30s cooldown · 2/min)",
                "Balanced (15s cooldown · 4/min)",
                "Relaxed (10s cooldown · 8/min)"
        };
        final int[] cooldowns = { 30, 15, 10 };
        final int[] maxReqs = { 2, 4, 8 };

        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("Anti-Spam Rate Limit");
        b.setItems(opts, (dialog, which) -> {
            FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
            cfg.setCooldownSeconds(cooldowns[which]);
            cfg.setMaxRequestsPerMinute(maxReqs[which]);
            refreshUi(context);
        });
        showDialog(b.create());
    }

    private void confirmUnpair(Context context) {
        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("Unpair Device?");
        b.setMessage("Clears the paired Telegram user ID and stops any active consented session.");
        b.setPositiveButton("Unpair", (dialog, which) -> {
            ConsentSessionManager.getInstance().stopActiveSession(true);
            FamilySafetyConfig.getInstance().unpair();
            refreshUi(context);
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info, "Device unpaired").show();
        });
        b.setNegativeButton("Cancel", null);
        showDialog(b.create());
    }

    private void refreshUi(Context context) {
        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        String role = cfg.getRole();
        boolean paused = cfg.isPaused();
        long peerId = cfg.getPairedPeerUserId();

        if (heroPill != null) {
            GradientDrawable pillBg = new GradientDrawable();
            pillBg.setCornerRadius(AndroidUtilities.dp(12));
            String badgePrefix = FamilySafetyConfig.PLAN_TIER_LABEL + " · ";
            if (FamilySafetyConfig.ROLE_NONE.equals(role)) {
                heroPill.setText(badgePrefix + "Setup Required");
                heroPill.setTextColor(0xFFC2410C);
                pillBg.setColor(0x1FF97316);
            } else if (paused) {
                heroPill.setText(badgePrefix + "Paused by User");
                heroPill.setTextColor(0xFFEA580C);
                pillBg.setColor(0x1FF97316);
            } else if (peerId != 0L) {
                heroPill.setText("● " + badgePrefix + "Ready");
                heroPill.setTextColor(0xFF15803D);
                pillBg.setColor(0x1F22C55E);
            } else {
                heroPill.setText(badgePrefix + "Waiting for Pairing");
                heroPill.setTextColor(0xFF2563EB);
                pillBg.setColor(0x1F3390EC);
            }
            heroPill.setBackground(pillBg);
        }

        if (heroSub != null) {
            heroSub.setText("100% transparent consent gate. Sensitive requests show Allow / Deny notifications and log all actions locally.");
        }

        if (roleValueView != null) {
            String roleStr = FamilySafetyConfig.ROLE_PARENT.equals(role) ? "Parent"
                    : (FamilySafetyConfig.ROLE_CHILD.equals(role) ? "Child" : "Off");
            roleValueView.setText(roleStr);
        }

        if (pairedPeerValueView != null) {
            if (peerId == 0L) {
                pairedPeerValueView.setText("Not paired");
                pairedPeerValueView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2));
            } else {
                String label = !TextUtils.isEmpty(cfg.getPairedPeerName()) ? cfg.getPairedPeerName() : ("ID " + peerId);
                if (!TextUtils.isEmpty(cfg.getPairedPeerPhone())) {
                    label += " (" + cfg.getPairedPeerPhone() + ")";
                }
                pairedPeerValueView.setText(label);
                pairedPeerValueView.setTextColor(0xFF16A34A);
            }
        }

        if (pauseSwitch != null) {
            pauseSwitch.setChecked(paused);
        }

        if (stopActiveSessionRow != null) {
            boolean hasActive = ConsentSessionManager.getInstance().hasAnyActiveSession();
            stopActiveSessionRow.setText(hasActive ? "Tap to Stop" : "None active");
            stopActiveSessionRow.setTextColor(hasActive ? 0xFFDC2626
                    : Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2));
        }

        if (rateLimitValueView != null) {
            rateLimitValueView.setText(cfg.getCooldownSeconds() + "s · " + cfg.getMaxRequestsPerMinute() + "/min");
        }

        ChildPolicyProfile policy = ChildPolicyStore.getInstance().getPolicy();
        if (ageTierValueView != null) {
            ageTierValueView.setText(policy.isUnder12Sandbox()
                    ? "Under 12 · Sandbox Mode"
                    : "13–18 · Guided Teen Mode");
        }
        if (parentPinValueView != null) {
            boolean hasPin = ParentPinManager.getInstance().hasPin();
            parentPinValueView.setText(hasPin ? "Protected ✓" : "Not set");
            parentPinValueView.setTextColor(hasPin ? 0xFF16A34A
                    : Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2));
        }
        if (policySummaryValueView != null) {
            policySummaryValueView.setText(policy.buildSummary());
        }
        if (guardServiceSwitch != null) {
            guardServiceSwitch.setChecked(AppMonitorService.isRunning());
        }
        if (usageAccessValueView != null) {
            boolean hasUsage = UsageTimeTracker.hasUsageStatsPermission(context);
            usageAccessValueView.setText(hasUsage ? "Granted ✓" : "Grant");
            usageAccessValueView.setTextColor(hasUsage ? 0xFF16A34A
                    : Theme.getColor(Theme.key_windowBackgroundWhiteValueText));
        }
        if (policyInfoCell != null) {
            String actionHint = cfg.isParentDevice() && peerId != 0L
                    ? "Tap Policy Summary & Sync to push policy to Child."
                    : "Current plan: " + ChildPolicyProfile.PLAN_BADGE + ".";
            policyInfoCell.setText(policy.buildSummary() + "\n" + actionHint);
        }
    }

    @Override
    public void onPolicyChanged(ChildPolicyProfile policy) {
        AndroidUtilities.runOnUIThread(() -> {
            if (getParentActivity() != null) {
                refreshUi(getParentActivity());
            }
        });
    }

    private void showAgeTierPicker(Context context) {
        final String[] labels = {
                "Under 12 · Sandbox Mode (Strict)",
                "13–18 · Guided Teen Mode (Balanced)"
        };
        final String[] tiers = {
                ChildPolicyProfile.TIER_UNDER_12_SANDBOX,
                ChildPolicyProfile.TIER_TEEN_13_18_GUIDED
        };
        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("Select Child Age Tier (" + FamilySafetyConfig.PLAN_TIER_LABEL + ")");
        b.setItems(labels, (dialog, which) -> {
            ChildPolicyStore.getInstance().resetForTier(tiers[which]);
            refreshUi(context);
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info, "Age tier updated: " + labels[which]).show();
        });
        showDialog(b.create());
    }

    private void showSetParentPinDialog(Context context) {
        EditTextBoldCursor edit = createPinInputField(context, "4 to 6 digits");
        FrameLayout wrap = wrapDialogInput(context, edit);

        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle(ParentPinManager.getInstance().hasPin() ? "Change Parent PIN" : "Set Parent PIN");
        b.setMessage("Enter a 4–6 digit Parent PIN to protect Child Safety settings from unauthorized changes.");
        b.setView(wrap);
        b.setPositiveButton("Save PIN", (dialog, which) -> {
            String pin = edit.getText() != null ? edit.getText().toString().trim() : "";
            if (ParentPinManager.getInstance().setPin(pin)) {
                BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, "Parent PIN saved").show();
                refreshUi(context);
            } else {
                BulletinFactory.of(this).createErrorBulletin("PIN must be 4 to 6 digits").show();
            }
        });
        b.setNegativeButton("Cancel", null);
        showDialog(b.create());
    }

    private void onPolicySummaryTapped(Context context) {
        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        ChildPolicyProfile policy = ChildPolicyStore.getInstance().getPolicy();
        if (cfg.isParentDevice() && cfg.getPairedPeerUserId() != 0L) {
            JSONObject payload = new JSONObject();
            try {
                payload.put("policy", policy.toJson());
            } catch (Throwable ignored) {
            }
            String reqId = SafetyProtocolMessage.newRequestId();
            lastPendingRequestId = reqId;
            SafetyProtocolMessage req = new SafetyProtocolMessage(
                    SafetyProtocolMessage.TAG_REQ,
                    reqId,
                    SafetyProtocolMessage.ACTION_POLICY_SYNC,
                    cfg.getDeviceId(),
                    "",
                    System.currentTimeMillis(),
                    payload
            );
            TelegramSafetyTransceiver.getInstance().sendProtocolMessage(cfg.getPairedPeerUserId(), req, true, false, true);
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info, "Policy sync sent to Child device").show();
            return;
        }
        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("Child Safety Policy (" + ChildPolicyProfile.PLAN_BADGE + ")");
        b.setMessage(policy.buildSummary()
                + "\nDowntime: " + (policy.downtimeEnabled ? (policy.downtimeStart + " - " + policy.downtimeEnd) : "Off")
                + "\nLocation Sharing: " + (policy.locationSharingEnabled ? "ON" : "OFF")
                + "\nNotification Alerts: " + (policy.notificationAlertsEnabled ? "ON" : "OFF"));
        b.setPositiveButton("OK", null);
        showDialog(b.create());
    }

    private void requireParentPinIfNeeded(Context context, Runnable onVerified) {
        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        ParentPinManager pinMgr = ParentPinManager.getInstance();
        if (!cfg.isChildDevice() || !pinMgr.hasPin()) {
            onVerified.run();
            return;
        }
        EditTextBoldCursor edit = createPinInputField(context, "Enter Parent PIN");
        FrameLayout wrap = wrapDialogInput(context, edit);

        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("Parent PIN Required");
        b.setMessage("Enter the 4–6 digit Parent PIN to modify Child Safety settings.");
        b.setView(wrap);
        b.setPositiveButton("Verify", (dialog, which) -> {
            String pin = edit.getText() != null ? edit.getText().toString().trim() : "";
            ParentPinManager.VerifyResult res = pinMgr.verifyPin(pin);
            if (res.ok) {
                onVerified.run();
            } else if (res.lockedOut) {
                BulletinFactory.of(this).createErrorBulletin(
                        "Too many attempts. Try again in " + res.remainingLockSeconds + "s").show();
            } else {
                BulletinFactory.of(this).createErrorBulletin(
                        "Incorrect PIN (" + res.attemptsLeft + " attempts left)").show();
            }
        });
        b.setNegativeButton("Cancel", null);
        showDialog(b.create());
    }

    @Override
    public void onAckReceived(String requestId) {
        if (!requestId.equals(lastPendingRequestId)) {
            return;
        }
        AndroidUtilities.runOnUIThread(() -> {
            if (testStatusValueView != null) {
                testStatusValueView.setText("Child Online · Prompt Shown");
                testStatusValueView.setTextColor(0xFF2563EB);
            }
        });
    }

    @Override
    public void onResponseReceived(SafetyProtocolMessage responseMsg) {
        if (responseMsg == null || !responseMsg.requestId.equals(lastPendingRequestId)) {
            return;
        }
        String status = responseMsg.payload.optString("status", "");
        AndroidUtilities.runOnUIThread(() -> {
            if (testStatusValueView != null) {
                if ("allowed".equals(status)) {
                    testStatusValueView.setText("Allowed ✓");
                    testStatusValueView.setTextColor(0xFF16A34A);
                } else if ("denied".equals(status)) {
                    testStatusValueView.setText("Denied by Child");
                    testStatusValueView.setTextColor(0xFFEA580C);
                } else if ("rate_limited".equals(status)) {
                    testStatusValueView.setText("Rate-Limited");
                    testStatusValueView.setTextColor(0xFFDC2626);
                } else {
                    testStatusValueView.setText(status);
                    testStatusValueView.setTextColor(0xFF6B7280);
                }
            }
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info, "Child response: " + status).show();
        });
    }

    @Override
    public void onRequestTimedOutOffline(String requestId) {
        if (!requestId.equals(lastPendingRequestId)) {
            return;
        }
        AndroidUtilities.runOnUIThread(() -> {
            if (testStatusValueView != null) {
                testStatusValueView.setText("Child Offline (Revoked)");
                testStatusValueView.setTextColor(0xFFDC2626);
            }
            BulletinFactory.of(this).createErrorBulletin("Child offline — expired request deleted for everyone").show();
        });
    }

    private static EditTextBoldCursor createPinInputField(Context context, String hint) {
        EditTextBoldCursor edit = new EditTextBoldCursor(context);
        edit.setHint(hint);
        edit.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        edit.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        edit.setHintColor(Theme.getColor(Theme.key_dialogTextHint));
        edit.setCursorColor(Theme.getColor(Theme.key_windowBackgroundWhiteValueText));
        return edit;
    }

    private static FrameLayout wrapDialogInput(Context context, View input) {
        FrameLayout wrap = new FrameLayout(context);
        wrap.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(8), AndroidUtilities.dp(24), 0);
        wrap.addView(input, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return wrap;
    }

    private static boolean hasPostNotifications(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return true;
        }
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestNotificationPermissionIfNeeded(Context ctx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && !hasPostNotifications(ctx)
                && getParentActivity() != null) {
            getParentActivity().requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS }, 9641);
        } else {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, "Notification permission already granted").show();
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

    private static void addDangerRow(LinearLayout section, Context context, String title, Runnable onClick) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(14), AndroidUtilities.dp(20), AndroidUtilities.dp(14));
        row.setBackground(Theme.getSelectorDrawable(false));
        row.setOnClickListener(v -> onClick.run());

        TextView tv = new TextView(context);
        tv.setText(title);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        tv.setTextColor(Theme.getColor(Theme.key_text_RedRegular));
        row.addView(tv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        section.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }
}
