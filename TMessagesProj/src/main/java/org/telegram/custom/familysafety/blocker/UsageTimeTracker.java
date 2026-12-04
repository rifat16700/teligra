package org.telegram.custom.familysafety.blocker;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Process;
import android.provider.Settings;
import android.text.TextUtils;

import org.telegram.custom.familysafety.policy.ChildPolicyProfile;

import java.util.Arrays;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Tracks foreground app usage, daily screen time, downtime windows, and block decisions.
 */
public final class UsageTimeTracker {

    public enum BlockReason {
        NONE,
        BLOCKED_APP,
        SANDBOX_NOT_ALLOWED,
        DOWNTIME,
        DAILY_LIMIT_REACHED
    }

    private static final Set<String> SYSTEM_EXEMPT_PACKAGES = new HashSet<>(Arrays.asList(
            "com.android.systemui",
            "com.android.settings",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.android.dialer",
            "com.google.android.dialer",
            "com.android.server.telecom",
            "com.android.emergency"
    ));

    private UsageTimeTracker() {}

    public static boolean hasUsageStatsPermission(Context ctx) {
        if (ctx == null) {
            return false;
        }
        try {
            AppOpsManager appOps = (AppOpsManager) ctx.getSystemService(Context.APP_OPS_SERVICE);
            if (appOps == null) {
                return false;
            }
            int mode;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                mode = appOps.unsafeCheckOpNoThrow(
                        AppOpsManager.OPSTR_GET_USAGE_STATS,
                        Process.myUid(),
                        ctx.getPackageName()
                );
            } else {
                mode = appOps.checkOpNoThrow(
                        AppOpsManager.OPSTR_GET_USAGE_STATS,
                        Process.myUid(),
                        ctx.getPackageName()
                );
            }
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void openUsageStatsSettings(Context ctx) {
        if (ctx == null) {
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
        } catch (Throwable ignored) {
        }
    }

    public static String getForegroundPackage(Context ctx) {
        if (ctx == null || !hasUsageStatsPermission(ctx)) {
            return "";
        }
        try {
            UsageStatsManager usm = (UsageStatsManager) ctx.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) {
                return "";
            }
            long now = System.currentTimeMillis();
            UsageEvents events = usm.queryEvents(now - 10_000L, now);
            if (events == null) {
                return "";
            }
            UsageEvents.Event event = new UsageEvents.Event();
            String lastPkg = "";
            long lastTs = 0L;
            while (events.hasNextEvent()) {
                events.getNextEvent(event);
                int type = event.getEventType();
                boolean isFg = type == UsageEvents.Event.MOVE_TO_FOREGROUND
                        || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                        && type == UsageEvents.Event.ACTIVITY_RESUMED);
                if (isFg && event.getTimeStamp() >= lastTs && !TextUtils.isEmpty(event.getPackageName())) {
                    lastTs = event.getTimeStamp();
                    lastPkg = event.getPackageName();
                }
            }
            return lastPkg;
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static int getTodayScreenTimeMinutes(Context ctx) {
        if (ctx == null || !hasUsageStatsPermission(ctx)) {
            return 0;
        }
        try {
            UsageStatsManager usm = (UsageStatsManager) ctx.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) {
                return 0;
            }
            Calendar cal = Calendar.getInstance();
            cal.set(Calendar.HOUR_OF_DAY, 0);
            cal.set(Calendar.MINUTE, 0);
            cal.set(Calendar.SECOND, 0);
            cal.set(Calendar.MILLISECOND, 0);
            long startMs = cal.getTimeInMillis();
            long nowMs = System.currentTimeMillis();

            List<UsageStats> stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, startMs, nowMs);
            if (stats == null || stats.isEmpty()) {
                return 0;
            }
            Set<String> excluded = new HashSet<>(SYSTEM_EXEMPT_PACKAGES);
            excluded.add(ctx.getPackageName());
            String homePkg = resolveDefaultHomePackage(ctx);
            if (!TextUtils.isEmpty(homePkg)) {
                excluded.add(homePkg);
            }

            long totalMs = 0L;
            for (UsageStats stat : stats) {
                if (stat == null || TextUtils.isEmpty(stat.getPackageName())) {
                    continue;
                }
                if (excluded.contains(stat.getPackageName())) {
                    continue;
                }
                totalMs += Math.max(0L, stat.getTotalTimeInForeground());
            }
            return (int) (totalMs / 60_000L);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    public static boolean isInDowntimeWindow(ChildPolicyProfile policy) {
        if (policy == null || !policy.downtimeEnabled) {
            return false;
        }
        int startMin = parseHhMmToMinutes(policy.downtimeStart);
        int endMin = parseHhMmToMinutes(policy.downtimeEnd);
        if (startMin < 0 || endMin < 0 || startMin == endMin) {
            return false;
        }
        Calendar now = Calendar.getInstance();
        int nowMin = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
        if (startMin < endMin) {
            return nowMin >= startMin && nowMin < endMin;
        }
        return nowMin >= startMin || nowMin < endMin;
    }

    public static BlockReason shouldBlockPackage(Context ctx, String pkg, ChildPolicyProfile policy) {
        if (ctx == null || TextUtils.isEmpty(pkg) || policy == null) {
            return BlockReason.NONE;
        }
        if (pkg.equals(ctx.getPackageName()) || SYSTEM_EXEMPT_PACKAGES.contains(pkg)) {
            return BlockReason.NONE;
        }
        String homePkg = resolveDefaultHomePackage(ctx);
        if (!TextUtils.isEmpty(homePkg) && homePkg.equals(pkg)) {
            return BlockReason.NONE;
        }

        if (policy.blockedPackages.contains(pkg)) {
            return BlockReason.BLOCKED_APP;
        }
        if (policy.isUnder12Sandbox()
                && policy.sandboxLauncherEnabled
                && !policy.allowedPackages.isEmpty()
                && !policy.allowedPackages.contains(pkg)) {
            return BlockReason.SANDBOX_NOT_ALLOWED;
        }
        if (isInDowntimeWindow(policy)) {
            return BlockReason.DOWNTIME;
        }
        if (policy.dailyScreenTimeLimitMinutes > 0
                && getTodayScreenTimeMinutes(ctx) >= policy.dailyScreenTimeLimitMinutes) {
            return BlockReason.DAILY_LIMIT_REACHED;
        }
        return BlockReason.NONE;
    }

    private static String resolveDefaultHomePackage(Context ctx) {
        try {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            ResolveInfo ri = ctx.getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            if (ri != null && ri.activityInfo != null && !TextUtils.isEmpty(ri.activityInfo.packageName)) {
                return ri.activityInfo.packageName;
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static int parseHhMmToMinutes(String hhmm) {
        if (TextUtils.isEmpty(hhmm)) {
            return -1;
        }
        String[] parts = hhmm.trim().split(":");
        if (parts.length != 2) {
            return -1;
        }
        try {
            int h = Integer.parseInt(parts[0]);
            int m = Integer.parseInt(parts[1]);
            if (h < 0 || h > 23 || m < 0 || m > 59) {
                return -1;
            }
            return h * 60 + m;
        } catch (Throwable ignored) {
            return -1;
        }
    }
}
