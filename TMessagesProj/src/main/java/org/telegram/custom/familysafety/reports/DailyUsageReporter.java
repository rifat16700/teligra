package org.telegram.custom.familysafety.reports;

import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.custom.familysafety.FamilySafetyConfig;
import org.telegram.custom.familysafety.blocker.UsageTimeTracker;
import org.telegram.custom.familysafety.model.SafetyProtocolMessage;
import org.telegram.custom.familysafety.transport.TelegramSafetyTransceiver;
import org.telegram.messenger.ApplicationLoader;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Collects daily app usage statistics via UsageStatsManager and transports summaries over Telegram DM.
 */
public final class DailyUsageReporter {
    private static final String PREFS_NAME = "custom_family_safety_reports_prefs";
    private static final String KEY_LAST_REPORT_JSON = "fs_last_usage_report";
    private static final int MAX_TOP_APPS = 12;

    private static final Set<String> EXCLUDED_PACKAGES = new HashSet<>(Arrays.asList(
            "com.android.systemui",
            "com.android.settings"
    ));

    public interface ReportUpdateListener {
        void onUsageReportUpdated(UsageReport report);
    }

    public static final class AppUsageItem {
        public final String packageName;
        public final String appLabel;
        public final int minutesUsed;

        public AppUsageItem(String packageName, String appLabel, int minutesUsed) {
            this.packageName = packageName != null ? packageName : "";
            this.appLabel = !TextUtils.isEmpty(appLabel) ? appLabel : this.packageName;
            this.minutesUsed = Math.max(0, minutesUsed);
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("packageName", packageName);
                obj.put("appLabel", appLabel);
                obj.put("minutesUsed", minutesUsed);
            } catch (Throwable ignored) {
            }
            return obj;
        }

        public static AppUsageItem fromJson(JSONObject obj) {
            if (obj == null) {
                return null;
            }
            return new AppUsageItem(
                    obj.optString("packageName", ""),
                    obj.optString("appLabel", ""),
                    obj.optInt("minutesUsed", 0)
            );
        }
    }

    public static final class UsageReport {
        public final long generatedAtMs;
        public final int totalMinutes;
        public final String deviceName;
        public final List<AppUsageItem> topApps;

        public UsageReport(long generatedAtMs, int totalMinutes, String deviceName, List<AppUsageItem> topApps) {
            this.generatedAtMs = generatedAtMs > 0L ? generatedAtMs : System.currentTimeMillis();
            this.totalMinutes = Math.max(0, totalMinutes);
            this.deviceName = deviceName != null ? deviceName : "";
            this.topApps = topApps != null ? Collections.unmodifiableList(new ArrayList<>(topApps)) : Collections.emptyList();
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("generatedAtMs", generatedAtMs);
                obj.put("totalMinutes", totalMinutes);
                obj.put("deviceName", deviceName);
                JSONArray arr = new JSONArray();
                for (AppUsageItem item : topApps) {
                    arr.put(item.toJson());
                }
                obj.put("topApps", arr);
            } catch (Throwable ignored) {
            }
            return obj;
        }

        public static UsageReport fromJson(JSONObject obj) {
            if (obj == null) {
                return null;
            }
            ArrayList<AppUsageItem> items = new ArrayList<>();
            JSONArray arr = obj.optJSONArray("topApps");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    AppUsageItem item = AppUsageItem.fromJson(arr.optJSONObject(i));
                    if (item != null) {
                        items.add(item);
                    }
                }
            }
            return new UsageReport(
                    obj.optLong("generatedAtMs", System.currentTimeMillis()),
                    obj.optInt("totalMinutes", 0),
                    obj.optString("deviceName", ""),
                    items
            );
        }
    }

    private static DailyUsageReporter instance;
    private final SharedPreferences prefs;
    private final CopyOnWriteArrayList<ReportUpdateListener> listeners = new CopyOnWriteArrayList<>();

    private DailyUsageReporter(Context context) {
        Context appCtx = context != null ? context.getApplicationContext() : ApplicationLoader.applicationContext;
        this.prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static synchronized DailyUsageReporter getInstance() {
        if (instance == null) {
            instance = new DailyUsageReporter(ApplicationLoader.applicationContext);
        }
        return instance;
    }

    public void addListener(ReportUpdateListener listener) {
        if (listener != null) {
            listeners.addIfAbsent(listener);
        }
    }

    public void removeListener(ReportUpdateListener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    public synchronized void saveLastReport(UsageReport report) {
        if (report == null) {
            return;
        }
        prefs.edit().putString(KEY_LAST_REPORT_JSON, report.toJson().toString()).apply();
        for (ReportUpdateListener listener : listeners) {
            try {
                listener.onUsageReportUpdated(report);
            } catch (Throwable ignored) {
            }
        }
    }

    public synchronized UsageReport getLastReport() {
        String raw = prefs.getString(KEY_LAST_REPORT_JSON, "");
        if (TextUtils.isEmpty(raw)) {
            return null;
        }
        try {
            return UsageReport.fromJson(new JSONObject(raw));
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static UsageReport collectTodayReport(Context ctx) {
        String devName = FamilySafetyConfig.getInstance().getDeviceName();
        long nowMs = System.currentTimeMillis();
        if (ctx == null || !UsageTimeTracker.hasUsageStatsPermission(ctx)) {
            return new UsageReport(nowMs, 0, devName, Collections.emptyList());
        }
        try {
            UsageStatsManager usm = (UsageStatsManager) ctx.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) {
                return new UsageReport(nowMs, 0, devName, Collections.emptyList());
            }
            Calendar cal = Calendar.getInstance();
            cal.set(Calendar.HOUR_OF_DAY, 0);
            cal.set(Calendar.MINUTE, 0);
            cal.set(Calendar.SECOND, 0);
            cal.set(Calendar.MILLISECOND, 0);
            long startMs = cal.getTimeInMillis();

            List<UsageStats> stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, startMs, nowMs);
            if (stats == null || stats.isEmpty()) {
                return new UsageReport(nowMs, 0, devName, Collections.emptyList());
            }

            Set<String> excluded = new HashSet<>(EXCLUDED_PACKAGES);
            excluded.add(ctx.getPackageName());
            String homePkg = resolveDefaultHomePackage(ctx);
            if (!TextUtils.isEmpty(homePkg)) {
                excluded.add(homePkg);
            }

            HashMap<String, Long> fgMsByPkg = new HashMap<>();
            for (UsageStats stat : stats) {
                if (stat == null || TextUtils.isEmpty(stat.getPackageName())) {
                    continue;
                }
                String pkg = stat.getPackageName();
                if (excluded.contains(pkg)) {
                    continue;
                }
                long ms = Math.max(0L, stat.getTotalTimeInForeground());
                if (ms > 0L) {
                    Long prev = fgMsByPkg.get(pkg);
                    fgMsByPkg.put(pkg, Math.max(prev != null ? prev : 0L, ms));
                }
            }

            PackageManager pm = ctx.getPackageManager();
            ArrayList<AppUsageItem> items = new ArrayList<>();
            int totalMinutes = 0;
            for (Map.Entry<String, Long> entry : fgMsByPkg.entrySet()) {
                int mins = (int) (entry.getValue() / 60_000L);
                if (mins <= 0) {
                    continue;
                }
                totalMinutes += mins;
                items.add(new AppUsageItem(entry.getKey(), resolveAppLabel(pm, entry.getKey()), mins));
            }
            Collections.sort(items, Comparator.comparingInt((AppUsageItem a) -> a.minutesUsed).reversed());
            if (items.size() > MAX_TOP_APPS) {
                items = new ArrayList<>(items.subList(0, MAX_TOP_APPS));
            }
            return new UsageReport(nowMs, totalMinutes, devName, items);
        } catch (Throwable ignored) {
            return new UsageReport(nowMs, 0, devName, Collections.emptyList());
        }
    }

    public static void sendUsageReportToParent(Context ctx, String requestId) {
        UsageReport report = collectTodayReport(ctx);
        getInstance().saveLastReport(report);

        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        long peerId = cfg.getPairedPeerUserId();
        if (peerId != 0L) {
            String rid = !TextUtils.isEmpty(requestId) ? requestId : SafetyProtocolMessage.newRequestId();
            JSONObject payload = report.toJson();
            try {
                payload.put("isReply", true);
            } catch (Throwable ignored) {
            }
            SafetyProtocolMessage msg = new SafetyProtocolMessage(
                    SafetyProtocolMessage.TAG_USAGE,
                    rid,
                    SafetyProtocolMessage.ACTION_USAGE_SUMMARY,
                    cfg.getDeviceId(),
                    "",
                    System.currentTimeMillis(),
                    payload
            );
            TelegramSafetyTransceiver.getInstance().sendProtocolMessage(peerId, msg, false, true, false);
        }
    }

    private static String resolveAppLabel(PackageManager pm, String pkg) {
        try {
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            CharSequence label = pm.getApplicationLabel(info);
            if (!TextUtils.isEmpty(label)) {
                return label.toString();
            }
        } catch (Throwable ignored) {
        }
        return pkg;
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
}
