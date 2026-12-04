package org.telegram.custom.familysafety.transport;

import android.text.TextUtils;

import org.json.JSONObject;
import org.telegram.custom.familysafety.FamilySafetyConfig;
import org.telegram.custom.familysafety.blocker.AppMonitorService;
import org.telegram.custom.familysafety.location.SafeZoneStore;
import org.telegram.custom.familysafety.location.SafetyLocationService;
import org.telegram.custom.familysafety.model.AuditLogEntry;
import org.telegram.custom.familysafety.model.SafetyProtocolMessage;
import org.telegram.custom.familysafety.notifications.SafetyAlertStore;
import org.telegram.custom.familysafety.policy.ChildPolicyProfile;
import org.telegram.custom.familysafety.policy.ChildPolicyStore;
import org.telegram.custom.familysafety.reports.DailyUsageReporter;
import org.telegram.custom.familysafety.security.ConsentNotificationHelper;
import org.telegram.custom.familysafety.security.ConsentSessionManager;
import org.telegram.custom.familysafety.security.FamilySafetyDatabase;
import org.telegram.custom.familysafety.webfilter.SafeDnsVpnService;
import org.telegram.custom.utils.CustomLogger;
import org.telegram.messenger.AccountInstance;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.ContactsController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Direct-Message-only tgnet transceiver for Family Safety protocol packets.
 * Handles phone number pairing, #fs_req -> #fs_ack handshakes, post-delivery "Delete for me" cleanup,
 * and Parent-side "Delete for everyone" cleanup when the Child device is offline.
 */
public final class TelegramSafetyTransceiver implements NotificationCenter.NotificationCenterDelegate {
    private static final String TAG = "FamilySafetyTransceiver";
    private static final long OFFLINE_REVOKE_TIMEOUT_MS = 50_000L;

    public interface ResolveCallback {
        void onResolved(boolean success, long userId, String displayName, String normalizedPhone, String error);
    }

    public interface ProtocolEventListener {
        void onAckReceived(String requestId);
        void onResponseReceived(SafetyProtocolMessage responseMsg);
        void onRequestTimedOutOffline(String requestId);
    }

    private static final class PendingOutgoingMeta {
        final boolean autoDeleteForMeAfterSend;
        final boolean revokeIfUnacked;
        final long peerUserId;
        final String requestId;

        PendingOutgoingMeta(boolean autoDeleteForMeAfterSend, boolean revokeIfUnacked, long peerUserId, String requestId) {
            this.autoDeleteForMeAfterSend = autoDeleteForMeAfterSend;
            this.revokeIfUnacked = revokeIfUnacked;
            this.peerUserId = peerUserId;
            this.requestId = requestId;
        }
    }

    private static TelegramSafetyTransceiver instance;

    private final ConcurrentHashMap<String, PendingOutgoingMeta> outgoingMetaByReqId = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Boolean> ackedRequestIds = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> seenIncomingRequestIds = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<ProtocolEventListener> eventListeners = new CopyOnWriteArrayList<>();

    private volatile int registeredAccount = -1;

    private TelegramSafetyTransceiver() {}

    public static synchronized TelegramSafetyTransceiver getInstance() {
        if (instance == null) {
            instance = new TelegramSafetyTransceiver();
        }
        return instance;
    }

    public void addEventListener(ProtocolEventListener listener) {
        if (listener != null) {
            eventListeners.addIfAbsent(listener);
        }
    }

    public void removeEventListener(ProtocolEventListener listener) {
        if (listener != null) {
            eventListeners.remove(listener);
        }
    }

    public synchronized void ensureListening() {
        final int account = UserConfig.selectedAccount;
        if (registeredAccount == account) {
            return;
        }
        AndroidUtilities.runOnUIThread(() -> {
            if (registeredAccount >= 0) {
                NotificationCenter prev = NotificationCenter.getInstance(registeredAccount);
                prev.removeObserver(this, NotificationCenter.didReceiveNewMessages);
                prev.removeObserver(this, NotificationCenter.messageReceivedByServer);
            }
            NotificationCenter nc = NotificationCenter.getInstance(account);
            nc.addObserver(this, NotificationCenter.didReceiveNewMessages);
            nc.addObserver(this, NotificationCenter.messageReceivedByServer);
            registeredAccount = account;
            CustomLogger.i(TAG, "Listening on NotificationCenter for account=" + account);
        });
    }

    public void resolvePhoneToPeer(final int account, final String rawPhone, final ResolveCallback callback) {
        final int targetAccount = account >= 0 ? account : UserConfig.selectedAccount;
        final String normalized = normalizePhone(rawPhone);
        if (normalized.length() < 7) {
            if (callback != null) {
                AndroidUtilities.runOnUIThread(() -> callback.onResolved(false, 0L, "", "", "Enter a valid Telegram phone number"));
            }
            return;
        }

        // Fast check in local contacts first
        try {
            ArrayList<TLRPC.TL_contact> contacts = ContactsController.getInstance(targetAccount).contacts;
            MessagesController mc = MessagesController.getInstance(targetAccount);
            String targetDigits = digitsOnly(normalized);
            if (contacts != null) {
                for (TLRPC.TL_contact c : contacts) {
                    TLRPC.User u = mc.getUser(c.user_id);
                    if (u != null && !TextUtils.isEmpty(u.phone) && digitsOnly(u.phone).equals(targetDigits)) {
                        String name = ContactsController.formatName(u.first_name, u.last_name);
                        if (callback != null) {
                            AndroidUtilities.runOnUIThread(() -> callback.onResolved(true, u.id, name, "+" + digitsOnly(u.phone), ""));
                        }
                        return;
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        try {
            TLRPC.TL_contacts_resolvePhone req = new TLRPC.TL_contacts_resolvePhone();
            req.phone = digitsOnly(normalized);
            ConnectionsManager.getInstance(targetAccount).sendRequest(req, (response, error) -> {
                if (error != null || !(response instanceof TLRPC.TL_contacts_resolvedPeer)) {
                    String err = error != null ? error.text : "User not found";
                    if (callback != null) {
                        AndroidUtilities.runOnUIThread(() -> callback.onResolved(false, 0L, "", "", err));
                    }
                    return;
                }
                TLRPC.TL_contacts_resolvedPeer res = (TLRPC.TL_contacts_resolvedPeer) response;
                long uid = res.peer != null ? res.peer.user_id : 0L;
                TLRPC.User resolvedUser = null;
                if (res.users != null && !res.users.isEmpty()) {
                    for (TLRPC.User u : res.users) {
                        if (u != null && (uid == 0L || u.id == uid)) {
                            resolvedUser = u;
                            uid = u.id;
                            break;
                        }
                    }
                    MessagesController.getInstance(targetAccount).putUsers(res.users, false);
                }
                final long finalUid = uid;
                final String name = resolvedUser != null
                        ? ContactsController.formatName(resolvedUser.first_name, resolvedUser.last_name)
                        : ("User " + finalUid);
                final String finalPhone = (resolvedUser != null && !TextUtils.isEmpty(resolvedUser.phone))
                        ? ("+" + digitsOnly(resolvedUser.phone))
                        : normalized;

                if (callback != null) {
                    AndroidUtilities.runOnUIThread(() -> {
                        if (finalUid != 0L) {
                            callback.onResolved(true, finalUid, name, finalPhone, "");
                        } else {
                            callback.onResolved(false, 0L, "", "", "No Telegram user matched this phone number");
                        }
                    });
                }
            });
        } catch (Throwable t) {
            if (callback != null) {
                AndroidUtilities.runOnUIThread(() -> callback.onResolved(false, 0L, "", "", t.getMessage()));
            }
        }
    }

    public void sendProtocolMessage(
            final long peerUserId,
            final SafetyProtocolMessage msg,
            final boolean highPriorityNotify,
            final boolean autoDeleteForMeAfterSend,
            final boolean revokeIfUnacked) {
        if (peerUserId == 0L || msg == null) {
            return;
        }
        ensureListening();
        final int account = UserConfig.selectedAccount;
        if (UserConfig.getInstance(account).getClientUserId() == 0L) {
            return;
        }

        outgoingMetaByReqId.put(
                msg.tag + ":" + msg.requestId,
                new PendingOutgoingMeta(autoDeleteForMeAfterSend, revokeIfUnacked, peerUserId, msg.requestId)
        );

        AndroidUtilities.runOnUIThread(() -> {
            try {
                SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of(
                        msg.toWireText(),
                        peerUserId,
                        null, null, null,
                        false,
                        null, null, null,
                        highPriorityNotify,
                        0, 0,
                        null,
                        false
                );
                SendMessagesHelper.getInstance(account).sendMessage(params);
            } catch (Throwable t) {
                CustomLogger.e(TAG, "Failed sending protocol message", t);
            }
        });
    }

    public void pollPairedPeerForMissedRequests() {
        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        long peerUserId = cfg.getPairedPeerUserId();
        if (!cfg.isEnabled() || peerUserId == 0L) {
            return;
        }
        int account = UserConfig.selectedAccount;
        AccountInstance ai = AccountInstance.getInstance(account);
        if (ai == null || ai.getUserConfig().getClientUserId() == 0L) {
            return;
        }

        TLRPC.User peerUser = ai.getMessagesController().getUser(peerUserId);
        TLRPC.InputPeer inputPeer = ai.getMessagesController().getInputPeer(peerUserId);
        if (inputPeer == null || inputPeer instanceof TLRPC.TL_inputPeerEmpty) {
            if (peerUser != null) {
                TLRPC.TL_inputPeerUser uPeer = new TLRPC.TL_inputPeerUser();
                uPeer.user_id = peerUser.id;
                uPeer.access_hash = peerUser.access_hash;
                inputPeer = uPeer;
            } else {
                return;
            }
        }

        TLRPC.TL_messages_search req = new TLRPC.TL_messages_search();
        req.peer = inputPeer;
        req.q = SafetyProtocolMessage.TAG_PREFIX;
        req.filter = new TLRPC.TL_inputMessagesFilterEmpty();
        req.limit = 15;

        ai.getConnectionsManager().sendRequest(req, (response, error) -> {
            if (error != null || !(response instanceof TLRPC.messages_Messages)) {
                return;
            }
            TLRPC.messages_Messages msgs = (TLRPC.messages_Messages) response;
            long nowSec = System.currentTimeMillis() / 1000L;
            for (TLRPC.Message m : msgs.messages) {
                if (m == null || m.out || TextUtils.isEmpty(m.message)) {
                    continue;
                }
                if (m.date > 0 && (nowSec - m.date) > 90L) {
                    // Delete stale old request locally so it does not trigger late
                    deleteMessageIds(account, peerUserId, Collections.singletonList(m.id), false);
                    continue;
                }
                SafetyProtocolMessage parsed = SafetyProtocolMessage.parse(m.message);
                if (parsed != null) {
                    AndroidUtilities.runOnUIThread(() ->
                            handleIncomingProtocol(account, peerUserId, m.id, parsed));
                }
            }
        });
    }

    @Override
    @SuppressWarnings("unchecked")
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.didReceiveNewMessages) {
            if (args == null || args.length < 2) {
                return;
            }
            long dialogId = (Long) args[0];
            ArrayList<MessageObject> arr = (ArrayList<MessageObject>) args[1];
            if (arr == null || arr.isEmpty()) {
                return;
            }
            for (MessageObject obj : arr) {
                if (obj == null || obj.isOutOwner()) {
                    continue;
                }
                CharSequence raw = obj.messageText != null ? obj.messageText
                        : (obj.messageOwner != null ? obj.messageOwner.message : null);
                if (raw == null || !SafetyProtocolMessage.isProtocolText(raw)) {
                    continue;
                }
                SafetyProtocolMessage parsed = SafetyProtocolMessage.parse(raw.toString());
                if (parsed == null) {
                    continue;
                }
                long senderUserId = resolveSenderUserId(dialogId, obj);
                handleIncomingProtocol(account, senderUserId, obj.getId(), parsed);
            }
        } else if (id == NotificationCenter.messageReceivedByServer) {
            if (args == null || args.length < 4 || !(args[2] instanceof TLRPC.Message)) {
                return;
            }
            int serverMsgId = (Integer) args[1];
            TLRPC.Message sentMessage = (TLRPC.Message) args[2];
            long dialogId = (Long) args[3];
            if (serverMsgId <= 0 || TextUtils.isEmpty(sentMessage.message)) {
                return;
            }
            SafetyProtocolMessage parsed = SafetyProtocolMessage.parse(sentMessage.message);
            if (parsed == null) {
                return;
            }
            String key = parsed.tag + ":" + parsed.requestId;
            PendingOutgoingMeta meta = outgoingMetaByReqId.remove(key);
            if (meta == null) {
                return;
            }

            if (meta.autoDeleteForMeAfterSend) {
                AndroidUtilities.runOnUIThread(() ->
                        deleteMessageIds(account, meta.peerUserId, Collections.singletonList(serverMsgId), false), 350L);
            }

            if (meta.revokeIfUnacked) {
                AndroidUtilities.runOnUIThread(() -> {
                    Boolean acked = ackedRequestIds.remove(meta.requestId);
                    if (acked == null || !acked) {
                        // Child appears offline: delete for everyone so stale command doesn't linger
                        deleteMessageIds(account, meta.peerUserId, Collections.singletonList(serverMsgId), true);
                        for (ProtocolEventListener l : eventListeners) {
                            try {
                                l.onRequestTimedOutOffline(meta.requestId);
                            } catch (Throwable ignored) {
                            }
                        }
                    } else {
                        // Child already ACKed online -> clean Parent's local chat copy cleanly
                        deleteMessageIds(account, meta.peerUserId, Collections.singletonList(serverMsgId), false);
                    }
                }, OFFLINE_REVOKE_TIMEOUT_MS);
            }
        }
    }

    private void handleIncomingProtocol(int account, long senderUserId, int msgId, SafetyProtocolMessage parsed) {
        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        String senderName = resolveDisplayName(account, senderUserId);

        if (SafetyProtocolMessage.TAG_REQ.equals(parsed.tag)) {
            if (seenIncomingRequestIds.putIfAbsent(parsed.requestId, System.currentTimeMillis()) != null) {
                if (msgId > 0) {
                    deleteMessageIds(account, senderUserId, Collections.singletonList(msgId), false);
                }
                return;
            }
            if (cfg.isChildDevice() && senderUserId != 0L && senderUserId == cfg.getPairedPeerUserId()) {
                sendAck(senderUserId, parsed);
            }
            ConsentSessionManager.getInstance().onIncomingRequest(senderUserId, senderName, parsed);
            if (msgId > 0) {
                deleteMessageIds(account, senderUserId, Collections.singletonList(msgId), false);
            }
        } else if (SafetyProtocolMessage.TAG_ACK.equals(parsed.tag)) {
            ackedRequestIds.put(parsed.requestId, Boolean.TRUE);
            if (msgId > 0) {
                deleteMessageIds(account, senderUserId, Collections.singletonList(msgId), false);
            }
            for (ProtocolEventListener l : eventListeners) {
                try {
                    l.onAckReceived(parsed.requestId);
                } catch (Throwable ignored) {
                }
            }
        } else if (SafetyProtocolMessage.TAG_RES.equals(parsed.tag)) {
            if (msgId > 0) {
                deleteMessageIds(account, senderUserId, Collections.singletonList(msgId), false);
            }
            if (cfg.isParentDevice() && senderUserId != 0L && senderUserId == cfg.getPairedPeerUserId()) {
                handleParentTelemetryResponse(senderName, parsed);
            }
            for (ProtocolEventListener l : eventListeners) {
                try {
                    l.onResponseReceived(parsed);
                } catch (Throwable ignored) {
                }
            }
        } else if (SafetyProtocolMessage.TAG_STOP.equals(parsed.tag)) {
            if (cfg.isChildDevice() && senderUserId != 0L && senderUserId == cfg.getPairedPeerUserId()) {
                ConsentSessionManager.getInstance().stopActiveSession(false);
            }
            if (msgId > 0) {
                deleteMessageIds(account, senderUserId, Collections.singletonList(msgId), false);
            }
        } else {
            // Dedicated feature tags (#fs_pair, #fs_status, #fs_policy, #fs_app, #fs_downtime, #fs_web, #fs_loc, #fs_usage, #fs_notif, #fs_sos)
            String dedupKey = parsed.tag + ":" + parsed.requestId;
            if (seenIncomingRequestIds.putIfAbsent(dedupKey, System.currentTimeMillis()) != null) {
                if (msgId > 0) {
                    deleteMessageIds(account, senderUserId, Collections.singletonList(msgId), false);
                }
                return;
            }
            if (msgId > 0) {
                deleteMessageIds(account, senderUserId, Collections.singletonList(msgId), false);
            }
            if (senderUserId == 0L || senderUserId != cfg.getPairedPeerUserId()) {
                return;
            }

            boolean isReply = parsed.payload != null && parsed.payload.optBoolean("isReply", false);
            if (cfg.isChildDevice() && !isReply) {
                sendAck(senderUserId, parsed);
                processChildFeatureTag(senderUserId, parsed);
            } else if (cfg.isParentDevice()) {
                handleParentTelemetryResponse(senderName, parsed);
                for (ProtocolEventListener l : eventListeners) {
                    try {
                        l.onResponseReceived(parsed);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    private void processChildFeatureTag(long parentUserId, SafetyProtocolMessage parsed) {
        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        FamilySafetyDatabase db = FamilySafetyDatabase.getInstance();
        if (cfg.isPaused()) {
            db.insertAuditLog(
                    parsed.requestId, parentUserId, parsed.senderDeviceId, parsed.action,
                    System.currentTimeMillis(), AuditLogEntry.DECISION_PAUSED, 0L,
                    "Paused: " + parsed.tag
            );
            sendFeatureStatusReply(parentUserId, parsed, "paused");
            return;
        }

        db.insertAuditLog(
                parsed.requestId, parentUserId, parsed.senderDeviceId, parsed.action,
                System.currentTimeMillis(), AuditLogEntry.DECISION_ALLOWED, 0L,
                "Processed tag " + parsed.tag
        );

        String tag = parsed.tag;
        JSONObject payload = parsed.payload != null ? parsed.payload : new JSONObject();

        if (SafetyProtocolMessage.TAG_PAIR.equals(tag) || SafetyProtocolMessage.TAG_STATUS.equals(tag)) {
            sendChildStatusSnapshot(parentUserId, parsed.requestId);
        } else if (SafetyProtocolMessage.TAG_POLICY.equals(tag)) {
            JSONObject policyObj = payload.optJSONObject("policy");
            if (policyObj != null) {
                ChildPolicyStore.getInstance().savePolicy(ChildPolicyProfile.fromJson(policyObj));
            }
            sendFeatureStatusReply(parentUserId, parsed, "applied");
        } else if (SafetyProtocolMessage.TAG_APP.equals(tag)) {
            String pkg = payload.optString("packageName", "");
            boolean blocked = payload.optBoolean("blocked", false);
            if (!TextUtils.isEmpty(pkg)) {
                ChildPolicyStore.getInstance().applyAppBlockToggle(pkg, blocked);
            }
            sendFeatureStatusReply(parentUserId, parsed, "applied");
        } else if (SafetyProtocolMessage.TAG_DOWNTIME.equals(tag)) {
            ChildPolicyStore.getInstance().applyDowntime(
                    payload.optBoolean("enabled", false),
                    payload.optString("start", ""),
                    payload.optString("end", "")
            );
            sendFeatureStatusReply(parentUserId, parsed, "applied");
        } else if (SafetyProtocolMessage.TAG_WEB.equals(tag)) {
            JSONObject policyObj = payload.optJSONObject("policy");
            if (policyObj != null) {
                ChildPolicyStore.getInstance().savePolicy(ChildPolicyProfile.fromJson(policyObj));
            } else if (payload.has("domain")) {
                ChildPolicyStore.getInstance().applyBlockedDomainToggle(
                        payload.optString("domain", ""),
                        payload.optBoolean("blocked", true)
                );
            } else {
                ChildPolicyStore.getInstance().applyWebFilter(
                        payload.optBoolean("webFilterEnabled", true),
                        payload.optBoolean("strictWebFilter", false)
                );
            }
            sendFeatureStatusReply(parentUserId, parsed, "applied");
        } else if (SafetyProtocolMessage.TAG_LOC.equals(tag)) {
            SafetyLocationService.sendImmediateLocation(
                    ApplicationLoader.applicationContext, parsed.requestId, "on_demand");
        } else if (SafetyProtocolMessage.TAG_USAGE.equals(tag)) {
            DailyUsageReporter.sendUsageReportToParent(
                    ApplicationLoader.applicationContext, parsed.requestId);
        }
    }

    private void sendChildStatusSnapshot(long parentUserId, String requestId) {
        JSONObject payload = new JSONObject();
        try {
            payload.put("isReply", true);
            payload.put("status", "online");
            payload.put("batteryPercent", SafetyLocationService.getBatteryPercent(ApplicationLoader.applicationContext));
            payload.put("guardOn", AppMonitorService.isRunning());
            payload.put("vpnOn", SafeDnsVpnService.isRunning());
            payload.put("locOn", SafetyLocationService.isRunning());
            payload.put("ageTier", FamilySafetyConfig.getInstance().getAgeTier());
            payload.put("deviceName", FamilySafetyConfig.getInstance().getDeviceName());
        } catch (Throwable ignored) {
        }
        SafetyProtocolMessage reply = new SafetyProtocolMessage(
                SafetyProtocolMessage.TAG_STATUS,
                !TextUtils.isEmpty(requestId) ? requestId : SafetyProtocolMessage.newRequestId(),
                SafetyProtocolMessage.ACTION_GET_STATUS,
                FamilySafetyConfig.getInstance().getDeviceId(),
                "",
                System.currentTimeMillis(),
                payload
        );
        sendProtocolMessage(parentUserId, reply, false, true, false);
    }

    private void sendFeatureStatusReply(long parentUserId, SafetyProtocolMessage req, String status) {
        JSONObject payload = new JSONObject();
        try {
            payload.put("isReply", true);
            payload.put("status", status);
            payload.put("deviceName", FamilySafetyConfig.getInstance().getDeviceName());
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
        sendProtocolMessage(parentUserId, reply, false, true, false);
    }

    private void handleParentTelemetryResponse(String senderName, SafetyProtocolMessage parsed) {
        if (parsed == null || parsed.payload == null) {
            return;
        }
        if (SafetyProtocolMessage.TAG_STATUS.equals(parsed.tag)
                || SafetyProtocolMessage.TAG_PAIR.equals(parsed.tag)
                || SafetyProtocolMessage.ACTION_GET_STATUS.equals(parsed.action)
                || SafetyProtocolMessage.ACTION_PAIR_HANDSHAKE.equals(parsed.action)) {
            int battery = parsed.payload.optInt("batteryPercent", -1);
            boolean guardOn = parsed.payload.optBoolean("guardOn", false);
            boolean vpnOn = parsed.payload.optBoolean("vpnOn", false);
            boolean locOn = parsed.payload.optBoolean("locOn", false);
            FamilySafetyConfig.getInstance().saveChildStatus(battery, guardOn, vpnOn, locOn, parsed.timestamp);
            return;
        }
        if (SafetyProtocolMessage.ACTION_USAGE_SUMMARY.equals(parsed.action)) {
            DailyUsageReporter.UsageReport report = DailyUsageReporter.UsageReport.fromJson(parsed.payload);
            if (report != null) {
                DailyUsageReporter.getInstance().saveLastReport(report);
            }
            return;
        }
        if (SafetyProtocolMessage.ACTION_NOTIF_ALERT.equals(parsed.action)) {
            SafetyAlertStore.NotifAlertItem item = SafetyAlertStore.NotifAlertItem.fromJson(parsed.payload);
            if (item != null) {
                SafetyAlertStore.getInstance().addAlert(item);
                if (!TextUtils.isEmpty(item.matchedKeyword) || ChildPolicyStore.getInstance().getPolicy().isUnder12Sandbox()) {
                    String title = !TextUtils.isEmpty(item.matchedKeyword)
                            ? ("Safety Alert (" + item.matchedKeyword + "): " + item.appName)
                            : ("Child Notification: " + item.appName);
                    String body = (!TextUtils.isEmpty(item.title) ? (item.title + ": ") : "") + item.snippet;
                    ConsentNotificationHelper.showSafetyAlert(ApplicationLoader.applicationContext, title, body);
                }
            }
            return;
        }
        if (!SafetyProtocolMessage.ACTION_LOCATION_UPDATE.equals(parsed.action)
                && !SafetyProtocolMessage.ACTION_SOS_ALERT.equals(parsed.action)) {
            return;
        }
        SafeZoneStore.LocationSnapshot snap = SafeZoneStore.LocationSnapshot.fromJson(parsed.payload);
        if (snap == null) {
            return;
        }
        SafeZoneStore.getInstance().saveLastLocation(snap);
        if (SafetyProtocolMessage.ACTION_SOS_ALERT.equals(parsed.action)) {
            String coords = String.format(java.util.Locale.US, "%.5f, %.5f", snap.latitude, snap.longitude);
            ConsentNotificationHelper.showSafetyAlert(
                    ApplicationLoader.applicationContext,
                    "SOS Alert from " + senderName,
                    "Emergency check-in sent! Location: " + coords + " (Battery: " + snap.batteryPercent + "%)"
            );
        } else if ("geofence_enter".equals(snap.source)) {
            ConsentNotificationHelper.showSafetyAlert(
                    ApplicationLoader.applicationContext,
                    "Safe Zone Entered: " + snap.zoneName,
                    senderName + " arrived at " + snap.zoneName
            );
        } else if ("geofence_exit".equals(snap.source)) {
            ConsentNotificationHelper.showSafetyAlert(
                    ApplicationLoader.applicationContext,
                    "Safe Zone Left: " + snap.zoneName,
                    senderName + " left " + snap.zoneName
            );
        }
    }

    private void sendAck(long parentUserId, SafetyProtocolMessage req) {
        JSONObject payload = new JSONObject();
        try {
            payload.put("status", "received");
            payload.put("deviceName", FamilySafetyConfig.getInstance().getDeviceName());
        } catch (Throwable ignored) {
        }
        SafetyProtocolMessage ack = new SafetyProtocolMessage(
                SafetyProtocolMessage.TAG_ACK,
                req.requestId,
                req.action,
                FamilySafetyConfig.getInstance().getDeviceId(),
                req.senderDeviceId,
                System.currentTimeMillis(),
                payload
        );
        sendProtocolMessage(parentUserId, ack, false, true, false);
    }

    private void deleteMessageIds(int account, long dialogId, java.util.List<Integer> msgIds, boolean forAll) {
        if (dialogId == 0L || msgIds == null || msgIds.isEmpty()) {
            return;
        }
        try {
            ArrayList<Integer> ids = new ArrayList<>(msgIds);
            MessagesController.getInstance(account).deleteMessages(ids, null, null, dialogId, 0, forAll, 0);
        } catch (Throwable t) {
            CustomLogger.w(TAG, "Delete protocol message skipped: " + t.getMessage());
        }
    }

    private static long resolveSenderUserId(long dialogId, MessageObject obj) {
        if (obj != null && obj.messageOwner != null && obj.messageOwner.from_id != null && obj.messageOwner.from_id.user_id != 0L) {
            return obj.messageOwner.from_id.user_id;
        }
        return dialogId;
    }

    private static String resolveDisplayName(int account, long userId) {
        try {
            TLRPC.User u = MessagesController.getInstance(account).getUser(userId);
            if (u != null) {
                return ContactsController.formatName(u.first_name, u.last_name);
            }
        } catch (Throwable ignored) {
        }
        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        if (userId == cfg.getPairedPeerUserId() && !TextUtils.isEmpty(cfg.getPairedPeerName())) {
            return cfg.getPairedPeerName();
        }
        return "User " + userId;
    }

    private static String normalizePhone(String raw) {
        if (raw == null) {
            return "";
        }
        String digits = digitsOnly(raw);
        if (digits.isEmpty()) {
            return "";
        }
        return "+" + digits;
    }

    private static String digitsOnly(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c >= '0' && c <= '9') {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
