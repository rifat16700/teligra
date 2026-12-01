package org.telegram.custom.push;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.SystemClock;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationsService;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.ui.LaunchActivity;

/**
 * Core 24/7 Keep-Alive controller: promotes NotificationsService to a minimal-priority silent foreground service,
 * keeps AlarmManager + JobScheduler watchdogs active, and nudges MTProto connections on wakeups.
 */
public final class KeepAliveController {

    public static final String CHANNEL_ID = "ranonex_keep_alive_channel";
    public static final int NOTIFICATION_ID = 9410;
    private static final int ALARM_REQUEST_CODE = 9411;
    private static final int RESTART_ALARM_REQUEST_CODE = 9412;
    private static final long WATCHDOG_INTERVAL_MS = 15L * 60L * 1000L;

    private KeepAliveController() {}

    public static boolean onStartPushService(Context ctx) {
        if (ctx == null) {
            return false;
        }
        if (KeepAliveConfig.getInstance().isKeepAliveEnabled()) {
            ensureRunning(ctx);
            return true;
        }
        return false;
    }

    public static void ensureRunning(Context ctx) {
        if (ctx == null || !KeepAliveConfig.getInstance().isKeepAliveEnabled()) {
            return;
        }
        Context appCtx = ctx.getApplicationContext();

        try {
            SharedPreferences prefs = MessagesController.getGlobalNotificationsSettings();
            if (prefs != null && (!prefs.getBoolean("pushService", true) || !prefs.getBoolean("pushConnection", true))) {
                prefs.edit()
                        .putBoolean("pushService", true)
                        .putBoolean("pushConnection", true)
                        .apply();
            }
        } catch (Throwable ignore) {
        }

        Intent serviceIntent = new Intent(appCtx, NotificationsService.class);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(appCtx, serviceIntent);
            } else {
                appCtx.startService(serviceIntent);
            }
        } catch (Throwable t) {
            // On Android 12+ background start restrictions, fall back cleanly to JobScheduler.
            KeepAliveJobService.scheduleImmediate(appCtx);
        }

        scheduleWatchdogAlarm(appCtx);
        KeepAliveJobService.schedulePeriodic(appCtx);
    }

    public static void promoteToForeground(Service service) {
        if (service == null || !KeepAliveConfig.getInstance().isKeepAliveEnabled()) {
            return;
        }
        try {
            ensureChannel(service);

            Intent launchIntent = new Intent(service, LaunchActivity.class);
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                piFlags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent contentIntent = PendingIntent.getActivity(service, 0, launchIntent, piFlags);

            Notification notification = new NotificationCompat.Builder(service, CHANNEL_ID)
                    .setSmallIcon(R.drawable.notification)
                    .setContentTitle("Ranonex Chat")
                    .setContentText("Connected for instant calls & messages")
                    .setOngoing(true)
                    .setSilent(true)
                    .setShowWhen(false)
                    .setPriority(NotificationCompat.PRIORITY_MIN)
                    .setCategory(NotificationCompat.CATEGORY_SERVICE)
                    .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                    .setContentIntent(contentIntent)
                    .build();

            if (Build.VERSION.SDK_INT >= 34) {
                service.startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                service.startForeground(NOTIFICATION_ID, notification);
            }
            KeepAliveConfig.getInstance().markHeartbeat();
        } catch (Throwable ignore) {
        }
    }

    public static void onServiceTaskRemovedOrDestroyed(Context ctx) {
        if (ctx == null || !KeepAliveConfig.getInstance().isKeepAliveEnabled()) {
            return;
        }
        Context appCtx = ctx.getApplicationContext();
        KeepAliveConfig.getInstance().incrementRestartCount();

        try {
            AlarmManager am = (AlarmManager) appCtx.getSystemService(Context.ALARM_SERVICE);
            if (am != null) {
                PendingIntent pi = buildWatchdogPendingIntent(appCtx, RESTART_ALARM_REQUEST_CODE);
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 3000L, pi);
            }
        } catch (Throwable ignore) {
        }

        KeepAliveJobService.scheduleImmediate(appCtx);
    }

    public static void stopKeepAlive(Context ctx) {
        if (ctx == null) return;
        Context appCtx = ctx.getApplicationContext();
        try {
            AlarmManager am = (AlarmManager) appCtx.getSystemService(Context.ALARM_SERVICE);
            if (am != null) {
                am.cancel(buildWatchdogPendingIntent(appCtx, ALARM_REQUEST_CODE));
                am.cancel(buildWatchdogPendingIntent(appCtx, RESTART_ALARM_REQUEST_CODE));
            }
        } catch (Throwable ignore) {
        }
        KeepAliveJobService.cancelAll(appCtx);
        try {
            appCtx.stopService(new Intent(appCtx, NotificationsService.class));
        } catch (Throwable ignore) {
        }
    }

    public static void nudgeConnections() {
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            try {
                if (UserConfig.getInstance(a).isClientActivated()) {
                    ConnectionsManager.getInstance(a).resumeNetworkMaybe();
                }
            } catch (Throwable ignore) {
            }
        }
        KeepAliveConfig.getInstance().markHeartbeat();
    }

    private static void scheduleWatchdogAlarm(Context ctx) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = buildWatchdogPendingIntent(ctx, ALARM_REQUEST_CODE);
            am.cancel(pi);
            am.setInexactRepeating(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + WATCHDOG_INTERVAL_MS,
                    WATCHDOG_INTERVAL_MS,
                    pi
            );
        } catch (Throwable ignore) {
        }
    }

    private static PendingIntent buildWatchdogPendingIntent(Context ctx, int requestCode) {
        Intent intent = new Intent(ctx, KeepAliveWatchdogReceiver.class);
        intent.setAction(KeepAliveWatchdogReceiver.ACTION_KEEP_ALIVE_TICK);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getBroadcast(ctx, requestCode, intent, flags);
    }

    private static void ensureChannel(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Background Connection",
                    NotificationManager.IMPORTANCE_MIN
            );
            channel.setDescription("Keeps Ranonex Chat connected for instant incoming calls and messages");
            channel.setShowBadge(false);
            channel.enableLights(false);
            channel.enableVibration(false);
            channel.setSound(null, null);
            nm.createNotificationChannel(channel);
        }
    }
}
