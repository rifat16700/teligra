package org.telegram.custom.familysafety.security;

import android.content.Context;
import android.text.TextUtils;

import org.json.JSONObject;
import org.telegram.custom.familysafety.FamilySafetyConfig;
import org.telegram.custom.familysafety.location.SafetyLocationService;
import org.telegram.custom.familysafety.model.AuditLogEntry;
import org.telegram.custom.familysafety.model.ConsentSession;
import org.telegram.custom.familysafety.model.SafetyProtocolMessage;
import org.telegram.custom.familysafety.policy.ChildPolicyProfile;
import org.telegram.custom.familysafety.policy.ChildPolicyStore;
import org.telegram.custom.familysafety.reports.DailyUsageReporter;
import org.telegram.custom.familysafety.transport.TelegramSafetyTransceiver;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Single source of truth for per-request explicit user consent.
 * Every sensitive action strictly requires an explicit Allow tap before running.
 */
public final class ConsentSessionManager {
    public static final long REQUEST_TIMEOUT_MS = 45_000L;
    public static final long MAX_SESSION_DURATION_MS = 15L * 60_000L;

    public interface SessionListener {
        void onSessionAllowed(ConsentSession session, SafetyProtocolMessage originalRequest);
        void onSessionEnded(ConsentSession session, boolean stoppedByUser);
    }

    private static final class PendingRequest {
        final SafetyProtocolMessage msg;
        final long senderUserId;
        final String requesterName;
        final long arrivedAtMs;
        Runnable timeoutRunnable;

        PendingRequest(SafetyProtocolMessage msg, long senderUserId, String requesterName, long arrivedAtMs) {
            this.msg = msg;
            this.senderUserId = senderUserId;
            this.requesterName = requesterName;
            this.arrivedAtMs = arrivedAtMs;
        }
    }

    private static ConsentSessionManager instance;

    private final ConcurrentHashMap<String, PendingRequest> pendingRequests = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<SessionListener> listeners = new CopyOnWriteArrayList<>();
    private final RateLimiter rateLimiter = new RateLimiter();
    private volatile ConsentSession activeSession;
    private Runnable activeExpiryRunnable;

    private ConsentSessionManager() {}

    public static synchronized ConsentSessionManager getInstance() {
        if (instance == null) {
            instance = new ConsentSessionManager();
        }
        return instance;
    }

    public void addListener(SessionListener listener) {
        if (listener != null) {
            listeners.addIfAbsent(listener);
        }
    }

    public void removeListener(SessionListener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    public void onIncomingRequest(long senderUserId, String requesterName, SafetyProtocolMessage msg) {
        if (msg == null || TextUtils.isEmpty(msg.requestId)) {
            return;
        }
        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        FamilySafetyDatabase db = FamilySafetyDatabase.getInstance();
        Context appCtx = ApplicationLoader.applicationContext;
        String safeName = !TextUtils.isEmpty(requesterName) ? requesterName : ("User " + senderUserId);

        if (!cfg.isChildDevice()) {
            return;
        }

        // Strict allowlist check: ONLY the paired Parent Telegram user ID is allowed.
        long pairedId = cfg.getPairedPeerUserId();
        if (pairedId == 0L || senderUserId != pairedId) {
            db.insertAuditLog(
                    msg.requestId,
                    senderUserId,
                    msg.senderDeviceId,
                    msg.action,
                    System.currentTimeMillis(),
                    AuditLogEntry.DECISION_UNAUTHORIZED_SENDER,
                    0L,
                    "Blocked unpaired sender " + senderUserId
            );
            return;
        }

        if (cfg.isPaused()) {
            db.insertAuditLog(
                    msg.requestId,
                    senderUserId,
                    msg.senderDeviceId,
                    msg.action,
                    System.currentTimeMillis(),
                    AuditLogEntry.DECISION_PAUSED,
                    0L,
                    "Child device paused all incoming requests"
            );
            sendDecisionReply(senderUserId, msg, "paused", null, "Device is paused");
            return;
        }

        RateLimiter.Result rl = rateLimiter.checkAndRecord(senderUserId, msg.action);
        if (!rl.allowed) {
            db.insertAuditLog(
                    msg.requestId,
                    senderUserId,
                    msg.senderDeviceId,
                    msg.action,
                    System.currentTimeMillis(),
                    AuditLogEntry.DECISION_RATE_LIMITED,
                    0L,
                    rl.reason
            );
            sendDecisionReply(senderUserId, msg, "rate_limited", null, rl.reason);
            ConsentNotificationHelper.showSpamAlert(appCtx, safeName, msg.action, rl.reason);
            return;
        }

        // Deduplicate retries of the same pending requestId
        if (pendingRequests.containsKey(msg.requestId)) {
            return;
        }

        PendingRequest pending = new PendingRequest(msg, senderUserId, safeName, System.currentTimeMillis());
        pending.timeoutRunnable = () -> onRequestTimedOut(msg.requestId);
        pendingRequests.put(msg.requestId, pending);

        AndroidUtilities.runOnUIThread(pending.timeoutRunnable, REQUEST_TIMEOUT_MS);
        ConsentNotificationHelper.showConsentPrompt(appCtx, msg.requestId, safeName, msg.action);
    }

    public synchronized void onUserAllow(String requestId) {
        if (TextUtils.isEmpty(requestId)) {
            return;
        }
        PendingRequest pending = pendingRequests.remove(requestId);
        Context appCtx = ApplicationLoader.applicationContext;
        ConsentNotificationHelper.cancelConsentPrompt(appCtx, requestId);

        if (pending == null) {
            return;
        }
        if (pending.timeoutRunnable != null) {
            AndroidUtilities.cancelRunOnUIThread(pending.timeoutRunnable);
        }

        // Terminate any prior session cleanly before starting a new consented session
        if (activeSession != null && activeSession.isActive()) {
            stopActiveSession(false);
        }

        long now = System.currentTimeMillis();
        String sessionId = "ses_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        ConsentSession session = new ConsentSession(
                sessionId,
                pending.msg.requestId,
                pending.msg.action,
                pending.senderUserId,
                pending.msg.senderDeviceId,
                now,
                now + MAX_SESSION_DURATION_MS
        );
        this.activeSession = session;

        FamilySafetyDatabase.getInstance().insertAuditLog(
                pending.msg.requestId,
                pending.senderUserId,
                pending.msg.senderDeviceId,
                pending.msg.action,
                pending.arrivedAtMs,
                AuditLogEntry.DECISION_ALLOWED,
                0L,
                "Approved by user (" + pending.requesterName + ")"
        );

        ConsentNotificationHelper.showActiveSessionNotification(appCtx, session);

        if (activeExpiryRunnable != null) {
            AndroidUtilities.cancelRunOnUIThread(activeExpiryRunnable);
        }
        activeExpiryRunnable = () -> {
            if (activeSession != null && sessionId.equals(activeSession.sessionId)) {
                stopActiveSession(false);
            }
        };
        AndroidUtilities.runOnUIThread(activeExpiryRunnable, MAX_SESSION_DURATION_MS);

        sendDecisionReply(pending.senderUserId, pending.msg, "allowed", sessionId, "Explicitly allowed by child user");
        applyConsentedPolicyAction(pending.msg);
        for (SessionListener l : listeners) {
            try {
                l.onSessionAllowed(session, pending.msg);
            } catch (Throwable ignored) {
            }
        }
    }

    public synchronized void onUserDeny(String requestId) {
        if (TextUtils.isEmpty(requestId)) {
            return;
        }
        PendingRequest pending = pendingRequests.remove(requestId);
        Context appCtx = ApplicationLoader.applicationContext;
        ConsentNotificationHelper.cancelConsentPrompt(appCtx, requestId);

        if (pending == null) {
            return;
        }
        if (pending.timeoutRunnable != null) {
            AndroidUtilities.cancelRunOnUIThread(pending.timeoutRunnable);
        }

        FamilySafetyDatabase.getInstance().insertAuditLog(
                pending.msg.requestId,
                pending.senderUserId,
                pending.msg.senderDeviceId,
                pending.msg.action,
                pending.arrivedAtMs,
                AuditLogEntry.DECISION_DENIED,
                0L,
                "Denied by user"
        );
        sendDecisionReply(pending.senderUserId, pending.msg, "denied", null, "Denied by child user");
    }

    private synchronized void onRequestTimedOut(String requestId) {
        PendingRequest pending = pendingRequests.remove(requestId);
        ConsentNotificationHelper.cancelConsentPrompt(ApplicationLoader.applicationContext, requestId);
        if (pending == null) {
            return;
        }

        FamilySafetyDatabase.getInstance().insertAuditLog(
                pending.msg.requestId,
                pending.senderUserId,
                pending.msg.senderDeviceId,
                pending.msg.action,
                pending.arrivedAtMs,
                AuditLogEntry.DECISION_TIMED_OUT,
                0L,
                "No response within " + (REQUEST_TIMEOUT_MS / 1000L) + "s"
        );
        sendDecisionReply(pending.senderUserId, pending.msg, "timed_out", null, "Request timed out without approval");
    }

    public synchronized void stopActiveSession(boolean byUser) {
        if (activeExpiryRunnable != null) {
            AndroidUtilities.cancelRunOnUIThread(activeExpiryRunnable);
            activeExpiryRunnable = null;
        }
        ConsentNotificationHelper.cancelActiveSessionNotification(ApplicationLoader.applicationContext);

        ConsentSession session = this.activeSession;
        this.activeSession = null;
        if (session == null) {
            return;
        }
        session.revoke();
        long durationMs = Math.max(0L, System.currentTimeMillis() - session.grantedAtMs);
        String finalDecision = byUser ? AuditLogEntry.DECISION_STOPPED_BY_USER : AuditLogEntry.DECISION_ALLOWED;
        FamilySafetyDatabase.getInstance().updateAuditDurationAndDecision(session.requestId, finalDecision, durationMs);

        if (session.senderUserId != 0L) {
            JSONObject payload = new JSONObject();
            try {
                payload.put("status", byUser ? "stopped_by_user" : "session_ended");
                payload.put("sessionId", session.sessionId);
                payload.put("durationMs", durationMs);
            } catch (Throwable ignored) {
            }
            SafetyProtocolMessage reply = new SafetyProtocolMessage(
                    SafetyProtocolMessage.TAG_RES,
                    session.requestId,
                    session.action,
                    FamilySafetyConfig.getInstance().getDeviceId(),
                    session.senderDeviceId,
                    System.currentTimeMillis(),
                    payload
            );
            TelegramSafetyTransceiver.getInstance().sendProtocolMessage(session.senderUserId, reply, false, true, false);
        }

        for (SessionListener l : listeners) {
            try {
                l.onSessionEnded(session, byUser);
            } catch (Throwable ignored) {
            }
        }
    }

    public boolean hasAnyActiveSession() {
        ConsentSession s = this.activeSession;
        return s != null && s.isActive();
    }

    public boolean isSessionActiveFor(String sessionId, String action) {
        ConsentSession s = this.activeSession;
        if (s == null || !s.isActive()) {
            return false;
        }
        if (!TextUtils.isEmpty(sessionId) && !sessionId.equals(s.sessionId)) {
            return false;
        }
        return TextUtils.isEmpty(action) || action.equals(s.action);
    }

    private static void applyConsentedPolicyAction(SafetyProtocolMessage msg) {
        if (msg == null || msg.payload == null) {
            return;
        }
        if (SafetyProtocolMessage.ACTION_POLICY_SYNC.equals(msg.action)) {
            JSONObject policyObj = msg.payload.optJSONObject("policy");
            if (policyObj != null) {
                ChildPolicyStore.getInstance().savePolicy(ChildPolicyProfile.fromJson(policyObj));
            }
        } else if (SafetyProtocolMessage.ACTION_APP_BLOCK_TOGGLE.equals(msg.action)) {
            String pkg = msg.payload.optString("packageName", "");
            boolean blocked = msg.payload.optBoolean("blocked", false);
            if (!TextUtils.isEmpty(pkg)) {
                ChildPolicyStore.getInstance().applyAppBlockToggle(pkg, blocked);
            }
        } else if (SafetyProtocolMessage.ACTION_DOWNTIME_SYNC.equals(msg.action)) {
            boolean enabled = msg.payload.optBoolean("enabled", false);
            String start = msg.payload.optString("start", "");
            String end = msg.payload.optString("end", "");
            ChildPolicyStore.getInstance().applyDowntime(enabled, start, end);
        } else if (SafetyProtocolMessage.ACTION_GET_LOCATION.equals(msg.action)) {
            SafetyLocationService.sendImmediateLocation(
                    ApplicationLoader.applicationContext, msg.requestId, "on_demand");
        } else if (SafetyProtocolMessage.ACTION_GET_USAGE_SUMMARY.equals(msg.action)) {
            DailyUsageReporter.sendUsageReportToParent(
                    ApplicationLoader.applicationContext, msg.requestId);
        }
    }

    private void sendDecisionReply(
            long targetUserId,
            SafetyProtocolMessage req,
            String status,
            String sessionId,
            String note) {
        JSONObject payload = new JSONObject();
        try {
            payload.put("status", status);
            if (!TextUtils.isEmpty(sessionId)) {
                payload.put("sessionId", sessionId);
            }
            payload.put("deviceName", FamilySafetyConfig.getInstance().getDeviceName());
            payload.put("note", note != null ? note : "");
        } catch (Throwable ignored) {
        }
        SafetyProtocolMessage reply = new SafetyProtocolMessage(
                SafetyProtocolMessage.TAG_RES,
                req.requestId,
                req.action,
                FamilySafetyConfig.getInstance().getDeviceId(),
                req.senderDeviceId,
                System.currentTimeMillis(),
                payload
        );
        TelegramSafetyTransceiver.getInstance().sendProtocolMessage(targetUserId, reply, false, true, false);
    }
}
