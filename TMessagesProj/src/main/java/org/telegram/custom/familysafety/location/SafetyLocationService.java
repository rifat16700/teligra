package org.telegram.custom.familysafety.location;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Looper;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import org.json.JSONObject;
import org.telegram.custom.familysafety.FamilySafetyConfig;
import org.telegram.custom.familysafety.blocker.AppMonitorService;
import org.telegram.custom.familysafety.model.SafetyProtocolMessage;
import org.telegram.custom.familysafety.policy.ChildPolicyStore;
import org.telegram.custom.familysafety.transport.TelegramSafetyTransceiver;
import org.telegram.messenger.R;
import org.telegram.ui.LaunchActivity;

import java.util.List;

/**
 * Foreground location service for Child safety check-ins, Safe Zone (geofence) alerts, and SOS.
 * Always shows a transparent ongoing notification while running.
 */
public class SafetyLocationService extends Service {
    public static final int NOTIF_LOCATION_ID = 9617;
    private static final long UPDATE_INTERVAL_MS = 5L * 60_000L;
    private static final float MIN_DISTANCE_METERS = 50f;
    private static final long AUTO_SEND_THROTTLE_MS = 3L * 60_000L;

    private static volatile boolean running = false;
    private static volatile long lastAutoSentAtMs = 0L;

    private LocationManager locationManager;
    private final LocationListener locationListener = new LocationListener() {
        @Override
        public void onLocationChanged(Location location) {
            handleNewLocation(location);
        }

        @Override
        public void onStatusChanged(String provider, int status, Bundle extras) {}

        @Override
        public void onProviderEnabled(String provider) {}

        @Override
        public void onProviderDisabled(String provider) {}
    };

    public static boolean hasLocationPermission(Context ctx) {
        if (ctx == null) {
            return false;
        }
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean isRunning() {
        return running;
    }

    public static void startSharing(Context ctx) {
        if (ctx == null) {
            return;
        }
        Intent intent = new Intent(ctx, SafetyLocationService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ctx.startForegroundService(intent);
        } else {
            ctx.startService(intent);
        }
    }

    public static void stopSharing(Context ctx) {
        if (ctx == null) {
            return;
        }
        running = false;
        ctx.stopService(new Intent(ctx, SafetyLocationService.class));
    }

    public static Location getBestLastKnownLocation(Context ctx) {
        if (ctx == null || !hasLocationPermission(ctx)) {
            return null;
        }
        try {
            LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) {
                return null;
            }
            Location best = null;
            List<String> providers = lm.getProviders(true);
            for (String provider : providers) {
                Location loc = lm.getLastKnownLocation(provider);
                if (loc != null && (best == null || loc.getTime() > best.getTime())) {
                    best = loc;
                }
            }
            return best;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static int getBatteryPercent(Context ctx) {
        if (ctx == null) {
            return -1;
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                BatteryManager bm = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
                if (bm != null) {
                    int pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                    if (pct >= 0 && pct <= 100) {
                        return pct;
                    }
                }
            }
            Intent batt = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (batt != null) {
                int level = batt.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = batt.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
                if (level >= 0 && scale > 0) {
                    return Math.round((level * 100f) / scale);
                }
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    public static void sendImmediateLocation(Context ctx, String requestId, String source) {
        Location loc = getBestLastKnownLocation(ctx);
        double lat = loc != null ? loc.getLatitude() : 0.0;
        double lon = loc != null ? loc.getLongitude() : 0.0;
        float acc = loc != null ? loc.getAccuracy() : 0f;
        long ts = loc != null && loc.getTime() > 0L ? loc.getTime() : System.currentTimeMillis();

        SafeZoneStore.LocationSnapshot snap = new SafeZoneStore.LocationSnapshot(
                lat, lon, acc, ts, source, "", getBatteryPercent(ctx));
        SafeZoneStore.getInstance().saveLastLocation(snap);

        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        long peerId = cfg.getPairedPeerUserId();
        if (peerId != 0L) {
            String rid = requestId != null && !requestId.isEmpty() ? requestId : SafetyProtocolMessage.newRequestId();
            JSONObject payload = snap.toJson();
            try {
                payload.put("isReply", true);
            } catch (Throwable ignored) {
            }
            SafetyProtocolMessage msg = new SafetyProtocolMessage(
                    SafetyProtocolMessage.TAG_LOC,
                    rid,
                    SafetyProtocolMessage.ACTION_LOCATION_UPDATE,
                    cfg.getDeviceId(),
                    "",
                    System.currentTimeMillis(),
                    payload
            );
            TelegramSafetyTransceiver.getInstance().sendProtocolMessage(peerId, msg, false, true, false);
        }
    }

    public static void sendSosAlert(Context ctx) {
        Location loc = getBestLastKnownLocation(ctx);
        double lat = loc != null ? loc.getLatitude() : 0.0;
        double lon = loc != null ? loc.getLongitude() : 0.0;
        float acc = loc != null ? loc.getAccuracy() : 0f;
        long ts = System.currentTimeMillis();

        SafeZoneStore.LocationSnapshot snap = new SafeZoneStore.LocationSnapshot(
                lat, lon, acc, ts, "sos", "", getBatteryPercent(ctx));
        SafeZoneStore.getInstance().saveLastLocation(snap);

        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        long peerId = cfg.getPairedPeerUserId();
        if (peerId != 0L) {
            JSONObject payload = snap.toJson();
            try {
                payload.put("isReply", true);
                payload.put("deviceName", cfg.getDeviceName());
            } catch (Throwable ignored) {
            }
            SafetyProtocolMessage sos = new SafetyProtocolMessage(
                    SafetyProtocolMessage.TAG_SOS,
                    SafetyProtocolMessage.newRequestId(),
                    SafetyProtocolMessage.ACTION_SOS_ALERT,
                    cfg.getDeviceId(),
                    "",
                    ts,
                    payload
            );
            TelegramSafetyTransceiver.getInstance().sendProtocolMessage(peerId, sos, false, true, false);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startForegroundNotification();
        running = true;
        registerLocationUpdates();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (locationManager != null) {
            try {
                locationManager.removeUpdates(locationListener);
            } catch (Throwable ignored) {
            }
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void registerLocationUpdates() {
        if (!hasLocationPermission(this)) {
            stopSelf();
            return;
        }
        try {
            locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            if (locationManager == null) {
                return;
            }
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER, UPDATE_INTERVAL_MS, MIN_DISTANCE_METERS,
                        locationListener, Looper.getMainLooper());
            }
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(
                        LocationManager.NETWORK_PROVIDER, UPDATE_INTERVAL_MS, MIN_DISTANCE_METERS,
                        locationListener, Looper.getMainLooper());
            }
        } catch (Throwable ignored) {
        }
    }

    private void handleNewLocation(Location location) {
        if (location == null) {
            return;
        }
        double lat = location.getLatitude();
        double lon = location.getLongitude();
        float acc = location.getAccuracy();
        int battery = getBatteryPercent(this);

        SafeZoneStore store = SafeZoneStore.getInstance();
        List<SafeZoneStore.GeofenceEvent> events = store.evaluateGeofences(lat, lon);
        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        long peerId = cfg.getPairedPeerUserId();

        if (!events.isEmpty()) {
            for (SafeZoneStore.GeofenceEvent ev : events) {
                String src = ev.entered ? "geofence_enter" : "geofence_exit";
                SafeZoneStore.LocationSnapshot snap = new SafeZoneStore.LocationSnapshot(
                        lat, lon, acc, System.currentTimeMillis(), src, ev.zone.name, battery);
                store.saveLastLocation(snap);
                if (cfg.isChildDevice() && peerId != 0L) {
                    sendLocationPacket(peerId, cfg.getDeviceId(), snap);
                }
            }
            return;
        }

        SafeZoneStore.LocationSnapshot snap = new SafeZoneStore.LocationSnapshot(
                lat, lon, acc, System.currentTimeMillis(), "auto", "", battery);
        store.saveLastLocation(snap);

        long now = System.currentTimeMillis();
        if (cfg.isChildDevice()
                && peerId != 0L
                && ChildPolicyStore.getInstance().getPolicy().locationSharingEnabled
                && (now - lastAutoSentAtMs) >= AUTO_SEND_THROTTLE_MS) {
            lastAutoSentAtMs = now;
            sendLocationPacket(peerId, cfg.getDeviceId(), snap);
        }
    }

    private static void sendLocationPacket(long peerId, String deviceId, SafeZoneStore.LocationSnapshot snap) {
        JSONObject payload = snap.toJson();
        try {
            payload.put("isReply", true);
        } catch (Throwable ignored) {
        }
        SafetyProtocolMessage msg = new SafetyProtocolMessage(
                SafetyProtocolMessage.TAG_LOC,
                SafetyProtocolMessage.newRequestId(),
                SafetyProtocolMessage.ACTION_LOCATION_UPDATE,
                deviceId,
                "",
                System.currentTimeMillis(),
                payload
        );
        TelegramSafetyTransceiver.getInstance().sendProtocolMessage(peerId, msg, false, true, false);
    }

    private void startForegroundNotification() {
        ensureGuardChannel();
        Intent openIntent = new Intent(this, LaunchActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getActivity(this, NOTIF_LOCATION_ID, openIntent, flags);

        Notification notif = new NotificationCompat.Builder(this, AppMonitorService.CHANNEL_GUARD)
                .setSmallIcon(R.drawable.notification)
                .setContentTitle("App IS Running")
                .setContentText("nenogram is active connection with you")
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(pi)
                .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_LOCATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
        } else {
            startForeground(NOTIF_LOCATION_ID, notif);
        }
    }

    private void ensureGuardChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && nm.getNotificationChannel(AppMonitorService.CHANNEL_GUARD) == null) {
            NotificationChannel ch = new NotificationChannel(
                    AppMonitorService.CHANNEL_GUARD,
                    "Family Safety Guard",
                    NotificationManager.IMPORTANCE_LOW
            );
            ch.setDescription("Screen-time and app protection status");
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
    }
}
