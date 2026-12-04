package org.telegram.custom.familysafety.admin;

import android.app.admin.DeviceAdminReceiver;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;

/**
 * Optional Device Admin receiver providing transparent Uninstall Protection on Child devices.
 */
public class FamilyDeviceAdminReceiver extends DeviceAdminReceiver {

    @Override
    public CharSequence onDisableRequested(Context context, Intent intent) {
        return "Parent PIN is required to disable Family Safety uninstall protection.";
    }

    public static ComponentName getComponentName(Context ctx) {
        return new ComponentName(ctx.getApplicationContext(), FamilyDeviceAdminReceiver.class);
    }

    public static boolean isAdminActive(Context ctx) {
        if (ctx == null) {
            return false;
        }
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) ctx.getSystemService(Context.DEVICE_POLICY_SERVICE);
            return dpm != null && dpm.isAdminActive(getComponentName(ctx));
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static Intent buildEnableAdminIntent(Context ctx) {
        Intent intent = new Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN);
        intent.putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, getComponentName(ctx));
        intent.putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                "Enables uninstall protection so Family Safety cannot be removed without a parent.");
        return intent;
    }

    public static void disableAdmin(Context ctx) {
        if (ctx == null) {
            return;
        }
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) ctx.getSystemService(Context.DEVICE_POLICY_SERVICE);
            ComponentName cn = getComponentName(ctx);
            if (dpm != null && dpm.isAdminActive(cn)) {
                dpm.removeActiveAdmin(cn);
            }
        } catch (Throwable ignored) {
        }
    }
}
