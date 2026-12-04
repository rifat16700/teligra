package org.telegram.custom.familysafety.blocker;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.text.InputType;
import android.util.TypedValue;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.telegram.custom.familysafety.policy.ParentPinManager;

/**
 * Shared Parent PIN verification prompt for blocker Activities.
 */
final class PinPromptHelper {

    private PinPromptHelper() {}

    static void promptParentPin(Activity activity, String title, String message, Runnable onVerified) {
        if (activity == null || activity.isFinishing()) {
            return;
        }
        ParentPinManager pinMgr = ParentPinManager.getInstance();
        if (!pinMgr.hasPin()) {
            onVerified.run();
            return;
        }

        EditText edit = new EditText(activity);
        edit.setHint("Enter 4-6 digit Parent PIN");
        edit.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);

        int pad = dp(activity, 20);
        FrameLayout wrap = new FrameLayout(activity);
        wrap.setPadding(pad, dp(activity, 8), pad, 0);
        wrap.addView(edit, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
        ));

        new AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(message)
                .setView(wrap)
                .setPositiveButton("Unlock", (dialog, which) -> {
                    String pin = edit.getText() != null ? edit.getText().toString().trim() : "";
                    ParentPinManager.VerifyResult res = pinMgr.verifyPin(pin);
                    if (res.ok) {
                        onVerified.run();
                    } else if (res.lockedOut) {
                        Toast.makeText(activity,
                                "Too many attempts. Try again in " + res.remainingLockSeconds + "s",
                                Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(activity,
                                "Incorrect PIN (" + res.attemptsLeft + " attempts left)",
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    static int dp(Context ctx, int value) {
        float density = ctx.getResources().getDisplayMetrics().density;
        return Math.round(value * density);
    }
}
