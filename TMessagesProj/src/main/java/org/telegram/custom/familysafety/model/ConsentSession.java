package org.telegram.custom.familysafety.model;

/**
 * Active, explicitly user-approved session token. Required by all capture/stream/remote modules.
 */
public final class ConsentSession {
    public final String sessionId;
    public final String requestId;
    public final String action;
    public final long senderUserId;
    public final String senderDeviceId;
    public final long grantedAtMs;
    public final long expiresAtMs;
    private volatile boolean revoked = false;

    public ConsentSession(
            String sessionId,
            String requestId,
            String action,
            long senderUserId,
            String senderDeviceId,
            long grantedAtMs,
            long expiresAtMs) {
        this.sessionId = sessionId;
        this.requestId = requestId;
        this.action = action;
        this.senderUserId = senderUserId;
        this.senderDeviceId = senderDeviceId;
        this.grantedAtMs = grantedAtMs;
        this.expiresAtMs = expiresAtMs;
    }

    public boolean isActive() {
        return !revoked && System.currentTimeMillis() < expiresAtMs;
    }

    public void revoke() {
        this.revoked = true;
    }
}
