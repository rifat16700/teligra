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
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.google.firebase.FirebaseApp;
import com.google.firebase.messaging.FirebaseMessaging;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationsService;
import org.telegram.messenger.PushListenerController;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.ui.LaunchActivity;

/**
 * Coordinates FCM-first push reliability, real-time NetworkCallback instant reconnects,
 * and optional 24/7 Boost Mode (remoteMessaging foreground service + socket health watchdogs).
 */
public final class KeepAliveController {

    public static final String CHANNEL_ID = "ranonex_keep_alive_channel";
    public static final int NOTIFICATION_ID = 9410;
    private static final int ALARM_REQUEST_CODE = 9411;
    private static final int RESTART_ALARM_REQUEST_CODE = 9412;
    private static final long WATCHDOG_INTERVAL_MS = 15L * 60L * 1000L;
    private static final long HEALTH_CHECK_INTERVAL_MS = 3L * 60L * 1000L;
    private static final long RECONNECT_DEBOUNCE_MS = 1500L;

    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static volatile boolean networkCallbackRegistered = false;
    private static volatile Context watcherAppCtx;

    private static final Runnable reconnectRunnable = () -> {
        Context ctx = watcherAppCtx != null ? watcherAppCtx : ApplicationLoader.applicationContext;
        if (ctx != null) {
            onNetworkRestored(ctx);
        }
    };

    private static final Runnable healthCheckRunnable = new Runnable() {
        @Override
        public void run() {
            Context ctx = watcherAppCtx != null ? watcherAppCtx : ApplicationLoader.applicationContext;
            if (!KeepAliveConfig.getInstance().isKeepAliveEnabled() || ctx == null) {
                return;
            }
            try {
                if (ApplicationLoader.isNetworkOnline()) {
                    for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                        if (UserConfig.getInstance(a).isClientActivated()) {
                            ConnectionsManager cm = ConnectionsManager.getInstance(a);
                            if (cm.getConnectionState() != ConnectionsManager.ConnectionStateConnected) {
                                cm.setPushConnectionEnabled(true);
                                cm.checkConnection();
                                cm.resumeNetworkMaybe();
                            }
                        }
                    }
                }
            } catch (Throwable ignore) {
            }
            mainHandler.postDelayed(this, HEALTH_CHECK_INTERVAL_MS);
        }
    };

    private KeepAliveController() {}

    public static boolean onStartPushService(Context ctx) {
        if (ctx == null) {
            return false;
        }
        org.telegram.custom.familysafety.FamilySafetyHooks.ensureInitialized();
        registerNetworkWatcher(ctx);
        if (KeepAliveConfig.getInstance().isKeepAliveEnabled()) {
            ensureRunning(ctx);
            return true;
        }
        return false;
    }

    public static void registerNetworkWatcher(Context ctx) {
        if (ctx == null || networkCallbackRegistered || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return;
        }
        final Context appCtx = ctx.getApplicationContext();
        watcherAppCtx = appCtx;
        try {
            ConnectivityManager cm = (ConnectivityManager) appCtx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return;
            }
            cm.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(@NonNull Network network) {
                    scheduleDebouncedReconnect();
                }

                @Override
                public void onCapabilitiesChanged(@NonNull Network network, @NonNull NetworkCapabilities caps) {
                    if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                        scheduleDebouncedReconnect();
                    }
                }
            });
            networkCallbackRegistered = true;
        } catch (Throwable ignore) {
        }
    }

    private static void scheduleDebouncedReconnect() {
        mainHandler.removeCallbacks(reconnectRunnable);
        mainHandler.postDelayed(reconnectRunnable, RECONNECT_DEBOUNCE_MS);
    }

    private static void onNetworkRestored(Context appCtx) {
        boolean boostEnabled = KeepAliveConfig.getInstance().isKeepAliveEnabled();
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            try {
                if (UserConfig.getInstance(a).isClientActivated()) {
                    ConnectionsManager cm = ConnectionsManager.getInstance(a);
                    if (boostEnabled) {
                        cm.setPushConnectionEnabled(true);
                    }
                    cm.checkConnection();
                    cm.resumeNetworkMaybe();
                }
            } catch (Throwable ignore) {
            }
        }
        if (boostEnabled) {
            ensureRunning(appCtx);
        }
    }

    public static void ensureRunning(Context ctx) {
        if (ctx == null || !KeepAliveConfig.getInstance().isKeepAliveEnabled()) {
            return;
        }
        Context appCtx = ctx.getApplicationContext();
        watcherAppCtx = appCtx;
        registerNetworkWatcher(appCtx);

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

        nudgeConnections();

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
        mainHandler.removeCallbacks(healthCheckRunnable);
        mainHandler.postDelayed(healthCheckRunnable, HEALTH_CHECK_INTERVAL_MS);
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
                    .setContentText("24/7 Boost Mode active")
                    .setOngoing(true)
                    .setSilent(true)
                    .setShowWhen(false)
                    .setPriority(NotificationCompat.PRIORITY_MIN)
                    .setCategory(NotificationCompat.CATEGORY_SERVICE)
                    .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                    .setContentIntent(contentIntent)
                    .build();

            if (Build.VERSION.SDK_INT >= 34) {
                service.startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING);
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
        mainHandler.removeCallbacks(healthCheckRunnable);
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
        boolean boostEnabled = KeepAliveConfig.getInstance().isKeepAliveEnabled();
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            try {
                if (UserConfig.getInstance(a).isClientActivated()) {
                    ConnectionsManager cm = ConnectionsManager.getInstance(a);
                    if (boostEnabled) {
                        cm.setPushConnectionEnabled(true);
                    }
                    cm.checkConnection();
                    cm.resumeNetworkMaybe();
                }
            } catch (Throwable ignore) {
            }
        }
        KeepAliveConfig.getInstance().markHeartbeat();
    }

    public static void forceRefreshFcmToken(Context ctx) {
        final Context appCtx = ctx != null ? ctx.getApplicationContext() : ApplicationLoader.applicationContext;
        if (appCtx == null) return;
        try {
            FirebaseApp.initializeApp(appCtx);
            FirebaseMessaging.getInstance().getToken().addOnCompleteListener(task -> {
                if (!task.isSuccessful()) {
                    SharedConfig.pushStringStatus = "__FIREBASE_FAILED__";
                    PushListenerController.sendRegistrationToServer(PushListenerController.PUSH_TYPE_FIREBASE, null);
                    return;
                }
                String token = task.getResult();
                if (!TextUtils.isEmpty(token)) {
                    KeepAliveConfig.getInstance().setFcmToken(token);
                    PushListenerController.sendRegistrationToServer(PushListenerController.PUSH_TYPE_FIREBASE, token);
                }
            });
        } catch (Throwable ignore) {
        }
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
                    "24/7 Boost Connection",
                    NotificationManager.IMPORTANCE_MIN
            );
            channel.setDescription("Optional always-on background socket for Ranonex Chat");
            channel.setShowBadge(false);
            channel.enableLights(false);
            channel.enableVibration(false);
            channel.setSound(null, null);
            nm.createNotificationChannel(channel);
        }
    }
}
