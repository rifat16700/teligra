package org.telegram.custom.familysafety.model;

import android.text.TextUtils;

import org.json.JSONObject;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Direct-Message JSON wire envelope for Family Safety requests, ACKs, consent responses, and stops.
 */
public final class SafetyProtocolMessage {
    public static final String TAG_PREFIX = "#fs_";

    public static final String TAG_REQ = "#fs_req";
    public static final String TAG_ACK = "#fs_ack";
    public static final String TAG_RES = "#fs_res";
    public static final String TAG_STOP = "#fs_stop";

    public static final String TAG_PAIR = "#fs_pair";
    public static final String TAG_STATUS = "#fs_status";
    public static final String TAG_POLICY = "#fs_policy";
    public static final String TAG_APP = "#fs_app";
    public static final String TAG_DOWNTIME = "#fs_downtime";
    public static final String TAG_WEB = "#fs_web";
    public static final String TAG_LOC = "#fs_loc";
    public static final String TAG_USAGE = "#fs_usage";
    public static final String TAG_NOTIF = "#fs_notif";
    public static final String TAG_SOS = "#fs_sos";

    private static final Set<String> VALID_TAGS = new HashSet<>(Arrays.asList(
            TAG_REQ, TAG_ACK, TAG_RES, TAG_STOP,
            TAG_PAIR, TAG_STATUS, TAG_POLICY, TAG_APP, TAG_DOWNTIME,
            TAG_WEB, TAG_LOC, TAG_USAGE, TAG_NOTIF, TAG_SOS
    ));

    public static final String ACTION_PING = "ping";
    public static final String ACTION_PAIR_HANDSHAKE = "pair_handshake";
    public static final String ACTION_GET_STATUS = "get_status";
    public static final String ACTION_PHOTO_CHECKIN = "photo_checkin";
    public static final String ACTION_LIVE_CAMERA = "live_camera";
    public static final String ACTION_SCREEN_SHARE = "screen_share";
    public static final String ACTION_REMOTE_ASSIST = "remote_assist";
    public static final String ACTION_POLICY_SYNC = "policy_sync";
    public static final String ACTION_APP_BLOCK_TOGGLE = "app_block_toggle";
    public static final String ACTION_DOWNTIME_SYNC = "downtime_sync";
    public static final String ACTION_GET_LOCATION = "get_location";
    public static final String ACTION_LOCATION_UPDATE = "location_update";
    public static final String ACTION_GET_USAGE_SUMMARY = "get_usage_summary";
    public static final String ACTION_USAGE_SUMMARY = "usage_summary";
    public static final String ACTION_NOTIF_ALERT = "notif_alert";
    public static final String ACTION_SOS_ALERT = "sos_alert";

    public final String tag;
    public final String requestId;
    public final String action;
    public final String senderDeviceId;
    public final String targetDeviceId;
    public final long timestamp;
    public final JSONObject payload;

    public SafetyProtocolMessage(
            String tag,
            String requestId,
            String action,
            String senderDeviceId,
            String targetDeviceId,
            long timestamp,
            JSONObject payload) {
        this.tag = tag != null ? tag : TAG_REQ;
        this.requestId = !TextUtils.isEmpty(requestId) ? requestId : UUID.randomUUID().toString();
        this.action = action != null ? action : ACTION_PING;
        this.senderDeviceId = senderDeviceId != null ? senderDeviceId : "";
        this.targetDeviceId = targetDeviceId != null ? targetDeviceId : "";
        this.timestamp = timestamp > 0L ? timestamp : System.currentTimeMillis();
        this.payload = payload != null ? payload : new JSONObject();
    }

    public static String newRequestId() {
        return "fs_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    public String toWireText() {
        JSONObject root = new JSONObject();
        try {
            root.put("isFamilySafety", true);
            root.put("requestId", requestId);
            root.put("action", action);
            root.put("senderDeviceId", senderDeviceId);
            root.put("targetDeviceId", targetDeviceId);
            root.put("timestamp", timestamp);
            root.put("payload", payload);
        } catch (Throwable ignored) {
        }
        return tag + "\n" + root.toString();
    }

    public static boolean isValidTag(String tag) {
        return tag != null && VALID_TAGS.contains(tag);
    }

    public static String tagForAction(String action) {
        if (ACTION_PAIR_HANDSHAKE.equals(action)) return TAG_PAIR;
        if (ACTION_GET_STATUS.equals(action)) return TAG_STATUS;
        if (ACTION_POLICY_SYNC.equals(action)) return TAG_POLICY;
        if (ACTION_APP_BLOCK_TOGGLE.equals(action)) return TAG_APP;
        if (ACTION_DOWNTIME_SYNC.equals(action)) return TAG_DOWNTIME;
        if (ACTION_GET_LOCATION.equals(action) || ACTION_LOCATION_UPDATE.equals(action)) return TAG_LOC;
        if (ACTION_GET_USAGE_SUMMARY.equals(action) || ACTION_USAGE_SUMMARY.equals(action)) return TAG_USAGE;
        if (ACTION_NOTIF_ALERT.equals(action)) return TAG_NOTIF;
        if (ACTION_SOS_ALERT.equals(action)) return TAG_SOS;
        return TAG_REQ;
    }

    public static boolean isProtocolText(CharSequence raw) {
        if (raw == null) {
            return false;
        }
        String s = raw.toString().trim();
        int nl = s.indexOf('\n');
        String firstLine = (nl >= 0 ? s.substring(0, nl) : s).trim();
        return VALID_TAGS.contains(firstLine);
    }

    public static SafetyProtocolMessage parse(String rawText) {
        if (TextUtils.isEmpty(rawText)) {
            return null;
        }
        String trimmed = rawText.trim();
        int nl = trimmed.indexOf('\n');
        if (nl <= 0) {
            return null;
        }
        String tag = trimmed.substring(0, nl).trim();
        if (!VALID_TAGS.contains(tag)) {
            return null;
        }
        String jsonStr = trimmed.substring(nl + 1).trim();
        try {
            JSONObject obj = new JSONObject(jsonStr);
            if (!obj.optBoolean("isFamilySafety", false)) {
                return null;
            }
            return new SafetyProtocolMessage(
                    tag,
                    obj.optString("requestId", ""),
                    obj.optString("action", ""),
                    obj.optString("senderDeviceId", ""),
                    obj.optString("targetDeviceId", ""),
                    obj.optLong("timestamp", System.currentTimeMillis()),
                    obj.optJSONObject("payload")
            );
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static String describeAction(String action) {
        if (ACTION_GET_STATUS.equals(action)) return "Battery & Location Check";
        if (ACTION_PHOTO_CHECKIN.equals(action)) return "Photo Check-in";
        if (ACTION_LIVE_CAMERA.equals(action)) return "Live Camera View";
        if (ACTION_SCREEN_SHARE.equals(action)) return "Screen Share";
        if (ACTION_REMOTE_ASSIST.equals(action)) return "Remote Support";
        if (ACTION_PING.equals(action)) return "Consent Connection Test";
        if (ACTION_PAIR_HANDSHAKE.equals(action)) return "Device Pairing Handshake";
        if (ACTION_POLICY_SYNC.equals(action)) return "Child Safety Policy Update";
        if (ACTION_APP_BLOCK_TOGGLE.equals(action)) return "App Block / Unblock Update";
        if (ACTION_DOWNTIME_SYNC.equals(action)) return "Downtime Schedule Update";
        if (ACTION_GET_LOCATION.equals(action)) return "Location Check Request";
        if (ACTION_LOCATION_UPDATE.equals(action)) return "Location Check-in";
        if (ACTION_GET_USAGE_SUMMARY.equals(action)) return "App Usage Summary Request";
        if (ACTION_USAGE_SUMMARY.equals(action)) return "App Usage Summary";
        if (ACTION_NOTIF_ALERT.equals(action)) return "Safety Notification Alert";
        if (ACTION_SOS_ALERT.equals(action)) return "Child SOS Alert";
        return action != null ? action : "Family Safety Request";
    }
}
