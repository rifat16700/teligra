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
 * Sleek 4x1 Home-Screen Widget:
 * - Left pill: 1-tap toggle AI ON/OFF (or clear active Busy timer)
 * - Middle: live temporary busy status or quick hint
 * - Right: 1-tap Voice or Text temporary busy status input
 */
public class AiStatusWidgetProvider extends AppWidgetProvider {

    public static final String ACTION_CLEAR_BUSY = "org.telegram.custom.aicall.WIDGET_CLEAR_BUSY";
    public static final String ACTION_TOGGLE_AI = "org.telegram.custom.aicall.WIDGET_TOGGLE_AI";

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
        String action = intent.getAction();
        AiCallConfig cfg = AiCallConfig.getInstance();
        if (ACTION_CLEAR_BUSY.equals(action)) {
            cfg.clearBusyMode();
            refreshAll(context);
        } else if (ACTION_TOGGLE_AI.equals(action)) {
            if (cfg.isBusyModeActive()) {
                cfg.clearBusyMode();
            } else {
                cfg.setAutoAnswerEnabled(!cfg.isAutoAnswerEnabled());
            }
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
            views.setTextViewText(R.id.ai_widget_badge, "● Busy " + config.getBusyRemainingMinutes() + "m");
            views.setTextColor(R.id.ai_widget_badge, 0xFFFBBF24);
            views.setTextViewText(R.id.ai_widget_status_text,
                    live.isEmpty() ? "Tap pill to stop busy mode" : live);
        } else if (!live.isEmpty()) {
            views.setTextViewText(R.id.ai_widget_badge, "● Live");
            views.setTextColor(R.id.ai_widget_badge, 0xFF38BDF8);
            views.setTextViewText(R.id.ai_widget_status_text, live);
        } else if (config.isAutoAnswerEnabled()) {
            views.setTextViewText(R.id.ai_widget_badge, "● AI ON");
            views.setTextColor(R.id.ai_widget_badge, 0xFF34D399);
            views.setTextViewText(R.id.ai_widget_status_text, "Auto-answer ON · Tap 🎤 / ⌨");
        } else {
            views.setTextViewText(R.id.ai_widget_badge, "○ AI OFF");
            views.setTextColor(R.id.ai_widget_badge, 0xFF94A3B8);
            views.setTextViewText(R.id.ai_widget_status_text, "Tap 🎤 or ⌨ (e.g. 5 minit besto)");
        }

        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            piFlags |= PendingIntent.FLAG_IMMUTABLE;
        }

        Intent toggleIntent = new Intent(context, AiStatusWidgetProvider.class);
        toggleIntent.setAction(ACTION_TOGGLE_AI);
        PendingIntent togglePi = PendingIntent.getBroadcast(context, 9200, toggleIntent, piFlags);
        views.setOnClickPendingIntent(R.id.ai_widget_toggle_pill, togglePi);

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

        mgr.updateAppWidget(appWidgetId, views);
    }
}
