package org.telegram.custom.push;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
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
import org.telegram.ui.Cells.ShadowSectionCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Max-level Telegram Chat Folders / Notifications style screen:
 * - Centered visual header with Live 3-node Delivery Diagram:
 *   [Telegram] ──► [Google FCM] ──► [This Phone]
 * - Edge-to-edge white sections separated by Telegram ShadowSectionCell (greydivider)
 * - Live FCM registration status + 1-tap sync & Redmi/MIUI instant wake checklist
 */
public class KeepAliveSettingsActivity extends BaseFragment {

    private TextView headerStatusPill;
    private TextView headerSubtitleView;
    private TextView flowNodeTg;
    private TextView flowNodeFcm;
    private TextView flowNodePhone;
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
        scrollView.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // --- Centered Visual Header + Live 3-Node Delivery Diagram ---
        root.addView(buildVisualHeader(context),
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addShadowSection(root, context);

        // --- Section 1: Boost Mode Master Switch ---
        LinearLayout controlSection = createEdgeSection(context);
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
        controlSection.addView(keepAliveSwitch, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        root.addView(controlSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addInfo(root, context, "Default OFF — official Google FCM wakes the app for calls & messages with zero idle battery usage. Turn ON only on strict Redmi/MIUI phones if needed.");

        // --- Section 2: Redmi / OEM Checklist ---
        LinearLayout oemSection = createEdgeSection(context);
        HeaderCell oemHeader = new HeaderCell(context);
        oemHeader.setText(DevicePowerHelper.isXiaomiDevice()
                ? "Redmi / MIUI Instant Wake Checklist"
                : "Device Background Checklist");
        oemSection.addView(oemHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        batteryStatusValue = addSquircleRow(
                oemSection, context, R.drawable.msg_notifications,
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
                oemSection, context, R.drawable.msg_calls,
                0xFF3B82F6, 0xFF1D4ED8,
                "Enable Autostart",
                "Open Settings",
                DevicePowerHelper.isXiaomiDevice(),
                () -> DevicePowerHelper.openOemAutostartSettings(context)
        );

        if (DevicePowerHelper.isXiaomiDevice()) {
            addSquircleRow(
                    oemSection, context, R.drawable.msg_notifications,
                    0xFFF59E0B, 0xFFD97706,
                    "Background Pop-up & Lock Screen",
                    "Allow",
                    true,
                    () -> DevicePowerHelper.openXiaomiBackgroundPopupSettings(context)
            );
        }

        addSquircleRow(
                oemSection, context, R.drawable.msg_notifications,
                0xFF8B5CF6, 0xFF6D28D9,
                "Boost Notification Channel",
                "Settings",
                false,
                () -> DevicePowerHelper.openNotificationChannelSettings(context, KeepAliveController.CHANNEL_ID)
        );

        root.addView(oemSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addShadowSection(root, context);

        // --- Section 3: Firebase FCM & Diagnostics ---
        LinearLayout fcmSection = createEdgeSection(context);
        HeaderCell fcmHeader = new HeaderCell(context);
        fcmHeader.setText("Firebase FCM & Diagnostics");
        fcmSection.addView(fcmHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        telegramRegValue = addSquircleRow(
                fcmSection, context, R.drawable.msg_notifications,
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
                fcmSection, context, R.drawable.msg_notifications,
                0xFF06B6D4, 0xFF0E7490,
                "App Package ID",
                context.getPackageName(),
                true,
                () -> copyText(context, "Package Name", context.getPackageName())
        );

        fcmStatusValue = addSquircleRow(
                fcmSection, context, R.drawable.msg_notifications,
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
                fcmSection, context, R.drawable.msg_notifications,
                0xFF6366F1, 0xFF4338CA,
                "Last Custom FCM Alert",
                "None",
                true,
                () -> KeepAliveController.nudgeConnections()
        );

        telemetryValue = addSquircleRow(
                fcmSection, context, R.drawable.msg_calls,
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

        root.addView(fcmSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addInfo(root, context, "Tap 'Telegram FCM Server Status' after linking your Firebase Service Account JSON on my.telegram.org to verify instant zero-ping FCM push registration.");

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

    private LinearLayout buildVisualHeader(Context context) {
        LinearLayout header = createEdgeSection(context);
        header.setGravity(Gravity.CENTER_HORIZONTAL);
        header.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(20), AndroidUtilities.dp(20), AndroidUtilities.dp(18));

        FrameLayout emblem = new FrameLayout(context);
        GradientDrawable emblemBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF2AABEE, 0xFF1D74D2}
        );
        emblemBg.setShape(GradientDrawable.OVAL);
        emblem.setBackground(emblemBg);
        ImageView iv = new ImageView(context);
        iv.setImageResource(R.drawable.msg_notifications);
        iv.setColorFilter(Color.WHITE);
        emblem.addView(iv, LayoutHelper.createFrame(30, 30, Gravity.CENTER));
        header.addView(emblem, LayoutHelper.createLinear(62, 62, 0, 0, 0, 10));

        TextView title = new TextView(context);
        title.setText("Instant Call & Push Delivery");
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        title.setTypeface(AndroidUtilities.bold());
        title.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        title.setGravity(Gravity.CENTER);
        header.addView(title, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 6));

        headerStatusPill = new TextView(context);
        headerStatusPill.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        headerStatusPill.setTypeface(AndroidUtilities.bold());
        headerStatusPill.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(4), AndroidUtilities.dp(12), AndroidUtilities.dp(4));
        header.addView(headerStatusPill, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // Live 3-Node Visual Delivery Diagram: [Telegram] --> [Google FCM] --> [This Phone]
        LinearLayout flowRow = new LinearLayout(context);
        flowRow.setOrientation(LinearLayout.HORIZONTAL);
        flowRow.setGravity(Gravity.CENTER);
        flowRow.setPadding(AndroidUtilities.dp(10), AndroidUtilities.dp(10), AndroidUtilities.dp(10), AndroidUtilities.dp(10));
        GradientDrawable flowBg = new GradientDrawable();
        flowBg.setCornerRadius(AndroidUtilities.dp(14));
        flowBg.setColor(Theme.getColor(Theme.key_windowBackgroundGray));
        flowRow.setBackground(flowBg);

        flowNodeTg = createFlowNode(context, "● Telegram");
        flowRow.addView(flowNodeTg);
        flowRow.addView(createArrowView(context));
        flowNodeFcm = createFlowNode(context, "● Google FCM");
        flowRow.addView(flowNodeFcm);
        flowRow.addView(createArrowView(context));
        flowNodePhone = createFlowNode(context, "● This Phone");
        flowRow.addView(flowNodePhone);

        header.addView(flowRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));

        headerSubtitleView = new TextView(context);
        headerSubtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        headerSubtitleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        headerSubtitleView.setGravity(Gravity.CENTER);
        headerSubtitleView.setLineSpacing(AndroidUtilities.dp(2), 1f);
        header.addView(headerSubtitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        return header;
    }

    private static TextView createFlowNode(Context context, String label) {
        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
        tv.setTypeface(AndroidUtilities.bold());
        tv.setPadding(AndroidUtilities.dp(9), AndroidUtilities.dp(5), AndroidUtilities.dp(9), AndroidUtilities.dp(5));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(AndroidUtilities.dp(10));
        bg.setColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        tv.setBackground(bg);
        return tv;
    }

    private static TextView createArrowView(Context context) {
        TextView arrow = new TextView(context);
        arrow.setText(" → ");
        arrow.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        arrow.setTypeface(AndroidUtilities.bold());
        arrow.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        return arrow;
    }

    private void refreshStatus(Context context) {
        KeepAliveConfig config = KeepAliveConfig.getInstance();
        boolean boostEnabled = config.isKeepAliveEnabled();
        boolean unrestricted = DevicePowerHelper.isBatteryOptimizationIgnored(context);
        String fcmTok = !TextUtils.isEmpty(SharedConfig.pushString) ? SharedConfig.pushString : config.getFcmToken();
        boolean hasToken = !TextUtils.isEmpty(fcmTok);
        boolean tgRegistered = UserConfig.getInstance(UserConfig.selectedAccount).registeredForPush && hasToken;

        if (keepAliveSwitch != null) {
            keepAliveSwitch.setChecked(boostEnabled);
        }
        if (headerStatusPill != null) {
            GradientDrawable pillBg = new GradientDrawable();
            pillBg.setCornerRadius(AndroidUtilities.dp(12));
            if (boostEnabled) {
                headerStatusPill.setText("● 24/7 Boost Mode Active");
                headerStatusPill.setTextColor(0xFF0F766E);
                pillBg.setColor(0x1F14B8A6);
            } else if (tgRegistered) {
                headerStatusPill.setText("● FCM Push Active (Zero Ping)");
                headerStatusPill.setTextColor(0xFF15803D);
                pillBg.setColor(0x1F22C55E);
            } else {
                headerStatusPill.setText("FCM Setup Pending");
                headerStatusPill.setTextColor(0xFFC2410C);
                pillBg.setColor(0x1FF97316);
            }
            headerStatusPill.setBackground(pillBg);
        }
        if (flowNodeTg != null && flowNodeFcm != null && flowNodePhone != null) {
            flowNodeTg.setTextColor(tgRegistered ? 0xFF16A34A : 0xFFEA580C);
            flowNodeFcm.setTextColor(hasToken ? 0xFF16A34A : 0xFFEA580C);
            flowNodePhone.setTextColor((unrestricted || boostEnabled) ? 0xFF16A34A : 0xFFEA580C);
        }
        if (headerSubtitleView != null) {
            String batteryLine = unrestricted
                    ? "Battery Unrestricted ✓ (Instant Lock-Screen Wake)"
                    : "Allow Battery 'No Restrictions' below for instant lock-screen calls";
            headerSubtitleView.setText(DevicePowerHelper.getDeviceBrandLabel() + " · " + batteryLine);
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
            if (hasToken) {
                String shortTok = fcmTok.length() > 12 ? fcmTok.substring(0, 12) + "…" : fcmTok;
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

    private static LinearLayout createEdgeSection(Context context) {
        LinearLayout section = new LinearLayout(context);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        return section;
    }

    private static void addShadowSection(LinearLayout root, Context context) {
        ShadowSectionCell shadow = new ShadowSectionCell(context);
        shadow.setBackgroundDrawable(Theme.getThemedDrawableByKey(context, R.drawable.greydivider, Theme.key_windowBackgroundGrayShadow));
        root.addView(shadow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private static void addInfo(LinearLayout root, Context context, String text) {
        TextInfoPrivacyCell info = new TextInfoPrivacyCell(context);
        info.setText(text);
        Drawable d = Theme.getThemedDrawableByKey(context, R.drawable.greydivider_bottom, Theme.key_windowBackgroundGrayShadow);
        if (d != null) {
            info.setBackground(d);
        }
        root.addView(info, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private TextView addSquircleRow(
            LinearLayout section,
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
        row.setBackground(Theme.getSelectorDrawable(true));
        row.setPadding(AndroidUtilities.dp(18), AndroidUtilities.dp(11), AndroidUtilities.dp(18), AndroidUtilities.dp(11));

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
        section.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        if (dividerAfter) {
            View div = new View(context);
            div.setBackgroundColor(Theme.getColor(Theme.key_divider));
            LinearLayout.LayoutParams lp = LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1);
            lp.leftMargin = AndroidUtilities.dp(64);
            section.addView(div, lp);
        }
        return value;
    }
}
