package org.telegram.custom.familysafety.security;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.core.app.NotificationCompat;

import org.telegram.custom.familysafety.model.ConsentSession;
import org.telegram.custom.familysafety.model.SafetyProtocolMessage;
import org.telegram.messenger.R;
import org.telegram.ui.LaunchActivity;

/**
 * Displays high-priority Allow/Deny request notifications, ongoing Stop session notifications,
 * and anti-spam alerts. Never hides active consent or remote requests.
 */
public final class ConsentNotificationHelper {
    public static final String CHANNEL_CONSENT = "ranonex_safety_consent";
    public static final String CHANNEL_ACTIVE = "ranonex_safety_active";
    public static final int NOTIF_ACTIVE_SESSION_ID = 9610;
    private static final int NOTIF_BASE_CONSENT = 9620;
    private static final int NOTIF_SAFETY_ALERT_ID = 9698;
    private static final int NOTIF_SPAM_ALERT_ID = 9699;

    private ConsentNotificationHelper() {}

    public static void ensureChannels(Context ctx) {
        if (ctx == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        if (nm.getNotificationChannel(CHANNEL_CONSENT) == null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_CONSENT,
                    "Family Safety Consent Requests",
                    NotificationManager.IMPORTANCE_HIGH
            );
            ch.setDescription("Requires explicit Allow or Deny for Family Safety requests");
            ch.enableLights(true);
            ch.enableVibration(true);
            nm.createNotificationChannel(ch);
        }
        if (nm.getNotificationChannel(CHANNEL_ACTIVE) == null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ACTIVE,
                    "Active Family Safety Session",
                    NotificationManager.IMPORTANCE_LOW
            );
            ch.setDescription("Ongoing indicator while a consented Family Safety session is running");
            nm.createNotificationChannel(ch);
        }
    }

    public static void showConsentPrompt(Context ctx, String requestId, String requesterName, String action) {
        if (ctx == null || requestId == null) {
            return;
        }
        ensureChannels(ctx);
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }

        String actionDesc = SafetyProtocolMessage.describeAction(action);
        String title = "Family Safety Request: " + actionDesc;
        String body = requesterName + " is requesting \"" + actionDesc + "\". Tap Allow to permit or Deny to reject.";

        PendingIntent allowPi = buildActionPendingIntent(ctx, ConsentActionReceiver.ACTION_ALLOW, requestId, 1);
        PendingIntent denyPi = buildActionPendingIntent(ctx, ConsentActionReceiver.ACTION_DENY, requestId, 2);
        PendingIntent openAppPi = buildOpenAppPendingIntent(ctx);

        Notification notif = new NotificationCompat.Builder(ctx, CHANNEL_CONSENT)
                .setSmallIcon(R.drawable.notification)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setAutoCancel(false)
                .setOnlyAlertOnce(false)
                .setTimeoutAfter(ConsentSessionManager.REQUEST_TIMEOUT_MS)
                .setContentIntent(openAppPi)
                .addAction(0, "Allow", allowPi)
                .addAction(0, "Deny", denyPi)
                .build();

        nm.notify(notifIdForRequest(requestId), notif);
    }

    public static void cancelConsentPrompt(Context ctx, String requestId) {
        if (ctx == null || requestId == null) {
            return;
        }
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.cancel(notifIdForRequest(requestId));
        }
    }

    public static void showActiveSessionNotification(Context ctx, ConsentSession session) {
        if (ctx == null || session == null) {
            return;
        }
        ensureChannels(ctx);
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }

        String desc = SafetyProtocolMessage.describeAction(session.action);
        PendingIntent stopPi = buildActionPendingIntent(ctx, ConsentActionReceiver.ACTION_STOP, session.requestId, 3);
        PendingIntent openAppPi = buildOpenAppPendingIntent(ctx);

        Notification notif = new NotificationCompat.Builder(ctx, CHANNEL_ACTIVE)
                .setSmallIcon(R.drawable.notification)
                .setContentTitle("Family Safety Active: " + desc)
                .setContentText("Approved by you. Tap Stop anytime to terminate immediately.")
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(openAppPi)
                .addAction(0, "Stop", stopPi)
                .build();

        nm.notify(NOTIF_ACTIVE_SESSION_ID, notif);
    }

    public static void cancelActiveSessionNotification(Context ctx) {
        if (ctx == null) {
            return;
        }
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.cancel(NOTIF_ACTIVE_SESSION_ID);
        }
    }

    public static void showSpamAlert(Context ctx, String requesterName, String action, String reason) {
        if (ctx == null) {
            return;
        }
        ensureChannels(ctx);
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }

        String body = "Blocked rapid request (" + SafetyProtocolMessage.describeAction(action)
                + ") from " + requesterName + ": " + reason;

        Notification notif = new NotificationCompat.Builder(ctx, CHANNEL_CONSENT)
                .setSmallIcon(R.drawable.notification)
                .setContentTitle("Spam / Rate-Limit Blocked")
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .setContentIntent(buildOpenAppPendingIntent(ctx))
                .build();

        nm.notify(NOTIF_SPAM_ALERT_ID, notif);
    }

    public static void showSafetyAlert(Context ctx, String title, String body) {
        if (ctx == null || title == null) {
            return;
        }
        ensureChannels(ctx);
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        Notification notif = new NotificationCompat.Builder(ctx, CHANNEL_CONSENT)
                .setSmallIcon(R.drawable.notification)
                .setContentTitle(title)
                .setContentText(body != null ? body : "")
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body != null ? body : ""))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setAutoCancel(true)
                .setContentIntent(buildOpenAppPendingIntent(ctx))
                .build();

        int id = NOTIF_SAFETY_ALERT_ID - (Math.abs(title.hashCode()) % 20);
        nm.notify(id, notif);
    }

    private static PendingIntent buildActionPendingIntent(Context ctx, String action, String requestId, int salt) {
        Intent i = new Intent(ctx, ConsentActionReceiver.class);
        i.setAction(action);
        i.putExtra(ConsentActionReceiver.EXTRA_REQUEST_ID, requestId);
        int reqCode = (Math.abs(requestId.hashCode()) % 10000) * 10 + salt;
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getBroadcast(ctx, reqCode, i, flags);
    }

    private static PendingIntent buildOpenAppPendingIntent(Context ctx) {
        Intent i = new Intent(ctx, LaunchActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getActivity(ctx, 9601, i, flags);
    }

    private static int notifIdForRequest(String requestId) {
        return NOTIF_BASE_CONSENT + (Math.abs(requestId.hashCode()) % 50);
    }
}
