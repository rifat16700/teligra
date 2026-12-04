package org.telegram.custom.familysafety;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.text.TextUtils;

import org.telegram.messenger.ApplicationLoader;

import java.security.SecureRandom;

/**
 * Persistent configuration for Consent-Gated Family Safety & Remote Support (Direct Message Mode).
 * Enforces strict single-peer allowlisting and anti-spam rate limits without any auto-allow bypass.
 */
public final class FamilySafetyConfig {
    private static final String PREFS_NAME = "custom_family_safety_prefs";

    public static final String ROLE_NONE = "none";
    public static final String ROLE_PARENT = "parent";
    public static final String ROLE_CHILD = "child";

    public static final String AGE_TIER_UNDER_12 = "under_12_sandbox";
    public static final String AGE_TIER_TEEN_13_18 = "teen_13_18_guided";
    public static final String PLAN_TIER_LABEL = "Free · Limited";

    private static final String KEY_ROLE = "fs_role";
    private static final String KEY_AGE_TIER = "fs_age_tier";
    private static final String KEY_DEVICE_ID = "fs_device_id";
    private static final String KEY_DEVICE_NAME = "fs_device_name";
    private static final String KEY_PAIRED_USER_ID = "fs_paired_user_id";
    private static final String KEY_PAIRED_PHONE = "fs_paired_phone";
    private static final String KEY_PAIRED_NAME = "fs_paired_name";
    private static final String KEY_PAUSED = "fs_paused";
    private static final String KEY_COOLDOWN_SECONDS = "fs_cooldown_sec";
    private static final String KEY_MAX_REQ_PER_MIN = "fs_max_req_per_min";
    private static final String KEY_CHILD_SETUP_DONE = "fs_child_setup_done";
    private static final String KEY_CHILD_BATTERY = "fs_child_battery";
    private static final String KEY_CHILD_GUARD_ON = "fs_child_guard_on";
    private static final String KEY_CHILD_VPN_ON = "fs_child_vpn_on";
    private static final String KEY_CHILD_LOC_ON = "fs_child_loc_on";
    private static final String KEY_CHILD_LAST_SEEN_MS = "fs_child_last_seen_ms";

    public static final int DEFAULT_COOLDOWN_SECONDS = 15;
    public static final int DEFAULT_MAX_REQ_PER_MIN = 4;

    private static FamilySafetyConfig instance;
    private final SharedPreferences prefs;

    private FamilySafetyConfig(Context context) {
        Context appCtx = context != null ? context.getApplicationContext() : ApplicationLoader.applicationContext;
        this.prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        ensureDeviceIdentity();
    }

    public static synchronized FamilySafetyConfig getInstance() {
        if (instance == null) {
            instance = new FamilySafetyConfig(ApplicationLoader.applicationContext);
        }
        return instance;
    }

    private void ensureDeviceIdentity() {
        if (TextUtils.isEmpty(prefs.getString(KEY_DEVICE_ID, ""))) {
            int num = 10000000 + new SecureRandom().nextInt(90000000);
            prefs.edit().putString(KEY_DEVICE_ID, "dev_" + num).apply();
        }
        if (TextUtils.isEmpty(prefs.getString(KEY_DEVICE_NAME, ""))) {
            String model = Build.MODEL != null ? Build.MODEL.trim() : "Android";
            prefs.edit().putString(KEY_DEVICE_NAME, model).apply();
        }
    }

    public String getRole() {
        String r = prefs.getString(KEY_ROLE, ROLE_NONE);
        if (ROLE_PARENT.equals(r) || ROLE_CHILD.equals(r)) {
            return r;
        }
        return ROLE_NONE;
    }

    public void setRole(String role) {
        String clean = ROLE_PARENT.equals(role) ? ROLE_PARENT
                : (ROLE_CHILD.equals(role) ? ROLE_CHILD : ROLE_NONE);
        prefs.edit().putString(KEY_ROLE, clean).apply();
    }

    public boolean isChildDevice() {
        return ROLE_CHILD.equals(getRole());
    }

    public boolean isParentDevice() {
        return ROLE_PARENT.equals(getRole());
    }

    public String getAgeTier() {
        String tier = prefs.getString(KEY_AGE_TIER, AGE_TIER_UNDER_12);
        return AGE_TIER_TEEN_13_18.equals(tier) ? AGE_TIER_TEEN_13_18 : AGE_TIER_UNDER_12;
    }

    public void setAgeTier(String tier) {
        String clean = AGE_TIER_TEEN_13_18.equals(tier) ? AGE_TIER_TEEN_13_18 : AGE_TIER_UNDER_12;
        prefs.edit().putString(KEY_AGE_TIER, clean).apply();
    }

    public boolean isUnder12Sandbox() {
        return AGE_TIER_UNDER_12.equals(getAgeTier());
    }

    public boolean isEnabled() {
        return !ROLE_NONE.equals(getRole()) && getPairedPeerUserId() != 0L;
    }

    public String getDeviceId() {
        ensureDeviceIdentity();
        return prefs.getString(KEY_DEVICE_ID, "dev_00000000");
    }

    public String getDeviceName() {
        ensureDeviceIdentity();
        return prefs.getString(KEY_DEVICE_NAME, "Android");
    }

    public long getPairedPeerUserId() {
        return prefs.getLong(KEY_PAIRED_USER_ID, 0L);
    }

    public String getPairedPeerPhone() {
        return prefs.getString(KEY_PAIRED_PHONE, "");
    }

    public String getPairedPeerName() {
        return prefs.getString(KEY_PAIRED_NAME, "");
    }

    public void setPairedPeer(long userId, String phone, String displayName) {
        prefs.edit()
                .putLong(KEY_PAIRED_USER_ID, userId)
                .putString(KEY_PAIRED_PHONE, phone != null ? phone.trim() : "")
                .putString(KEY_PAIRED_NAME, displayName != null ? displayName.trim() : "")
                .apply();
    }

    public void unpair() {
        prefs.edit()
                .remove(KEY_PAIRED_USER_ID)
                .remove(KEY_PAIRED_PHONE)
                .remove(KEY_PAIRED_NAME)
                .remove(KEY_CHILD_SETUP_DONE)
                .remove(KEY_CHILD_BATTERY)
                .remove(KEY_CHILD_GUARD_ON)
                .remove(KEY_CHILD_VPN_ON)
                .remove(KEY_CHILD_LOC_ON)
                .remove(KEY_CHILD_LAST_SEEN_MS)
                .putBoolean(KEY_PAUSED, false)
                .apply();
    }

    public boolean isChildSetupDone() {
        return prefs.getBoolean(KEY_CHILD_SETUP_DONE, false);
    }

    public void setChildSetupDone(boolean done) {
        prefs.edit().putBoolean(KEY_CHILD_SETUP_DONE, done).apply();
    }

    public void saveChildStatus(int batteryPercent, boolean guardOn, boolean vpnOn, boolean locOn, long updatedAtMs) {
        prefs.edit()
                .putInt(KEY_CHILD_BATTERY, batteryPercent)
                .putBoolean(KEY_CHILD_GUARD_ON, guardOn)
                .putBoolean(KEY_CHILD_VPN_ON, vpnOn)
                .putBoolean(KEY_CHILD_LOC_ON, locOn)
                .putLong(KEY_CHILD_LAST_SEEN_MS, updatedAtMs > 0L ? updatedAtMs : System.currentTimeMillis())
                .apply();
    }

    public int getChildBattery() {
        return prefs.getInt(KEY_CHILD_BATTERY, -1);
    }

    public boolean isChildGuardOn() {
        return prefs.getBoolean(KEY_CHILD_GUARD_ON, false);
    }

    public boolean isChildVpnOn() {
        return prefs.getBoolean(KEY_CHILD_VPN_ON, false);
    }

    public boolean isChildLocOn() {
        return prefs.getBoolean(KEY_CHILD_LOC_ON, false);
    }

    public long getChildLastSeenMs() {
        return prefs.getLong(KEY_CHILD_LAST_SEEN_MS, 0L);
    }

    public boolean isPaused() {
        return prefs.getBoolean(KEY_PAUSED, false);
    }

    public void setPaused(boolean paused) {
        prefs.edit().putBoolean(KEY_PAUSED, paused).apply();
    }

    public int getCooldownSeconds() {
        int val = prefs.getInt(KEY_COOLDOWN_SECONDS, DEFAULT_COOLDOWN_SECONDS);
        return Math.max(5, Math.min(300, val));
    }

    public void setCooldownSeconds(int seconds) {
        prefs.edit().putInt(KEY_COOLDOWN_SECONDS, Math.max(5, Math.min(300, seconds))).apply();
    }

    public int getMaxRequestsPerMinute() {
        int val = prefs.getInt(KEY_MAX_REQ_PER_MIN, DEFAULT_MAX_REQ_PER_MIN);
        return Math.max(1, Math.min(30, val));
    }

    public void setMaxRequestsPerMinute(int maxPerMin) {
        prefs.edit().putInt(KEY_MAX_REQ_PER_MIN, Math.max(1, Math.min(30, maxPerMin))).apply();
    }
}
