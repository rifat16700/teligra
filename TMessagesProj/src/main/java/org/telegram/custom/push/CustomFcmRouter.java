package org.telegram.custom.push;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.text.TextUtils;

import androidx.core.app.NotificationCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.R;
import org.telegram.ui.LaunchActivity;

import java.util.Map;

/**
 * Intercepts custom Ranonex FCM payloads (Child Safety / SOS / Remote Wake) while passing
 * standard Telegram push payloads directly to PushListenerController.
 */
public final class CustomFcmRouter {

    public static final String CUSTOM_ALERTS_CHANNEL_ID = "ranonex_custom_alerts";

    private CustomFcmRouter() {}

    public static void onNewToken(String token) {
        KeepAliveConfig.getInstance().setFcmToken(token);
    }

    public static boolean onMessageReceived(Context context, Map<String, String> data) {
        if (data == null || !data.containsKey("ranonex_type")) {
            return false;
        }

        final Context appCtx = context != null ? context.getApplicationContext() : ApplicationLoader.applicationContext;
        final String type = data.get("ranonex_type");
        final String title = data.get("title");
        final String body = data.get("body");

        KeepAliveConfig.getInstance().recordCustomFcm(type);

        if ("family_safety_req".equals(type)) {
            org.telegram.custom.familysafety.FamilySafetyHooks.onFcmWakeup(appCtx, data);
        }

        AndroidUtilities.runOnUIThread(() -> {
            try {
                ApplicationLoader.postInitApplication();
                KeepAliveController.ensureRunning(appCtx);
                KeepAliveController.nudgeConnections();
            } catch (Throwable ignore) {
            }
        });

        if (appCtx != null && (!TextUtils.isEmpty(title) || !TextUtils.isEmpty(body))) {
            showHighPriorityAlert(
                    appCtx,
                    !TextUtils.isEmpty(title) ? title : "Ranonex Chat Alert",
                    !TextUtils.isEmpty(body) ? body : ""
            );
        }
        return true;
    }

    private static void showHighPriorityAlert(Context ctx, String title, String body) {
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CUSTOM_ALERTS_CHANNEL_ID) == null) {
                NotificationChannel channel = new NotificationChannel(
                        CUSTOM_ALERTS_CHANNEL_ID,
                        "Safety & Priority Alerts",
                        NotificationManager.IMPORTANCE_HIGH
                );
                channel.setDescription("High-priority Child Safety, SOS, and Ranonex account alerts");
                channel.enableLights(true);
                channel.enableVibration(true);
                nm.createNotificationChannel(channel);
            }

            Intent launchIntent = new Intent(ctx, LaunchActivity.class);
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pi = PendingIntent.getActivity(ctx, 9450, launchIntent, flags);

            Notification notification = new NotificationCompat.Builder(ctx, CUSTOM_ALERTS_CHANNEL_ID)
                    .setSmallIcon(R.drawable.notification)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setCategory(NotificationCompat.CATEGORY_ALARM)
                    .setDefaults(NotificationCompat.DEFAULT_ALL)
                    .setContentIntent(pi)
                    .build();

            nm.notify((int) (System.currentTimeMillis() & 0x7FFFFFFF), notification);
        } catch (Throwable ignore) {
        }
    }
}
