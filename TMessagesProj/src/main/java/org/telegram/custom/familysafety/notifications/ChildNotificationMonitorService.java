package org.telegram.custom.familysafety.notifications;

import android.app.Notification;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;

import org.telegram.custom.familysafety.FamilySafetyConfig;
import org.telegram.custom.familysafety.model.SafetyProtocolMessage;
import org.telegram.custom.familysafety.policy.ChildPolicyProfile;
import org.telegram.custom.familysafety.policy.ChildPolicyStore;
import org.telegram.custom.familysafety.transport.TelegramSafetyTransceiver;

import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Transparent NotificationListenerService for age-tiered child safety alerts.
 * - 13-18 Guided Teen: forwards ONLY when safety risk keywords match.
 * - Under-12 Sandbox: forwards keyword matches or rate-limited (60s/pkg) summaries.
 */
public class ChildNotificationMonitorService extends NotificationListenerService {
    private static final long SUMMARY_RATE_LIMIT_MS = 60_000L;
    private static final int MAX_SNIPPET_LEN = 140;

    private static final String[] BUILTIN_RISK_KEYWORDS = {
            "suicide",
            "self harm",
            "kill myself",
            "nude",
            "send pic",
            "meet alone",
            "drugs",
            "betting",
            "gambling"
    };

    private static final ConcurrentHashMap<String, Long> lastSummarySentByPkg = new ConcurrentHashMap<>();

    public static boolean hasNotificationListenerPermission(Context ctx) {
        if (ctx == null) {
            return false;
        }
        try {
            String enabled = Settings.Secure.getString(ctx.getContentResolver(), "enabled_notification_listeners");
            return !TextUtils.isEmpty(enabled) && enabled.contains(ctx.getPackageName());
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void openNotificationListenerSettings(Context ctx) {
        if (ctx == null) {
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || sbn.isOngoing()) {
            return;
        }
        String pkg = sbn.getPackageName();
        if (TextUtils.isEmpty(pkg) || getPackageName().equals(pkg) || "android".equals(pkg) || "com.android.systemui".equals(pkg)) {
            return;
        }

        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        long peerId = cfg.getPairedPeerUserId();
        if (!cfg.isChildDevice() || peerId == 0L) {
            return;
        }

        ChildPolicyProfile policy = ChildPolicyStore.getInstance().getPolicy();
        if (!policy.notificationAlertsEnabled) {
            return;
        }

        Notification notif = sbn.getNotification();
        if (notif == null || notif.extras == null) {
            return;
        }
        Bundle extras = notif.extras;
        String title = safeString(extras.getCharSequence(Notification.EXTRA_TITLE));
        String text = safeString(extras.getCharSequence(Notification.EXTRA_TEXT));
        if (TextUtils.isEmpty(title) && TextUtils.isEmpty(text)) {
            return;
        }

        String combinedLower = (title + " " + text).toLowerCase(Locale.US);
        String matchedKeyword = findMatchedKeyword(combinedLower, policy);

        if (TextUtils.isEmpty(matchedKeyword)) {
            // 13-18 Guided Teen: never forward non-keyword notifications for teen privacy.
            if (!policy.isUnder12Sandbox()) {
                return;
            }
            long now = System.currentTimeMillis();
            Long last = lastSummarySentByPkg.get(pkg);
            if (last != null && (now - last) < SUMMARY_RATE_LIMIT_MS) {
                return;
            }
            lastSummarySentByPkg.put(pkg, now);
        }

        String snippet = text.length() > MAX_SNIPPET_LEN ? (text.substring(0, MAX_SNIPPET_LEN) + "...") : text;
        String appName = resolveAppName(pkg);
        SafetyAlertStore.NotifAlertItem item = new SafetyAlertStore.NotifAlertItem(
                System.currentTimeMillis(),
                pkg,
                appName,
                title,
                snippet,
                matchedKeyword
        );
        SafetyAlertStore.getInstance().addAlert(item);

        org.json.JSONObject payload = item.toJson();
        try {
            payload.put("isReply", true);
        } catch (Throwable ignored) {
        }
        SafetyProtocolMessage msg = new SafetyProtocolMessage(
                SafetyProtocolMessage.TAG_NOTIF,
                SafetyProtocolMessage.newRequestId(),
                SafetyProtocolMessage.ACTION_NOTIF_ALERT,
                cfg.getDeviceId(),
                "",
                System.currentTimeMillis(),
                payload
        );
        TelegramSafetyTransceiver.getInstance().sendProtocolMessage(peerId, msg, false, true, false);
    }

    private static String findMatchedKeyword(String textLower, ChildPolicyProfile policy) {
        if (policy != null && policy.alertKeywords != null) {
            for (String kw : policy.alertKeywords) {
                if (!TextUtils.isEmpty(kw) && textLower.contains(kw.trim().toLowerCase(Locale.US))) {
                    return kw.trim();
                }
            }
        }
        for (String kw : BUILTIN_RISK_KEYWORDS) {
            if (textLower.contains(kw)) {
                return kw;
            }
        }
        return "";
    }

    private String resolveAppName(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            CharSequence label = pm.getApplicationLabel(info);
            if (!TextUtils.isEmpty(label)) {
                return label.toString();
            }
        } catch (Throwable ignored) {
        }
        return pkg;
    }

    private static String safeString(CharSequence seq) {
        return seq != null ? seq.toString().trim() : "";
    }
}
