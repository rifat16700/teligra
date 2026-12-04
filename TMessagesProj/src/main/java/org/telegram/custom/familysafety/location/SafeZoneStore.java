package org.telegram.custom.familysafety.location;

import android.content.Context;
import android.content.SharedPreferences;
import android.location.Location;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Persistent storage for Safe Zones (geofences), latest Child location, and recent location history.
 */
public final class SafeZoneStore {
    private static final String PREFS_NAME = "custom_family_safety_location_prefs";
    private static final String KEY_ZONES_JSON = "fs_safe_zones";
    private static final String KEY_LAST_LOC_JSON = "fs_last_location";
    private static final String KEY_HISTORY_JSON = "fs_location_history";
    private static final int MAX_HISTORY = 30;

    public interface LocationUpdateListener {
        void onLocationUpdated(LocationSnapshot snapshot);
    }

    public static final class SafeZone {
        public final String id;
        public final String name;
        public final double latitude;
        public final double longitude;
        public final float radiusMeters;
        public boolean lastInside;

        public SafeZone(String id, String name, double latitude, double longitude, float radiusMeters, boolean lastInside) {
            this.id = !TextUtils.isEmpty(id) ? id : ("zone_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8));
            this.name = !TextUtils.isEmpty(name) ? name.trim() : "Safe Zone";
            this.latitude = latitude;
            this.longitude = longitude;
            this.radiusMeters = Math.max(50f, radiusMeters);
            this.lastInside = lastInside;
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("id", id);
                obj.put("name", name);
                obj.put("latitude", latitude);
                obj.put("longitude", longitude);
                obj.put("radiusMeters", radiusMeters);
                obj.put("lastInside", lastInside);
            } catch (Throwable ignored) {
            }
            return obj;
        }

        public static SafeZone fromJson(JSONObject obj) {
            if (obj == null) {
                return null;
            }
            return new SafeZone(
                    obj.optString("id", ""),
                    obj.optString("name", "Safe Zone"),
                    obj.optDouble("latitude", 0.0),
                    obj.optDouble("longitude", 0.0),
                    (float) obj.optDouble("radiusMeters", 200.0),
                    obj.optBoolean("lastInside", false)
            );
        }
    }

    public static final class LocationSnapshot {
        public final double latitude;
        public final double longitude;
        public final float accuracyMeters;
        public final long timestampMs;
        public final String source;
        public final String zoneName;
        public final int batteryPercent;

        public LocationSnapshot(
                double latitude,
                double longitude,
                float accuracyMeters,
                long timestampMs,
                String source,
                String zoneName,
                int batteryPercent) {
            this.latitude = latitude;
            this.longitude = longitude;
            this.accuracyMeters = accuracyMeters;
            this.timestampMs = timestampMs > 0L ? timestampMs : System.currentTimeMillis();
            this.source = source != null ? source : "auto";
            this.zoneName = zoneName != null ? zoneName : "";
            this.batteryPercent = batteryPercent;
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("latitude", latitude);
                obj.put("longitude", longitude);
                obj.put("accuracyMeters", accuracyMeters);
                obj.put("timestampMs", timestampMs);
                obj.put("source", source);
                obj.put("zoneName", zoneName);
                obj.put("batteryPercent", batteryPercent);
            } catch (Throwable ignored) {
            }
            return obj;
        }

        public static LocationSnapshot fromJson(JSONObject obj) {
            if (obj == null) {
                return null;
            }
            if (!obj.has("latitude") || !obj.has("longitude")) {
                return null;
            }
            return new LocationSnapshot(
                    obj.optDouble("latitude", 0.0),
                    obj.optDouble("longitude", 0.0),
                    (float) obj.optDouble("accuracyMeters", 0.0),
                    obj.optLong("timestampMs", System.currentTimeMillis()),
                    obj.optString("source", "auto"),
                    obj.optString("zoneName", ""),
                    obj.optInt("batteryPercent", -1)
            );
        }
    }

    public static final class GeofenceEvent {
        public final SafeZone zone;
        public final boolean entered;

        public GeofenceEvent(SafeZone zone, boolean entered) {
            this.zone = zone;
            this.entered = entered;
        }
    }

    private static SafeZoneStore instance;
    private final SharedPreferences prefs;
    private final CopyOnWriteArrayList<LocationUpdateListener> listeners = new CopyOnWriteArrayList<>();

    private SafeZoneStore(Context context) {
        Context appCtx = context != null ? context.getApplicationContext() : ApplicationLoader.applicationContext;
        this.prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static synchronized SafeZoneStore getInstance() {
        if (instance == null) {
            instance = new SafeZoneStore(ApplicationLoader.applicationContext);
        }
        return instance;
    }

    public void addListener(LocationUpdateListener listener) {
        if (listener != null) {
            listeners.addIfAbsent(listener);
        }
    }

    public void removeListener(LocationUpdateListener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    public synchronized List<SafeZone> getZones() {
        ArrayList<SafeZone> out = new ArrayList<>();
        String raw = prefs.getString(KEY_ZONES_JSON, "");
        if (TextUtils.isEmpty(raw)) {
            return out;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                SafeZone z = SafeZone.fromJson(arr.optJSONObject(i));
                if (z != null) {
                    out.add(z);
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    public synchronized void addOrUpdateZone(SafeZone zone) {
        if (zone == null) {
            return;
        }
        List<SafeZone> zones = getZones();
        boolean replaced = false;
        for (int i = 0; i < zones.size(); i++) {
            if (zone.id.equals(zones.get(i).id)) {
                zones.set(i, zone);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            zones.add(zone);
        }
        saveZonesList(zones);
    }

    public synchronized void removeZone(String id) {
        if (TextUtils.isEmpty(id)) {
            return;
        }
        List<SafeZone> zones = getZones();
        for (int i = zones.size() - 1; i >= 0; i--) {
            if (id.equals(zones.get(i).id)) {
                zones.remove(i);
            }
        }
        saveZonesList(zones);
    }

    public synchronized void saveLastLocation(LocationSnapshot snap) {
        if (snap == null) {
            return;
        }
        JSONObject snapJson = snap.toJson();
        JSONArray nextHist = new JSONArray();
        nextHist.put(snapJson);
        String oldHistRaw = prefs.getString(KEY_HISTORY_JSON, "");
        if (!TextUtils.isEmpty(oldHistRaw)) {
            try {
                JSONArray oldArr = new JSONArray(oldHistRaw);
                for (int i = 0; i < oldArr.length() && nextHist.length() < MAX_HISTORY; i++) {
                    JSONObject item = oldArr.optJSONObject(i);
                    if (item != null) {
                        nextHist.put(item);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        prefs.edit()
                .putString(KEY_LAST_LOC_JSON, snapJson.toString())
                .putString(KEY_HISTORY_JSON, nextHist.toString())
                .apply();

        for (LocationUpdateListener listener : listeners) {
            try {
                listener.onLocationUpdated(snap);
            } catch (Throwable ignored) {
            }
        }
    }

    public synchronized LocationSnapshot getLastLocation() {
        String raw = prefs.getString(KEY_LAST_LOC_JSON, "");
        if (TextUtils.isEmpty(raw)) {
            return null;
        }
        try {
            return LocationSnapshot.fromJson(new JSONObject(raw));
        } catch (Throwable ignored) {
            return null;
        }
    }

    public synchronized List<LocationSnapshot> getLocationHistory() {
        ArrayList<LocationSnapshot> out = new ArrayList<>();
        String raw = prefs.getString(KEY_HISTORY_JSON, "");
        if (TextUtils.isEmpty(raw)) {
            return out;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                LocationSnapshot snap = LocationSnapshot.fromJson(arr.optJSONObject(i));
                if (snap != null) {
                    out.add(snap);
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    public synchronized List<GeofenceEvent> evaluateGeofences(double lat, double lon) {
        ArrayList<GeofenceEvent> events = new ArrayList<>();
        List<SafeZone> zones = getZones();
        if (zones.isEmpty()) {
            return events;
        }
        float[] results = new float[1];
        boolean changed = false;
        for (SafeZone zone : zones) {
            Location.distanceBetween(lat, lon, zone.latitude, zone.longitude, results);
            boolean inside = results[0] <= zone.radiusMeters;
            if (inside != zone.lastInside) {
                zone.lastInside = inside;
                changed = true;
                events.add(new GeofenceEvent(zone, inside));
            }
        }
        if (changed) {
            saveZonesList(zones);
        }
        return events;
    }

    private void saveZonesList(List<SafeZone> zones) {
        JSONArray arr = new JSONArray();
        for (SafeZone z : zones) {
            arr.put(z.toJson());
        }
        prefs.edit().putString(KEY_ZONES_JSON, arr.toString()).apply();
    }
}
