package org.telegram.custom.familysafety.model;

/**
 * SQLite-backed security audit record for every incoming request and user decision.
 */
public final class AuditLogEntry {
    public static final String DECISION_ALLOWED = "ALLOWED";
    public static final String DECISION_DENIED = "DENIED";
    public static final String DECISION_TIMED_OUT = "TIMED_OUT";
    public static final String DECISION_RATE_LIMITED = "RATE_LIMITED";
    public static final String DECISION_UNAUTHORIZED_SENDER = "UNAUTHORIZED_SENDER";
    public static final String DECISION_PAUSED = "PAUSED";
    public static final String DECISION_STOPPED_BY_USER = "STOPPED_BY_USER";

    public final long id;
    public final String requestId;
    public final long senderUserId;
    public final String senderDeviceId;
    public final String action;
    public final long requestedAtMs;
    public final String decision;
    public final long sessionDurationMs;
    public final String details;

    public AuditLogEntry(
            long id,
            String requestId,
            long senderUserId,
            String senderDeviceId,
            String action,
            long requestedAtMs,
            String decision,
            long sessionDurationMs,
            String details) {
        this.id = id;
        this.requestId = requestId;
        this.senderUserId = senderUserId;
        this.senderDeviceId = senderDeviceId;
        this.action = action;
        this.requestedAtMs = requestedAtMs;
        this.decision = decision;
        this.sessionDurationMs = sessionDurationMs;
        this.details = details;
    }
}
