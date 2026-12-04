package org.telegram.custom.familysafety.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;
import org.telegram.custom.familysafety.FamilySafetyConfig;
import org.telegram.custom.familysafety.location.SafeZoneStore;
import org.telegram.custom.familysafety.model.SafetyProtocolMessage;
import org.telegram.custom.familysafety.notifications.SafetyAlertStore;
import org.telegram.custom.familysafety.policy.ChildPolicyProfile;
import org.telegram.custom.familysafety.policy.ChildPolicyStore;
import org.telegram.custom.familysafety.reports.DailyUsageReporter;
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
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Full AirDroid Parental Control-inspired Parent Dashboard.
 * Displays Child live telemetry card, quick Refresh (#fs_status) & Locate (#fs_loc),
 * and a 2-column grid of all 8 Child Safety modules.
 */
public class ParentDashboardActivity extends BaseFragment implements
        TelegramSafetyTransceiver.ProtocolEventListener,
        SafeZoneStore.LocationUpdateListener,
        DailyUsageReporter.ReportUpdateListener,
        SafetyAlertStore.AlertUpdateListener {

    private LinearLayout pairCardSection;
    private LinearLayout heroCard;
    private TextView heroChildNameView;
    private TextView heroStatsView;
    private TextView heroLastSeenView;
    private TextView pairedChildRowVal;

    // Dashboard card subtitles
    private TextView locCardSub;
    private TextView appsCardSub;
    private TextView webCardSub;
    private TextView usageCardSub;
    private TextView alertsCardSub;
    private TextView policyCardSub;
    private TextView checkInCardSub;

    private String lastPendingReqId = "";

    @Override
    public boolean onFragmentCreate() {
        TelegramSafetyTransceiver.getInstance().ensureListening();
        TelegramSafetyTransceiver.getInstance().addEventListener(this);
        SafeZoneStore.getInstance().addListener(this);
        DailyUsageReporter.getInstance().addListener(this);
        SafetyAlertStore.getInstance().addListener(this);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        TelegramSafetyTransceiver.getInstance().removeEventListener(this);
        SafeZoneStore.getInstance().removeListener(this);
        DailyUsageReporter.getInstance().removeListener(this);
        SafetyAlertStore.getInstance().removeListener(this);
        super.onFragmentDestroy();
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle("Parent Dashboard");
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

        // --- Hero Status Card ---
        heroCard = buildHeroCard(context);
        root.addView(heroCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 14, 14, 14, 8));

        // --- Inline Pairing Card (shown when unpaired) ---
        pairCardSection = buildInlinePairCard(context);
        root.addView(pairCardSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 14, 4, 14, 8));

        // --- 2-Column Feature Grid ---
        GridLayout grid = new GridLayout(context);
        grid.setColumnCount(2);
        grid.setPadding(AndroidUtilities.dp(10), AndroidUtilities.dp(4), AndroidUtilities.dp(10), AndroidUtilities.dp(8));

        locCardSub = addDashboardCard(grid, context, R.drawable.msg_location, 0xFF0284C7,
                "Location & Zones", "Map & geofence", () -> presentFragment(new LocationSafetyActivity()));
        appsCardSub = addDashboardCard(grid, context, R.drawable.msg_settings, 0xFF7C3AED,
                "App Blocker & Time", "Screen limits", () -> presentFragment(new AppBlockerActivity()));
        webCardSub = addDashboardCard(grid, context, R.drawable.msg_link, 0xFF059669,
                "Safe Web Filter", "Site blocker", () -> presentFragment(new WebFilterActivity()));
        usageCardSub = addDashboardCard(grid, context, R.drawable.msg_log, 0xFFD97706,
                "Daily Activity", "Usage report", () -> presentFragment(new ActivityReportsActivity()));
        alertsCardSub = addDashboardCard(grid, context, R.drawable.msg_notifications, 0xFFDC2626,
                "Safety Alerts", "0 alerts", () -> presentFragment(new ActivityReportsActivity()));
        policyCardSub = addDashboardCard(grid, context, R.drawable.msg_permissions, 0xFF2563EB,
                "Age Tier & Policy", "Sync rules", () -> showPolicyAndTierDialog(context));
        checkInCardSub = addDashboardCard(grid, context, R.drawable.msg_calls, 0xFF0D9488,
                "Consent Check-in", "Send #fs_req", () -> sendConsentPing());
        addDashboardCard(grid, context, R.drawable.msg_secret, 0xFF475569,
                "Security Audit Log", "View history", () -> presentFragment(new SecurityAuditLogActivity()));

        root.addView(grid, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        FamilySafetyUiHelpers.addShadowSection(root, context);

        // --- Account & Device Footer ---
        LinearLayout footer = FamilySafetyUiHelpers.createEdgeSection(context);
        HeaderCell footerHeader = new HeaderCell(context);
        footerHeader.setText("Child Device & Account");
        footer.addView(footerHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        pairedChildRowVal = FamilySafetyUiHelpers.addIconRow(
                footer, context, R.drawable.msg_contacts,
                "Paired Child Phone", "Not paired", true,
                () -> showPairChildDialog(context)
        );

        FamilySafetyUiHelpers.addIconRow(
                footer, context, R.drawable.msg_settings,
                "Switch Role (Parent / Child)",
                "Change",
                true,
                () -> {
                    FamilySafetyConfig.getInstance().setRole(FamilySafetyConfig.ROLE_NONE);
                    presentFragment(new FamilySafetySettingsActivity(), true);
                }
        );

        FamilySafetyUiHelpers.addDangerRow(footer, context, "Unpair Child Device", () -> confirmUnpair(context));

        root.addView(footer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        FamilySafetyUiHelpers.addInfo(root, context,
                FamilySafetyConfig.PLAN_TIER_LABEL
                        + " · All commands use per-feature #fs_* Telegram tags and auto-clean from chat.");

        refreshUi();
        fragmentView = scrollView;
        return fragmentView;
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshUi();
    }

    private LinearLayout buildHeroCard(Context context) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable grad = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[] { 0xFF1D4ED8, 0xFF2563EB }
        );
        grad.setCornerRadius(AndroidUtilities.dp(18));
        card.setBackground(grad);
        card.setPadding(AndroidUtilities.dp(18), AndroidUtilities.dp(18), AndroidUtilities.dp(18), AndroidUtilities.dp(16));

        LinearLayout topRow = new LinearLayout(context);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        heroChildNameView = new TextView(context);
        heroChildNameView.setText("Child Device");
        heroChildNameView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        heroChildNameView.setTypeface(AndroidUtilities.bold());
        heroChildNameView.setTextColor(Color.WHITE);
        topRow.addView(heroChildNameView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));

        TextView badge = new TextView(context);
        badge.setText(FamilySafetyConfig.PLAN_TIER_LABEL);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
        badge.setTypeface(AndroidUtilities.bold());
        badge.setTextColor(Color.WHITE);
        badge.setPadding(AndroidUtilities.dp(10), AndroidUtilities.dp(4), AndroidUtilities.dp(10), AndroidUtilities.dp(4));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setColor(0x33FFFFFF);
        badgeBg.setCornerRadius(AndroidUtilities.dp(10));
        badge.setBackground(badgeBg);
        topRow.addView(badge, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        card.addView(topRow);

        heroStatsView = new TextView(context);
        heroStatsView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        heroStatsView.setTextColor(0xFFEFF6FF);
        card.addView(heroStatsView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 8, 0, 4));

        heroLastSeenView = new TextView(context);
        heroLastSeenView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        heroLastSeenView.setTextColor(0xFFBFDBFE);
        card.addView(heroLastSeenView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        LinearLayout btnRow = new LinearLayout(context);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        TextView refreshBtn = buildHeroButton(context, "Refresh (#fs_status)");
        refreshBtn.setOnClickListener(v -> sendQuickTag(SafetyProtocolMessage.TAG_STATUS, SafetyProtocolMessage.ACTION_GET_STATUS, "Status check (#fs_status) sent"));
        btnRow.addView(refreshBtn, LayoutHelper.createLinear(0, 38, 1f, 0, 0, 8, 0));

        TextView locateBtn = buildHeroButton(context, "Locate (#fs_loc)");
        locateBtn.setOnClickListener(v -> sendQuickTag(SafetyProtocolMessage.TAG_LOC, SafetyProtocolMessage.ACTION_GET_LOCATION, "Location request (#fs_loc) sent"));
        btnRow.addView(locateBtn, LayoutHelper.createLinear(0, 38, 1f, 8, 0, 0, 0));

        card.addView(btnRow);
        return card;
    }

    private LinearLayout buildInlinePairCard(Context context) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        bg.setCornerRadius(AndroidUtilities.dp(14));
        card.setBackground(bg);
        card.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(14), AndroidUtilities.dp(16), AndroidUtilities.dp(14));

        TextView title = new TextView(context);
        title.setText("Connect Child Device");
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        title.setTypeface(AndroidUtilities.bold());
        title.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        card.addView(title);

        TextView sub = new TextView(context);
        sub.setText("Enter your child's Telegram phone number to connect this Parent Dashboard.");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        sub.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2));
        card.addView(sub, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 4, 0, 10));

        EditTextBoldCursor phoneEdit = FamilySafetyUiHelpers.createStyledInput(
                context, "e.g. +88017XXXXXXXX", InputType.TYPE_CLASS_PHONE);
        card.addView(phoneEdit, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        TextView pairBtn = new TextView(context);
        pairBtn.setText("Verify & Pair Child");
        pairBtn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        pairBtn.setTypeface(AndroidUtilities.bold());
        pairBtn.setTextColor(Color.WHITE);
        pairBtn.setGravity(Gravity.CENTER);
        GradientDrawable btnBg = new GradientDrawable();
        btnBg.setColor(0xFF16A34A);
        btnBg.setCornerRadius(AndroidUtilities.dp(10));
        pairBtn.setBackground(btnBg);
        pairBtn.setOnClickListener(v -> {
            String phone = phoneEdit.getText() != null ? phoneEdit.getText().toString().trim() : "";
            pairChildPhone(phone);
        });
        card.addView(pairBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 44));
        return card;
    }

    private TextView addDashboardCard(
            GridLayout grid,
            Context context,
            int iconRes,
            int accentColor,
            String title,
            String subtitle,
            Runnable onClick) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(AndroidUtilities.dp(14), AndroidUtilities.dp(14), AndroidUtilities.dp(14), AndroidUtilities.dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        bg.setCornerRadius(AndroidUtilities.dp(14));
        card.setBackground(bg);
        card.setOnClickListener(v -> onClick.run());

        FrameLayout iconWrap = new FrameLayout(context);
        GradientDrawable iconBg = new GradientDrawable();
        iconBg.setColor((accentColor & 0x00FFFFFF) | 0x1F000000);
        iconBg.setCornerRadius(AndroidUtilities.dp(11));
        iconWrap.setBackground(iconBg);
        ImageView iv = new ImageView(context);
        iv.setImageResource(iconRes);
        iv.setColorFilter(accentColor);
        iconWrap.addView(iv, LayoutHelper.createFrame(22, 22, Gravity.CENTER));
        card.addView(iconWrap, LayoutHelper.createLinear(40, 40, 0, 0, 0, 10));

        TextView tvTitle = new TextView(context);
        tvTitle.setText(title);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
        tvTitle.setTypeface(AndroidUtilities.bold());
        tvTitle.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        tvTitle.setMaxLines(1);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(tvTitle);

        TextView tvSub = new TextView(context);
        tvSub.setText(subtitle);
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        tvSub.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2));
        tvSub.setMaxLines(1);
        tvSub.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(tvSub, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 3, 0, 0));

        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        lp.width = 0;
        lp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
        int m = AndroidUtilities.dp(5);
        lp.setMargins(m, m, m, m);
        grid.addView(card, lp);
        return tvSub;
    }

    private void showPairChildDialog(Context context) {
        EditTextBoldCursor edit = FamilySafetyUiHelpers.createStyledInput(
                context, "e.g. +88017XXXXXXXX", InputType.TYPE_CLASS_PHONE);
        edit.setText(FamilySafetyConfig.getInstance().getPairedPeerPhone());

        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("Pair Child Telegram Phone");
        b.setMessage("Enter the Child account's Telegram phone number (with country code).");
        b.setView(FamilySafetyUiHelpers.wrapDialogInput(edit));
        b.setPositiveButton("Verify & Pair", (d, w) -> {
            String phone = edit.getText() != null ? edit.getText().toString().trim() : "";
            pairChildPhone(phone);
        });
        b.setNegativeButton("Cancel", null);
        showDialog(b.create());
    }

    private void pairChildPhone(String phone) {
        TelegramSafetyTransceiver.getInstance().resolvePhoneToPeer(
                UserConfig.selectedAccount,
                phone,
                (success, userId, displayName, normalizedPhone, error) -> {
                    if (!success) {
                        BulletinFactory.of(this).createErrorBulletin("Pair failed: " + error).show();
                        return;
                    }
                    FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
                    cfg.setRole(FamilySafetyConfig.ROLE_PARENT);
                    cfg.setPairedPeer(userId, normalizedPhone, displayName);
                    TelegramSafetyTransceiver.getInstance().ensureListening();
                    BulletinFactory.of(this).createSimpleBulletin(
                            R.raw.contact_check, "Paired with " + displayName).show();
                    refreshUi();
                }
        );
    }

    private void showPolicyAndTierDialog(Context context) {
        final String[] opts = {
                "Under 12 · Sandbox Mode & Sync (#fs_policy)",
                "13–18 · Guided Teen Mode & Sync (#fs_policy)",
                "Sync Current Rules Now (#fs_policy)"
        };
        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("Age Tier & Policy (" + FamilySafetyConfig.PLAN_TIER_LABEL + ")");
        b.setItems(opts, (d, which) -> {
            if (which == 0) {
                ChildPolicyStore.getInstance().resetForTier(ChildPolicyProfile.TIER_UNDER_12_SANDBOX);
            } else if (which == 1) {
                ChildPolicyStore.getInstance().resetForTier(ChildPolicyProfile.TIER_TEEN_13_18_GUIDED);
            }
            pushPolicyToChild();
            refreshUi();
        });
        showDialog(b.create());
    }

    private void pushPolicyToChild() {
        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        if (cfg.getPairedPeerUserId() == 0L) {
            BulletinFactory.of(this).createErrorBulletin("Pair Child device first").show();
            return;
        }
        JSONObject payload = new JSONObject();
        try {
            payload.put("policy", ChildPolicyStore.getInstance().getPolicy().toJson());
        } catch (Throwable ignored) {
        }
        String reqId = SafetyProtocolMessage.newRequestId();
        lastPendingReqId = reqId;
        SafetyProtocolMessage req = new SafetyProtocolMessage(
                SafetyProtocolMessage.TAG_POLICY,
                reqId,
                SafetyProtocolMessage.ACTION_POLICY_SYNC,
                cfg.getDeviceId(),
                "",
                System.currentTimeMillis(),
                payload
        );
        TelegramSafetyTransceiver.getInstance().sendProtocolMessage(cfg.getPairedPeerUserId(), req, true, false, true);
        BulletinFactory.of(this).createSimpleBulletin(R.raw.info, "Policy synced via #fs_policy").show();
    }

    private void sendQuickTag(String tag, String action, String toast) {
        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        if (cfg.getPairedPeerUserId() == 0L) {
            BulletinFactory.of(this).createErrorBulletin("Pair Child device first").show();
            return;
        }
        String reqId = SafetyProtocolMessage.newRequestId();
        lastPendingReqId = reqId;
        SafetyProtocolMessage req = new SafetyProtocolMessage(
                tag, reqId, action, cfg.getDeviceId(), "", System.currentTimeMillis(), new JSONObject());
        TelegramSafetyTransceiver.getInstance().sendProtocolMessage(cfg.getPairedPeerUserId(), req, true, false, true);
        BulletinFactory.of(this).createSimpleBulletin(R.raw.info, toast).show();
    }

    private void sendConsentPing() {
        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        if (cfg.getPairedPeerUserId() == 0L) {
            BulletinFactory.of(this).createErrorBulletin("Pair Child device first").show();
            return;
        }
        String reqId = SafetyProtocolMessage.newRequestId();
        lastPendingReqId = reqId;
        SafetyProtocolMessage req = new SafetyProtocolMessage(
                SafetyProtocolMessage.TAG_REQ, reqId, SafetyProtocolMessage.ACTION_PING,
                cfg.getDeviceId(), "", System.currentTimeMillis(), new JSONObject());
        TelegramSafetyTransceiver.getInstance().sendProtocolMessage(cfg.getPairedPeerUserId(), req, true, false, true);
        if (checkInCardSub != null) {
            checkInCardSub.setText("Sent · Waiting ACK");
        }
        BulletinFactory.of(this).createSimpleBulletin(R.raw.info, "Consent test (#fs_req) sent").show();
    }

    private void confirmUnpair(Context context) {
        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("Unpair Child Device?");
        b.setMessage("Clears the paired Child Telegram user ID.");
        b.setPositiveButton("Unpair", (d, w) -> {
            ConsentSessionManager.getInstance().stopActiveSession(true);
            FamilySafetyConfig.getInstance().unpair();
            refreshUi();
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info, "Child unpaired").show();
        });
        b.setNegativeButton("Cancel", null);
        showDialog(b.create());
    }

    private void refreshUi() {
        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        long peerId = cfg.getPairedPeerUserId();
        boolean paired = peerId != 0L;

        if (pairCardSection != null) {
            pairCardSection.setVisibility(paired ? View.GONE : View.VISIBLE);
        }
        if (heroCard != null) {
            heroCard.setVisibility(paired ? View.VISIBLE : View.GONE);
        }

        ChildPolicyProfile policy = ChildPolicyStore.getInstance().getPolicy();
        String tierStr = policy.isUnder12Sandbox() ? "Under 12 Sandbox" : "13–18 Guided";

        if (paired) {
            String childName = !TextUtils.isEmpty(cfg.getPairedPeerName()) ? cfg.getPairedPeerName() : ("ID " + peerId);
            if (heroChildNameView != null) {
                heroChildNameView.setText(childName);
            }
            int batt = cfg.getChildBattery();
            String battStr = batt >= 0 ? (batt + "% Battery") : "Battery --";
            DailyUsageReporter.UsageReport report = DailyUsageReporter.getInstance().getLastReport();
            String usageStr = report != null ? (report.totalMinutes + "m Today") : "Usage --";
            if (heroStatsView != null) {
                heroStatsView.setText(tierStr + " · " + battStr + " · " + usageStr);
            }
            long seen = cfg.getChildLastSeenMs();
            String seenStr = seen > 0L
                    ? ("Last synced: " + new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(seen)))
                    : "Tap Refresh (#fs_status) to sync live status";
            if (heroLastSeenView != null) {
                heroLastSeenView.setText(seenStr);
            }
            if (pairedChildRowVal != null) {
                pairedChildRowVal.setText(childName + (!TextUtils.isEmpty(cfg.getPairedPeerPhone()) ? (" (" + cfg.getPairedPeerPhone() + ")") : ""));
                pairedChildRowVal.setTextColor(0xFF16A34A);
            }
        } else if (pairedChildRowVal != null) {
            pairedChildRowVal.setText("Not paired");
            pairedChildRowVal.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2));
        }

        SafeZoneStore.LocationSnapshot lastLoc = SafeZoneStore.getInstance().getLastLocation();
        if (locCardSub != null) {
            locCardSub.setText(lastLoc != null
                    ? String.format(Locale.US, "%.3f, %.3f", lastLoc.latitude, lastLoc.longitude)
                    : "Map & geofence");
        }
        if (appsCardSub != null) {
            appsCardSub.setText(policy.blockedPackages.size() + " blocked · "
                    + (policy.dailyScreenTimeLimitMinutes > 0 ? (policy.dailyScreenTimeLimitMinutes + "m/d") : "Unlim"));
        }
        if (webCardSub != null) {
            webCardSub.setText(policy.webFilterEnabled
                    ? ("ON · " + policy.blockedDomains.size() + " custom")
                    : "Filter OFF");
        }
        DailyUsageReporter.UsageReport rep = DailyUsageReporter.getInstance().getLastReport();
        if (usageCardSub != null) {
            usageCardSub.setText(rep != null ? (rep.totalMinutes + "m total") : "Usage report");
        }
        if (alertsCardSub != null) {
            alertsCardSub.setText(SafetyAlertStore.getInstance().getAlerts().size() + " alerts");
        }
        if (policyCardSub != null) {
            policyCardSub.setText(tierStr);
        }
    }

    @Override
    public void onAckReceived(String requestId) {
        AndroidUtilities.runOnUIThread(() -> {
            if (requestId.equals(lastPendingReqId) && checkInCardSub != null) {
                checkInCardSub.setText("Child Online (ACK)");
            }
            refreshUi();
        });
    }

    @Override
    public void onResponseReceived(SafetyProtocolMessage responseMsg) {
        AndroidUtilities.runOnUIThread(() -> {
            if (responseMsg != null && responseMsg.requestId.equals(lastPendingReqId) && checkInCardSub != null) {
                String st = responseMsg.payload != null ? responseMsg.payload.optString("status", "updated") : "updated";
                checkInCardSub.setText("Reply: " + st);
            }
            refreshUi();
        });
    }

    @Override
    public void onRequestTimedOutOffline(String requestId) {
        AndroidUtilities.runOnUIThread(() -> {
            if (requestId.equals(lastPendingReqId) && checkInCardSub != null) {
                checkInCardSub.setText("Child Offline (Revoked)");
            }
        });
    }

    @Override
    public void onLocationUpdated(SafeZoneStore.LocationSnapshot snapshot) {
        AndroidUtilities.runOnUIThread(this::refreshUi);
    }

    @Override
    public void onUsageReportUpdated(DailyUsageReporter.UsageReport report) {
        AndroidUtilities.runOnUIThread(this::refreshUi);
    }

    @Override
    public void onAlertsUpdated() {
        AndroidUtilities.runOnUIThread(this::refreshUi);
    }

    private static TextView buildHeroButton(Context context, String label) {
        TextView btn = new TextView(context);
        btn.setText(label);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        btn.setTypeface(AndroidUtilities.bold());
        btn.setTextColor(Color.WHITE);
        btn.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x33FFFFFF);
        bg.setCornerRadius(AndroidUtilities.dp(10));
        btn.setBackground(bg);
        return btn;
    }
}
