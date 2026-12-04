package org.telegram.custom.familysafety.blocker;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.telegram.custom.familysafety.policy.ChildPolicyProfile;
import org.telegram.custom.familysafety.policy.ChildPolicyStore;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Under-12 Kids Sandbox Launcher showing only parent-approved launchable apps.
 */
public class KidsLauncherActivity extends Activity {

    private static final class AppItem {
        final String packageName;
        final String label;
        final Drawable icon;

        AppItem(String packageName, String label, Drawable icon) {
            this.packageName = packageName;
            this.label = label;
            this.icon = icon;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        buildUi();
    }

    @Override
    public void onBackPressed() {
        // Stay inside Kids Sandbox unless exited via Parent PIN.
    }

    private void buildUi() {
        ChildPolicyProfile policy = ChildPolicyStore.getInstance().getPolicy();
        int usedMin = UsageTimeTracker.getTodayScreenTimeMinutes(this);
        String remainingText;
        if (policy.dailyScreenTimeLimitMinutes > 0) {
            int left = Math.max(0, policy.dailyScreenTimeLimitMinutes - usedMin);
            remainingText = left + " min left today (" + usedMin + "/" + policy.dailyScreenTimeLimitMinutes + "m)";
        } else {
            remainingText = usedMin + " min used today";
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFF1F5F9);

        // Header bar
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackgroundColor(0xFF1D4ED8);
        int pad = PinPromptHelper.dp(this, 18);
        header.setPadding(pad, PinPromptHelper.dp(this, 24), pad, PinPromptHelper.dp(this, 16));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);

        TextView title = new TextView(this);
        title.setText("Kids Sandbox");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.WHITE);
        titleCol.addView(title);

        TextView badge = new TextView(this);
        badge.setText(ChildPolicyProfile.PLAN_BADGE + " · " + remainingText);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        badge.setTextColor(0xFFDBEAFE);
        titleCol.addView(badge);

        topRow.addView(titleCol, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button exitBtn = new Button(this);
        exitBtn.setText("Exit (Parent PIN)");
        exitBtn.setAllCaps(false);
        exitBtn.setTextColor(Color.WHITE);
        exitBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        GradientDrawable exitBg = new GradientDrawable();
        exitBg.setColor(0x33FFFFFF);
        exitBg.setCornerRadius(PinPromptHelper.dp(this, 10));
        exitBtn.setBackground(exitBg);
        exitBtn.setPadding(PinPromptHelper.dp(this, 12), 0, PinPromptHelper.dp(this, 12), 0);
        exitBtn.setOnClickListener(v -> PinPromptHelper.promptParentPin(
                this,
                "Exit Kids Sandbox",
                "Enter Parent PIN to leave Kids Sandbox.",
                this::finish
        ));
        topRow.addView(exitBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, PinPromptHelper.dp(this, 36)));

        header.addView(topRow);
        root.addView(header, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Approved app grid
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);

        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(3);
        int gridPad = PinPromptHelper.dp(this, 12);
        grid.setPadding(gridPad, gridPad, gridPad, gridPad);

        List<AppItem> apps = loadApprovedApps(policy);
        if (apps.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No approved apps available right now.");
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            empty.setTextColor(0xFF64748B);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(pad, PinPromptHelper.dp(this, 48), pad, pad);
            scroll.addView(empty);
        } else {
            for (AppItem item : apps) {
                LinearLayout tile = new LinearLayout(this);
                tile.setOrientation(LinearLayout.VERTICAL);
                tile.setGravity(Gravity.CENTER);
                tile.setPadding(PinPromptHelper.dp(this, 10), PinPromptHelper.dp(this, 14),
                        PinPromptHelper.dp(this, 10), PinPromptHelper.dp(this, 14));
                GradientDrawable tileBg = new GradientDrawable();
                tileBg.setColor(Color.WHITE);
                tileBg.setCornerRadius(PinPromptHelper.dp(this, 16));
                tile.setBackground(tileBg);

                ImageView iv = new ImageView(this);
                iv.setImageDrawable(item.icon);
                int iconSize = PinPromptHelper.dp(this, 48);
                LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(iconSize, iconSize);
                ivLp.bottomMargin = PinPromptHelper.dp(this, 8);
                tile.addView(iv, ivLp);

                TextView tv = new TextView(this);
                tv.setText(item.label);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                tv.setTextColor(0xFF0F172A);
                tv.setGravity(Gravity.CENTER);
                tv.setMaxLines(2);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                tile.addView(tv);

                tile.setOnClickListener(v -> launchApprovedApp(item.packageName));

                GridLayout.LayoutParams cellLp = new GridLayout.LayoutParams();
                cellLp.width = 0;
                cellLp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
                int margin = PinPromptHelper.dp(this, 6);
                cellLp.setMargins(margin, margin, margin, margin);
                grid.addView(tile, cellLp);
            }
            scroll.addView(grid);
        }

        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
    }

    private List<AppItem> loadApprovedApps(ChildPolicyProfile policy) {
        PackageManager pm = getPackageManager();
        Intent query = new Intent(Intent.ACTION_MAIN);
        query.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> resolved = pm.queryIntentActivities(query, 0);
        ArrayList<AppItem> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String selfPkg = getPackageName();
        boolean hasAllowList = !policy.allowedPackages.isEmpty();

        for (ResolveInfo ri : resolved) {
            if (ri.activityInfo == null || TextUtils.isEmpty(ri.activityInfo.packageName)) {
                continue;
            }
            String pkg = ri.activityInfo.packageName;
            if (selfPkg.equals(pkg) || seen.contains(pkg)) {
                continue;
            }
            if (policy.blockedPackages.contains(pkg)) {
                continue;
            }
            if (hasAllowList && !policy.allowedPackages.contains(pkg)) {
                continue;
            }
            seen.add(pkg);
            CharSequence labelSeq = ri.loadLabel(pm);
            String label = !TextUtils.isEmpty(labelSeq) ? labelSeq.toString() : pkg;
            result.add(new AppItem(pkg, label, ri.loadIcon(pm)));
        }
        Collections.sort(result, Comparator.comparing(a -> a.label.toLowerCase()));
        return result;
    }

    private void launchApprovedApp(String pkg) {
        try {
            Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(launch);
                return;
            }
        } catch (Throwable ignored) {
        }
        Toast.makeText(this, "Cannot open app", Toast.LENGTH_SHORT).show();
    }
}
