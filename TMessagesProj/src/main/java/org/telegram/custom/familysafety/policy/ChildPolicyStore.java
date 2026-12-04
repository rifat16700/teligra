package org.telegram.custom.familysafety.policy;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import org.json.JSONObject;
import org.telegram.custom.familysafety.FamilySafetyConfig;
import org.telegram.messenger.ApplicationLoader;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Persistent store for the active ChildPolicyProfile with change notifications.
 */
public final class ChildPolicyStore {
    private static final String PREFS_NAME = "custom_family_safety_policy_prefs";
    private static final String KEY_POLICY_JSON = "fs_policy_json";

    public interface PolicyChangeListener {
        void onPolicyChanged(ChildPolicyProfile policy);
    }

    private static ChildPolicyStore instance;
    private final SharedPreferences prefs;
    private final CopyOnWriteArrayList<PolicyChangeListener> listeners = new CopyOnWriteArrayList<>();

    private ChildPolicyStore(Context context) {
        Context appCtx = context != null ? context.getApplicationContext() : ApplicationLoader.applicationContext;
        this.prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static synchronized ChildPolicyStore getInstance() {
        if (instance == null) {
            instance = new ChildPolicyStore(ApplicationLoader.applicationContext);
        }
        return instance;
    }

    public void addListener(PolicyChangeListener listener) {
        if (listener != null) {
            listeners.addIfAbsent(listener);
        }
    }

    public void removeListener(PolicyChangeListener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    public synchronized ChildPolicyProfile getPolicy() {
        String raw = prefs.getString(KEY_POLICY_JSON, "");
        if (TextUtils.isEmpty(raw)) {
            return ChildPolicyProfile.defaultForTier(FamilySafetyConfig.getInstance().getAgeTier());
        }
        try {
            return ChildPolicyProfile.fromJson(new JSONObject(raw));
        } catch (Throwable ignored) {
            return ChildPolicyProfile.defaultForTier(FamilySafetyConfig.getInstance().getAgeTier());
        }
    }

    public synchronized void savePolicy(ChildPolicyProfile policy) {
        ChildPolicyProfile target = policy != null
                ? policy
                : ChildPolicyProfile.defaultForTier(FamilySafetyConfig.getInstance().getAgeTier());
        FamilySafetyConfig.getInstance().setAgeTier(target.ageTier);
        prefs.edit().putString(KEY_POLICY_JSON, target.toJson().toString()).apply();
        notifyListeners(target);
    }

    public synchronized ChildPolicyProfile applyAppBlockToggle(String packageName, boolean blocked) {
        ChildPolicyProfile updated = getPolicy().withBlockedPackageToggled(packageName, blocked);
        savePolicy(updated);
        return updated;
    }

    public synchronized ChildPolicyProfile applyDowntime(boolean enabled, String start, String end) {
        ChildPolicyProfile updated = getPolicy().withDowntime(enabled, start, end);
        savePolicy(updated);
        return updated;
    }

    public synchronized ChildPolicyProfile applyWebFilter(boolean enabled, boolean strict) {
        ChildPolicyProfile updated = getPolicy().withWebFilter(enabled, strict);
        savePolicy(updated);
        return updated;
    }

    public synchronized ChildPolicyProfile applyBlockedDomainToggle(String domain, boolean blocked) {
        ChildPolicyProfile updated = getPolicy().withBlockedDomainToggled(domain, blocked);
        savePolicy(updated);
        return updated;
    }

    public synchronized ChildPolicyProfile applyNotificationAlerts(boolean enabled) {
        ChildPolicyProfile updated = getPolicy().withNotificationAlerts(enabled);
        savePolicy(updated);
        return updated;
    }

    public synchronized ChildPolicyProfile resetForTier(String tier) {
        ChildPolicyProfile fresh = ChildPolicyProfile.defaultForTier(tier);
        savePolicy(fresh);
        return fresh;
    }

    private void notifyListeners(ChildPolicyProfile policy) {
        for (PolicyChangeListener listener : listeners) {
            try {
                listener.onPolicyChanged(policy);
            } catch (Throwable ignored) {
            }
        }
    }
}
