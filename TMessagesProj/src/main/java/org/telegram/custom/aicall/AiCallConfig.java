package org.telegram.custom.aicall;

import android.content.Context;
import android.content.SharedPreferences;

import org.telegram.messenger.ApplicationLoader;

/**
 * Persistent configuration for the AI Auto-Answer & Composable Call system.
 * Includes 7 pre-built use-case profiles, all 30 Gemini Studio voices,
 * emotion/speaking-style presets, owner knowledge/instructions, and BYOK Gemini
 * Live settings.
 */
public final class AiCallConfig {
    private static final String PREFS_NAME = "custom_ai_call_prefs";
    private static final String KEY_AUTO_ANSWER_ENABLED = "auto_answer_enabled";
    private static final String KEY_RING_DELAY_SECONDS = "ring_delay_seconds";
    private static final String KEY_OWNER_DATA = "owner_data";
    private static final String KEY_AUTO_RECORD_SAVED = "auto_record_to_saved";
    private static final String KEY_ANONYMOUS_LISTEN_DEFAULT = "anonymous_listen_default";
    private static final String KEY_BACKGROUND_TRANSCRIPT = "background_transcript_enabled";
    private static final String KEY_AI_VIDEO_AVATAR = "ai_video_avatar_enabled";

    // BYOK Gemini Live WebSocket configuration (stored locally on user's device)
    private static final String KEY_API_KEY = "gemini_api_key";
    private static final String KEY_MODEL_ID = "gemini_model_id";
    private static final String KEY_API_VERSION = "gemini_api_version";
    private static final String KEY_VOICE_NAME = "gemini_voice_name";
    private static final String KEY_THINKING_LEVEL = "gemini_thinking_level";
    private static final String KEY_DUAL_MODEL_ENABLED = "dual_model_enabled";

    // Pre-built use-case profiles & emotion styling
    private static final String KEY_PROFILE_ID = "ai_profile_id";
    private static final String KEY_PROFILE_PROMPT_PREFIX = "ai_profile_prompt_";
    private static final String KEY_EMOTION_ID = "ai_emotion_id";
    private static final String KEY_CUSTOM_EMOTION = "ai_custom_emotion";

    // Smart Auto-Answer Filter, Busy Timer & 3-Layer Owner Memory
    private static final String KEY_CALL_FILTER_MODE = "ai_call_filter_mode";
    private static final String KEY_VIP_USER_IDS = "ai_vip_user_ids";
    private static final String KEY_BUSY_UNTIL_MS = "ai_busy_until_ms";
    private static final String KEY_LIVE_OWNER_STATUS = "ai_live_owner_status";
    private static final String KEY_LIVE_OWNER_STATUS_EXPIRES_MS = "ai_live_owner_status_expires_ms";
    private static final String KEY_PENDING_OWNER_SUGGESTION = "ai_pending_owner_suggestion";

    public static final String FILTER_EVERYONE = "all";
    public static final String FILTER_UNKNOWN_ONLY = "unknown";
    public static final String FILTER_EXCEPT_VIP = "except_vip";

    public static final String[] FILTER_IDS = {
            FILTER_EVERYONE, FILTER_UNKNOWN_ONLY, FILTER_EXCEPT_VIP
    };

    public static final String[] FILTER_LABELS = {
            "Everyone",
            "Unknown Callers Only (Not in Contacts)",
            "Everyone Except VIP Contacts"
    };

    public static final int MIN_RING_DELAY_SECONDS = 0;
    public static final int MAX_RING_DELAY_SECONDS = 60;
    public static final int DEFAULT_RING_DELAY_SECONDS = 10;

    public static final String[] MODEL_IDS = {
            "gemini-3.8-live",
            "gemini-3.8-live-extended-thinking",
            "gemini-3.5-transcribe-live",
            "gemini-3.5-live-translate-preview",
            "gemini-3.1-flash-live-preview",
            "gemini-2.5-flash-native-audio-preview-12-2025"
    };

    public static final String[] MODEL_LABELS = {
            "Gemini 3.8 Live (Recommended)",
            "Gemini 3.8 Live Extended Thinking",
            "Gemini 3.5 Transcribe Live",
            "Gemini 3.5 Live Translate",
            "Gemini 3 Flash Live",
            "Gemini 2.5 Flash Native Audio (Affective)"
    };

    public static final String[] VOICE_NAMES = {
            "Sulafat", "Achird", "Kore", "Vindemiatrix", "Zubenelgenubi",
            "Sadachbia", "Puck", "Zephyr", "Charon", "Fenrir",
            "Aoede", "Leda", "Orus", "Callirrhoe", "Autonoe",
            "Enceladus", "Iapetus", "Umbriel", "Algieba", "Despina",
            "Erinome", "Algenib", "Rasalgethi", "Laomedeia", "Achernar",
            "Alnilam", "Schedar", "Gacrux", "Pulcherrima", "Sadaltager"
    };

    public static final String[] VOICE_LABELS = {
            "Sulafat — Warm", "Achird — Friendly", "Kore — Firm", "Vindemiatrix — Gentle", "Zubenelgenubi — Casual",
            "Sadachbia — Lively", "Puck — Upbeat", "Zephyr — Bright", "Charon — Informative", "Fenrir — Excitable",
            "Aoede — Breezy", "Leda — Youthful", "Orus — Firm", "Callirrhoe — Easy-going", "Autonoe — Bright",
            "Enceladus — Breathy", "Iapetus — Clear", "Umbriel — Easy-going", "Algieba — Smooth", "Despina — Smooth",
            "Erinome — Clear", "Algenib — Gravelly", "Rasalgethi — Informative", "Laomedeia — Upbeat",
            "Achernar — Soft",
            "Alnilam — Firm", "Schedar — Even", "Gacrux — Mature", "Pulcherrima — Forward", "Sadaltager — Knowledgeable"
    };

    public static final String[] PROFILE_IDS = {
            "personal", "business", "busy", "support", "family", "privacy", "custom"
    };

    public static final String[] PROFILE_LABELS = {
            "Personal Assistant",
            "Business / Receptionist",
            "Busy / Driving / Meeting",
            "Customer Support / Sales",
            "Friends & Family (Casual)",
            "Strict Privacy / Screening",
            "Custom Profile"
    };

    public static final String[] PROFILE_PROMPTS = {
            "Act as the owner's polite personal assistant. Greet warmly, explain availability from Owner Data, and offer to take a clear message.",
            "Act as a courteous business receptionist. Speak professionally, answer inquiries strictly using Owner Data, and collect caller name, company, and callback reason.",
            "The owner is currently busy, driving, or in a meeting. Keep answers under 15 seconds, ask if it is urgent, and promise a callback.",
            "Act as a helpful customer support and sales assistant. Be upbeat, answer product or service questions using Owner Data, and note follow-up requests.",
            "Speak like a friendly, natural human speaking to friends or family. Keep it relaxed, warm, and conversational while sharing the owner's status.",
            "Be polite yet cautious with unknown callers. Do not share private personal details unless the caller clearly identifies themselves and their purpose.",
            ""
    };

    public static final String[] PROFILE_DEFAULT_VOICES = {
            "Sulafat", "Kore", "Charon", "Achird", "Zubenelgenubi", "Orus", "Sulafat"
    };

    public static final String[] PROFILE_DEFAULT_EMOTIONS = {
            "warm", "professional", "concise", "friendly", "casual", "professional", "warm"
    };

    public static final String[] EMOTION_IDS = {
            "warm", "friendly", "professional", "empathetic", "energetic", "casual", "concise", "custom"
    };

    public static final String[] EMOTION_LABELS = {
            "Natural & Warm",
            "Friendly & Cheerful",
            "Calm & Professional",
            "Empathetic & Soft",
            "Energetic & Lively",
            "Relaxed & Human Casual",
            "Serious & Concise",
            "Custom Emotion Style..."
    };

    public static final String[] EMOTION_INSTRUCTIONS = {
            "Speak with genuine warmth, natural human rhythm, soft pauses, and polite emotional inflection—never robotic.",
            "Sound genuinely cheerful, smiling, welcoming, and upbeat while keeping responses natural and concise.",
            "Use a calm, steady, confident, and polished professional tone with clear pacing.",
            "Use a gentle, caring, empathetic tone—soften your voice if the caller sounds stressed or upset.",
            "Sound lively, enthusiastic, and expressive with natural energy in your delivery.",
            "Speak casually and effortlessly like a close friend—natural pauses, relaxed phrasing, zero stiffness.",
            "Keep your tone serious, direct, respectful, and ultra-concise with no filler.",
            ""
    };

    public static final String[] API_VERSIONS = {
            "v1beta", "v1alpha"
    };

    // Gemini 3.5 Live Transcribe & Live Translate configuration
    public static final String MODEL_LIVE_TRANSLATE = "gemini-3.5-live-translate-preview";
    public static final String MODEL_LIVE_TRANSCRIBE = "gemini-3.5-transcribe-live";
    private static final String KEY_TRANSCRIPT_LANG_CODE = "ai_transcript_lang_code";

    public static final String[] TRANSCRIPT_LANG_CODES = {
            "bn", "en", "hi", "ar", "ur", "es", "fr", "auto"
    };

    public static final String[] TRANSCRIPT_LANG_LABELS = {
            "বাংলা (Bengali)",
            "English",
            "हिन्दी (Hindi)",
            "العربية (Arabic)",
            "اردو (Urdu)",
            "Español",
            "Français",
            "Original (No Translation)"
    };

    private static AiCallConfig instance;
    private final SharedPreferences prefs;

    private AiCallConfig(Context context) {
        Context appContext = context != null ? context.getApplicationContext() : ApplicationLoader.applicationContext;
        this.prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static synchronized AiCallConfig getInstance() {
        if (instance == null) {
            instance = new AiCallConfig(ApplicationLoader.applicationContext);
        }
        return instance;
    }

    public boolean isAutoAnswerEnabled() {
        return prefs.getBoolean(KEY_AUTO_ANSWER_ENABLED, false);
    }

    public void setAutoAnswerEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_AUTO_ANSWER_ENABLED, enabled).apply();
        AiStatusWidgetProvider.refreshAll(ApplicationLoader.applicationContext);
    }

    public int getRingDelaySeconds() {
        int val = prefs.getInt(KEY_RING_DELAY_SECONDS, DEFAULT_RING_DELAY_SECONDS);
        return clampRingDelay(val);
    }

    public void setRingDelaySeconds(int seconds) {
        prefs.edit().putInt(KEY_RING_DELAY_SECONDS, clampRingDelay(seconds)).apply();
    }

    public String getOwnerData() {
        return prefs.getString(KEY_OWNER_DATA, "");
    }

    public void setOwnerData(String ownerData) {
        prefs.edit().putString(KEY_OWNER_DATA, ownerData == null ? "" : ownerData).apply();
    }

    public String getTranscriptLanguageCode() {
        String code = prefs.getString(KEY_TRANSCRIPT_LANG_CODE, "bn");
        return (code == null || code.trim().isEmpty()) ? "bn" : code.trim();
    }

    public void setTranscriptLanguageCode(String code) {
        String clean = (code == null || code.trim().isEmpty()) ? "bn" : code.trim();
        prefs.edit().putString(KEY_TRANSCRIPT_LANG_CODE, clean).apply();
    }

    public String getTranscriptLanguageLabel() {
        String code = getTranscriptLanguageCode();
        for (int i = 0; i < TRANSCRIPT_LANG_CODES.length; i++) {
            if (TRANSCRIPT_LANG_CODES[i].equalsIgnoreCase(code)) {
                return TRANSCRIPT_LANG_LABELS[i];
            }
        }
        return code;
    }

    public boolean isLiveTranslationEnabled() {
        return !"auto".equalsIgnoreCase(getTranscriptLanguageCode());
    }

    public boolean isAutoRecordToSavedMessages() {
        return prefs.getBoolean(KEY_AUTO_RECORD_SAVED, true);
    }

    public void setAutoRecordToSavedMessages(boolean enabled) {
        prefs.edit().putBoolean(KEY_AUTO_RECORD_SAVED, enabled).apply();
    }

    public boolean isAnonymousListenDefault() {
        return prefs.getBoolean(KEY_ANONYMOUS_LISTEN_DEFAULT, false);
    }

    public void setAnonymousListenDefault(boolean enabled) {
        prefs.edit().putBoolean(KEY_ANONYMOUS_LISTEN_DEFAULT, enabled).apply();
    }

    public boolean isBackgroundTranscriptEnabled() {
        return prefs.getBoolean(KEY_BACKGROUND_TRANSCRIPT, true);
    }

    public void setBackgroundTranscriptEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_BACKGROUND_TRANSCRIPT, enabled).apply();
    }

    public boolean isAiVideoAvatarEnabled() {
        return prefs.getBoolean(KEY_AI_VIDEO_AVATAR, true);
    }

    public void setAiVideoAvatarEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_AI_VIDEO_AVATAR, enabled).apply();
    }

    public String getApiKey() {
        return prefs.getString(KEY_API_KEY, "");
    }

    public void setApiKey(String apiKey) {
        prefs.edit().putString(KEY_API_KEY, apiKey == null ? "" : apiKey.trim()).apply();
    }

    public String getModelId() {
        String id = prefs.getString(KEY_MODEL_ID, MODEL_IDS[0]);
        return (id == null || id.trim().isEmpty()) ? MODEL_IDS[0] : id.trim();
    }

    public void setModelId(String modelId) {
        String value = (modelId == null || modelId.trim().isEmpty()) ? MODEL_IDS[0] : modelId.trim();
        prefs.edit().putString(KEY_MODEL_ID, value).apply();
    }

    public String getApiVersion() {
        String ver = prefs.getString(KEY_API_VERSION, "v1beta");
        return "v1alpha".equals(ver) ? "v1alpha" : "v1beta";
    }

    public void setApiVersion(String apiVersion) {
        prefs.edit().putString(KEY_API_VERSION, "v1alpha".equals(apiVersion) ? "v1alpha" : "v1beta").apply();
    }

    public String getVoiceName() {
        String voice = prefs.getString(KEY_VOICE_NAME, "Sulafat");
        return (voice == null || voice.trim().isEmpty()) ? "Sulafat" : voice.trim();
    }

    public void setVoiceName(String voiceName) {
        String value = (voiceName == null || voiceName.trim().isEmpty()) ? "Sulafat" : voiceName.trim();
        prefs.edit().putString(KEY_VOICE_NAME, value).apply();
    }

    public String getVoiceDisplayLabel(String voiceName) {
        for (int i = 0; i < VOICE_NAMES.length; i++) {
            if (VOICE_NAMES[i].equals(voiceName)) {
                return VOICE_LABELS[i];
            }
        }
        return voiceName;
    }

    public String getThinkingLevel() {
        String level = prefs.getString(KEY_THINKING_LEVEL, "OFF");
        if ("LOW".equals(level) || "HIGH".equals(level))
            return level;
        return "OFF";
    }

    public void setThinkingLevel(String level) {
        String value = ("LOW".equals(level) || "HIGH".equals(level)) ? level : "OFF";
        prefs.edit().putString(KEY_THINKING_LEVEL, value).apply();
    }

    public boolean isDualModelEnabled() {
        return prefs.getBoolean(KEY_DUAL_MODEL_ENABLED, true);
    }

    public void setDualModelEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_DUAL_MODEL_ENABLED, enabled).apply();
    }

    public String getProfileId() {
        String id = prefs.getString(KEY_PROFILE_ID, PROFILE_IDS[0]);
        return (id == null || id.trim().isEmpty()) ? PROFILE_IDS[0] : id.trim();
    }

    public void applyUseCaseProfile(String profileId) {
        int idx = 0;
        for (int i = 0; i < PROFILE_IDS.length; i++) {
            if (PROFILE_IDS[i].equals(profileId)) {
                idx = i;
                break;
            }
        }
        SharedPreferences.Editor ed = prefs.edit().putString(KEY_PROFILE_ID, PROFILE_IDS[idx]);
        if (!"custom".equals(PROFILE_IDS[idx])) {
            ed.putString(KEY_VOICE_NAME, PROFILE_DEFAULT_VOICES[idx]);
            ed.putString(KEY_EMOTION_ID, PROFILE_DEFAULT_EMOTIONS[idx]);
        }
        ed.apply();
    }

    public String getProfileLabel() {
        String id = getProfileId();
        for (int i = 0; i < PROFILE_IDS.length; i++) {
            if (PROFILE_IDS[i].equals(id))
                return PROFILE_LABELS[i];
        }
        return PROFILE_LABELS[0];
    }

    public String getDefaultProfileInstruction(String profileId) {
        for (int i = 0; i < PROFILE_IDS.length; i++) {
            if (PROFILE_IDS[i].equals(profileId))
                return PROFILE_PROMPTS[i];
        }
        return PROFILE_PROMPTS[0];
    }

    public String getProfileInstruction(String profileId) {
        String id = (profileId == null || profileId.trim().isEmpty()) ? PROFILE_IDS[0] : profileId.trim();
        String custom = prefs.getString(KEY_PROFILE_PROMPT_PREFIX + id, "");
        if (!custom.trim().isEmpty()) {
            return custom.trim();
        }
        return getDefaultProfileInstruction(id);
    }

    public void setProfileInstruction(String profileId, String instruction) {
        String id = (profileId == null || profileId.trim().isEmpty()) ? PROFILE_IDS[0] : profileId.trim();
        prefs.edit().putString(KEY_PROFILE_PROMPT_PREFIX + id, instruction == null ? "" : instruction.trim()).apply();
    }

    public void resetProfileInstruction(String profileId) {
        String id = (profileId == null || profileId.trim().isEmpty()) ? PROFILE_IDS[0] : profileId.trim();
        prefs.edit().remove(KEY_PROFILE_PROMPT_PREFIX + id).apply();
    }

    public boolean hasCustomProfileInstruction(String profileId) {
        String id = (profileId == null || profileId.trim().isEmpty()) ? PROFILE_IDS[0] : profileId.trim();
        return !prefs.getString(KEY_PROFILE_PROMPT_PREFIX + id, "").trim().isEmpty();
    }

    public String getEffectiveProfileInstruction() {
        return getProfileInstruction(getProfileId());
    }

    public String getEmotionId() {
        String id = prefs.getString(KEY_EMOTION_ID, EMOTION_IDS[0]);
        return (id == null || id.trim().isEmpty()) ? EMOTION_IDS[0] : id.trim();
    }

    public void setEmotionId(String emotionId) {
        String val = (emotionId == null || emotionId.trim().isEmpty()) ? EMOTION_IDS[0] : emotionId.trim();
        prefs.edit().putString(KEY_EMOTION_ID, val).apply();
    }

    public String getCustomEmotion() {
        return prefs.getString(KEY_CUSTOM_EMOTION, "");
    }

    public void setCustomEmotion(String customEmotion) {
        prefs.edit().putString(KEY_CUSTOM_EMOTION, customEmotion == null ? "" : customEmotion.trim()).apply();
    }

    public String getEmotionLabel() {
        String id = getEmotionId();
        if ("custom".equals(id)) {
            String custom = getCustomEmotion();
            return custom.isEmpty() ? "Custom"
                    : ("Custom: " + (custom.length() > 22 ? custom.substring(0, 22) + "..." : custom));
        }
        for (int i = 0; i < EMOTION_IDS.length; i++) {
            if (EMOTION_IDS[i].equals(id))
                return EMOTION_LABELS[i];
        }
        return EMOTION_LABELS[0];
    }

    public String getEffectiveEmotionInstruction() {
        String id = getEmotionId();
        if ("custom".equals(id)) {
            return getCustomEmotion();
        }
        for (int i = 0; i < EMOTION_IDS.length; i++) {
            if (EMOTION_IDS[i].equals(id))
                return EMOTION_INSTRUCTIONS[i];
        }
        return EMOTION_INSTRUCTIONS[0];
    }

    public void applyModelPreset(String modelId) {
        String target = (modelId == null || modelId.trim().isEmpty()) ? MODEL_IDS[0] : modelId.trim();
        boolean isExtendedThinking = "gemini-3.8-live-extended-thinking".equals(target);
        prefs.edit()
                .putString(KEY_MODEL_ID, target)
                .putString(KEY_API_VERSION, isExtendedThinking ? "v1alpha" : "v1beta")
                .putString(KEY_THINKING_LEVEL, isExtendedThinking ? "HIGH" : "OFF")
                .apply();
    }

    public String getPresetLabelForModel(String modelId) {
        if (modelId == null)
            return "Custom";
        for (int i = 0; i < MODEL_IDS.length; i++) {
            if (MODEL_IDS[i].equals(modelId)) {
                return MODEL_LABELS[i];
            }
        }
        return modelId;
    }

    public static int clampRingDelay(int seconds) {
        if (seconds < MIN_RING_DELAY_SECONDS)
            return MIN_RING_DELAY_SECONDS;
        if (seconds > MAX_RING_DELAY_SECONDS)
            return MAX_RING_DELAY_SECONDS;
        return seconds;
    }

    public String getCallFilterMode() {
        String m = prefs.getString(KEY_CALL_FILTER_MODE, FILTER_EVERYONE);
        if (FILTER_UNKNOWN_ONLY.equals(m) || FILTER_EXCEPT_VIP.equals(m)) {
            return m;
        }
        return FILTER_EVERYONE;
    }

    public void setCallFilterMode(String mode) {
        String val = (FILTER_UNKNOWN_ONLY.equals(mode) || FILTER_EXCEPT_VIP.equals(mode)) ? mode : FILTER_EVERYONE;
        prefs.edit().putString(KEY_CALL_FILTER_MODE, val).apply();
    }

    public String getCallFilterLabel() {
        String m = getCallFilterMode();
        for (int i = 0; i < FILTER_IDS.length; i++) {
            if (FILTER_IDS[i].equals(m)) return FILTER_LABELS[i];
        }
        return FILTER_LABELS[0];
    }

    public synchronized boolean isVipUser(long userId) {
        if (userId == 0L) return false;
        String raw = prefs.getString(KEY_VIP_USER_IDS, "");
        if (raw.isEmpty()) return false;
        String target = String.valueOf(userId);
        for (String part : raw.split(",")) {
            if (target.equals(part.trim())) return true;
        }
        return false;
    }

    public synchronized void setVipUser(long userId, boolean vip) {
        if (userId == 0L) return;
        String raw = prefs.getString(KEY_VIP_USER_IDS, "");
        java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
        if (!raw.isEmpty()) {
            for (String p : raw.split(",")) {
                String t = p.trim();
                if (!t.isEmpty()) set.add(t);
            }
        }
        String target = String.valueOf(userId);
        if (vip) set.add(target);
        else set.remove(target);
        StringBuilder sb = new StringBuilder();
        for (String s : set) {
            if (sb.length() > 0) sb.append(',');
            sb.append(s);
        }
        prefs.edit().putString(KEY_VIP_USER_IDS, sb.toString()).apply();
    }

    public synchronized int getVipCount() {
        String raw = prefs.getString(KEY_VIP_USER_IDS, "");
        if (raw.trim().isEmpty()) return 0;
        int c = 0;
        for (String p : raw.split(",")) {
            if (!p.trim().isEmpty()) c++;
        }
        return c;
    }

    public void setBusyMode(String statusText, long durationMs) {
        long until = durationMs > 0L ? (System.currentTimeMillis() + durationMs) : 0L;
        SharedPreferences.Editor ed = prefs.edit().putLong(KEY_BUSY_UNTIL_MS, until);
        if (statusText != null && !statusText.trim().isEmpty() && durationMs > 0L) {
            ed.putString(KEY_LIVE_OWNER_STATUS, statusText.trim())
              .putLong(KEY_LIVE_OWNER_STATUS_EXPIRES_MS, until);
        }
        ed.apply();
        AiStatusWidgetProvider.refreshAll(ApplicationLoader.applicationContext);
    }

    public void clearBusyMode() {
        prefs.edit()
                .putLong(KEY_BUSY_UNTIL_MS, 0L)
                .putString(KEY_LIVE_OWNER_STATUS, "")
                .putLong(KEY_LIVE_OWNER_STATUS_EXPIRES_MS, 0L)
                .apply();
        AiStatusWidgetProvider.refreshAll(ApplicationLoader.applicationContext);
    }

    public boolean isBusyModeActive() {
        long until = prefs.getLong(KEY_BUSY_UNTIL_MS, 0L);
        if (until <= 0L) return false;
        if (System.currentTimeMillis() > until) {
            prefs.edit().putLong(KEY_BUSY_UNTIL_MS, 0L).apply();
            return false;
        }
        return true;
    }

    public long getBusyRemainingMinutes() {
        long until = prefs.getLong(KEY_BUSY_UNTIL_MS, 0L);
        long rem = until - System.currentTimeMillis();
        if (rem <= 0L) return 0L;
        return Math.max(1L, (rem + 59999L) / 60000L);
    }

    public boolean getEffectiveAutoAnswerEnabled() {
        return isAutoAnswerEnabled() || isBusyModeActive();
    }

    public void setLiveOwnerStatus(String status, long durationMs) {
        String clean = status == null ? "" : status.trim();
        long expires = (!clean.isEmpty() && durationMs > 0L) ? (System.currentTimeMillis() + durationMs) : 0L;
        prefs.edit()
                .putString(KEY_LIVE_OWNER_STATUS, clean)
                .putLong(KEY_LIVE_OWNER_STATUS_EXPIRES_MS, expires)
                .apply();
        AiStatusWidgetProvider.refreshAll(ApplicationLoader.applicationContext);
    }

    public String getActiveLiveOwnerStatus() {
        String status = prefs.getString(KEY_LIVE_OWNER_STATUS, "");
        long expires = prefs.getLong(KEY_LIVE_OWNER_STATUS_EXPIRES_MS, 0L);
        if (status.trim().isEmpty() || expires <= 0L || System.currentTimeMillis() > expires) {
            return "";
        }
        return status.trim();
    }

    public String getPendingOwnerSuggestion() {
        return prefs.getString(KEY_PENDING_OWNER_SUGGESTION, "");
    }

    public void setPendingOwnerSuggestion(String suggestion) {
        prefs.edit().putString(KEY_PENDING_OWNER_SUGGESTION, suggestion == null ? "" : suggestion.trim()).apply();
    }

    public synchronized void approvePendingOwnerSuggestion() {
        String pending = getPendingOwnerSuggestion();
        if (pending.isEmpty()) return;
        String current = getOwnerData().trim();
        String updated = current.isEmpty() ? pending : (current + "\n• " + pending);
        prefs.edit()
                .putString(KEY_OWNER_DATA, updated)
                .putString(KEY_PENDING_OWNER_SUGGESTION, "")
                .apply();
    }

    public String buildEffectiveOwnerContext() {
        String core = getOwnerData().trim();
        String live = getActiveLiveOwnerStatus();
        if (live.isEmpty()) return core;
        if (core.isEmpty()) return "[Current Temporary Status]\n" + live;
        return core + "\n\n[Current Temporary Status (Active Now)]\n" + live;
    }
}
