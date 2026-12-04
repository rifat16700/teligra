package org.telegram.custom.familysafety.policy;

import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.custom.familysafety.webfilter.WebFilterEngine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Immutable policy profile for two-tier Child Safety (Under-12 Sandbox vs 13-18 Guided Teen).
 * Transparently marks the current feature tier as "Free · Limited".
 */
public final class ChildPolicyProfile {
    public static final String TIER_UNDER_12_SANDBOX = "under_12_sandbox";
    public static final String TIER_TEEN_13_18_GUIDED = "teen_13_18_guided";
    public static final String PLAN_BADGE = "Free · Limited";

    public final String ageTier;
    public final boolean sandboxLauncherEnabled;
    public final boolean webFilterEnabled;
    public final boolean strictWebFilter;
    public final int dailyScreenTimeLimitMinutes;
    public final boolean downtimeEnabled;
    public final String downtimeStart;
    public final String downtimeEnd;
    public final boolean locationSharingEnabled;
    public final boolean notificationAlertsEnabled;
    public final List<String> allowedPackages;
    public final List<String> blockedPackages;
    public final List<String> blockedDomains;
    public final List<String> alertKeywords;
    public final long updatedAtMs;

    public ChildPolicyProfile(
            String ageTier,
            boolean sandboxLauncherEnabled,
            boolean webFilterEnabled,
            boolean strictWebFilter,
            int dailyScreenTimeLimitMinutes,
            boolean downtimeEnabled,
            String downtimeStart,
            String downtimeEnd,
            boolean locationSharingEnabled,
            boolean notificationAlertsEnabled,
            List<String> allowedPackages,
            List<String> blockedPackages,
            List<String> blockedDomains,
            List<String> alertKeywords,
            long updatedAtMs) {
        this.ageTier = TIER_TEEN_13_18_GUIDED.equals(ageTier) ? TIER_TEEN_13_18_GUIDED : TIER_UNDER_12_SANDBOX;
        this.sandboxLauncherEnabled = sandboxLauncherEnabled;
        this.webFilterEnabled = webFilterEnabled;
        this.strictWebFilter = strictWebFilter;
        this.dailyScreenTimeLimitMinutes = Math.max(0, dailyScreenTimeLimitMinutes);
        this.downtimeEnabled = downtimeEnabled;
        this.downtimeStart = normalizeHhMm(downtimeStart, "21:00");
        this.downtimeEnd = normalizeHhMm(downtimeEnd, "07:00");
        this.locationSharingEnabled = locationSharingEnabled;
        this.notificationAlertsEnabled = notificationAlertsEnabled;
        this.allowedPackages = immutableCleanList(allowedPackages);
        this.blockedPackages = immutableCleanList(blockedPackages);
        this.blockedDomains = immutableCleanList(blockedDomains);
        this.alertKeywords = immutableCleanList(alertKeywords);
        this.updatedAtMs = updatedAtMs > 0L ? updatedAtMs : System.currentTimeMillis();
    }

    public static ChildPolicyProfile defaultForTier(String tier) {
        long now = System.currentTimeMillis();
        if (TIER_TEEN_13_18_GUIDED.equals(tier)) {
            return new ChildPolicyProfile(
                    TIER_TEEN_13_18_GUIDED,
                    false,
                    true,
                    false,
                    240,
                    false,
                    "22:30",
                    "06:30",
                    false,
                    false,
                    Collections.emptyList(),
                    Collections.emptyList(),
                    Collections.emptyList(),
                    Collections.emptyList(),
                    now
            );
        }
        return new ChildPolicyProfile(
                TIER_UNDER_12_SANDBOX,
                true,
                true,
                true,
                120,
                true,
                "21:00",
                "07:00",
                true,
                true,
                Collections.emptyList(),
                Collections.emptyList(),
                Collections.emptyList(),
                Collections.emptyList(),
                now
        );
    }

    public boolean isUnder12Sandbox() {
        return TIER_UNDER_12_SANDBOX.equals(ageTier);
    }

    public ChildPolicyProfile withBlockedPackageToggled(String packageName, boolean blocked) {
        if (TextUtils.isEmpty(packageName)) {
            return this;
        }
        String cleanPkg = packageName.trim();
        ArrayList<String> nextBlocked = new ArrayList<>(blockedPackages);
        if (blocked) {
            if (!nextBlocked.contains(cleanPkg)) {
                nextBlocked.add(cleanPkg);
            }
        } else {
            nextBlocked.remove(cleanPkg);
        }
        return new ChildPolicyProfile(
                ageTier,
                sandboxLauncherEnabled,
                webFilterEnabled,
                strictWebFilter,
                dailyScreenTimeLimitMinutes,
                downtimeEnabled,
                downtimeStart,
                downtimeEnd,
                locationSharingEnabled,
                notificationAlertsEnabled,
                allowedPackages,
                nextBlocked,
                blockedDomains,
                alertKeywords,
                System.currentTimeMillis()
        );
    }

    public ChildPolicyProfile withDowntime(boolean enabled, String start, String end) {
        return new ChildPolicyProfile(
                ageTier,
                sandboxLauncherEnabled,
                webFilterEnabled,
                strictWebFilter,
                dailyScreenTimeLimitMinutes,
                enabled,
                normalizeHhMm(start, downtimeStart),
                normalizeHhMm(end, downtimeEnd),
                locationSharingEnabled,
                notificationAlertsEnabled,
                allowedPackages,
                blockedPackages,
                blockedDomains,
                alertKeywords,
                System.currentTimeMillis()
        );
    }

    public ChildPolicyProfile withWebFilter(boolean enabled, boolean strict) {
        return new ChildPolicyProfile(
                ageTier,
                sandboxLauncherEnabled,
                enabled,
                strict,
                dailyScreenTimeLimitMinutes,
                downtimeEnabled,
                downtimeStart,
                downtimeEnd,
                locationSharingEnabled,
                notificationAlertsEnabled,
                allowedPackages,
                blockedPackages,
                blockedDomains,
                alertKeywords,
                System.currentTimeMillis()
        );
    }

    public ChildPolicyProfile withBlockedDomainToggled(String domain, boolean blocked) {
        String cleanDomain = WebFilterEngine.normalizeDomain(domain);
        if (TextUtils.isEmpty(cleanDomain)) {
            return this;
        }
        ArrayList<String> nextDomains = new ArrayList<>(blockedDomains);
        if (blocked) {
            if (!nextDomains.contains(cleanDomain)) {
                nextDomains.add(cleanDomain);
            }
        } else {
            nextDomains.remove(cleanDomain);
        }
        return new ChildPolicyProfile(
                ageTier,
                sandboxLauncherEnabled,
                webFilterEnabled,
                strictWebFilter,
                dailyScreenTimeLimitMinutes,
                downtimeEnabled,
                downtimeStart,
                downtimeEnd,
                locationSharingEnabled,
                notificationAlertsEnabled,
                allowedPackages,
                blockedPackages,
                nextDomains,
                alertKeywords,
                System.currentTimeMillis()
        );
    }

    public ChildPolicyProfile withNotificationAlerts(boolean enabled) {
        return new ChildPolicyProfile(
                ageTier,
                sandboxLauncherEnabled,
                webFilterEnabled,
                strictWebFilter,
                dailyScreenTimeLimitMinutes,
                downtimeEnabled,
                downtimeStart,
                downtimeEnd,
                locationSharingEnabled,
                enabled,
                allowedPackages,
                blockedPackages,
                blockedDomains,
                alertKeywords,
                System.currentTimeMillis()
        );
    }

    public JSONObject toJson() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("ageTier", ageTier);
            obj.put("sandboxLauncherEnabled", sandboxLauncherEnabled);
            obj.put("webFilterEnabled", webFilterEnabled);
            obj.put("strictWebFilter", strictWebFilter);
            obj.put("dailyScreenTimeLimitMinutes", dailyScreenTimeLimitMinutes);
            obj.put("downtimeEnabled", downtimeEnabled);
            obj.put("downtimeStart", downtimeStart);
            obj.put("downtimeEnd", downtimeEnd);
            obj.put("locationSharingEnabled", locationSharingEnabled);
            obj.put("notificationAlertsEnabled", notificationAlertsEnabled);
            obj.put("allowedPackages", toJsonArray(allowedPackages));
            obj.put("blockedPackages", toJsonArray(blockedPackages));
            obj.put("blockedDomains", toJsonArray(blockedDomains));
            obj.put("alertKeywords", toJsonArray(alertKeywords));
            obj.put("updatedAtMs", updatedAtMs);
        } catch (Throwable ignored) {
        }
        return obj;
    }

    public static ChildPolicyProfile fromJson(JSONObject obj) {
        if (obj == null) {
            return defaultForTier(TIER_UNDER_12_SANDBOX);
        }
        String tier = obj.optString("ageTier", TIER_UNDER_12_SANDBOX);
        ChildPolicyProfile fallback = defaultForTier(tier);
        return new ChildPolicyProfile(
                tier,
                obj.optBoolean("sandboxLauncherEnabled", fallback.sandboxLauncherEnabled),
                obj.optBoolean("webFilterEnabled", fallback.webFilterEnabled),
                obj.optBoolean("strictWebFilter", fallback.strictWebFilter),
                obj.optInt("dailyScreenTimeLimitMinutes", fallback.dailyScreenTimeLimitMinutes),
                obj.optBoolean("downtimeEnabled", fallback.downtimeEnabled),
                obj.optString("downtimeStart", fallback.downtimeStart),
                obj.optString("downtimeEnd", fallback.downtimeEnd),
                obj.optBoolean("locationSharingEnabled", fallback.locationSharingEnabled),
                obj.optBoolean("notificationAlertsEnabled", fallback.notificationAlertsEnabled),
                fromJsonArray(obj.optJSONArray("allowedPackages")),
                fromJsonArray(obj.optJSONArray("blockedPackages")),
                fromJsonArray(obj.optJSONArray("blockedDomains")),
                fromJsonArray(obj.optJSONArray("alertKeywords")),
                obj.optLong("updatedAtMs", System.currentTimeMillis())
        );
    }

    public String buildSummary() {
        String tierLabel = isUnder12Sandbox() ? "Under 12 Sandbox" : "13-18 Guided Teen";
        String limitLabel = dailyScreenTimeLimitMinutes > 0 ? (dailyScreenTimeLimitMinutes + "m/day") : "No daily limit";
        String webLabel = webFilterEnabled ? (strictWebFilter ? "Strict Web Filter" : "Web Filter ON") : "Web Filter OFF";
        return tierLabel + " · " + limitLabel + " · " + webLabel + " · " + blockedPackages.size() + " blocked apps";
    }

    private static String normalizeHhMm(String raw, String fallback) {
        if (raw == null) {
            return fallback;
        }
        String trimmed = raw.trim();
        if (trimmed.matches("^([01]\\d|2[0-3]):[0-5]\\d$")) {
            return trimmed;
        }
        return fallback;
    }

    private static List<String> immutableCleanList(List<String> source) {
        if (source == null || source.isEmpty()) {
            return Collections.emptyList();
        }
        ArrayList<String> out = new ArrayList<>(source.size());
        for (String item : source) {
            if (!TextUtils.isEmpty(item)) {
                String clean = item.trim();
                if (!clean.isEmpty() && !out.contains(clean)) {
                    out.add(clean);
                }
            }
        }
        return Collections.unmodifiableList(out);
    }

    private static JSONArray toJsonArray(List<String> list) {
        JSONArray arr = new JSONArray();
        if (list != null) {
            for (String item : list) {
                arr.put(item);
            }
        }
        return arr;
    }

    private static List<String> fromJsonArray(JSONArray arr) {
        if (arr == null || arr.length() == 0) {
            return Collections.emptyList();
        }
        ArrayList<String> out = new ArrayList<>(arr.length());
        for (int i = 0; i < arr.length(); i++) {
            String val = arr.optString(i, "");
            if (!TextUtils.isEmpty(val)) {
                out.add(val.trim());
            }
        }
        return out;
    }
}
