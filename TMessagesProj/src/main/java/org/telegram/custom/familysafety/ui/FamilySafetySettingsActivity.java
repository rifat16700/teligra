package org.telegram.custom.familysafety.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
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
import org.telegram.custom.familysafety.transport.TelegramSafetyTransceiver;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;

/**
 * Smart Role Router & AirDroid-style 2-Card Role Picker for Family Safety.
 * - ROLE_PARENT -> opens ParentDashboardActivity
 * - ROLE_CHILD  -> opens ChildPanelActivity (or ChildSetupWizardActivity if setup incomplete)
 * - ROLE_NONE   -> shows clean "I am a Parent" vs "This is a Child's Device" selection cards
 */
public class FamilySafetySettingsActivity extends BaseFragment {

    private boolean redirected = false;

    @Override
    public boolean onFragmentCreate() {
        TelegramSafetyTransceiver.getInstance().ensureListening();
        return super.onFragmentCreate();
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle("Family Safety");
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        String role = cfg.getRole();
        if (!FamilySafetyConfig.ROLE_NONE.equals(role)) {
            FrameLayout placeholder = new FrameLayout(context);
            placeholder.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
            fragmentView = placeholder;
            scheduleRoleRedirect(cfg);
            return fragmentView;
        }

        ScrollView scrollView = new ScrollView(context);
        scrollView.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        scrollView.setFillViewport(true);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(AndroidUtilities.dp(18), AndroidUtilities.dp(24), AndroidUtilities.dp(18), AndroidUtilities.dp(24));
        scrollView.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(context);
        title.setText("Choose Device Role");
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 22);
        title.setTypeface(AndroidUtilities.bold());
        title.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        root.addView(title);

        TextView pill = new TextView(context);
        pill.setText(FamilySafetyConfig.PLAN_TIER_LABEL);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        pill.setTypeface(AndroidUtilities.bold());
        pill.setTextColor(0xFF1D4ED8);
        pill.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(4), AndroidUtilities.dp(12), AndroidUtilities.dp(4));
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(0x1F2563EB);
        pillBg.setCornerRadius(AndroidUtilities.dp(12));
        pill.setBackground(pillBg);
        root.addView(pill, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 8, 0, 8));

        TextView sub = new TextView(context);
        sub.setText("Select whether this phone belongs to the Parent or the Child. Parent & Child each get a dedicated interface.");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        sub.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2));
        sub.setLineSpacing(AndroidUtilities.dp(2), 1f);
        root.addView(sub, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 20));

        // Card 1: Parent Device
        root.addView(buildRoleCard(
                context,
                R.drawable.msg_contacts,
                0xFF2563EB,
                "I am a Parent",
                "Open the full Parent Dashboard to view location, block apps & websites, set screen time, and review alerts.",
                () -> {
                    cfg.setRole(FamilySafetyConfig.ROLE_PARENT);
                    TelegramSafetyTransceiver.getInstance().ensureListening();
                    presentFragment(new ParentDashboardActivity(), true);
                }
        ), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 14));

        // Card 2: Child Device
        root.addView(buildRoleCard(
                context,
                R.drawable.msg_secret,
                0xFF059669,
                "This is a Child's Device",
                "Step-by-step setup: enter the Parent's Telegram phone number, grant permissions, and activate safety protection.",
                () -> presentFragment(new ChildSetupWizardActivity(false), true)
        ), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 18));

        TextView footer = new TextView(context);
        footer.setText("Zero-server Telegram DM mode · Each feature uses a dedicated #fs_* tag and auto-cleans chat history.");
        footer.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        footer.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2));
        footer.setGravity(Gravity.CENTER);
        root.addView(footer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        fragmentView = scrollView;
        return fragmentView;
    }

    private void scheduleRoleRedirect(FamilySafetyConfig cfg) {
        if (redirected) {
            return;
        }
        redirected = true;
        AndroidUtilities.runOnUIThread(() -> {
            if (getParentLayout() == null) {
                return;
            }
            if (cfg.isParentDevice()) {
                presentFragment(new ParentDashboardActivity(), true);
            } else if (cfg.isChildDevice()) {
                if (cfg.isChildSetupDone() && cfg.getPairedPeerUserId() != 0L) {
                    presentFragment(new ChildPanelActivity(), true);
                } else {
                    presentFragment(new ChildSetupWizardActivity(false), true);
                }
            }
        });
    }

    private static LinearLayout buildRoleCard(
            Context context,
            int iconRes,
            int accentColor,
            String title,
            String desc,
            Runnable onClick) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(AndroidUtilities.dp(18), AndroidUtilities.dp(18), AndroidUtilities.dp(18), AndroidUtilities.dp(18));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        bg.setCornerRadius(AndroidUtilities.dp(16));
        card.setBackground(bg);
        card.setOnClickListener(v -> onClick.run());

        FrameLayout iconWrap = new FrameLayout(context);
        GradientDrawable iconBg = new GradientDrawable();
        iconBg.setColor((accentColor & 0x00FFFFFF) | 0x1F000000);
        iconBg.setCornerRadius(AndroidUtilities.dp(14));
        iconWrap.setBackground(iconBg);
        ImageView iv = new ImageView(context);
        iv.setImageResource(iconRes);
        iv.setColorFilter(accentColor);
        iconWrap.addView(iv, LayoutHelper.createFrame(28, 28, Gravity.CENTER));
        card.addView(iconWrap, LayoutHelper.createLinear(54, 54, 0, 0, 16, 0));

        LinearLayout textCol = new LinearLayout(context);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView tvTitle = new TextView(context);
        tvTitle.setText(title);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        tvTitle.setTypeface(AndroidUtilities.bold());
        tvTitle.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        textCol.addView(tvTitle);

        TextView tvDesc = new TextView(context);
        tvDesc.setText(desc);
        tvDesc.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        tvDesc.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2));
        tvDesc.setLineSpacing(AndroidUtilities.dp(2), 1f);
        textCol.addView(tvDesc, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 4, 0, 0));

        card.addView(textCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        return card;
    }
}
