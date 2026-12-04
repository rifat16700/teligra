package org.telegram.custom.aicall;

import org.telegram.messenger.AndroidUtilities;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Holds structured chat messages, unique call serial ID (#nc-call-r),
 * and multi-stage AI/Owner handover summaries for the active call.
 */
public final class CallContextMemory {
    public static final String HIDDEN_TAG = "#nc-call-r";

    public static final class ChatEntry {
        public final String role; // "CALLER", "AI", "OWNER", "SYSTEM"
        public final String text;
        public final long timestampMs;
        public final String originalText;
        public final String originalLang;

        public ChatEntry(String role, String text, long timestampMs) {
            this(role, text, timestampMs, null, null);
        }

        public ChatEntry(String role, String text, long timestampMs, String originalText, String originalLang) {
            this.role = role;
            this.text = text;
            this.timestampMs = timestampMs;
            this.originalText = (originalText != null && !originalText.trim().isEmpty()) ? originalText : null;
            this.originalLang = (originalLang != null && !originalLang.trim().isEmpty()) ? originalLang : null;
        }
    }

    public interface ChatUpdateListener {
        void onChatUpdated();
    }

    private final CopyOnWriteArrayList<ChatEntry> entries = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<String> aiPhaseSummaries = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<String> ownerPhaseSummaries = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<ChatUpdateListener> listeners = new CopyOnWriteArrayList<>();

    private volatile String serialId = "";
    private volatile long peerUserId = 0L;
    private volatile String peerName = "Caller";
    private volatile int handoverCount = 0;
    private volatile int phaseStartIndex = 0;

    public synchronized void reset(long callId, long peerUserId, String peerName) {
        entries.clear();
        aiPhaseSummaries.clear();
        ownerPhaseSummaries.clear();
        handoverCount = 0;
        phaseStartIndex = 0;
        this.peerUserId = peerUserId;
        this.peerName = (peerName == null || peerName.trim().isEmpty()) ? "Caller" : peerName.trim();
        this.serialId = generateSerialId(callId, peerUserId);
        notifyListeners();
    }

    public static String generateSerialId(long callId, long peerUserId) {
        String datePart = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        long seed = callId != 0L ? Math.abs(callId) : (peerUserId != 0L ? Math.abs(peerUserId) : System.nanoTime());
        long tail = seed % 10000L;
        return String.format(Locale.US, "NCR-%s-%04d", datePart, tail);
    }

    public String getSerialId() {
        if (serialId == null || serialId.isEmpty()) {
            serialId = generateSerialId(0L, 0L);
        }
        return serialId;
    }

    public String getPeerName() {
        return peerName;
    }

    public int getHandoverCount() {
        return handoverCount;
    }

    public synchronized void addOrAppendEntry(String role, String text, boolean mergeWithLastSameRole) {
        addOrAppendTranslatedEntry(role, text, null, null, mergeWithLastSameRole);
    }

    public synchronized void addOrAppendTranslatedEntry(
            String role,
            String translatedText,
            String originalText,
            String originalLang,
            boolean mergeWithLastSameRole) {
        if (translatedText == null || translatedText.isEmpty())
            return;
        String cleanOrig = (originalText != null && !originalText.trim().isEmpty()
                && !originalText.trim().equalsIgnoreCase(translatedText.trim())) ? originalText : null;
        String cleanOrigLang = (cleanOrig != null && originalLang != null && !originalLang.trim().isEmpty())
                ? originalLang.trim() : null;

        if (mergeWithLastSameRole && !entries.isEmpty()) {
            int lastIdx = entries.size() - 1;
            ChatEntry last = entries.get(lastIdx);
            if (last.role.equals(role)) {
                long now = System.currentTimeMillis();
                String merged = mergeTokenText(last.text, translatedText, now - last.timestampMs);
                if (merged.trim().isEmpty())
                    return;

                String mergedOrig = last.originalText;
                if (cleanOrig != null) {
                    if (mergedOrig == null || mergedOrig.isEmpty()) {
                        mergedOrig = cleanOrig.trim();
                    } else {
                        mergedOrig = mergeTokenText(mergedOrig, cleanOrig, now - last.timestampMs);
                    }
                }
                String mergedLang = cleanOrigLang != null ? cleanOrigLang : last.originalLang;
                entries.set(lastIdx, new ChatEntry(role, merged, now, mergedOrig, mergedLang));
                notifyListeners();
                return;
            }
        }
        String clean = translatedText.trim();
        if (clean.isEmpty())
            return;
        entries.add(new ChatEntry(role, clean, System.currentTimeMillis(),
                cleanOrig != null ? cleanOrig.trim() : null, cleanOrigLang));
        notifyListeners();
    }

    private static String mergeTokenText(String prev, String next, long elapsedMs) {
        boolean gapPause = elapsedMs >= 1200L;
        boolean needsSpace = false;
        if (gapPause && !prev.isEmpty()
                && !Character.isWhitespace(prev.charAt(prev.length() - 1))) {
            char first = next.charAt(0);
            if (!Character.isWhitespace(first) && ".,?!।:;".indexOf(first) < 0) {
                needsSpace = true;
            }
        }
        return prev + (needsSpace ? " " : "") + next;
    }

    public synchronized void recordTakeOverFromAi(String externalSummary) {
        handoverCount++;
        String summary = (externalSummary != null && !externalSummary.trim().isEmpty())
                ? externalSummary.trim()
                : buildLocalPhaseSummary("AI Phase");
        if (!summary.isEmpty()) {
            aiPhaseSummaries.add(summary);
        }
        phaseStartIndex = entries.size();
        entries.add(
                new ChatEntry("SYSTEM", "Owner took over from AI · Local summary saved", System.currentTimeMillis()));
        notifyListeners();
    }

    public synchronized void recordHandoverToAi(String externalSummary) {
        handoverCount++;
        String summary = (externalSummary != null && !externalSummary.trim().isEmpty())
                ? externalSummary.trim()
                : buildLocalPhaseSummary("Owner Phase");
        if (!summary.isEmpty()) {
            ownerPhaseSummaries.add(summary);
        }
        phaseStartIndex = entries.size();
        entries.add(
                new ChatEntry("SYSTEM", "Returned call to AI with conversation context", System.currentTimeMillis()));
        notifyListeners();
    }

    public String buildHandoverContextPrompt(String ownerData) {
        AiCallConfig config = AiCallConfig.getInstance();
        String profileInstruction = config.getEffectiveProfileInstruction();
        String emotionInstruction = config.getEffectiveEmotionInstruction();

        StringBuilder sb = new StringBuilder();
        sb.append("You are answering a live Telegram voice call on behalf of the owner. ");
        sb.append("Speak naturally in polite Bengali/Banglish or the caller's language, keep replies concise, and follow the owner's information below.\n");
        sb.append("\n[Server-Side Speech Verification]\n");
        sb.append("You are on a live phone line that may have background noise, fan/traffic sounds, breathing, clicks, or silence. ");
        sb.append("ONLY respond when you hear actual intelligible human speech directed at you. ");
        sb.append("Completely ignore background noise, static, or silence—never hallucinate or invent speech. ");
        sb.append("If a human clearly speaks too softly or unclearly to understand, politely ask them once to repeat.\n");
        if (!profileInstruction.isEmpty()) {
            sb.append("\n[Role & Use-Case Profile: ").append(config.getProfileLabel()).append("]\n")
                    .append(profileInstruction).append("\n");
        }
        if (!emotionInstruction.isEmpty()) {
            sb.append("\n[Voice Emotion & Speaking Style]\n")
                    .append(emotionInstruction).append("\n");
        }
        String effectiveOwner = (ownerData != null && !ownerData.trim().isEmpty())
                ? ownerData.trim()
                : config.buildEffectiveOwnerContext();
        String liveStatus = config.getActiveLiveOwnerStatus();
        if (ownerData != null && !ownerData.trim().isEmpty() && !liveStatus.isEmpty()
                && !effectiveOwner.contains(liveStatus)) {
            effectiveOwner = effectiveOwner + "\n\n[Current Temporary Status (Active Now)]\n" + liveStatus;
        }
        if (!effectiveOwner.isEmpty()) {
            sb.append("\n[Owner Data (Primary)]\n").append(effectiveOwner).append("\n");
        } else {
            sb.append("\n[Owner Data (Primary)]\nThe owner is currently unavailable. Offer to take a message.\n");
        }
        if (peerUserId != 0L) {
            CallerProfileStore store = CallerProfileStore.getInstance();
            String callerData = store.getCallerData(peerUserId);
            if (!callerData.isEmpty()) {
                sb.append("\n[Caller Pinned Rules — STRICT for ").append(peerName).append("]\n").append(callerData).append("\n");
            }
            String autoProfile = store.getAutoProfile(peerUserId);
            if (!autoProfile.isEmpty()) {
                sb.append("\n[Caller Auto-Learned Facts for ").append(peerName).append("]\n").append(autoProfile).append("\n");
            }
            String rollingMemory = store.getRollingMemory(peerUserId);
            if (!rollingMemory.isEmpty()) {
                sb.append("\n[Optional Brief Past-Call Note (2-3 lines, use only if helpful)]\n").append(rollingMemory).append("\n");
            }
        }
        if (!aiPhaseSummaries.isEmpty()) {
            sb.append("\n[Previous AI Conversation Summary]\n");
            for (int i = 0; i < aiPhaseSummaries.size(); i++) {
                sb.append("- ").append(aiPhaseSummaries.get(i)).append("\n");
            }
        }
        if (!ownerPhaseSummaries.isEmpty()) {
            sb.append("\n[Owner Conversation Summary Before Handover]\n");
            for (int i = 0; i < ownerPhaseSummaries.size(); i++) {
                sb.append("- ").append(ownerPhaseSummaries.get(i)).append("\n");
            }
        }
        int start = Math.max(0, entries.size() - 12);
        if (start < entries.size()) {
            sb.append("\n[Recent Conversation]\n");
            for (int i = start; i < entries.size(); i++) {
                ChatEntry e = entries.get(i);
                if (!"SYSTEM".equals(e.role)) {
                    sb.append(e.role).append(": ").append(e.text).append("\n");
                }
            }
        }
        return sb.toString();
    }

    public String buildFullTranscriptText() {
        StringBuilder sb = new StringBuilder();
        for (ChatEntry e : entries) {
            sb.append("[").append(e.role).append("]: ").append(e.text).append("\n");
        }
        return sb.toString().trim();
    }

    public List<ChatEntry> getEntriesSnapshot() {
        return Collections.unmodifiableList(new ArrayList<>(entries));
    }

    public List<String> getAiPhaseSummaries() {
        return Collections.unmodifiableList(new ArrayList<>(aiPhaseSummaries));
    }

    public List<String> getOwnerPhaseSummaries() {
        return Collections.unmodifiableList(new ArrayList<>(ownerPhaseSummaries));
    }

    public void addListener(ChatUpdateListener listener) {
        if (listener != null) {
            listeners.addIfAbsent(listener);
        }
    }

    public void removeListener(ChatUpdateListener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    private void notifyListeners() {
        if (listeners.isEmpty())
            return;
        AndroidUtilities.runOnUIThread(() -> {
            for (ChatUpdateListener l : listeners) {
                try {
                    l.onChatUpdated();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private String buildLocalPhaseSummary(String label) {
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (int i = Math.max(0, phaseStartIndex); i < entries.size(); i++) {
            ChatEntry e = entries.get(i);
            if ("SYSTEM".equals(e.role))
                continue;
            if (count > 0)
                sb.append(" | ");
            sb.append(e.role).append(": ").append(e.text);
            count++;
            if (sb.length() > 450)
                break;
        }
        return count == 0 ? "" : (label + ": " + sb);
    }
}
