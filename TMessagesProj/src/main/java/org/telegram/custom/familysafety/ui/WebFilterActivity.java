package org.telegram.custom.familysafety.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.VpnService;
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

import org.json.JSONObject;
import org.telegram.custom.familysafety.FamilySafetyConfig;
import org.telegram.custom.familysafety.model.SafetyProtocolMessage;
import org.telegram.custom.familysafety.policy.ChildPolicyProfile;
import org.telegram.custom.familysafety.policy.ChildPolicyStore;
import org.telegram.custom.familysafety.transport.TelegramSafetyTransceiver;
import org.telegram.custom.familysafety.webfilter.SafeDnsVpnService;
import org.telegram.custom.familysafety.webfilter.WebFilterEngine;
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
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

import java.util.List;

/**
 * Telegram Settings UI for Free Local DNS Website Blocker (Cloudflare Family DNS + Custom Blocklist).
 */
public class WebFilterActivity extends BaseFragment implements ChildPolicyStore.PolicyChangeListener {
    private static final int REQ_VPN_PREPARE = 9642;

    private TextCheckCell webFilterSwitch;
    private TextCheckCell strictModeSwitch;
    private TextCheckCell vpnActiveSwitch;
    private LinearLayout domainsSection;
    private LinearLayout recentSection;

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
        actionBar.setTitle("Safe Web Filter");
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
                + " · Powered by Cloudflare Family DNS (1.1.1.3) + custom blocklist. Zero paid server required.");

        // --- Controls Section ---
        LinearLayout controlsSection = createEdgeSection(context);
        HeaderCell controlsHeader = new HeaderCell(context);
        controlsHeader.setText("Website Filter Controls (" + ChildPolicyProfile.PLAN_BADGE + ")");
        controlsSection.addView(controlsHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        ChildPolicyProfile policy = ChildPolicyStore.getInstance().getPolicy();

        webFilterSwitch = new TextCheckCell(context);
        webFilterSwitch.setTextAndCheck("Website Filter (Family DNS)", policy.webFilterEnabled, true);
        webFilterSwitch.setOnClickListener(v -> {
            ChildPolicyProfile cur = ChildPolicyStore.getInstance().getPolicy();
            boolean next = !cur.webFilterEnabled;
            ChildPolicyStore.getInstance().applyWebFilter(next, cur.strictWebFilter);
            syncPolicyIfParent();
            refreshUi(context);
        });
        controlsSection.addView(webFilterSwitch, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        strictModeSwitch = new TextCheckCell(context);
        strictModeSwitch.setTextAndCheck("Strict Mode (Under-12)", policy.strictWebFilter, true);
        strictModeSwitch.setOnClickListener(v -> {
            ChildPolicyProfile cur = ChildPolicyStore.getInstance().getPolicy();
            boolean next = !cur.strictWebFilter;
            ChildPolicyStore.getInstance().applyWebFilter(cur.webFilterEnabled, next);
            syncPolicyIfParent();
            refreshUi(context);
        });
        controlsSection.addView(strictModeSwitch, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        vpnActiveSwitch = new TextCheckCell(context);
        vpnActiveSwitch.setTextAndCheck("Local DNS VPN Active", SafeDnsVpnService.isRunning(), true);
        vpnActiveSwitch.setOnClickListener(v -> toggleLocalVpn(context));
        controlsSection.addView(vpnActiveSwitch, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addIconRow(
                controlsSection, context, R.drawable.msg_add,
                "Add Blocked Website / Domain",
                "Add",
                false,
                () -> showAddDomainDialog(context)
        );

        root.addView(controlsSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addShadowSection(root, context);

        // --- Custom Blocked Domains ---
        domainsSection = createEdgeSection(context);
        HeaderCell domainsHeader = new HeaderCell(context);
        domainsHeader.setText("Custom Blocked Domains (Tap to Remove)");
        domainsSection.addView(domainsHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        root.addView(domainsSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addShadowSection(root, context);

        // --- Recently Blocked Attempts ---
        recentSection = createEdgeSection(context);
        HeaderCell recentHeader = new HeaderCell(context);
        recentHeader.setText("Recently Blocked Attempts");
        recentSection.addView(recentHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        root.addView(recentSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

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
    public void onPolicyChanged(ChildPolicyProfile policy) {
        AndroidUtilities.runOnUIThread(() -> {
            if (getParentActivity() != null) {
                refreshUi(getParentActivity());
            }
        });
    }

    @Override
    public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        super.onActivityResultFragment(requestCode, resultCode, data);
        if (requestCode == REQ_VPN_PREPARE && getParentActivity() != null) {
            if (resultCode == Activity.RESULT_OK) {
                SafeDnsVpnService.startFilter(getParentActivity());
                BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, "Local DNS Web Filter started").show();
            } else {
                BulletinFactory.of(this).createErrorBulletin("VPN permission is required to filter websites").show();
            }
            refreshUi(getParentActivity());
        }
    }

    private void toggleLocalVpn(Context context) {
        if (SafeDnsVpnService.isRunning()) {
            SafeDnsVpnService.stopFilter(context);
            if (vpnActiveSwitch != null) {
                vpnActiveSwitch.setChecked(false);
            }
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info, "Local DNS Web Filter stopped").show();
            return;
        }
        Activity activity = getParentActivity();
        if (activity == null) {
            return;
        }
        Intent prepareIntent = VpnService.prepare(activity);
        if (prepareIntent != null) {
            startActivityForResult(prepareIntent, REQ_VPN_PREPARE);
        } else {
            SafeDnsVpnService.startFilter(activity);
            if (vpnActiveSwitch != null) {
                vpnActiveSwitch.setChecked(true);
            }
            BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, "Local DNS Web Filter started").show();
        }
    }

    private void showAddDomainDialog(Context context) {
        EditTextBoldCursor edit = new EditTextBoldCursor(context);
        edit.setHint("e.g. example.com");
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        edit.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        edit.setHintColor(Theme.getColor(Theme.key_dialogTextHint));
        edit.setCursorColor(Theme.getColor(Theme.key_windowBackgroundWhiteValueText));

        FrameLayout wrap = new FrameLayout(context);
        wrap.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(8), AndroidUtilities.dp(24), 0);
        wrap.addView(edit, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("Block Website / Domain");
        b.setMessage("Enter a domain name to block across browsers and apps (e.g. tiktok.com or example.com).");
        b.setView(wrap);
        b.setPositiveButton("Block", (dialog, which) -> {
            String raw = edit.getText() != null ? edit.getText().toString().trim() : "";
            String clean = WebFilterEngine.normalizeDomain(raw);
            if (TextUtils.isEmpty(clean) || !clean.contains(".")) {
                BulletinFactory.of(this).createErrorBulletin("Enter a valid domain (e.g. example.com)").show();
                return;
            }
            ChildPolicyStore.getInstance().applyBlockedDomainToggle(clean, true);
            syncPolicyIfParent();
            refreshUi(context);
            BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, "Blocked: " + clean).show();
        });
        b.setNegativeButton("Cancel", null);
        showDialog(b.create());
    }

    private void refreshUi(Context context) {
        ChildPolicyProfile policy = ChildPolicyStore.getInstance().getPolicy();
        if (webFilterSwitch != null) {
            webFilterSwitch.setChecked(policy.webFilterEnabled);
        }
        if (strictModeSwitch != null) {
            strictModeSwitch.setChecked(policy.strictWebFilter);
        }
        if (vpnActiveSwitch != null) {
            vpnActiveSwitch.setChecked(SafeDnsVpnService.isRunning());
        }
        renderDomains(context, policy.blockedDomains);
        renderRecentAttempts(context, WebFilterEngine.getRecentBlocked());
    }

    private void renderDomains(Context context, List<String> domains) {
        if (domainsSection == null) {
            return;
        }
        while (domainsSection.getChildCount() > 1) {
            domainsSection.removeViewAt(1);
        }
        if (domains == null || domains.isEmpty()) {
            TextInfoPrivacyCell empty = new TextInfoPrivacyCell(context);
            empty.setText("No custom blocked domains yet. Built-in Family DNS (1.1.1.3) still blocks adult & malware domains.");
            domainsSection.addView(empty, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            return;
        }
        for (int i = 0; i < domains.size(); i++) {
            String domain = domains.get(i);
            boolean divider = i < domains.size() - 1;
            addIconRow(domainsSection, context, R.drawable.msg_delete, domain, "Blocked", divider, () -> {
                AlertDialog.Builder b = new AlertDialog.Builder(context);
                b.setTitle("Remove Blocked Domain?");
                b.setMessage("Allow access to " + domain + "?");
                b.setPositiveButton("Remove", (d, w) -> {
                    ChildPolicyStore.getInstance().applyBlockedDomainToggle(domain, false);
                    syncPolicyIfParent();
                    refreshUi(context);
                });
                b.setNegativeButton("Cancel", null);
                showDialog(b.create());
            });
        }
    }

    private void renderRecentAttempts(Context context, List<String> recent) {
        if (recentSection == null) {
            return;
        }
        while (recentSection.getChildCount() > 1) {
            recentSection.removeViewAt(1);
        }
        if (recent == null || recent.isEmpty()) {
            TextInfoPrivacyCell empty = new TextInfoPrivacyCell(context);
            empty.setText("No blocked DNS requests recorded in this session.");
            recentSection.addView(empty, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            return;
        }
        for (int i = 0; i < recent.size(); i++) {
            TextInfoPrivacyCell row = new TextInfoPrivacyCell(context);
            row.setText(recent.get(i));
            recentSection.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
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
                SafetyProtocolMessage.TAG_REQ,
                SafetyProtocolMessage.newRequestId(),
                SafetyProtocolMessage.ACTION_POLICY_SYNC,
                cfg.getDeviceId(),
                "",
                System.currentTimeMillis(),
                payload
        );
        TelegramSafetyTransceiver.getInstance().sendProtocolMessage(cfg.getPairedPeerUserId(), req, true, false, true);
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
