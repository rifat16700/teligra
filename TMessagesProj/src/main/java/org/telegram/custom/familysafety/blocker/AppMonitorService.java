package org.telegram.custom.familysafety.blocker;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.text.TextUtils;

import androidx.core.app.NotificationCompat;

import org.telegram.custom.familysafety.FamilySafetyConfig;
import org.telegram.custom.familysafety.policy.ChildPolicyProfile;
import org.telegram.custom.familysafety.policy.ChildPolicyStore;
import org.telegram.messenger.R;
import org.telegram.ui.LaunchActivity;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Consolidated foreground guard service enforcing app blocklists, downtime, and daily screen time.
 * Displays a single transparent, low-importance notification ("Family Safety Active").
 */
public class AppMonitorService extends Service {
    public static final String CHANNEL_GUARD = "ranonex_safety_guard";
    public static final int NOTIF_GUARD_ID = 9615;
    private static final long POLL_INTERVAL_MS = 2500L;
    private static final long OVERLAY_DEBOUNCE_MS = 2000L;

    private static final ConcurrentHashMap<String, Long> tempBypassUntilMs = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> lastOverlayLaunchMs = new ConcurrentHashMap<>();
    private static volatile boolean running = false;

    private HandlerThread workerThread;
    private Handler workerHandler;

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            try {
                checkForegroundApp();
            } catch (Throwable ignored) {
            }
            if (running && workerHandler != null) {
                workerHandler.postDelayed(this, POLL_INTERVAL_MS);
            }
        }
    };

    public static void startGuard(Context ctx) {
        if (ctx == null) {
            return;
        }
        Intent intent = new Intent(ctx, AppMonitorService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ctx.startForegroundService(intent);
        } else {
            ctx.startService(intent);
        }
    }

    public static void stopGuard(Context ctx) {
        if (ctx == null) {
            return;
        }
        running = false;
        ctx.stopService(new Intent(ctx, AppMonitorService.class));
    }

    public static boolean isRunning() {
        return running;
    }

    public static void grantTemporaryBypass(String pkg, long durationMs) {
        if (TextUtils.isEmpty(pkg) || durationMs <= 0L) {
            return;
        }
        tempBypassUntilMs.put(pkg, System.currentTimeMillis() + durationMs);
    }

    public static boolean isBypassed(String pkg) {
        if (TextUtils.isEmpty(pkg)) {
            return false;
        }
        Long until = tempBypassUntilMs.get(pkg);
        if (until == null) {
            return false;
        }
        if (System.currentTimeMillis() >= until) {
            tempBypassUntilMs.remove(pkg);
            return false;
        }
        return true;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ensureChannel();
        Notification notif = buildNotification();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_GUARD_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_GUARD_ID, notif);
        }
        running = true;
        workerThread = new HandlerThread("FamilySafetyGuard");
        workerThread.start();
        workerHandler = new Handler(workerThread.getLooper());
        workerHandler.post(pollRunnable);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (workerHandler != null) {
            workerHandler.removeCallbacks(pollRunnable);
        }
        if (workerThread != null) {
            workerThread.quitSafely();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void checkForegroundApp() {
        if (!FamilySafetyConfig.getInstance().isChildDevice()) {
            return;
        }
        String fgPkg = UsageTimeTracker.getForegroundPackage(this);
        if (TextUtils.isEmpty(fgPkg) || isBypassed(fgPkg)) {
            return;
        }
        ChildPolicyProfile policy = ChildPolicyStore.getInstance().getPolicy();
        UsageTimeTracker.BlockReason reason = UsageTimeTracker.shouldBlockPackage(this, fgPkg, policy);
        if (reason == UsageTimeTracker.BlockReason.NONE) {
            return;
        }

        long now = System.currentTimeMillis();
        Long last = lastOverlayLaunchMs.get(fgPkg);
        if (last != null && (now - last) < OVERLAY_DEBOUNCE_MS) {
            return;
        }
        lastOverlayLaunchMs.put(fgPkg, now);

        Intent overlay = new Intent(this, AppBlockOverlayActivity.class);
        overlay.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        overlay.putExtra(AppBlockOverlayActivity.EXTRA_BLOCKED_PACKAGE, fgPkg);
        overlay.putExtra(AppBlockOverlayActivity.EXTRA_BLOCK_REASON, reason.name());
        startActivity(overlay);
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && nm.getNotificationChannel(CHANNEL_GUARD) == null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_GUARD,
                    "Family Safety Guard",
                    NotificationManager.IMPORTANCE_LOW
            );
            ch.setDescription("Screen-time and app protection status");
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification() {
        Intent openIntent = new Intent(this, LaunchActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getActivity(this, 9615, openIntent, flags);

        return new NotificationCompat.Builder(this, CHANNEL_GUARD)
                .setSmallIcon(R.drawable.notification)
                .setContentTitle("Family Safety Active")
                .setContentText("Screen-time & app protection is active")
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(pi)
                .build();
    }
}
