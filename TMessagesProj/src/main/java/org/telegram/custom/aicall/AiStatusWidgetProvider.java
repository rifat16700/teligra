package org.telegram.custom.aicall;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.widget.RemoteViews;

import org.telegram.messenger.R;

/**
 * Home-screen AppWidget allowing the owner to add or clear temporary AI busy status
 * via 1-tap Voice or Text without opening Telegram.
 */
public class AiStatusWidgetProvider extends AppWidgetProvider {

    public static final String ACTION_CLEAR_BUSY = "org.telegram.custom.aicall.WIDGET_CLEAR_BUSY";

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        if (context == null || appWidgetManager == null || appWidgetIds == null) {
            return;
        }
        for (int id : appWidgetIds) {
            updateWidgetInstance(context, appWidgetManager, id);
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (context == null || intent == null) {
            return;
        }
        if (ACTION_CLEAR_BUSY.equals(intent.getAction())) {
            AiCallConfig.getInstance().clearBusyMode();
            refreshAll(context);
        }
    }

    public static void refreshAll(Context context) {
        if (context == null) {
            return;
        }
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(context);
            if (mgr == null) {
                return;
            }
            int[] ids = mgr.getAppWidgetIds(new ComponentName(context, AiStatusWidgetProvider.class));
            if (ids != null && ids.length > 0) {
                for (int id : ids) {
                    updateWidgetInstance(context, mgr, id);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void updateWidgetInstance(Context context, AppWidgetManager mgr, int appWidgetId) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.ai_status_widget);
        AiCallConfig config = AiCallConfig.getInstance();

        boolean busy = config.isBusyModeActive();
        String live = config.getActiveLiveOwnerStatus();

        if (busy) {
            views.setTextViewText(R.id.ai_widget_badge, "Busy · " + config.getBusyRemainingMinutes() + "m left");
            views.setTextViewText(R.id.ai_widget_status_text,
                    live.isEmpty() ? "AI Auto-Answer Busy Mode active" : live);
        } else if (!live.isEmpty()) {
            views.setTextViewText(R.id.ai_widget_badge, "Live Note");
            views.setTextViewText(R.id.ai_widget_status_text, live);
        } else if (config.isAutoAnswerEnabled()) {
            views.setTextViewText(R.id.ai_widget_badge, "AI ON");
            views.setTextViewText(R.id.ai_widget_status_text, "Tap Voice or Text to add temporary status");
        } else {
            views.setTextViewText(R.id.ai_widget_badge, "Standby");
            views.setTextViewText(R.id.ai_widget_status_text, "Tap Voice or Text: e.g. \"5 minit besto thakbo\"");
        }

        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            piFlags |= PendingIntent.FLAG_IMMUTABLE;
        }

        Intent voiceIntent = new Intent(context, AiQuickStatusActivity.class);
        voiceIntent.putExtra(AiQuickStatusActivity.EXTRA_START_VOICE, true);
        voiceIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent voicePi = PendingIntent.getActivity(context, 9201, voiceIntent, piFlags);
        views.setOnClickPendingIntent(R.id.ai_widget_btn_voice, voicePi);

        Intent textIntent = new Intent(context, AiQuickStatusActivity.class);
        textIntent.putExtra(AiQuickStatusActivity.EXTRA_START_VOICE, false);
        textIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent textPi = PendingIntent.getActivity(context, 9202, textIntent, piFlags);
        views.setOnClickPendingIntent(R.id.ai_widget_btn_text, textPi);

        Intent clearIntent = new Intent(context, AiStatusWidgetProvider.class);
        clearIntent.setAction(ACTION_CLEAR_BUSY);
        PendingIntent clearPi = PendingIntent.getBroadcast(context, 9203, clearIntent, piFlags);
        views.setOnClickPendingIntent(R.id.ai_widget_btn_clear, clearPi);

        mgr.updateAppWidget(appWidgetId, views);
    }
}
