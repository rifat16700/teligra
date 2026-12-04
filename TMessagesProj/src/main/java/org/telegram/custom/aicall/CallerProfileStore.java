package org.telegram.custom.aicall;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;

import java.util.ArrayList;
import java.util.List;

/**
 * Per-caller persistent profile store:
 * 1. Caller Data (synthesized/manual instructions & learned facts like work schedule/preferences).
 * 2. History Data list (concise per-call facts extracted from every completed call with this person).
 * 3. Rolling Memory (short 2-3 line past-call context saved after each call).
 */
public final class CallerProfileStore {
    private static final String PREFS_NAME = "custom_ai_caller_profiles";
    private static final String KEY_CALLER_DATA_PREFIX = "caller_data_";
    private static final String KEY_AUTO_PROFILE_PREFIX = "auto_profile_";
    private static final String KEY_ROLLING_MEMORY_PREFIX = "rolling_mem_";
    private static final String KEY_HISTORY_LIST_PREFIX = "history_list_";
    private static final int MAX_ROLLING_MEMORY_CHARS = 320;
    private static final int MAX_HISTORY_ENTRIES = 30;

    public static final class HistoryNote {
        public final String serialId;
        public final long timestampMs;
        public final String note;

        public HistoryNote(String serialId, long timestampMs, String note) {
            this.serialId = serialId != null ? serialId : "";
            this.timestampMs = timestampMs;
            this.note = note != null ? note : "";
        }
    }

    private static CallerProfileStore instance;
    private final SharedPreferences prefs;

    private CallerProfileStore(Context context) {
        Context appContext = context != null ? context.getApplicationContext() : ApplicationLoader.applicationContext;
        this.prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static synchronized CallerProfileStore getInstance() {
        if (instance == null) {
            instance = new CallerProfileStore(ApplicationLoader.applicationContext);
        }
        return instance;
    }

    public String getCallerData(long userId) {
        if (userId == 0L) return "";
        return prefs.getString(KEY_CALLER_DATA_PREFIX + userId, "");
    }

    public void setCallerData(long userId, String data) {
        if (userId == 0L) return;
        prefs.edit().putString(KEY_CALLER_DATA_PREFIX + userId, data == null ? "" : data.trim()).apply();
    }

    public String getAutoProfile(long userId) {
        if (userId == 0L) return "";
        return prefs.getString(KEY_AUTO_PROFILE_PREFIX + userId, "");
    }

    public void setAutoProfile(long userId, String autoProfile) {
        if (userId == 0L) return;
        prefs.edit().putString(KEY_AUTO_PROFILE_PREFIX + userId, autoProfile == null ? "" : autoProfile.trim()).apply();
    }

    public String getRollingMemory(long userId) {
        if (userId == 0L) return "";
        return prefs.getString(KEY_ROLLING_MEMORY_PREFIX + userId, "");
    }

    public void setRollingMemory(long userId, String shortNote) {
        if (userId == 0L) return;
        String clean = shortNote == null ? "" : shortNote.trim();
        if (clean.length() > MAX_ROLLING_MEMORY_CHARS) {
            clean = clean.substring(0, MAX_ROLLING_MEMORY_CHARS - 3) + "...";
        }
        prefs.edit().putString(KEY_ROLLING_MEMORY_PREFIX + userId, clean).apply();
    }

    public void clearRollingMemory(long userId) {
        if (userId == 0L) return;
        prefs.edit().remove(KEY_ROLLING_MEMORY_PREFIX + userId).apply();
    }

    public synchronized void appendHistoryNote(long userId, String serialId, long timestampMs, String note) {
        if (userId == 0L || note == null || note.trim().isEmpty()) return;
        String cleanNote = note.trim();
        try {
            String raw = prefs.getString(KEY_HISTORY_LIST_PREFIX + userId, "[]");
            JSONArray oldArr = new JSONArray(raw);
            JSONArray newArr = new JSONArray();

            JSONObject entry = new JSONObject();
            entry.put("serialId", serialId != null ? serialId : "");
            entry.put("ts", timestampMs > 0L ? timestampMs : System.currentTimeMillis());
            entry.put("note", cleanNote);
            newArr.put(entry);

            for (int i = 0; i < oldArr.length() && newArr.length() < MAX_HISTORY_ENTRIES; i++) {
                JSONObject item = oldArr.optJSONObject(i);
                if (item == null) continue;
                // Avoid duplicate serialId entry on retry
                if (serialId != null && !serialId.isEmpty() && serialId.equals(item.optString("serialId"))) {
                    continue;
                }
                newArr.put(item);
            }
            prefs.edit().putString(KEY_HISTORY_LIST_PREFIX + userId, newArr.toString()).apply();
        } catch (Throwable ignored) {
        }
    }

    public synchronized List<HistoryNote> getHistoryNotes(long userId) {
        List<HistoryNote> list = new ArrayList<>();
        if (userId == 0L) return list;
        try {
            String raw = prefs.getString(KEY_HISTORY_LIST_PREFIX + userId, "[]");
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String note = o.optString("note", "").trim();
                if (!note.isEmpty()) {
                    list.add(new HistoryNote(
                            o.optString("serialId", ""),
                            o.optLong("ts", 0L),
                            note
                    ));
                }
            }
        } catch (Throwable ignored) {
        }
        return list;
    }

    public synchronized void clearHistoryNotes(long userId) {
        if (userId == 0L) return;
        prefs.edit().remove(KEY_HISTORY_LIST_PREFIX + userId).apply();
    }
}
