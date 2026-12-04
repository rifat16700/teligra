package org.telegram.custom.push;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;

/**
 * Receives boot, package-replace, and alarm watchdog ticks to revive NotificationsService and MTProto sockets.
 */
public class KeepAliveWatchdogReceiver extends BroadcastReceiver {

    public static final String ACTION_KEEP_ALIVE_TICK = "org.telegram.custom.push.ACTION_KEEP_ALIVE_TICK";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || !KeepAliveConfig.getInstance().isKeepAliveEnabled()) {
            return;
        }
        final Context appCtx = context.getApplicationContext();
        AndroidUtilities.runOnUIThread(() -> {
            try {
                ApplicationLoader.postInitApplication();
                KeepAliveController.ensureRunning(appCtx);
                KeepAliveController.nudgeConnections();
            } catch (Throwable ignore) {
            }
        });
    }
}
