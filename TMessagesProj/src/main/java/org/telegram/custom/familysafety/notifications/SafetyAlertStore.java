package org.telegram.custom.familysafety.notifications;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Persistent ring buffer (up to 40 entries) for received/generated notification safety alerts.
 */
public final class SafetyAlertStore {
    private static final String PREFS_NAME = "custom_family_safety_alerts_prefs";
    private static final String KEY_ALERTS_JSON = "fs_notif_alerts";
    private static final int MAX_ALERTS = 40;

    public interface AlertUpdateListener {
        void onAlertsUpdated();
    }

    public static final class NotifAlertItem {
        public final long timestampMs;
        public final String packageName;
        public final String appName;
        public final String title;
        public final String snippet;
        public final String matchedKeyword;

        public NotifAlertItem(
                long timestampMs,
                String packageName,
                String appName,
                String title,
                String snippet,
                String matchedKeyword) {
            this.timestampMs = timestampMs > 0L ? timestampMs : System.currentTimeMillis();
            this.packageName = packageName != null ? packageName : "";
            this.appName = !TextUtils.isEmpty(appName) ? appName : this.packageName;
            this.title = title != null ? title : "";
            this.snippet = snippet != null ? snippet : "";
            this.matchedKeyword = matchedKeyword != null ? matchedKeyword : "";
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("timestampMs", timestampMs);
                obj.put("packageName", packageName);
                obj.put("appName", appName);
                obj.put("title", title);
                obj.put("snippet", snippet);
                obj.put("matchedKeyword", matchedKeyword);
            } catch (Throwable ignored) {
            }
            return obj;
        }

        public static NotifAlertItem fromJson(JSONObject obj) {
            if (obj == null) {
                return null;
            }
            return new NotifAlertItem(
                    obj.optLong("timestampMs", System.currentTimeMillis()),
                    obj.optString("packageName", ""),
                    obj.optString("appName", ""),
                    obj.optString("title", ""),
                    obj.optString("snippet", ""),
                    obj.optString("matchedKeyword", "")
            );
        }
    }

    private static SafetyAlertStore instance;
    private final SharedPreferences prefs;
    private final CopyOnWriteArrayList<AlertUpdateListener> listeners = new CopyOnWriteArrayList<>();

    private SafetyAlertStore(Context context) {
        Context appCtx = context != null ? context.getApplicationContext() : ApplicationLoader.applicationContext;
        this.prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static synchronized SafetyAlertStore getInstance() {
        if (instance == null) {
            instance = new SafetyAlertStore(ApplicationLoader.applicationContext);
        }
        return instance;
    }

    public void addListener(AlertUpdateListener listener) {
        if (listener != null) {
            listeners.addIfAbsent(listener);
        }
    }

    public void removeListener(AlertUpdateListener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    public synchronized void addAlert(NotifAlertItem item) {
        if (item == null) {
            return;
        }
        JSONArray next = new JSONArray();
        next.put(item.toJson());
        List<NotifAlertItem> existing = getAlerts();
        for (int i = 0; i < existing.size() && next.length() < MAX_ALERTS; i++) {
            next.put(existing.get(i).toJson());
        }
        prefs.edit().putString(KEY_ALERTS_JSON, next.toString()).apply();
        notifyListeners();
    }

    public synchronized List<NotifAlertItem> getAlerts() {
        ArrayList<NotifAlertItem> out = new ArrayList<>();
        String raw = prefs.getString(KEY_ALERTS_JSON, "");
        if (TextUtils.isEmpty(raw)) {
            return out;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                NotifAlertItem item = NotifAlertItem.fromJson(arr.optJSONObject(i));
                if (item != null) {
                    out.add(item);
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    public synchronized void clearAlerts() {
        prefs.edit().remove(KEY_ALERTS_JSON).apply();
        notifyListeners();
    }

    private void notifyListeners() {
        for (AlertUpdateListener listener : listeners) {
            try {
                listener.onAlertsUpdated();
            } catch (Throwable ignored) {
            }
        }
    }
}
