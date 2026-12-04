package org.telegram.custom.familysafety;

import android.content.Context;
import android.text.TextUtils;

import org.telegram.custom.familysafety.model.SafetyProtocolMessage;
import org.telegram.custom.familysafety.transport.TelegramSafetyTransceiver;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessageObject;

import java.util.Map;

/**
 * Minimal hook entry points connecting upstream Telegram hooks to Family Safety Phase 1.
 */
public final class FamilySafetyHooks {

    private FamilySafetyHooks() {}

    public static void ensureInitialized() {
        try {
            TelegramSafetyTransceiver.getInstance().ensureListening();
        } catch (Throwable ignored) {
        }
    }

    public static boolean shouldHideProtocolMessage(MessageObject obj) {
        if (obj == null) {
            return false;
        }
        if (SafetyProtocolMessage.isProtocolText(obj.messageText)
                || SafetyProtocolMessage.isProtocolText(obj.caption)) {
            return true;
        }
        return obj.messageOwner != null && SafetyProtocolMessage.isProtocolText(obj.messageOwner.message);
    }

    public static void onFcmWakeup(Context ctx, Map<String, String> data) {
        ensureInitialized();
        AndroidUtilities.runOnUIThread(() -> {
            try {
                TelegramSafetyTransceiver.getInstance().pollPairedPeerForMissedRequests();
            } catch (Throwable ignored) {
            }
        }, 700L);
    }

    public static String getSettingsSubtitle() {
        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        String role = cfg.getRole();
        if (FamilySafetyConfig.ROLE_NONE.equals(role)) {
            return "Setup";
        }
        String roleLabel = FamilySafetyConfig.ROLE_PARENT.equals(role) ? "Parent" : "Child";
        if (cfg.isPaused()) {
            return roleLabel + " · Paused";
        }
        if (cfg.getPairedPeerUserId() != 0L) {
            String peer = cfg.getPairedPeerName();
            return !TextUtils.isEmpty(peer) ? (roleLabel + " · " + peer) : (roleLabel + " · Paired");
        }
        return roleLabel + " · Unpaired";
    }
}
