package org.telegram.custom.push;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Telegram-native settings screen for FCM-first push delivery, Telegram FCM registration status,
 * instant NetworkCallback reconnects, and optional 24/7 Boost Mode + Redmi/MIUI setup checklist.
 */
public class KeepAliveSettingsActivity extends BaseFragment {

    private TextView heroStatusPill;
    private TextView heroMetaView;
    private TextCheckCell keepAliveSwitch;
    private TextView batteryStatusValue;
    private TextView telegramRegValue;
    private TextView fcmStatusValue;
    private TextView lastFcmValue;
    private TextView telemetryValue;

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle("Push & Background Delivery");
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        KeepAliveConfig config = KeepAliveConfig.getInstance();

        ScrollView scrollView = new ScrollView(context);
        scrollView.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        scrollView.setFillViewport(true);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(12), AndroidUtilities.dp(12),
                AndroidUtilities.dp(24));
        scrollView.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // --- Hero Status Card ---
        root.addView(buildHeroCard(context),
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // --- Master Control Card ---
        LinearLayout controlCard = createCard(context);
        keepAliveSwitch = new TextCheckCell(context);
        keepAliveSwitch.setTextAndCheck("24/7 Boost Mode (No-Sleep Socket)", config.isKeepAliveEnabled(), false);
        keepAliveSwitch.setOnClickListener(v -> {
            boolean next = !config.isKeepAliveEnabled();
            config.setKeepAliveEnabled(next);
            keepAliveSwitch.setChecked(next);
            if (next) {
                KeepAliveController.ensureRunning(context);
                KeepAliveController.nudgeConnections();
                BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, "24/7 Boost Mode started").show();
            } else {
                KeepAliveController.stopKeepAlive(context);
                BulletinFactory.of(this).createSimpleBulletin(R.raw.info, "FCM-First Mode active (zero idle ping)").show();
            }
            refreshStatus(context);
        });
        controlCard.addView(keepAliveSwitch, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        root.addView(controlCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 6));

        TextInfoPrivacyCell boostHint = new TextInfoPrivacyCell(context);
        boostHint.setText("Default OFF — official Google FCM handles calls & messages with zero extra battery or status-bar notification. Turn ON only if you want an always-on socket on strict Redmi/Doze devices.");
        root.addView(boostHint, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));

        // --- Redmi / OEM Checklist Card ---
        LinearLayout oemCard = createCard(context);
        HeaderCell oemHeader = new HeaderCell(context);
        oemHeader.setText(DevicePowerHelper.isXiaomiDevice()
                ? "Redmi / MIUI Instant Wake Checklist"
                : "Device Background Checklist");
        oemCard.addView(oemHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        batteryStatusValue = addSquircleRow(
                oemCard, context, R.drawable.msg_notifications,
                0xFF22C55E, 0xFF15803D,
                "Battery: No Restrictions",
                "Check",
                true,
                () -> {
                    if (DevicePowerHelper.isXiaomiDevice()) {
                        DevicePowerHelper.openXiaomiBatteryNoRestrictions(context);
                    } else {
                        DevicePowerHelper.requestIgnoreBatteryOptimizations(context);
                    }
                }
        );

        addSquircleRow(
                oemCard, context, R.drawable.msg_calls,
                0xFF3B82F6, 0xFF1D4ED8,
                "Enable Autostart",
                "Open Settings",
                DevicePowerHelper.isXiaomiDevice(),
                () -> DevicePowerHelper.openOemAutostartSettings(context)
        );

        if (DevicePowerHelper.isXiaomiDevice()) {
            addSquircleRow(
                    oemCard, context, R.drawable.msg_notifications,
                    0xFFF59E0B, 0xFFD97706,
                    "Background Pop-up & Lock Screen",
                    "Allow",
                    true,
                    () -> DevicePowerHelper.openXiaomiBackgroundPopupSettings(context)
            );
        }

        addSquircleRow(
                oemCard, context, R.drawable.msg_notifications,
                0xFF8B5CF6, 0xFF6D28D9,
                "Boost Notification Channel",
                "Settings",
                false,
                () -> DevicePowerHelper.openNotificationChannelSettings(context, KeepAliveController.CHANNEL_ID)
        );

        root.addView(oemCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));

        // --- Firebase FCM & Diagnostics Card ---
        LinearLayout fcmCard = createCard(context);
        HeaderCell fcmHeader = new HeaderCell(context);
        fcmHeader.setText("Firebase FCM & Diagnostics");
        fcmCard.addView(fcmHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        telegramRegValue = addSquircleRow(
                fcmCard, context, R.drawable.msg_notifications,
                0xFF16A34A, 0xFF15803D,
                "Telegram FCM Server Status",
                "Checking...",
                true,
                () -> {
                    KeepAliveController.forceRefreshFcmToken(context);
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, "Refreshing FCM token & registering with Telegram...").show();
                    AndroidUtilities.runOnUIThread(() -> refreshStatus(context), 1500);
                }
        );

        addSquircleRow(
                fcmCard, context, R.drawable.msg_notifications,
                0xFF06B6D4, 0xFF0E7490,
                "App Package ID",
                context.getPackageName(),
                true,
                () -> copyText(context, "Package Name", context.getPackageName())
        );

        fcmStatusValue = addSquircleRow(
                fcmCard, context, R.drawable.msg_notifications,
                0xFFEC4899, 0xFFBE185D,
                "Firebase FCM Token",
                "Checking...",
                true,
                () -> {
                    String token = !TextUtils.isEmpty(SharedConfig.pushString)
                            ? SharedConfig.pushString
                            : KeepAliveConfig.getInstance().getFcmToken();
                    if (!TextUtils.isEmpty(token)) {
                        copyText(context, "FCM Token", token);
                    } else {
                        KeepAliveController.forceRefreshFcmToken(context);
                        BulletinFactory.of(this).createErrorBulletin("Fetching FCM token from Firebase...").show();
                    }
                }
        );

        lastFcmValue = addSquircleRow(
                fcmCard, context, R.drawable.msg_notifications,
                0xFF6366F1, 0xFF4338CA,
                "Last Custom FCM Alert",
                "None",
                true,
                () -> KeepAliveController.nudgeConnections()
        );

        telemetryValue = addSquircleRow(
                fcmCard, context, R.drawable.msg_calls,
                0xFF10B981, 0xFF047857,
                "Reconnect & Pulse Telemetry",
                "--",
                false,
                () -> {
                    KeepAliveController.registerNetworkWatcher(context);
                    KeepAliveController.nudgeConnections();
                    refreshStatus(context);
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, "Network connection checked").show();
                }
        );

        root.addView(fcmCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 8));

        TextInfoPrivacyCell footer = new TextInfoPrivacyCell(context);
        footer.setText("Tap 'Telegram FCM Server Status' after linking your Firebase Service Account JSON on my.telegram.org to immediately register this device for zero-ping FCM push notifications.");
        root.addView(footer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        refreshStatus(context);
        fragmentView = scrollView;
        return fragmentView;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (getParentActivity() != null) {
            refreshStatus(getParentActivity());
        }
    }

    private LinearLayout buildHeroCard(Context context) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(AndroidUtilities.dp(18), AndroidUtilities.dp(18), AndroidUtilities.dp(18), AndroidUtilities.dp(18));

        GradientDrawable grad = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF0F766E, 0xFF1D4ED8}
        );
        grad.setCornerRadius(AndroidUtilities.dp(18));
        card.setBackground(grad);

        LinearLayout topRow = new LinearLayout(context);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(context);
        title.setText("Instant Call & Push Delivery");
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18.5f);
        title.setTypeface(AndroidUtilities.bold());
        title.setTextColor(Color.WHITE);
        topRow.addView(title, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));

        heroStatusPill = new TextView(context);
        heroStatusPill.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        heroStatusPill.setTypeface(AndroidUtilities.bold());
        heroStatusPill.setTextColor(Color.WHITE);
        heroStatusPill.setPadding(AndroidUtilities.dp(10), AndroidUtilities.dp(4), AndroidUtilities.dp(10), AndroidUtilities.dp(4));
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setCornerRadius(AndroidUtilities.dp(12));
        pillBg.setColor(0x33FFFFFF);
        heroStatusPill.setBackground(pillBg);
        topRow.addView(heroStatusPill, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

        card.addView(topRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 6));

        heroMetaView = new TextView(context);
        heroMetaView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        heroMetaView.setTextColor(0xE6FFFFFF);
        card.addView(heroMetaView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        return card;
    }

    private void refreshStatus(Context context) {
        KeepAliveConfig config = KeepAliveConfig.getInstance();
        boolean boostEnabled = config.isKeepAliveEnabled();
        boolean unrestricted = DevicePowerHelper.isBatteryOptimizationIgnored(context);
        boolean tgRegistered = UserConfig.getInstance(UserConfig.selectedAccount).registeredForPush
                && !TextUtils.isEmpty(SharedConfig.pushString);

        if (keepAliveSwitch != null) {
            keepAliveSwitch.setChecked(boostEnabled);
        }
        if (heroStatusPill != null) {
            if (boostEnabled) {
                heroStatusPill.setText("24/7 BOOST ACTIVE");
            } else if (tgRegistered) {
                heroStatusPill.setText("FCM PUSH ACTIVE");
            } else {
                heroStatusPill.setText("FCM SETUP PENDING");
            }
        }
        if (heroMetaView != null) {
            String batteryLine = unrestricted ? "Battery Unrestricted" : "Battery Restricted (Recommended for Doze)";
            heroMetaView.setText(DevicePowerHelper.getDeviceBrandLabel() + " · " + batteryLine);
        }
        if (batteryStatusValue != null) {
            batteryStatusValue.setText(unrestricted ? "Unrestricted ✓" : "Restricted !");
            batteryStatusValue.setTextColor(unrestricted ? 0xFF16A34A : 0xFFEA580C);
        }
        if (telegramRegValue != null) {
            if (tgRegistered) {
                telegramRegValue.setText("Registered ✓ (Tap to Sync)");
                telegramRegValue.setTextColor(0xFF16A34A);
            } else {
                String statusHint = !TextUtils.isEmpty(SharedConfig.pushStringStatus)
                        ? SharedConfig.pushStringStatus
                        : "Tap to Register";
                telegramRegValue.setText("Not Registered (" + statusHint + ")");
                telegramRegValue.setTextColor(0xFFEA580C);
            }
        }
        if (fcmStatusValue != null) {
            String token = !TextUtils.isEmpty(SharedConfig.pushString)
                    ? SharedConfig.pushString
                    : config.getFcmToken();
            if (!TextUtils.isEmpty(token)) {
                String shortTok = token.length() > 12 ? token.substring(0, 12) + "…" : token;
                fcmStatusValue.setText("Active (" + shortTok + ")");
                fcmStatusValue.setTextColor(0xFF16A34A);
            } else {
                fcmStatusValue.setText("Tap to Fetch");
                fcmStatusValue.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
            }
        }
        if (lastFcmValue != null) {
            String fcmType = config.getLastCustomFcmType();
            long fcmTime = config.getLastCustomFcmTimeMs();
            if (!TextUtils.isEmpty(fcmType) && fcmTime > 0L) {
                lastFcmValue.setText(fcmType + " · " + formatTime(fcmTime));
            } else {
                lastFcmValue.setText("None yet");
            }
        }
        if (telemetryValue != null) {
            long hb = config.getLastHeartbeatMs();
            String hbText = hb > 0L ? formatTime(hb) : "Ready";
            telemetryValue.setText(hbText + " · " + config.getRestartCount() + " wakes");
        }
    }

    private static String formatTime(long ts) {
        try {
            return new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date(ts));
        } catch (Throwable ignore) {
            return "Active";
        }
    }

    private void copyText(Context ctx, String label, String value) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText(label, value));
                BulletinFactory.of(this).createCopyBulletin(label + " copied").show();
            }
        } catch (Throwable ignore) {
        }
    }

    private static LinearLayout createCard(Context context) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(AndroidUtilities.dp(16));
        bg.setColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        card.setBackground(bg);
        card.setClipToOutline(true);
        return card;
    }

    private TextView addSquircleRow(
            LinearLayout card,
            Context context,
            int iconRes,
            int topColor,
            int bottomColor,
            String titleText,
            String initialValue,
            boolean dividerAfter,
            Runnable onClick) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(new RippleDrawable(
                ColorStateList.valueOf(Theme.getColor(Theme.key_listSelector)),
                null,
                null
        ));
        row.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(11), AndroidUtilities.dp(16), AndroidUtilities.dp(11));

        FrameLayout badge = new FrameLayout(context);
        GradientDrawable sq = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{topColor, bottomColor});
        sq.setCornerRadius(AndroidUtilities.dp(9));
        badge.setBackground(sq);
        ImageView iv = new ImageView(context);
        iv.setImageResource(iconRes);
        iv.setColorFilter(Color.WHITE);
        badge.addView(iv, LayoutHelper.createFrame(18, 18, Gravity.CENTER));
        row.addView(badge, LayoutHelper.createLinear(32, 32, 0, 0, 14, 0));

        TextView title = new TextView(context);
        title.setText(titleText);
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        title.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(title, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 8, 0));

        TextView value = new TextView(context);
        value.setText(initialValue);
        value.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        value.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader));
        value.setSingleLine(true);
        value.setEllipsize(TextUtils.TruncateAt.END);
        value.setMaxWidth(AndroidUtilities.dp(175));
        row.addView(value, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

        row.setOnClickListener(v -> onClick.run());
        card.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        if (dividerAfter) {
            View div = new View(context);
            div.setBackgroundColor(Theme.getColor(Theme.key_divider));
            LinearLayout.LayoutParams lp = LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1);
            lp.leftMargin = AndroidUtilities.dp(62);
            card.addView(div, lp);
        }
        return value;
    }
}
