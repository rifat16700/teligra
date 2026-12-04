package org.telegram.custom.aicall;

import android.graphics.Bitmap;
import android.util.Base64;
import android.view.View;

import com.neovisionaries.ws.client.WebSocket;
import com.neovisionaries.ws.client.WebSocketAdapter;
import com.neovisionaries.ws.client.WebSocketException;
import com.neovisionaries.ws.client.WebSocketFactory;
import com.neovisionaries.ws.client.WebSocketFrame;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.custom.utils.CustomLogger;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.Components.voip.VoIPTextureView;

import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Dual-Model Live Voice + Full-Call Transcriber Orchestrator:
 *
 * 1. Direct Speaker Voice Live WebSocket (user-selected model e.g.
 * gemini-3.8-live):
 * Streams caller 16 kHz PCM in 40ms batches directly during AI_HANDLING so
 * voice
 * replies stay ultra-fast (~0.8-1.5s) with outputAudioTranscription + video
 * Q&A.
 *
 * 2. Dedicated Parallel Transcribe WebSocket (gemini-3.5-transcribe-live,
 * TEXT-only,
 * WITHOUT systemInstruction override):
 * Runs continuously for BOTH AI calls and Normal/Owner calls so the live chat
 * overlay and post-call summary always receive complete, accurate transcripts.
 * During Owner/Normal calls, caller + owner 16 kHz mono frames are mixed 1:1
 * in-place at real-time speed before sending so speech is never 2x-garbled.
 */
public final class DualModelOrchestrator implements AiSessionProvider {
    private static final String TAG = "DualModelOrchestrator";
    public static final String OWNER_LISTENER_MODEL_ID = "gemini-2.5-flash-native-audio-preview-12-2025";
    public static final String TRANSLATE_MODEL_ID = AiCallConfig.MODEL_LIVE_TRANSLATE;
    public static final String TRANSCRIBE_LIVE_MODEL_ID = AiCallConfig.MODEL_LIVE_TRANSCRIBE;
    public static final String TRANSCRIBE_MODEL_ID = OWNER_LISTENER_MODEL_ID;

    private static final int GEMINI_INPUT_RATE = 16000;
    private static final int GEMINI_DEFAULT_OUTPUT_RATE = 24000;
    private static final int CHUNK_BATCH_BYTES_16K = 1280; // 40ms at 16 kHz mono 16-bit
    private static final int MAX_INPUT_QUEUE = 100;
    private static final Pattern RATE_PATTERN = Pattern.compile("rate=(\\d+)", Pattern.CASE_INSENSITIVE);

    private static final class PcmChunk {
        final byte[] data;
        final int sampleRate;
        final int channels;

        PcmChunk(byte[] data, int sampleRate, int channels) {
            this.data = data;
            this.sampleRate = sampleRate;
            this.channels = channels;
        }
    }

    private final CallContextMemory memory;
    private final LinkedBlockingQueue<PcmChunk> speakerInputQueue = new LinkedBlockingQueue<>(MAX_INPUT_QUEUE);
    private final LinkedBlockingQueue<PcmChunk> transcribeInputQueue = new LinkedBlockingQueue<>(MAX_INPUT_QUEUE);

    private volatile boolean active = false;
    private volatile boolean speakerSetupComplete = false;
    private volatile boolean transcribeSetupComplete = false;
    private volatile int webrtcOutputSampleRate = 48000;
    private volatile int webrtcOutputChannels = 1;
    private volatile byte[] latestOwnerMono16k = null;
    private volatile boolean sawInputTransForCurrentTurn = false;
    private volatile boolean greetingSentForSpeaker = false;
    private volatile String pendingOrigText = "";
    private volatile String pendingOrigLang = "";
    private volatile boolean transcribeIsTranslateMode = false;
    private volatile boolean transcribeFallbackTried = false;
    private volatile String activeTranscribeModel = "";

    private final Runnable pendingOrigFlushRunnable = () -> flushPendingOrigTextIfAny();

    private AiCallSessionState sessionState;
    private PcmRingBuffer aiOutputBuffer;
    private String currentOwnerData = "";

    private WebSocket speakerWs;
    private WebSocket transcribeWs;
    private Thread speakerThread;
    private Thread transcribeThread;
    private Thread videoSamplerThread;

    public DualModelOrchestrator(CallContextMemory memory) {
        this.memory = memory;
    }

    public void setTargetOutputFormat(int sampleRate, int channels) {
        if (sampleRate > 0) {
            this.webrtcOutputSampleRate = sampleRate;
        }
        if (channels > 0) {
            this.webrtcOutputChannels = channels;
        }
    }

    public boolean isConnectedOrWarm() {
        return active && ((speakerWs != null && speakerWs.isOpen()) || (transcribeWs != null && transcribeWs.isOpen()));
    }

    public synchronized void ensureTranscribeRunning() {
        if (!active || sessionState == null || !sessionState.isTranscriptBuffering()) {
            return;
        }
        if (transcribeWs == null || !transcribeWs.isOpen()) {
            String apiKey = AiCallConfig.getInstance().getApiKey();
            if (apiKey != null && !apiKey.trim().isEmpty()) {
                transcribeFallbackTried = false;
                startTranscribeLoop(apiKey, false);
            }
        }
    }

    public boolean sendLiveOwnerDirective(final String directive) {
        if (directive == null || directive.trim().isEmpty()) {
            return false;
        }
        final String clean = directive.trim();
        final WebSocket ws = this.speakerWs;
        if (!active || !speakerSetupComplete || ws == null || !ws.isOpen()) {
            return false;
        }
        memory.addOrAppendEntry("OWNER", "Live instruction → AI: " + clean, false);
        if (sessionState != null) {
            sessionState.appendTranscript("Owner Note", clean);
        }
        new Thread(() -> {
            try {
                String prompt = "[LIVE OWNER INSTRUCTION — Apply immediately on this call. Use this info/answer naturally when speaking to the caller, and do NOT say you received a text message or instruction]: "
                        + clean;
                JSONObject turn = new JSONObject()
                        .put("role", "user")
                        .put("parts", new JSONArray().put(new JSONObject().put("text", prompt)));
                JSONObject clientContent = new JSONObject()
                        .put("turns", new JSONArray().put(turn))
                        .put("turnComplete", true);
                ws.sendText(new JSONObject().put("clientContent", clientContent).toString());
                CustomLogger.i(TAG, "Injected live owner directive to Gemini speaker WS.");
            } catch (Throwable t) {
                CustomLogger.w(TAG, "Failed sending live owner directive: " + t.getMessage());
            }
        }, "AiDirectiveThread").start();
        return true;
    }

    @Override
    public synchronized void startSession(AiCallSessionState state, String ownerData, PcmRingBuffer aiOutputBuffer) {
        this.sessionState = state;
        this.aiOutputBuffer = aiOutputBuffer;
        this.currentOwnerData = ownerData != null ? ownerData : "";

        final String apiKey = AiCallConfig.getInstance().getApiKey();
        if (apiKey.isEmpty()) {
            CustomLogger.w(TAG, "Cannot start DualModelOrchestrator: API key is empty.");
            return;
        }

        active = true;
        boolean wantAi = state != null
                && (state.isAiActive() || state.getMode() == AiCallSessionState.Mode.RINGING_TIMER);
        boolean wantTranscribe = state != null && state.isTranscriptBuffering();

        if (wantAi) {
            if (speakerWs == null || !speakerWs.isOpen()) {
                startOrRestartSpeaker(apiKey);
            } else {
                onAiCallConnected();
            }
        } else {
            stopSpeakerOnly();
        }

        if (wantTranscribe && (transcribeWs == null || !transcribeWs.isOpen())) {
            transcribeFallbackTried = false;
            startTranscribeLoop(apiKey, false);
        } else if (!wantTranscribe) {
            stopTranscribeOnly();
        }
    }

    public synchronized void onAiCallConnected() {
        if (active && speakerSetupComplete && !greetingSentForSpeaker
                && sessionState != null && sessionState.isAiActive()
                && speakerWs != null && speakerWs.isOpen()) {
            triggerAutoGreeting(speakerWs);
        }
    }

    public void onOwnerLocalAudioPcm(byte[] pcm16, int length, int sampleRate, int channels) {
        if (!active || sessionState == null || sessionState.isAiActive()
                || !sessionState.isTranscriptBuffering() || pcm16 == null || length <= 0) {
            return;
        }
        int safeLen = Math.min(length, pcm16.length);
        byte[] mono = PcmResampler.toMono(pcm16, safeLen, Math.max(1, channels));
        byte[] owner16k = PcmResampler.resampleMono(mono, mono.length, sampleRate > 0 ? sampleRate : 48000,
                GEMINI_INPUT_RATE);
        if (owner16k.length > 0) {
            latestOwnerMono16k = owner16k;
        }
    }

    @Override
    public void onCallerPcm(byte[] pcm16, int length, int sampleRate, int channels) {
        if (!active || sessionState == null || pcm16 == null || length <= 0) {
            return;
        }
        if (sessionState.isAiActive()) {
            if (speakerSetupComplete && speakerWs != null && speakerWs.isOpen()) {
                enqueueChunk(speakerInputQueue, pcm16, length, sampleRate, channels);
            }
            if (sessionState.isTranscriptBuffering() && transcribeSetupComplete
                    && transcribeWs != null && transcribeWs.isOpen()) {
                enqueueChunk(transcribeInputQueue, pcm16, length, sampleRate, channels);
            }
        } else if (sessionState.getMode() == AiCallSessionState.Mode.OWNER_HANDLING
                && sessionState.isTranscriptBuffering()) {
            if (transcribeSetupComplete && transcribeWs != null && transcribeWs.isOpen()) {
                int safeLen = Math.min(length, pcm16.length);
                byte[] monoCaller = PcmResampler.toMono(pcm16, safeLen, Math.max(1, channels));
                byte[] caller16k = PcmResampler.resampleMono(monoCaller, monoCaller.length,
                        sampleRate > 0 ? sampleRate : 48000, GEMINI_INPUT_RATE);
                byte[] owner16k = latestOwnerMono16k;
                latestOwnerMono16k = null;
                if (owner16k != null && owner16k.length > 0 && caller16k.length > 0) {
                    mixPcm16InPlace(caller16k, owner16k);
                }
                if (caller16k.length > 0) {
                    enqueueChunk(transcribeInputQueue, caller16k, caller16k.length, GEMINI_INPUT_RATE, 1);
                }
            }
        }
    }

    private static void mixPcm16InPlace(byte[] dstMono16k, byte[] srcMono16k) {
        int len = Math.min(dstMono16k.length, srcMono16k.length) & ~1;
        for (int i = 0; i < len; i += 2) {
            int sDst = (short) ((dstMono16k[i] & 0xFF) | (dstMono16k[i + 1] << 8));
            int sSrc = (short) ((srcMono16k[i] & 0xFF) | (srcMono16k[i + 1] << 8));
            int mixed = sDst + sSrc;
            if (mixed > 32767)
                mixed = 32767;
            else if (mixed < -32768)
                mixed = -32768;
            dstMono16k[i] = (byte) (mixed & 0xFF);
            dstMono16k[i + 1] = (byte) ((mixed >> 8) & 0xFF);
        }
    }

    private static void enqueueChunk(LinkedBlockingQueue<PcmChunk> q, byte[] pcm16, int length, int sampleRate,
            int channels) {
        int safeLen = Math.min(length, pcm16.length);
        byte[] copy = new byte[safeLen];
        System.arraycopy(pcm16, 0, copy, 0, safeLen);
        PcmChunk chunk = new PcmChunk(copy, sampleRate > 0 ? sampleRate : 48000, Math.max(1, channels));
        if (!q.offer(chunk)) {
            q.poll();
            q.offer(chunk);
        }
    }

    @Override
    public void onBargeIn() {
        if (aiOutputBuffer != null) {
            aiOutputBuffer.clear();
        }
    }

    public synchronized void stopSpeakerOnly() {
        speakerSetupComplete = false;
        speakerInputQueue.clear();
        if (speakerWs != null) {
            try {
                speakerWs.disconnect();
            } catch (Throwable ignored) {
            }
            speakerWs = null;
        }
        if (speakerThread != null) {
            speakerThread.interrupt();
            speakerThread = null;
        }
        if (videoSamplerThread != null) {
            videoSamplerThread.interrupt();
            videoSamplerThread = null;
        }
        if (aiOutputBuffer != null) {
            aiOutputBuffer.clear();
        }
        if (active && sessionState != null && !sessionState.isAiActive()
                && sessionState.getMode() == AiCallSessionState.Mode.OWNER_HANDLING
                && sessionState.isTranscriptBuffering()) {
            String apiKey = AiCallConfig.getInstance().getApiKey();
            if (!apiKey.isEmpty() && (transcribeWs == null || !transcribeWs.isOpen())) {
                transcribeFallbackTried = false;
                startTranscribeLoop(apiKey, false);
            }
        }
    }

    private synchronized void stopTranscribeOnly() {
        AndroidUtilities.cancelRunOnUIThread(pendingOrigFlushRunnable);
        transcribeSetupComplete = false;
        latestOwnerMono16k = null;
        transcribeInputQueue.clear();
        if (transcribeWs != null) {
            try {
                transcribeWs.disconnect();
            } catch (Throwable ignored) {
            }
            transcribeWs = null;
        }
        if (transcribeThread != null) {
            transcribeThread.interrupt();
            transcribeThread = null;
        }
    }

    @Override
    public synchronized void stopSession() {
        active = false;
        stopSpeakerOnly();
        stopTranscribeOnly();
    }

    // ---- 1. Direct Speaker Voice Live Engine (Selected Model, e.g.
    // gemini-3.8-live) ----

    private void startOrRestartSpeaker(final String apiKey) {
        speakerSetupComplete = false;
        greetingSentForSpeaker = false;
        speakerInputQueue.clear();
        if (speakerWs != null) {
            try {
                speakerWs.disconnect();
            } catch (Throwable ignored) {
            }
            speakerWs = null;
        }
        if (speakerThread != null) {
            speakerThread.interrupt();
            speakerThread = null;
        }
        if (videoSamplerThread != null) {
            videoSamplerThread.interrupt();
            videoSamplerThread = null;
        }

        final AiCallConfig config = AiCallConfig.getInstance();
        final String modelId = config.getModelId();
        final String apiVersion = config.getApiVersion();
        final String voiceName = config.getVoiceName();
        final String thinkingLevel = config.getThinkingLevel();

        speakerThread = new Thread(() -> {
            try {
                String url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage."
                        + apiVersion
                        + ".GenerativeService.BidiGenerateContent?key="
                        + URLEncoder.encode(apiKey, "UTF-8");

                WebSocket ws = new WebSocketFactory().setConnectionTimeout(12000).createSocket(url);
                ws.setPingInterval(25000);
                ws.addListener(new WebSocketAdapter() {
                    @Override
                    public void onConnected(WebSocket websocket, Map<String, List<String>> headers) {
                        try {
                            String setupJson = buildSpeakerSetupJson(modelId, voiceName, thinkingLevel);
                            websocket.sendText(setupJson);
                        } catch (Throwable t) {
                            CustomLogger.e(TAG, "Speaker setup error", t);
                        }
                    }

                    @Override
                    public void onTextMessage(WebSocket websocket, String text) {
                        handleSpeakerJson(text);
                    }

                    @Override
                    public void onBinaryMessage(WebSocket websocket, byte[] binary) {
                        if (binary != null && binary.length > 0) {
                            handleSpeakerJson(new String(binary, StandardCharsets.UTF_8));
                        }
                    }

                    @Override
                    public void onError(WebSocket websocket, WebSocketException cause) {
                        CustomLogger.e(TAG, "Speaker WS error", cause);
                    }

                    @Override
                    public void onDisconnected(WebSocket websocket, WebSocketFrame serverCloseFrame,
                            WebSocketFrame clientCloseFrame, boolean closedByServer) {
                        speakerSetupComplete = false;
                        CustomLogger.i(TAG, "Speaker WS disconnected (byServer=" + closedByServer + ")");
                    }
                });

                this.speakerWs = ws;
                ws.connect();

                streamQueueAs16kPcm(ws, speakerInputQueue, () -> active && speakerWs == ws,
                        () -> speakerSetupComplete && sessionState != null && sessionState.isAiActive());
            } catch (Throwable t) {
                CustomLogger.e(TAG, "Speaker loop stopped", t);
            } finally {
                speakerSetupComplete = false;
            }
        }, "DualSpeakerLiveThread");
        speakerThread.start();
        startVideoSamplerLoop();
    }

    private void startVideoSamplerLoop() {
        if (videoSamplerThread != null) {
            videoSamplerThread.interrupt();
        }
        videoSamplerThread = new Thread(() -> {
            while (active && speakerWs != null) {
                try {
                    Thread.sleep(2500L);
                } catch (InterruptedException e) {
                    if (!active)
                        break;
                    continue;
                }
                if (!active || !speakerSetupComplete || sessionState == null
                        || !sessionState.isAiActive() || !sessionState.isVideo()) {
                    continue;
                }
                final WebSocket targetWs = this.speakerWs;
                if (targetWs == null || !targetWs.isOpen()) {
                    continue;
                }
                final View remoteView = AiAudioBridge.getInstance().getRemoteVideoView();
                if (remoteView == null) {
                    continue;
                }
                AndroidUtilities.runOnUIThread(() -> {
                    try {
                        Bitmap bmp = null;
                        if (remoteView instanceof VoIPTextureView) {
                            VoIPTextureView tv = (VoIPTextureView) remoteView;
                            if (tv.renderer != null && tv.renderer.isAvailable()) {
                                bmp = tv.renderer.getBitmap(320, 240);
                            }
                        }
                        if (bmp == null) {
                            return;
                        }
                        ByteArrayOutputStream jpegOut = new ByteArrayOutputStream(16384);
                        bmp.compress(Bitmap.CompressFormat.JPEG, 55, jpegOut);
                        bmp.recycle();
                        final byte[] jpegBytes = jpegOut.toByteArray();
                        if (jpegBytes.length > 0) {
                            new Thread(() -> sendVideoFrame(targetWs, jpegBytes), "VideoFrameSendThread").start();
                        }
                    } catch (Throwable ignored) {
                    }
                });
            }
        }, "DualVideoSamplerThread");
        videoSamplerThread.start();
    }

    private static void sendVideoFrame(WebSocket ws, byte[] jpegBytes) {
        if (ws == null || !ws.isOpen() || jpegBytes == null || jpegBytes.length == 0) {
            return;
        }
        try {
            JSONObject videoObj = new JSONObject();
            videoObj.put("mimeType", "image/jpeg");
            videoObj.put("data", Base64.encodeToString(jpegBytes, Base64.NO_WRAP));
            JSONObject payload = new JSONObject();
            payload.put("realtimeInput", new JSONObject().put("video", videoObj));
            ws.sendText(payload.toString());
        } catch (Throwable t) {
            CustomLogger.e(TAG, "Error sending video frame chunk", t);
        }
    }

    private void handleSpeakerJson(String rawText) {
        if (rawText == null || rawText.isEmpty()) {
            return;
        }
        try {
            JSONObject data = new JSONObject(rawText);
            if (data.has("setupComplete")) {
                speakerSetupComplete = true;
                CustomLogger.i(TAG, "Direct Speaker Live ready (" + AiCallConfig.getInstance().getModelId() + ")");
                onAiCallConnected();
                return;
            }

            JSONObject toolCall = data.optJSONObject("toolCall");
            if (toolCall != null) {
                JSONArray fnCalls = toolCall.optJSONArray("functionCalls");
                if (fnCalls != null) {
                    for (int i = 0; i < fnCalls.length(); i++) {
                        JSONObject fn = fnCalls.optJSONObject(i);
                        if (fn != null && "end_call".equals(fn.optString("name"))) {
                            CustomLogger.i(TAG, "Speaker requested end_call; scheduling hang-up.");
                            AndroidUtilities.runOnUIThread(
                                    () -> AiCallActionBus.dispatch(AiCallActionBus.ACTION_END_CALL, null), 1800L);
                        }
                    }
                }
            }

            JSONObject sc = data.optJSONObject("serverContent");
            if (sc == null) {
                return;
            }

            if (sc.optBoolean("interrupted", false)) {
                onBargeIn();
            }

            JSONObject inTrans = sc.optJSONObject("inputTranscription");
            if (inTrans != null) {
                String txt = inTrans.optString("text", "");
                boolean parallelTranscribeReady = transcribeSetupComplete
                        && transcribeWs != null && transcribeWs.isOpen()
                        && sessionState != null && sessionState.isTranscriptBuffering();
                if (!txt.isEmpty() && !parallelTranscribeReady) {
                    memory.addOrAppendEntry("CALLER", txt, true);
                    if (sessionState != null && !txt.trim().isEmpty()) {
                        sessionState.appendTranscript("Caller", txt);
                    }
                }
            }

            JSONObject outTrans = sc.optJSONObject("outputTranscription");
            if (outTrans != null) {
                String txt = outTrans.optString("text", "");
                if (!txt.isEmpty()) {
                    memory.addOrAppendEntry("AI", txt, true);
                    if (sessionState != null && !txt.trim().isEmpty()) {
                        sessionState.appendTranscript("AI", txt);
                    }
                }
            }

            JSONObject modelTurn = sc.optJSONObject("modelTurn");
            if (modelTurn != null) {
                JSONArray parts = modelTurn.optJSONArray("parts");
                if (parts != null) {
                    for (int i = 0; i < parts.length(); i++) {
                        JSONObject part = parts.optJSONObject(i);
                        if (part == null) {
                            continue;
                        }
                        JSONObject inlineData = part.optJSONObject("inlineData");
                        if (inlineData != null) {
                            String mimeType = inlineData.optString("mimeType", "");
                            String b64 = inlineData.optString("data", "");
                            if (mimeType.startsWith("audio/") && !b64.isEmpty() && aiOutputBuffer != null) {
                                int inRate = parseSampleRate(mimeType, GEMINI_DEFAULT_OUTPUT_RATE);
                                byte[] pcm = Base64.decode(b64, Base64.DEFAULT);
                                byte[] resampledMono = PcmResampler.resampleMono(pcm, pcm.length, inRate,
                                        webrtcOutputSampleRate);
                                byte[] channelMatched = PcmResampler.monoToChannels(resampledMono, resampledMono.length,
                                        webrtcOutputChannels);
                                if (channelMatched.length > 0) {
                                    aiOutputBuffer.write(channelMatched, 0, channelMatched.length);
                                }
                            }
                        }
                    }
                }
            }

            if (sc.optBoolean("turnComplete", false) && aiOutputBuffer != null) {
                aiOutputBuffer.flushForPlayback();
            }
        } catch (Throwable t) {
            CustomLogger.e(TAG, "Error parsing speaker JSON", t);
        }
    }

    private synchronized void triggerAutoGreeting(final WebSocket ws) {
        if (greetingSentForSpeaker || ws == null || !ws.isOpen()
                || sessionState == null || !sessionState.isAiActive()) {
            return;
        }
        greetingSentForSpeaker = true;
        final boolean isOutgoing = sessionState.getDirection() == AiCallSessionState.CallDirection.OUTGOING;
        new Thread(() -> {
            try {
                String greetPrompt = isOutgoing
                        ? "[Outgoing call just connected. Immediately start by saying 'আসসালামু আলাইকুম', then politely state your purpose from Owner Data / Outgoing Call Goal in concise Bengali.]"
                        : "[Incoming call just connected. Before the caller speaks, immediately start with 'আসসালামু আলাইকুম' followed by a brief natural Bengali greeting (e.g. 'আসসালামু আলাইকুম, হ্যালো, বলুন?'). If there is an active Temporary Status in Owner Data, politely mention it if relevant.]";
                JSONObject turn = new JSONObject()
                        .put("role", "user")
                        .put("parts", new JSONArray().put(new JSONObject().put("text", greetPrompt)));
                JSONObject clientContent = new JSONObject()
                        .put("turns", new JSONArray().put(turn))
                        .put("turnComplete", true);
                ws.sendText(new JSONObject().put("clientContent", clientContent).toString());
                CustomLogger.i(TAG, "Sent immediate Salam auto-greeting prompt.");
            } catch (Throwable t) {
                CustomLogger.w(TAG, "Auto-greeting send skipped: " + t.getMessage());
            }
        }, "AiGreetingThread").start();
    }

    private String buildSpeakerSetupJson(String modelId, String voiceName, String thinkingLevel) throws Exception {
        JSONObject generationConfig = new JSONObject();
        generationConfig.put("responseModalities", new JSONArray().put("AUDIO"));
        generationConfig.put("speechConfig", new JSONObject().put("voiceConfig",
                new JSONObject().put("prebuiltVoiceConfig", new JSONObject().put("voiceName", voiceName))));

        if (!"gemini-3.8-live".equals(modelId) && ("LOW".equals(thinkingLevel) || "HIGH".equals(thinkingLevel))) {
            generationConfig.put("thinkingConfig", new JSONObject().put("thinkingLevel", thinkingLevel));
        }

        JSONObject setup = new JSONObject();
        setup.put("model", modelId.startsWith("models/") ? modelId : "models/" + modelId);
        setup.put("generationConfig", generationConfig);
        setup.put("inputAudioTranscription", new JSONObject());
        setup.put("outputAudioTranscription", new JSONObject());
        setup.put("realtimeInputConfig", buildSpeechVerifiedVadConfig(sessionState != null && sessionState.isVideo()));
        if (modelId.contains("gemini-2.5")) {
            setup.put("enableAffectiveDialog", true);
        }

        String prompt = memory.buildHandoverContextPrompt(currentOwnerData);
        if (sessionState != null && sessionState.isVideo()) {
            prompt = prompt
                    + "\n[Video Call Mode]\nYou are appearing via a friendly cartoon avatar with no real camera, and you can see periodic video frames from the caller. Answer questions about what they show naturally and concisely.";
        }
        setup.put("systemInstruction", new JSONObject().put("parts",
                new JSONArray().put(new JSONObject().put("text", prompt))));

        JSONObject endCallDecl = new JSONObject()
                .put("name", "end_call")
                .put("description",
                        "End the phone call politely once the conversation is finished or the caller says goodbye.");
        setup.put("tools", new JSONArray().put(
                new JSONObject().put("functionDeclarations", new JSONArray().put(endCallDecl))));

        return new JSONObject().put("setup", setup).toString();
    }

    // ---- 2. Dedicated Full-Call Transcribe Stream (gemini-3.5-transcribe-live, NO
    // systemInstruction) ----

    private synchronized void startTranscribeLoop(final String apiKey) {
        startTranscribeLoop(apiKey, false);
    }

    private synchronized void startTranscribeLoop(final String apiKey, final boolean forceLegacyFallback) {
        transcribeSetupComplete = false;
        sawInputTransForCurrentTurn = false;
        pendingOrigText = "";
        pendingOrigLang = "";
        transcribeInputQueue.clear();
        if (transcribeWs != null) {
            try {
                transcribeWs.disconnect();
            } catch (Throwable ignored) {
            }
            transcribeWs = null;
        }
        if (transcribeThread != null) {
            transcribeThread.interrupt();
            transcribeThread = null;
        }

        final String targetLang = AiCallConfig.getInstance().getTranscriptLanguageCode();
        final boolean translateMode = !forceLegacyFallback && !"auto".equalsIgnoreCase(targetLang);
        final String selectedModel = forceLegacyFallback
                ? OWNER_LISTENER_MODEL_ID
                : (translateMode ? TRANSLATE_MODEL_ID : TRANSCRIBE_LIVE_MODEL_ID);
        transcribeIsTranslateMode = translateMode;
        activeTranscribeModel = selectedModel;

        transcribeThread = new Thread(() -> {
            final boolean[] sawSetup = new boolean[]{false};
            try {
                String url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key="
                        + URLEncoder.encode(apiKey, "UTF-8");

                WebSocket ws = new WebSocketFactory().setConnectionTimeout(12000).createSocket(url);
                ws.setPingInterval(25000);
                ws.addListener(new WebSocketAdapter() {
                    @Override
                    public void onConnected(WebSocket websocket, Map<String, List<String>> headers) {
                        try {
                            JSONObject setup = new JSONObject();
                            setup.put("model", "models/" + selectedModel);

                            JSONObject genConfig = new JSONObject();
                            if (translateMode) {
                                genConfig.put("responseModalities", new JSONArray().put("AUDIO"));
                                JSONObject trCfg = new JSONObject();
                                trCfg.put("targetLanguageCode", targetLang);
                                trCfg.put("echoTargetLanguage", true);
                                genConfig.put("translationConfig", trCfg);
                                setup.put("inputAudioTranscription", new JSONObject());
                                setup.put("outputAudioTranscription", new JSONObject());
                            } else if (TRANSCRIBE_LIVE_MODEL_ID.equals(selectedModel)) {
                                genConfig.put("responseModalities", new JSONArray().put("TEXT"));
                                setup.put("inputAudioTranscription",
                                        new JSONObject().put("languageCodes", new JSONArray()));
                            } else {
                                genConfig.put("responseModalities", new JSONArray().put("AUDIO"));
                                setup.put("inputAudioTranscription", new JSONObject());
                                setup.put("realtimeInputConfig", buildSpeechVerifiedVadConfig(false));
                            }

                            setup.put("generationConfig", genConfig);
                            websocket.sendText(new JSONObject().put("setup", setup).toString());
                        } catch (Throwable t) {
                            CustomLogger.e(TAG, "Transcribe setup error", t);
                        }
                    }

                    @Override
                    public void onTextMessage(WebSocket websocket, String text) {
                        if (text != null && text.contains("setupComplete")) {
                            sawSetup[0] = true;
                        }
                        handleTranscribeJson(text, targetLang);
                    }

                    @Override
                    public void onBinaryMessage(WebSocket websocket, byte[] binary) {
                        if (binary != null && binary.length > 0) {
                            String txt = new String(binary, StandardCharsets.UTF_8);
                            if (txt.contains("setupComplete")) {
                                sawSetup[0] = true;
                            }
                            handleTranscribeJson(txt, targetLang);
                        }
                    }

                    @Override
                    public void onError(WebSocket websocket, WebSocketException cause) {
                        CustomLogger.e(TAG, "Transcribe WS error (" + selectedModel + ")", cause);
                    }

                    @Override
                    public void onDisconnected(WebSocket websocket, WebSocketFrame serverCloseFrame,
                            WebSocketFrame clientCloseFrame, boolean closedByServer) {
                        transcribeSetupComplete = false;
                        CustomLogger.i(TAG, "Transcribe WS disconnected (" + selectedModel + ", byServer=" + closedByServer + ")");
                        if (!sawSetup[0] && !forceLegacyFallback && !transcribeFallbackTried && active && sessionState != null && sessionState.isTranscriptBuffering()) {
                            transcribeFallbackTried = true;
                            CustomLogger.w(TAG, "Preview transcribe/translate model rejected setup; falling back to " + OWNER_LISTENER_MODEL_ID);
                            startTranscribeLoop(apiKey, true);
                        }
                    }
                });

                this.transcribeWs = ws;
                ws.connect();

                streamQueueAs16kPcm(ws, transcribeInputQueue, () -> active && transcribeWs == ws,
                        () -> transcribeSetupComplete && sessionState != null && sessionState.isTranscriptBuffering()
                                && (sessionState.isAiActive() || sessionState.getMode() == AiCallSessionState.Mode.OWNER_HANDLING));
            } catch (Throwable t) {
                CustomLogger.e(TAG, "Transcribe loop stopped", t);
            } finally {
                transcribeSetupComplete = false;
            }
        }, "DualParallelTranscribeThread");
        transcribeThread.start();
    }

    private void handleTranscribeJson(String rawText, String targetLang) {
        if (rawText == null || rawText.isEmpty()) {
            return;
        }
        try {
            JSONObject data = new JSONObject(rawText);
            if (data.has("setupComplete")) {
                transcribeSetupComplete = true;
                CustomLogger.i(TAG, "Parallel STT/Translate ready (" + activeTranscribeModel + ")");
                return;
            }

            JSONObject sc = data.optJSONObject("serverContent");
            if (sc == null) {
                return;
            }

            boolean isAiTurn = sessionState != null && sessionState.isAiActive();
            String role = isAiTurn ? "CALLER" : "OWNER";
            String label = isAiTurn ? "Caller" : "Owner/Call";

            JSONObject inTrans = sc.optJSONObject("inputTranscription");
            String inTxt = inTrans != null ? inTrans.optString("text", "") : "";
            String inLang = inTrans != null ? inTrans.optString("languageCode", "") : "";

            if (!inTxt.isEmpty()) {
                sawInputTransForCurrentTurn = true;
                if (transcribeIsTranslateMode) {
                    pendingOrigText = pendingOrigText + inTxt;
                    if (!inLang.isEmpty()) {
                        pendingOrigLang = inLang;
                    }
                    AndroidUtilities.cancelRunOnUIThread(pendingOrigFlushRunnable);
                    AndroidUtilities.runOnUIThread(pendingOrigFlushRunnable, 1800L);
                } else {
                    memory.addOrAppendEntry(role, inTxt, true);
                    if (sessionState != null && !inTxt.trim().isEmpty()) {
                        sessionState.appendTranscript(label, inTxt);
                    }
                }
            }

            JSONObject outTrans = sc.optJSONObject("outputTranscription");
            String outTxt = outTrans != null ? outTrans.optString("text", "") : "";
            if (outTxt.isEmpty() && !transcribeIsTranslateMode) {
                // gemini-3.5-transcribe-live with responseModalities=["TEXT"] can emit modelTurn text parts
                JSONObject modelTurn = sc.optJSONObject("modelTurn");
                if (modelTurn != null) {
                    JSONArray parts = modelTurn.optJSONArray("parts");
                    if (parts != null) {
                        StringBuilder textSb = new StringBuilder();
                        for (int i = 0; i < parts.length(); i++) {
                            JSONObject p = parts.optJSONObject(i);
                            if (p != null && p.has("text")) {
                                textSb.append(p.optString("text", ""));
                            }
                        }
                        if (textSb.length() > 0 && inTxt.isEmpty()) {
                            outTxt = textSb.toString();
                        }
                    }
                }
            }

            if (transcribeIsTranslateMode && !outTxt.isEmpty()) {
                AndroidUtilities.cancelRunOnUIThread(pendingOrigFlushRunnable);
                String origSnapshot = pendingOrigText.trim();
                String origLangSnap = pendingOrigLang.trim();
                boolean diff = !origSnapshot.isEmpty()
                        && !origSnapshot.equalsIgnoreCase(outTxt.trim())
                        && (!langMatches(origLangSnap, targetLang) || !origSnapshot.equalsIgnoreCase(outTxt.trim()));
                memory.addOrAppendTranslatedEntry(
                        role,
                        outTxt,
                        diff ? origSnapshot : null,
                        diff ? origLangSnap : null,
                        true
                );
                if (sessionState != null && !outTxt.trim().isEmpty()) {
                    sessionState.appendTranscript(label, outTxt);
                }
                pendingOrigText = "";
                pendingOrigLang = "";
            } else if (!transcribeIsTranslateMode && !outTxt.isEmpty() && !sawInputTransForCurrentTurn) {
                memory.addOrAppendEntry(role, outTxt, true);
                if (sessionState != null && !outTxt.trim().isEmpty()) {
                    sessionState.appendTranscript(label, outTxt);
                }
            }

            if (sc.optBoolean("turnComplete", false)) {
                AndroidUtilities.cancelRunOnUIThread(pendingOrigFlushRunnable);
                flushPendingOrigTextIfAny();
                sawInputTransForCurrentTurn = false;
            }
        } catch (Throwable t) {
            CustomLogger.e(TAG, "Error parsing transcribe JSON", t);
        }
    }

    private void flushPendingOrigTextIfAny() {
        String snap = pendingOrigText.trim();
        pendingOrigText = "";
        pendingOrigLang = "";
        if (snap.isEmpty() || !transcribeIsTranslateMode) {
            return;
        }
        boolean isAiTurn = sessionState != null && sessionState.isAiActive();
        String role = isAiTurn ? "CALLER" : "OWNER";
        String label = isAiTurn ? "Caller" : "Owner/Call";
        memory.addOrAppendEntry(role, snap, true);
        if (sessionState != null) {
            sessionState.appendTranscript(label, snap);
        }
    }

    private static boolean langMatches(String detectedLang, String targetLang) {
        if (detectedLang == null || detectedLang.isEmpty() || targetLang == null || targetLang.isEmpty()) {
            return false;
        }
        String d = detectedLang.toLowerCase(java.util.Locale.US).split("[-_]")[0];
        String t = targetLang.toLowerCase(java.util.Locale.US).split("[-_]")[0];
        return d.equals(t);
    }

    // ---- Shared 16 kHz Batching & Utilities ----

    private interface BooleanSupplier {
        boolean get();
    }

    private static void streamQueueAs16kPcm(WebSocket ws, LinkedBlockingQueue<PcmChunk> queue,
            BooleanSupplier shouldKeepRunning, BooleanSupplier canSend) {
        ByteArrayOutputStream batch16k = new ByteArrayOutputStream(CHUNK_BATCH_BYTES_16K * 2);
        while (shouldKeepRunning.get() && ws.isOpen()) {
            PcmChunk chunk;
            try {
                chunk = queue.poll(35, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                if (!shouldKeepRunning.get()) {
                    break;
                }
                continue;
            }
            if (chunk == null) {
                if (batch16k.size() > 0 && canSend.get()) {
                    sendPcm16kBatch(ws, batch16k.toByteArray());
                    batch16k.reset();
                }
                continue;
            }
            byte[] pcm16k;
            if (chunk.sampleRate == GEMINI_INPUT_RATE && chunk.channels == 1) {
                pcm16k = chunk.data;
            } else {
                byte[] mono = PcmResampler.toMono(chunk.data, chunk.data.length, chunk.channels);
                pcm16k = PcmResampler.resampleMono(mono, mono.length, chunk.sampleRate, GEMINI_INPUT_RATE);
            }
            if (pcm16k.length > 0) {
                batch16k.write(pcm16k, 0, pcm16k.length);
                if (batch16k.size() >= CHUNK_BATCH_BYTES_16K && canSend.get()) {
                    sendPcm16kBatch(ws, batch16k.toByteArray());
                    batch16k.reset();
                }
            }
        }
    }

    static JSONObject buildFastVadConfig() throws Exception {
        return buildSpeechVerifiedVadConfig(false);
    }

    static JSONObject buildSpeechVerifiedVadConfig(boolean isVideo) throws Exception {
        JSONObject vad = new JSONObject();
        vad.put("disabled", false);
        vad.put("startOfSpeechSensitivity", "START_SENSITIVITY_LOW");
        vad.put("prefixPaddingMs", 300);
        vad.put("endOfSpeechSensitivity", "END_SENSITIVITY_LOW");
        vad.put("silenceDurationMs", 800);
        JSONObject cfg = new JSONObject();
        cfg.put("automaticActivityDetection", vad);
        cfg.put("turnCoverage", isVideo
                ? "TURN_INCLUDES_AUDIO_ACTIVITY_AND_ALL_VIDEO"
                : "TURN_INCLUDES_ONLY_ACTIVITY");
        return cfg;
    }

    private static void sendPcm16kBatch(WebSocket ws, byte[] pcm16k) {
        if (pcm16k == null || pcm16k.length == 0 || ws == null || !ws.isOpen()) {
            return;
        }
        try {
            JSONObject audioObj = new JSONObject();
            audioObj.put("mimeType", "audio/pcm;rate=16000");
            audioObj.put("data", Base64.encodeToString(pcm16k, Base64.NO_WRAP));
            JSONObject payload = new JSONObject();
            payload.put("realtimeInput", new JSONObject().put("audio", audioObj));
            ws.sendText(payload.toString());
        } catch (Throwable t) {
            CustomLogger.e(TAG, "Error sending realtime PCM chunk", t);
        }
    }

    private static int parseSampleRate(String mimeType, int fallback) {
        if (mimeType == null) {
            return fallback;
        }
        Matcher m = RATE_PATTERN.matcher(mimeType);
        if (m.find()) {
            try {
                int rate = Integer.parseInt(m.group(1));
                if (rate > 0) {
                    return rate;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }
}
