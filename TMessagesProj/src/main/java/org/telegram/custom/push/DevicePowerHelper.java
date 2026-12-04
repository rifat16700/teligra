package org.telegram.custom.push;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;

import java.util.Locale;

/**
 * OEM detection and 1-tap background power / autostart helpers, with special support for Xiaomi / Redmi (MIUI & HyperOS).
 */
public final class DevicePowerHelper {

    private DevicePowerHelper() {}

    public static boolean isBatteryOptimizationIgnored(Context ctx) {
        if (ctx == null) return false;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return true;
        }
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
        } catch (Throwable ignore) {
            return false;
        }
    }

    public static boolean isXiaomiDevice() {
        String brand = ((Build.MANUFACTURER != null ? Build.MANUFACTURER : "") + " " +
                (Build.BRAND != null ? Build.BRAND : "")).toLowerCase(Locale.US);
        return brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco");
    }

    public static boolean isOppoOrRealmeDevice() {
        String brand = ((Build.MANUFACTURER != null ? Build.MANUFACTURER : "") + " " +
                (Build.BRAND != null ? Build.BRAND : "")).toLowerCase(Locale.US);
        return brand.contains("oppo") || brand.contains("realme") || brand.contains("oneplus");
    }

    public static boolean isVivoDevice() {
        String brand = ((Build.MANUFACTURER != null ? Build.MANUFACTURER : "") + " " +
                (Build.BRAND != null ? Build.BRAND : "")).toLowerCase(Locale.US);
        return brand.contains("vivo") || brand.contains("iqoo");
    }

    public static boolean isSamsungDevice() {
        String brand = ((Build.MANUFACTURER != null ? Build.MANUFACTURER : "") + " " +
                (Build.BRAND != null ? Build.BRAND : "")).toLowerCase(Locale.US);
        return brand.contains("samsung");
    }

    public static boolean isHuaweiDevice() {
        String brand = ((Build.MANUFACTURER != null ? Build.MANUFACTURER : "") + " " +
                (Build.BRAND != null ? Build.BRAND : "")).toLowerCase(Locale.US);
        return brand.contains("huawei") || brand.contains("honor");
    }

    public static String getDeviceBrandLabel() {
        if (isXiaomiDevice()) {
            return "Xiaomi / Redmi (MIUI / HyperOS)";
        }
        String mfg = Build.MANUFACTURER != null ? Build.MANUFACTURER.trim() : "";
        String model = Build.MODEL != null ? Build.MODEL.trim() : "";
        if (!mfg.isEmpty() && !model.isEmpty()) {
            if (model.toLowerCase(Locale.US).startsWith(mfg.toLowerCase(Locale.US))) {
                return model;
            }
            return mfg + " " + model;
        }
        return !model.isEmpty() ? model : "Android Device";
    }

    public static void requestIgnoreBatteryOptimizations(Context ctx) {
        if (ctx == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Intent direct = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            direct.setData(Uri.parse("package:" + ctx.getPackageName()));
            if (startActivitySafe(ctx, direct)) {
                return;
            }
            Intent list = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
            if (startActivitySafe(ctx, list)) {
                return;
            }
        }
        openAppDetailsSettings(ctx);
    }

    public static void openXiaomiBatteryNoRestrictions(Context ctx) {
        if (ctx == null) return;
        Intent intent = new Intent();
        intent.setComponent(new ComponentName(
                "com.miui.powerkeeper",
                "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"
        ));
        intent.putExtra("package_name", ctx.getPackageName());
        intent.putExtra("package_label", getAppLabel(ctx));
        if (startActivitySafe(ctx, intent)) {
            return;
        }
        requestIgnoreBatteryOptimizations(ctx);
    }

    public static void openOemAutostartSettings(Context ctx) {
        if (ctx == null) return;
        ComponentName[] candidates = new ComponentName[]{
                new ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                new ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                new ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
                new ComponentName("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
                new ComponentName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
                new ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
                new ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
                new ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                new ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                new ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
                new ComponentName("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity")
        };

        for (ComponentName cn : candidates) {
            Intent intent = new Intent();
            intent.setComponent(cn);
            if (isIntentResolvable(ctx, intent) && startActivitySafe(ctx, intent)) {
                return;
            }
        }
        openAppDetailsSettings(ctx);
    }

    public static void openXiaomiBackgroundPopupSettings(Context ctx) {
        if (ctx == null) return;
        Intent intent = new Intent("miui.intent.action.APP_PERM_EDITOR");
        intent.setClassName(
                "com.miui.securitycenter",
                "com.miui.permcenter.permissions.PermissionsEditorActivity"
        );
        intent.putExtra("extra_pkgname", ctx.getPackageName());
        if (startActivitySafe(ctx, intent)) {
            return;
        }
        Intent alt = new Intent("miui.intent.action.APP_PERM_EDITOR");
        alt.putExtra("extra_pkgname", ctx.getPackageName());
        if (startActivitySafe(ctx, alt)) {
            return;
        }
        openAppDetailsSettings(ctx);
    }

    public static void openNotificationChannelSettings(Context ctx, String channelId) {
        if (ctx == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent intent = new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS);
            intent.putExtra(Settings.EXTRA_APP_PACKAGE, ctx.getPackageName());
            intent.putExtra(Settings.EXTRA_CHANNEL_ID, channelId);
            if (startActivitySafe(ctx, intent)) {
                return;
            }
            Intent appNotif = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            appNotif.putExtra(Settings.EXTRA_APP_PACKAGE, ctx.getPackageName());
            if (startActivitySafe(ctx, appNotif)) {
                return;
            }
        }
        openAppDetailsSettings(ctx);
    }

    public static void openAppDetailsSettings(Context ctx) {
        if (ctx == null) return;
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        intent.setData(Uri.parse("package:" + ctx.getPackageName()));
        startActivitySafe(ctx, intent);
    }

    private static boolean isIntentResolvable(Context ctx, Intent intent) {
        try {
            PackageManager pm = ctx.getPackageManager();
            return pm != null && intent.resolveActivity(pm) != null;
        } catch (Throwable ignore) {
            return false;
        }
    }

    private static boolean startActivitySafe(Context ctx, Intent intent) {
        try {
            if (!(ctx instanceof Activity)) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            ctx.startActivity(intent);
            return true;
        } catch (Throwable ignore) {
            return false;
        }
    }

    private static String getAppLabel(Context ctx) {
        try {
            PackageManager pm = ctx.getPackageManager();
            ApplicationInfo info = ctx.getApplicationInfo();
            CharSequence label = pm.getApplicationLabel(info);
            return label != null ? label.toString() : "Ranonex Chat";
        } catch (Throwable ignore) {
            return "Ranonex Chat";
        }
    }
}
