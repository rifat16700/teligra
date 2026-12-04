package org.telegram.custom.familysafety.ui;

import android.content.Context;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.ShadowSectionCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

/**
 * Shared Telegram UI builders for Family Safety fragments.
 */
final class FamilySafetyUiHelpers {

    private FamilySafetyUiHelpers() {}

    static LinearLayout createEdgeSection(Context context) {
        LinearLayout section = new LinearLayout(context);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        return section;
    }

    static void addShadowSection(LinearLayout root, Context context) {
        ShadowSectionCell shadow = new ShadowSectionCell(context);
        shadow.setBackgroundDrawable(Theme.getThemedDrawableByKey(context, R.drawable.greydivider, Theme.key_windowBackgroundGrayShadow));
        root.addView(shadow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    static void addInfo(LinearLayout root, Context context, String text) {
        TextInfoPrivacyCell info = new TextInfoPrivacyCell(context);
        info.setText(text);
        info.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        root.addView(info, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    static TextView addIconRow(
            LinearLayout section,
            Context context,
            int iconRes,
            String title,
            String value,
            boolean withDivider,
            Runnable onClick) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(12), AndroidUtilities.dp(20), AndroidUtilities.dp(12));
        row.setBackground(Theme.getSelectorDrawable(false));
        row.setOnClickListener(v -> onClick.run());

        ImageView iv = new ImageView(context);
        iv.setImageResource(iconRes);
        iv.setColorFilter(Theme.getColor(Theme.key_windowBackgroundWhiteGrayIcon));
        row.addView(iv, LayoutHelper.createLinear(24, 24, 0, 0, 18, 0));

        TextView tvTitle = new TextView(context);
        tvTitle.setText(title);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        tvTitle.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        row.addView(tvTitle, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 8, 0));

        TextView tvVal = new TextView(context);
        tvVal.setText(value);
        tvVal.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        tvVal.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteValueText));
        tvVal.setSingleLine(true);
        row.addView(tvVal, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

        section.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        if (withDivider) {
            View div = new View(context);
            div.setBackgroundColor(Theme.getColor(Theme.key_divider));
            section.addView(div, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1, 62, 0, 0, 0));
        }
        return tvVal;
    }

    static void addDangerRow(LinearLayout section, Context context, String title, Runnable onClick) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(14), AndroidUtilities.dp(20), AndroidUtilities.dp(14));
        row.setBackground(Theme.getSelectorDrawable(false));
        row.setOnClickListener(v -> onClick.run());

        TextView tv = new TextView(context);
        tv.setText(title);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        tv.setTextColor(Theme.getColor(Theme.key_text_RedRegular));
        row.addView(tv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        section.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    static EditTextBoldCursor createStyledInput(Context context, String hint, int inputType) {
        EditTextBoldCursor edit = new EditTextBoldCursor(context);
        edit.setHint(hint);
        edit.setInputType(inputType);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        edit.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        edit.setHintColor(Theme.getColor(Theme.key_dialogTextHint));
        edit.setCursorColor(Theme.getColor(Theme.key_windowBackgroundWhiteValueText));
        return edit;
    }

    static FrameLayout wrapDialogInput(View input) {
        FrameLayout wrap = new FrameLayout(input.getContext());
        wrap.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(8), AndroidUtilities.dp(24), 0);
        wrap.addView(input, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return wrap;
    }

    static void showPinVerificationDialog(
            BaseFragment fragment,
            Context context,
            Runnable onVerified) {
        org.telegram.custom.familysafety.policy.ParentPinManager pinMgr =
                org.telegram.custom.familysafety.policy.ParentPinManager.getInstance();
        if (!pinMgr.hasPin()) {
            onVerified.run();
            return;
        }
        EditTextBoldCursor edit = createStyledInput(
                context, "Enter Parent PIN", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("Parent PIN Required");
        b.setMessage("Enter the 4–6 digit Parent PIN to unlock settings.");
        b.setView(wrapDialogInput(edit));
        b.setPositiveButton("Verify", (dialog, which) -> {
            String pin = edit.getText() != null ? edit.getText().toString().trim() : "";
            org.telegram.custom.familysafety.policy.ParentPinManager.VerifyResult res = pinMgr.verifyPin(pin);
            if (res.ok) {
                onVerified.run();
            } else if (res.lockedOut) {
                org.telegram.ui.Components.BulletinFactory.of(fragment).createErrorBulletin(
                        "Too many attempts. Try again in " + res.remainingLockSeconds + "s").show();
            } else {
                org.telegram.ui.Components.BulletinFactory.of(fragment).createErrorBulletin(
                        "Incorrect PIN (" + res.attemptsLeft + " attempts left)").show();
            }
        });
        b.setNegativeButton("Cancel", null);
        fragment.showDialog(b.create());
    }
}
