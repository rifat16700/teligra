/*
 * This is the source code of Telegram for Android v. 1.3.x.
 * It is licensed under GNU GPL v. 2 or later.
 * You should have received a copy of the license in this archive (see LICENSE).
 *
 * Copyright Nikolai Kudashov, 2013-2018.
 */

package org.telegram.messenger;

import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.IBinder;

public class NotificationsService extends Service {

    @Override
    public void onCreate() {
        super.onCreate();
        ApplicationLoader.postInitApplication();
        // CUSTOM_HOOK_START
        org.telegram.custom.push.KeepAliveController.promoteToForeground(this);
        // CUSTOM_HOOK_END
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // CUSTOM_HOOK_START
        org.telegram.custom.push.KeepAliveController.promoteToForeground(this);
        // CUSTOM_HOOK_END
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // CUSTOM_HOOK_START
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        org.telegram.custom.push.KeepAliveController.onServiceTaskRemovedOrDestroyed(this);
    }
    // CUSTOM_HOOK_END

    public void onDestroy() {
        super.onDestroy();
        // CUSTOM_HOOK_START
        org.telegram.custom.push.KeepAliveController.onServiceTaskRemovedOrDestroyed(this);
        // CUSTOM_HOOK_END
        SharedPreferences preferences = MessagesController.getGlobalNotificationsSettings();
        if (preferences.getBoolean("pushService", true)) {
            Intent intent = new Intent("org.telegram.start");
            intent.setPackage(getPackageName());
            sendBroadcast(intent);
        }
    }
}
