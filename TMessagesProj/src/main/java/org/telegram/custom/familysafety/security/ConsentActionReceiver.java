package org.telegram.custom.familysafety.security;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.text.TextUtils;

/**
 * Handles explicit Allow, Deny, and Stop button taps from Family Safety notifications.
 */
public final class ConsentActionReceiver extends BroadcastReceiver {
    public static final String ACTION_ALLOW = "org.telegram.custom.familysafety.ACTION_ALLOW";
    public static final String ACTION_DENY = "org.telegram.custom.familysafety.ACTION_DENY";
    public static final String ACTION_STOP = "org.telegram.custom.familysafety.ACTION_STOP";
    public static final String EXTRA_REQUEST_ID = "request_id";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        String requestId = intent.getStringExtra(EXTRA_REQUEST_ID);

        if (ACTION_ALLOW.equals(action) && !TextUtils.isEmpty(requestId)) {
            ConsentSessionManager.getInstance().onUserAllow(requestId);
        } else if (ACTION_DENY.equals(action) && !TextUtils.isEmpty(requestId)) {
            ConsentSessionManager.getInstance().onUserDeny(requestId);
        } else if (ACTION_STOP.equals(action)) {
            ConsentSessionManager.getInstance().stopActiveSession(true);
        }
    }
}
