package org.telegram.custom.push;

import android.content.Context;
import android.content.SharedPreferences;

import org.telegram.messenger.ApplicationLoader;

/**
 * Persistent preferences and telemetry for 24/7 Background Keep-Alive and Custom FCM routing.
 */
public final class KeepAliveConfig {

    private static final String PREFS_NAME = "custom_keep_alive_prefs";
    private static final String KEY_KEEP_ALIVE_ENABLED = "keep_alive_enabled";
    private static final String KEY_FCM_TOKEN = "fcm_token";
    private static final String KEY_LAST_HEARTBEAT_MS = "last_heartbeat_ms";
    private static final String KEY_RESTART_COUNT = "restart_count";
    private static final String KEY_LAST_CUSTOM_FCM_TYPE = "last_custom_fcm_type";
    private static final String KEY_LAST_CUSTOM_FCM_TIME_MS = "last_custom_fcm_time_ms";

    private static volatile KeepAliveConfig instance;
    private final SharedPreferences prefs;

    private KeepAliveConfig() {
        Context ctx = ApplicationLoader.applicationContext;
        if (ctx != null) {
            prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        } else {
            prefs = null;
        }
    }

    public static KeepAliveConfig getInstance() {
        if (instance == null) {
            synchronized (KeepAliveConfig.class) {
                if (instance == null) {
                    instance = new KeepAliveConfig();
                }
            }
        }
        return instance;
    }

    public boolean isKeepAliveEnabled() {
        return prefs != null && prefs.getBoolean(KEY_KEEP_ALIVE_ENABLED, false);
    }

    public void setKeepAliveEnabled(boolean enabled) {
        if (prefs != null) {
            prefs.edit().putBoolean(KEY_KEEP_ALIVE_ENABLED, enabled).apply();
        }
    }

    public String getFcmToken() {
        return prefs != null ? prefs.getString(KEY_FCM_TOKEN, "") : "";
    }

    public void setFcmToken(String token) {
        if (prefs != null) {
            prefs.edit().putString(KEY_FCM_TOKEN, token != null ? token : "").apply();
        }
    }

    public long getLastHeartbeatMs() {
        return prefs != null ? prefs.getLong(KEY_LAST_HEARTBEAT_MS, 0L) : 0L;
    }

    public void markHeartbeat() {
        if (prefs != null) {
            prefs.edit().putLong(KEY_LAST_HEARTBEAT_MS, System.currentTimeMillis()).apply();
        }
    }

    public int getRestartCount() {
        return prefs != null ? prefs.getInt(KEY_RESTART_COUNT, 0) : 0;
    }

    public void incrementRestartCount() {
        if (prefs != null) {
            prefs.edit().putInt(KEY_RESTART_COUNT, getRestartCount() + 1).apply();
        }
    }

    public String getLastCustomFcmType() {
        return prefs != null ? prefs.getString(KEY_LAST_CUSTOM_FCM_TYPE, "") : "";
    }

    public long getLastCustomFcmTimeMs() {
        return prefs != null ? prefs.getLong(KEY_LAST_CUSTOM_FCM_TIME_MS, 0L) : 0L;
    }

    public void recordCustomFcm(String type) {
        if (prefs != null) {
            prefs.edit()
                    .putString(KEY_LAST_CUSTOM_FCM_TYPE, type != null ? type : "unknown")
                    .putLong(KEY_LAST_CUSTOM_FCM_TIME_MS, System.currentTimeMillis())
                    .apply();
        }
    }
}
