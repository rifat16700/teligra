package org.telegram.custom.familysafety.ui;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.location.Location;
import android.net.Uri;
import android.text.InputType;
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

import org.json.JSONObject;
import org.telegram.custom.familysafety.FamilySafetyConfig;
import org.telegram.custom.familysafety.location.SafeZoneStore;
import org.telegram.custom.familysafety.location.SafetyLocationService;
import org.telegram.custom.familysafety.model.SafetyProtocolMessage;
import org.telegram.custom.familysafety.policy.ChildPolicyProfile;
import org.telegram.custom.familysafety.transport.TelegramSafetyTransceiver;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.ShadowSectionCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Telegram Settings UI for Automatic Location Sharing, Safe Zones (Geofences), and SOS Alerts.
 */
public class LocationSafetyActivity extends BaseFragment implements SafeZoneStore.LocationUpdateListener {

    private TextView latestLocationValueView;
    private TextCheckCell autoLocationSwitch;
    private LinearLayout zonesSection;
    private LinearLayout historySection;

    @Override
    public boolean onFragmentCreate() {
        SafeZoneStore.getInstance().addListener(this);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        SafeZoneStore.getInstance().removeListener(this);
        super.onFragmentDestroy();
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle("Location, Safe Zones & SOS");
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        ScrollView scrollView = new ScrollView(context);
        scrollView.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        scrollView.setFillViewport(true);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        scrollView.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        addInfo(root, context, ChildPolicyProfile.PLAN_BADGE
                + " · Zero-server location via Telegram DM. Ongoing location sharing displays a transparent notification.");

        // --- Location & SOS Section ---
        LinearLayout locSection = createEdgeSection(context);
        HeaderCell locHeader = new HeaderCell(context);
        locHeader.setText("Location & Emergency SOS (" + ChildPolicyProfile.PLAN_BADGE + ")");
        locSection.addView(locHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        latestLocationValueView = addIconRow(
                locSection, context, R.drawable.msg_location,
                "Latest Location (Tap for Map)",
                "None",
                true,
                () -> openLatestLocationOnMap(context)
        );
        latestLocationValueView.setMaxWidth(AndroidUtilities.dp(185));
        latestLocationValueView.setEllipsize(TextUtils.TruncateAt.END);

        addIconRow(
                locSection, context, R.drawable.msg_send,
                "Request Child Location Now",
                FamilySafetyConfig.getInstance().isParentDevice() ? "Request" : "Parent Only",
                true,
                () -> requestChildLocationNow()
        );

        autoLocationSwitch = new TextCheckCell(context);
        autoLocationSwitch.setTextAndCheck("Automatic Location Sharing", SafetyLocationService.isRunning(), true);
        autoLocationSwitch.setOnClickListener(v -> toggleAutoLocation(context));
        locSection.addView(autoLocationSwitch, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addDangerRow(locSection, context, "Send Emergency SOS Alert", () -> {
            SafetyLocationService.sendSosAlert(context);
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info, "SOS alert sent to paired Parent").show();
            refreshUi(context);
        });

        root.addView(locSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addShadowSection(root, context);

        // --- Safe Zones Section ---
        zonesSection = createEdgeSection(context);
        HeaderCell zonesHeader = new HeaderCell(context);
        zonesHeader.setText("Safe Zones / Geofences");
        zonesSection.addView(zonesHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addIconRow(
                zonesSection, context, R.drawable.msg_add,
                "Add Safe Zone (Current Location)",
                "200m",
                false,
                () -> showAddSafeZoneDialog(context)
        );

        root.addView(zonesSection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addShadowSection(root, context);

        // --- Recent Location History ---
        historySection = createEdgeSection(context);
        HeaderCell histHeader = new HeaderCell(context);
        histHeader.setText("Recent Location History");
        historySection.addView(histHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        root.addView(historySection, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        refreshUi(context);
        fragmentView = scrollView;
        return fragmentView;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (getParentActivity() != null) {
            refreshUi(getParentActivity());
        }
    }

    @Override
    public void onLocationUpdated(SafeZoneStore.LocationSnapshot snapshot) {
        AndroidUtilities.runOnUIThread(() -> {
            if (getParentActivity() != null) {
                refreshUi(getParentActivity());
            }
        });
    }

    private void toggleAutoLocation(Context context) {
        if (SafetyLocationService.isRunning()) {
            SafetyLocationService.stopSharing(context);
            if (autoLocationSwitch != null) {
                autoLocationSwitch.setChecked(false);
            }
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info, "Automatic location sharing stopped").show();
            return;
        }
        if (!SafetyLocationService.hasLocationPermission(context)) {
            if (getParentActivity() != null) {
                getParentActivity().requestPermissions(new String[] {
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                }, 9643);
            }
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info, "Grant location permission to start sharing").show();
            return;
        }
        SafetyLocationService.startSharing(context);
        if (autoLocationSwitch != null) {
            autoLocationSwitch.setChecked(true);
        }
        BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, "Automatic location sharing started").show();
    }

    private void requestChildLocationNow() {
        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        if (!cfg.isParentDevice() || cfg.getPairedPeerUserId() == 0L) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info, "Pair a Child device as Parent to request location").show();
            return;
        }
        SafetyProtocolMessage req = new SafetyProtocolMessage(
                SafetyProtocolMessage.TAG_REQ,
                SafetyProtocolMessage.newRequestId(),
                SafetyProtocolMessage.ACTION_GET_LOCATION,
                cfg.getDeviceId(),
                "",
                System.currentTimeMillis(),
                new JSONObject()
        );
        TelegramSafetyTransceiver.getInstance().sendProtocolMessage(cfg.getPairedPeerUserId(), req, true, false, true);
        BulletinFactory.of(this).createSimpleBulletin(R.raw.info, "Location request sent to Child").show();
    }

    private void showAddSafeZoneDialog(Context context) {
        Location loc = SafetyLocationService.getBestLastKnownLocation(context);
        SafeZoneStore.LocationSnapshot lastSnap = SafeZoneStore.getInstance().getLastLocation();
        final double lat = loc != null ? loc.getLatitude() : (lastSnap != null ? lastSnap.latitude : 0.0);
        final double lon = loc != null ? loc.getLongitude() : (lastSnap != null ? lastSnap.longitude : 0.0);

        if (lat == 0.0 && lon == 0.0) {
            BulletinFactory.of(this).createErrorBulletin("No GPS/location fix available yet").show();
            return;
        }

        EditTextBoldCursor edit = new EditTextBoldCursor(context);
        edit.setHint("e.g. Home or School");
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        edit.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        edit.setHintColor(Theme.getColor(Theme.key_dialogTextHint));
        edit.setCursorColor(Theme.getColor(Theme.key_windowBackgroundWhiteValueText));

        FrameLayout wrap = new FrameLayout(context);
        wrap.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(8), AndroidUtilities.dp(24), 0);
        wrap.addView(edit, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("Add Safe Zone (200m radius)");
        b.setMessage(String.format(Locale.US, "Coordinates: %.5f, %.5f", lat, lon));
        b.setView(wrap);
        b.setPositiveButton("Save Zone", (d, w) -> {
            String name = edit.getText() != null ? edit.getText().toString().trim() : "";
            if (TextUtils.isEmpty(name)) {
                name = "Home";
            }
            SafeZoneStore.SafeZone zone = new SafeZoneStore.SafeZone("", name, lat, lon, 200f, true);
            SafeZoneStore.getInstance().addOrUpdateZone(zone);
            refreshUi(context);
            BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, "Safe Zone added: " + name).show();
        });
        b.setNegativeButton("Cancel", null);
        showDialog(b.create());
    }

    private void openLatestLocationOnMap(Context context) {
        SafeZoneStore.LocationSnapshot snap = SafeZoneStore.getInstance().getLastLocation();
        if (snap == null || (snap.latitude == 0.0 && snap.longitude == 0.0)) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info, "No location snapshot recorded yet").show();
            return;
        }
        openCoordinatesOnMap(context, snap.latitude, snap.longitude, "Child Location");
    }

    private void openCoordinatesOnMap(Context context, double lat, double lon, String label) {
        try {
            String uri = String.format(Locale.US, "geo:%.6f,%.6f?q=%.6f,%.6f(%s)",
                    lat, lon, lat, lon, Uri.encode(label));
            Intent mapIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(uri));
            mapIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(mapIntent);
        } catch (Throwable ignored) {
            BulletinFactory.of(this).createErrorBulletin("No map app available").show();
        }
    }

    private void refreshUi(Context context) {
        SafeZoneStore.LocationSnapshot last = SafeZoneStore.getInstance().getLastLocation();
        if (latestLocationValueView != null) {
            if (last == null) {
                latestLocationValueView.setText("None");
            } else {
                String time = new SimpleDateFormat("HH:mm", Locale.US).format(new Date(last.timestampMs));
                String batt = last.batteryPercent >= 0 ? (" · " + last.batteryPercent + "%") : "";
                latestLocationValueView.setText(String.format(Locale.US, "%.4f,%.4f (%s%s)",
                        last.latitude, last.longitude, time, batt));
            }
        }
        if (autoLocationSwitch != null) {
            autoLocationSwitch.setChecked(SafetyLocationService.isRunning());
        }
        renderZones(context);
        renderHistory(context);
    }

    private void renderZones(Context context) {
        if (zonesSection == null) {
            return;
        }
        // Keep header (0) and Add row (1)
        while (zonesSection.getChildCount() > 2) {
            zonesSection.removeViewAt(2);
        }
        List<SafeZoneStore.SafeZone> zones = SafeZoneStore.getInstance().getZones();
        if (zones.isEmpty()) {
            TextInfoPrivacyCell empty = new TextInfoPrivacyCell(context);
            empty.setText("No Safe Zones configured yet.");
            zonesSection.addView(empty, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            return;
        }
        for (int i = 0; i < zones.size(); i++) {
            SafeZoneStore.SafeZone z = zones.get(i);
            boolean divider = i < zones.size() - 1;
            String val = Math.round(z.radiusMeters) + "m · " + (z.lastInside ? "Inside" : "Outside");
            addIconRow(zonesSection, context, R.drawable.msg_location, z.name, val, divider, () -> {
                AlertDialog.Builder b = new AlertDialog.Builder(context);
                b.setTitle("Remove Safe Zone?");
                b.setMessage("Remove \"" + z.name + "\"?");
                b.setPositiveButton("Remove", (d, w) -> {
                    SafeZoneStore.getInstance().removeZone(z.id);
                    refreshUi(context);
                });
                b.setNegativeButton("Cancel", null);
                showDialog(b.create());
            });
        }
    }

    private void renderHistory(Context context) {
        if (historySection == null) {
            return;
        }
        while (historySection.getChildCount() > 1) {
            historySection.removeViewAt(1);
        }
        List<SafeZoneStore.LocationSnapshot> history = SafeZoneStore.getInstance().getLocationHistory();
        if (history.isEmpty()) {
            TextInfoPrivacyCell empty = new TextInfoPrivacyCell(context);
            empty.setText("No location history yet.");
            historySection.addView(empty, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            return;
        }
        SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.US);
        int count = Math.min(10, history.size());
        for (int i = 0; i < count; i++) {
            SafeZoneStore.LocationSnapshot s = history.get(i);
            String title = fmt.format(new Date(s.timestampMs)) + " · " + s.source
                    + (!TextUtils.isEmpty(s.zoneName) ? (" (" + s.zoneName + ")") : "");
            String coords = String.format(Locale.US, "%.4f, %.4f", s.latitude, s.longitude);
            addIconRow(historySection, context, R.drawable.msg_location, title, coords, i < count - 1,
                    () -> openCoordinatesOnMap(context, s.latitude, s.longitude, title));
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
        info.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        root.addView(info, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private static TextView addIconRow(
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

    private static void addDangerRow(LinearLayout section, Context context, String title, Runnable onClick) {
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
}
