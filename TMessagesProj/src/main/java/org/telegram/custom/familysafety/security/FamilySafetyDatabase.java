package org.telegram.custom.familysafety.security;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.telegram.custom.familysafety.model.AuditLogEntry;
import org.telegram.messenger.ApplicationLoader;

import java.util.ArrayList;
import java.util.List;

/**
 * Local SQLite database storing the Security Audit Log and cached location points.
 */
public final class FamilySafetyDatabase extends SQLiteOpenHelper {
    private static final String DB_NAME = "ranonex_family_safety.db";
    private static final int DB_VERSION = 1;

    private static final String TABLE_AUDIT = "safety_audit_log";
    private static final String TABLE_LOCATIONS = "safety_location_cache";

    private static FamilySafetyDatabase instance;

    private FamilySafetyDatabase(Context context) {
        super(context != null ? context.getApplicationContext() : ApplicationLoader.applicationContext,
                DB_NAME, null, DB_VERSION);
    }

    public static synchronized FamilySafetyDatabase getInstance() {
        if (instance == null) {
            instance = new FamilySafetyDatabase(ApplicationLoader.applicationContext);
        }
        return instance;
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_AUDIT + " ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "request_id TEXT,"
                + "sender_user_id INTEGER,"
                + "sender_device_id TEXT,"
                + "action TEXT,"
                + "requested_at_ms INTEGER,"
                + "decision TEXT,"
                + "session_duration_ms INTEGER,"
                + "details TEXT)");

        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_LOCATIONS + " ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "lat REAL,"
                + "lng REAL,"
                + "accuracy REAL,"
                + "activity TEXT,"
                + "timestamp_ms INTEGER,"
                + "synced INTEGER DEFAULT 0)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
    }

    public synchronized void insertAuditLog(
            String requestId,
            long senderUserId,
            String senderDeviceId,
            String action,
            long requestedAtMs,
            String decision,
            long sessionDurationMs,
            String details) {
        try {
            SQLiteDatabase db = getWritableDatabase();
            ContentValues cv = new ContentValues();
            cv.put("request_id", requestId != null ? requestId : "");
            cv.put("sender_user_id", senderUserId);
            cv.put("sender_device_id", senderDeviceId != null ? senderDeviceId : "");
            cv.put("action", action != null ? action : "");
            cv.put("requested_at_ms", requestedAtMs > 0L ? requestedAtMs : System.currentTimeMillis());
            cv.put("decision", decision != null ? decision : "");
            cv.put("session_duration_ms", Math.max(0L, sessionDurationMs));
            cv.put("details", details != null ? details : "");
            db.insert(TABLE_AUDIT, null, cv);
        } catch (Throwable ignored) {
        }
    }

    public synchronized void updateAuditDurationAndDecision(String requestId, String decision, long durationMs) {
        if (requestId == null || requestId.isEmpty()) {
            return;
        }
        try {
            SQLiteDatabase db = getWritableDatabase();
            ContentValues cv = new ContentValues();
            cv.put("decision", decision);
            cv.put("session_duration_ms", Math.max(0L, durationMs));
            db.update(TABLE_AUDIT, cv, "request_id = ?", new String[] { requestId });
        } catch (Throwable ignored) {
        }
    }

    public synchronized List<AuditLogEntry> getRecentAuditLogs(int limit) {
        List<AuditLogEntry> list = new ArrayList<>();
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            c = db.query(TABLE_AUDIT, null, null, null, null, null, "id DESC", String.valueOf(Math.max(1, limit)));
            if (c != null) {
                while (c.moveToNext()) {
                    list.add(new AuditLogEntry(
                            c.getLong(c.getColumnIndexOrThrow("id")),
                            c.getString(c.getColumnIndexOrThrow("request_id")),
                            c.getLong(c.getColumnIndexOrThrow("sender_user_id")),
                            c.getString(c.getColumnIndexOrThrow("sender_device_id")),
                            c.getString(c.getColumnIndexOrThrow("action")),
                            c.getLong(c.getColumnIndexOrThrow("requested_at_ms")),
                            c.getString(c.getColumnIndexOrThrow("decision")),
                            c.getLong(c.getColumnIndexOrThrow("session_duration_ms")),
                            c.getString(c.getColumnIndexOrThrow("details"))
                    ));
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return list;
    }

    public synchronized void clearAuditLogs() {
        try {
            getWritableDatabase().delete(TABLE_AUDIT, null, null);
        } catch (Throwable ignored) {
        }
    }
}
