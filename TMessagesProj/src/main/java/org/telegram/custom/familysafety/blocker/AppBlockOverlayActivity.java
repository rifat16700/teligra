package org.telegram.custom.familysafety.blocker;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.telegram.custom.familysafety.policy.ChildPolicyProfile;
import org.telegram.messenger.R;

/**
 * Full-screen kid-friendly shield shown when a blocked app, downtime, or daily limit is triggered.
 */
public class AppBlockOverlayActivity extends Activity {
    public static final String EXTRA_BLOCKED_PACKAGE = "blocked_package";
    public static final String EXTRA_BLOCK_REASON = "block_reason";

    private static final long BYPASS_DURATION_MS = 15L * 60_000L;

    private String blockedPackage = "";
    private UsageTimeTracker.BlockReason blockReason = UsageTimeTracker.BlockReason.BLOCKED_APP;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        readExtras(getIntent());
        buildUi();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        readExtras(intent);
        buildUi();
    }

    @Override
    public void onBackPressed() {
        goHome();
    }

    private void readExtras(Intent intent) {
        if (intent == null) {
            return;
        }
        String pkg = intent.getStringExtra(EXTRA_BLOCKED_PACKAGE);
        blockedPackage = pkg != null ? pkg : "";
        String reasonStr = intent.getStringExtra(EXTRA_BLOCK_REASON);
        try {
            blockReason = !TextUtils.isEmpty(reasonStr)
                    ? UsageTimeTracker.BlockReason.valueOf(reasonStr)
                    : UsageTimeTracker.BlockReason.BLOCKED_APP;
        } catch (Throwable ignored) {
            blockReason = UsageTimeTracker.BlockReason.BLOCKED_APP;
        }
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(0xFFF8FAFC);
        int pad = PinPromptHelper.dp(this, 28);
        root.setPadding(pad, pad, pad, pad);

        LinearLayout iconWrap = new LinearLayout(this);
        iconWrap.setGravity(Gravity.CENTER);
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setColor(0xFFE0F2FE);
        badgeBg.setCornerRadius(PinPromptHelper.dp(this, 44));
        iconWrap.setBackground(badgeBg);

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.msg_secret);
        icon.setColorFilter(0xFF0284C7);
        int iconSize = PinPromptHelper.dp(this, 40);
        iconWrap.addView(icon, new LinearLayout.LayoutParams(iconSize, iconSize));
        int wrapSize = PinPromptHelper.dp(this, 88);
        LinearLayout.LayoutParams wrapLp = new LinearLayout.LayoutParams(wrapSize, wrapSize);
        wrapLp.bottomMargin = PinPromptHelper.dp(this, 20);
        root.addView(iconWrap, wrapLp);

        TextView badge = new TextView(this);
        badge.setText(ChildPolicyProfile.PLAN_BADGE);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setTextColor(0xFF0369A1);
        badge.setPadding(PinPromptHelper.dp(this, 12), PinPromptHelper.dp(this, 4),
                PinPromptHelper.dp(this, 12), PinPromptHelper.dp(this, 4));
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(0xFFE0F2FE);
        pillBg.setCornerRadius(PinPromptHelper.dp(this, 12));
        badge.setBackground(pillBg);
        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pillLp.bottomMargin = PinPromptHelper.dp(this, 14);
        root.addView(badge, pillLp);

        TextView title = new TextView(this);
        title.setText(resolveTitle(blockReason));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFF0F172A);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        titleLp.bottomMargin = PinPromptHelper.dp(this, 10);
        root.addView(title, titleLp);

        TextView desc = new TextView(this);
        desc.setText(resolveMessage(blockReason, resolveAppLabel(blockedPackage)));
        desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        desc.setTextColor(0xFF475569);
        desc.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        descLp.bottomMargin = PinPromptHelper.dp(this, 28);
        root.addView(desc, descLp);

        Button homeBtn = new Button(this);
        homeBtn.setText("Back to Home");
        homeBtn.setAllCaps(false);
        homeBtn.setTextColor(Color.WHITE);
        homeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        GradientDrawable homeBg = new GradientDrawable();
        homeBg.setColor(0xFF2563EB);
        homeBg.setCornerRadius(PinPromptHelper.dp(this, 12));
        homeBtn.setBackground(homeBg);
        homeBtn.setOnClickListener(v -> goHome());
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, PinPromptHelper.dp(this, 48));
        btnLp.bottomMargin = PinPromptHelper.dp(this, 12);
        root.addView(homeBtn, btnLp);

        Button unlockBtn = new Button(this);
        unlockBtn.setText("Parent Unlock (15 min)");
        unlockBtn.setAllCaps(false);
        unlockBtn.setTextColor(0xFF1E293B);
        unlockBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        GradientDrawable unlockBg = new GradientDrawable();
        unlockBg.setColor(0xFFE2E8F0);
        unlockBg.setCornerRadius(PinPromptHelper.dp(this, 12));
        unlockBtn.setBackground(unlockBg);
        unlockBtn.setOnClickListener(v -> PinPromptHelper.promptParentPin(
                this,
                "Parent Unlock",
                "Allow " + resolveAppLabel(blockedPackage) + " for 15 minutes?",
                () -> {
                    AppMonitorService.grantTemporaryBypass(blockedPackage, BYPASS_DURATION_MS);
                    Toast.makeText(this, "Unlocked for 15 minutes", Toast.LENGTH_SHORT).show();
                    finish();
                }
        ));
        root.addView(unlockBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, PinPromptHelper.dp(this, 48)));

        setContentView(root);
    }

    private void goHome() {
        try {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(home);
        } catch (Throwable ignored) {
        }
        finish();
    }

    private String resolveAppLabel(String pkg) {
        if (TextUtils.isEmpty(pkg)) {
            return "This app";
        }
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            CharSequence label = pm.getApplicationLabel(info);
            if (!TextUtils.isEmpty(label)) {
                return label.toString();
            }
        } catch (Throwable ignored) {
        }
        return pkg;
    }

    private static String resolveTitle(UsageTimeTracker.BlockReason reason) {
        if (reason == UsageTimeTracker.BlockReason.DOWNTIME) {
            return "Downtime Active";
        }
        if (reason == UsageTimeTracker.BlockReason.DAILY_LIMIT_REACHED) {
            return "Daily Screen Time Reached";
        }
        if (reason == UsageTimeTracker.BlockReason.SANDBOX_NOT_ALLOWED) {
            return "Kids Sandbox Restriction";
        }
        return "App Paused by Parent";
    }

    private static String resolveMessage(UsageTimeTracker.BlockReason reason, String appLabel) {
        if (reason == UsageTimeTracker.BlockReason.DOWNTIME) {
            return "It's scheduled downtime right now. Ask a parent if you need extra time.";
        }
        if (reason == UsageTimeTracker.BlockReason.DAILY_LIMIT_REACHED) {
            return "Today's screen-time limit has been reached. Take a break or ask a parent to extend it.";
        }
        if (reason == UsageTimeTracker.BlockReason.SANDBOX_NOT_ALLOWED) {
            return appLabel + " is not in the approved Kids Sandbox list.";
        }
        return appLabel + " is currently paused under Family Safety rules.";
    }
}
