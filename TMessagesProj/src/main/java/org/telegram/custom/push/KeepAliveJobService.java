package org.telegram.custom.push;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.os.Build;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;

/**
 * JobScheduler watchdog that periodically ensures the MTProto keep-alive service and network connection stay alive.
 */
public class KeepAliveJobService extends JobService {

    public static final int JOB_ID_PERIODIC = 9401;
    public static final int JOB_ID_IMMEDIATE = 9402;
    private static final long PERIODIC_INTERVAL_MS = 15L * 60L * 1000L;

    public static void schedulePeriodic(Context ctx) {
        if (ctx == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            return;
        }
        try {
            JobScheduler scheduler = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (scheduler == null) return;
            ComponentName cn = new ComponentName(ctx, KeepAliveJobService.class);
            JobInfo.Builder builder = new JobInfo.Builder(JOB_ID_PERIODIC, cn)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                builder.setPeriodic(PERIODIC_INTERVAL_MS, 5L * 60L * 1000L);
            } else {
                builder.setPeriodic(PERIODIC_INTERVAL_MS);
            }
            scheduler.schedule(builder.build());
        } catch (Throwable ignore) {
        }
    }

    public static void scheduleImmediate(Context ctx) {
        if (ctx == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            return;
        }
        try {
            JobScheduler scheduler = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (scheduler == null) return;
            ComponentName cn = new ComponentName(ctx, KeepAliveJobService.class);
            JobInfo job = new JobInfo.Builder(JOB_ID_IMMEDIATE, cn)
                    .setMinimumLatency(3000L)
                    .setOverrideDeadline(15000L)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .build();
            scheduler.schedule(job);
        } catch (Throwable ignore) {
        }
    }

    public static void cancelAll(Context ctx) {
        if (ctx == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            return;
        }
        try {
            JobScheduler scheduler = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (scheduler != null) {
                scheduler.cancel(JOB_ID_PERIODIC);
                scheduler.cancel(JOB_ID_IMMEDIATE);
            }
        } catch (Throwable ignore) {
        }
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        if (!KeepAliveConfig.getInstance().isKeepAliveEnabled()) {
            return false;
        }
        AndroidUtilities.runOnUIThread(() -> {
            try {
                ApplicationLoader.postInitApplication();
                KeepAliveController.ensureRunning(getApplicationContext());
                KeepAliveController.nudgeConnections();
            } catch (Throwable ignore) {
            } finally {
                jobFinished(params, false);
            }
        });
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }
}
