package org.telegram.custom.aicall;

import android.os.Bundle;
import android.util.Base64;

import com.neovisionaries.ws.client.WebSocket;
import com.neovisionaries.ws.client.WebSocketAdapter;
import com.neovisionaries.ws.client.WebSocketFactory;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.custom.utils.CustomLogger;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Post-call AI Intelligence Engine:
 * 1. Generates Bengali Text Summary + Bengali Voice Explanation WAV using the selected model.
 * 2. Saves a concise per-call History Note & auto-synthesizes updated Caller Data (old + new facts).
 * 3. Persists failed/offline summary jobs in ai_pending_summaries/ and auto-retries once online.
 * 4. Dispatches recording, voice summary, text summary, and transcript to Saved Messages (#nc-call-r).
 */
public final class PostCallSummaryGenerator {
    private static final String TAG = "PostCallSummary";
    private static final String PENDING_DIR_NAME = "ai_pending_summaries";
    private static final Pattern RATE_PATTERN = Pattern.compile("rate=(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final AtomicBoolean RETRY_RUNNING = new AtomicBoolean(false);

    public interface MergeCallback {
        void onComplete(String mergedData, boolean usedAi);
    }

    private PostCallSummaryGenerator() {}

    public static void finalizeAndDispatch(
            AiCallHistoryStore.CallRecord record,
            List<String> aiPhaseSummaries,
            List<String> ownerPhaseSummaries,
            int account,
            long callId,
            boolean uploadToSavedMessages) {
        if (record == null) return;

        new Thread(() -> {
            savePendingJob(record, aiPhaseSummaries, ownerPhaseSummaries, account, callId, uploadToSavedMessages);
            processSummaryJob(record, aiPhaseSummaries, ownerPhaseSummaries, account, callId, uploadToSavedMessages);
            retryPendingJobsAsync();
        }, "PostCallSummaryThread").start();
    }

    public static void retryPendingJobsAsync() {
        final String apiKey = AiCallConfig.getInstance().getApiKey();
        if (apiKey.isEmpty() || !ApplicationLoader.isNetworkOnline()) {
            return;
        }
        if (!RETRY_RUNNING.compareAndSet(false, true)) {
            return;
        }
        new Thread(() -> {
            try {
                File dir = getPendingDir();
                File[] files = dir.listFiles((d, name) -> name != null && name.endsWith(".json"));
                if (files == null || files.length == 0) {
                    return;
                }
                for (File f : files) {
                    if (!ApplicationLoader.isNetworkOnline()) {
                        break;
                    }
                    try {
                        String raw = readAll(f);
                        if (raw.isEmpty()) {
                            //noinspection ResultOfMethodCallIgnored
                            f.delete();
                            continue;
                        }
                        JSONObject job = new JSONObject(raw);
                        AiCallHistoryStore.CallRecord record = parseRecord(job.getJSONObject("record"));
                        List<String> aiPhases = parseStringList(job.optJSONArray("aiPhases"));
                        List<String> ownerPhases = parseStringList(job.optJSONArray("ownerPhases"));
                        int account = job.optInt("account", 0);
                        long callId = job.optLong("callId", 0L);
                        boolean upload = job.optBoolean("upload", true);

                        processSummaryJob(record, aiPhases, ownerPhases, account, callId, upload);
                    } catch (Throwable t) {
                        CustomLogger.e(TAG, "Pending summary retry failed for " + f.getName(), t);
                    }
                }
            } finally {
                RETRY_RUNNING.set(false);
            }
        }, "PostCallRetryThread").start();
    }

    private static void processSummaryJob(
            AiCallHistoryStore.CallRecord record,
            List<String> aiPhaseSummaries,
            List<String> ownerPhaseSummaries,
            int account,
            long callId,
            boolean uploadToSavedMessages) {
        transcribeWavToChatEntriesIfNeeded(record);
        SummaryResult result = generateWithSelectedAiOrFallback(record, aiPhaseSummaries, ownerPhaseSummaries);
        record.detailedSummary = result.textSummary;
        record.summaryAudioFilePath = result.voiceWavPath;
        AiCallHistoryStore.saveRecord(record);

        if (record.peerUserId != 0L && !result.rollingMemory.isEmpty()) {
            CallerProfileStore store = CallerProfileStore.getInstance();
            store.setRollingMemory(record.peerUserId, result.rollingMemory);
            store.appendHistoryNote(record.peerUserId, record.serialId, record.startedAtMs, result.rollingMemory);

            if (result.aiSucceeded) {
                String oldCallerData = store.getCallerData(record.peerUserId);
                List<CallerProfileStore.HistoryNote> history = store.getHistoryNotes(record.peerUserId);
                String merged = mergeCallerDataWithAi(record.peerUserId, record.peerName, oldCallerData, history);
                if (!merged.isEmpty()) {
                    store.setCallerData(record.peerUserId, merged);
                }
            }
        }

        if (result.aiSucceeded || record.messages == null || record.messages.isEmpty()) {
            deletePendingJob(record.serialId);
        }

        if (uploadToSavedMessages) {
            Bundle extras = new Bundle();
            extras.putLong(AiCallActionBus.EXTRA_CALL_ID, callId);
            extras.putInt(AiCallActionBus.EXTRA_ACCOUNT, account);
            extras.putLong(AiCallActionBus.EXTRA_USER_ID, record.peerUserId);
            extras.putString(SavedMessagesUploader.EXTRA_SERIAL_ID, record.serialId);
            extras.putString(SavedMessagesUploader.EXTRA_PEER_NAME, record.peerName);
            extras.putString(SavedMessagesUploader.EXTRA_FILE_PATH, record.audioFilePath);
            extras.putString(SavedMessagesUploader.EXTRA_SUMMARY_AUDIO_PATH, record.summaryAudioFilePath);
            extras.putLong(SavedMessagesUploader.EXTRA_DURATION_SEC, record.durationSec);
            extras.putString(SavedMessagesUploader.EXTRA_MODE, record.direction);
            extras.putString(SavedMessagesUploader.EXTRA_DETAILED_SUMMARY, result.textSummary);
            extras.putString(SavedMessagesUploader.EXTRA_TRANSCRIPT, formatMessages(record.messages));
            extras.putLong(SavedMessagesUploader.EXTRA_STARTED_AT, record.startedAtMs);
            extras.putInt(SavedMessagesUploader.EXTRA_HANDOVER_COUNT, record.handoverCount);
            AiCallActionBus.dispatch(AiCallActionBus.ACTION_SEND_RECORDING_TO_SAVED_MESSAGES, extras);
        }
    }

    public static void mergeCallerDataWithAiAsync(
            final long userId,
            final String peerName,
            final MergeCallback callback) {
        new Thread(() -> {
            CallerProfileStore store = CallerProfileStore.getInstance();
            String oldData = store.getCallerData(userId);
            List<CallerProfileStore.HistoryNote> notes = store.getHistoryNotes(userId);
            String merged = mergeCallerDataWithAi(userId, peerName, oldData, notes);
            final boolean ok = !merged.isEmpty();
            if (ok) {
                store.setCallerData(userId, merged);
            }
            if (callback != null) {
                AndroidUtilities.runOnUIThread(() -> callback.onComplete(merged, ok));
            }
        }, "MergeCallerDataThread").start();
    }

    public static String mergeCallerDataWithAi(
            long userId,
            String peerName,
            String oldCallerData,
            List<CallerProfileStore.HistoryNote> historyNotes) {
        String apiKey = AiCallConfig.getInstance().getApiKey();
        if (historyNotes == null) {
            historyNotes = new ArrayList<>();
        }
        String existing = oldCallerData != null ? oldCallerData.trim() : "";
        if (existing.isEmpty() && historyNotes.isEmpty()) {
            return "";
        }
        if (apiKey.isEmpty() || !ApplicationLoader.isNetworkOnline()) {
            return buildLocalMergedCallerData(existing, historyNotes);
        }

        HttpURLConnection conn = null;
        try {
            String urlStr = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key="
                    + URLEncoder.encode(apiKey, "UTF-8");
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(14000);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setDoOutput(true);

            StringBuilder prompt = new StringBuilder();
            prompt.append("Update and synthesize a concise persistent Caller Profile for upcoming AI phone calls with ")
                    .append(peerName != null && !peerName.isEmpty() ? peerName : "this contact").append(".\n");
            prompt.append("Rules:\n");
            prompt.append("- Merge Old Caller Data with any stable new facts from History Data (relationship, work hours/schedule, preferences, agreements, ongoing topics).\n");
            prompt.append("- Keep only useful, non-redundant facts so AI remembers them and never asks the same things again.\n");
            prompt.append("- Keep it brief (max 6 bullet points or ~450 chars) in clean Bengali/English matching the input.\n\n");
            prompt.append("[Old Caller Data]\n").append(existing.isEmpty() ? "(None)" : existing).append("\n\n");
            prompt.append("[Call History Facts (Newest First)]\n");
            int limit = Math.min(historyNotes.size(), 10);
            for (int i = 0; i < limit; i++) {
                prompt.append("- ").append(historyNotes.get(i).note).append("\n");
            }

            JSONObject body = new JSONObject();
            JSONObject content = new JSONObject().put("parts",
                    new JSONArray().put(new JSONObject().put("text", prompt.toString())));
            body.put("contents", new JSONArray().put(content));

            byte[] outBytes = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(outBytes);
            }

            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) {
                StringBuilder resp = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        resp.append(line);
                    }
                }
                JSONObject json = new JSONObject(resp.toString());
                JSONArray candidates = json.optJSONArray("candidates");
                if (candidates != null && candidates.length() > 0) {
                    JSONObject c0 = candidates.optJSONObject(0);
                    JSONObject cContent = c0 != null ? c0.optJSONObject("content") : null;
                    JSONArray parts = cContent != null ? cContent.optJSONArray("parts") : null;
                    if (parts != null && parts.length() > 0) {
                        String text = parts.optJSONObject(0).optString("text", "").trim();
                        if (!text.isEmpty()) {
                            return text;
                        }
                    }
                }
            }
        } catch (Throwable t) {
            CustomLogger.e(TAG, "AI caller data merge failed; using local merge", t);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
        return buildLocalMergedCallerData(existing, historyNotes);
    }

    private static void transcribeWavToChatEntriesIfNeeded(AiCallHistoryStore.CallRecord record) {
        if (record == null || record.audioFilePath == null || record.audioFilePath.isEmpty()) {
            return;
        }
        String apiKey = AiCallConfig.getInstance().getApiKey();
        if (apiKey.isEmpty() || !ApplicationLoader.isNetworkOnline()) {
            return;
        }
        File wavFile = new File(record.audioFilePath);
        if (!wavFile.exists() || wavFile.length() < 16000L) {
            return;
        }

        int speechEntries = 0;
        boolean hasAiEntry = false;
        if (record.messages != null) {
            for (CallContextMemory.ChatEntry e : record.messages) {
                if ("SYSTEM".equals(e.role)) continue;
                speechEntries++;
                if ("AI".equals(e.role)) hasAiEntry = true;
            }
        }
        boolean needsFullRecovery = (speechEntries < 2) || !hasAiEntry || record.handoverCount > 0;
        if (!needsFullRecovery) {
            return;
        }

        HttpURLConnection conn = null;
        try {
            byte[] wav16k = loadWavDownsampled16k(wavFile, 12 * 1024 * 1024);
            if (wav16k == null || wav16k.length <= 44) {
                return;
            }

            String urlStr = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key="
                    + URLEncoder.encode(apiKey, "UTF-8");
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(35000);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setDoOutput(true);

            String prompt = "Transcribe EVERY spoken turn in this phone call recording accurately in the exact spoken language (Bengali script, Banglish, or English). "
                    + "Output ONLY a valid JSON array with no markdown: "
                    + "[{\"role\":\"CALLER\"|\"OWNER\"|\"AI\",\"text\":\"...\"}]. "
                    + "Caller name is " + (record.peerName != null ? record.peerName : "Caller") + ". "
                    + "If no intelligible speech exists, return [].";

            JSONArray parts = new JSONArray();
            parts.put(new JSONObject().put("text", prompt));
            parts.put(new JSONObject().put("inlineData", new JSONObject()
                    .put("mimeType", "audio/wav")
                    .put("data", Base64.encodeToString(wav16k, Base64.NO_WRAP))));

            JSONObject body = new JSONObject();
            body.put("contents", new JSONArray().put(new JSONObject().put("parts", parts)));

            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }

            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) {
                StringBuilder resp = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        resp.append(line);
                    }
                }
                JSONObject json = new JSONObject(resp.toString());
                JSONArray candidates = json.optJSONArray("candidates");
                if (candidates != null && candidates.length() > 0) {
                    JSONObject content = candidates.optJSONObject(0).optJSONObject("content");
                    JSONArray outParts = content != null ? content.optJSONArray("parts") : null;
                    if (outParts != null && outParts.length() > 0) {
                        String raw = outParts.optJSONObject(0).optString("text", "").trim();
                        int startIdx = raw.indexOf('[');
                        int endIdx = raw.lastIndexOf(']');
                        if (startIdx >= 0 && endIdx > startIdx) {
                            JSONArray turns = new JSONArray(raw.substring(startIdx, endIdx + 1));
                            if (turns.length() > 0) {
                                List<CallContextMemory.ChatEntry> recovered = new ArrayList<>();
                                long baseTs = record.startedAtMs > 0L ? record.startedAtMs : System.currentTimeMillis();
                                for (int i = 0; i < turns.length(); i++) {
                                    JSONObject tObj = turns.optJSONObject(i);
                                    if (tObj == null) continue;
                                    String r = tObj.optString("role", "CALLER").toUpperCase();
                                    if (!"CALLER".equals(r) && !"OWNER".equals(r) && !"AI".equals(r)) {
                                        r = "CALLER";
                                    }
                                    String txt = tObj.optString("text", "").trim();
                                    if (!txt.isEmpty()) {
                                        recovered.add(new CallContextMemory.ChatEntry(r, txt, baseTs + (i * 1500L)));
                                    }
                                }
                                if (!recovered.isEmpty()) {
                                    record.messages = recovered;
                                    CustomLogger.i(TAG, "Recovered " + recovered.size() + " full-call transcript turns from WAV.");
                                }
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) {
            CustomLogger.e(TAG, "Post-call WAV transcript recovery failed; keeping live transcript", t);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static byte[] loadWavDownsampled16k(File wavFile, int maxOutBytes) {
        try (FileInputStream fis = new FileInputStream(wavFile)) {
            byte[] hdr = new byte[44];
            if (fis.read(hdr) < 44) return null;
            int srcRate = ((hdr[24] & 0xFF))
                    | ((hdr[25] & 0xFF) << 8)
                    | ((hdr[26] & 0xFF) << 16)
                    | ((hdr[27] & 0xFF) << 24);
            if (srcRate <= 0) srcRate = 48000;

            ByteArrayOutputStream pcmAll = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = fis.read(buf)) > 0) {
                pcmAll.write(buf, 0, n);
                if (pcmAll.size() > 42 * 1024 * 1024) break;
            }
            byte[] srcPcm = pcmAll.toByteArray();
            byte[] pcm16k = PcmResampler.resampleMono(srcPcm, srcPcm.length, srcRate, 16000);
            if (pcm16k.length <= 320 || pcm16k.length + 44 > maxOutBytes) {
                return null;
            }

            int dataLen = pcm16k.length;
            int totalDataLen = dataLen + 36;
            int byteRate = 16000 * 2;
            byte[] out = new byte[44 + dataLen];
            out[0] = 'R'; out[1] = 'I'; out[2] = 'F'; out[3] = 'F';
            out[4] = (byte) (totalDataLen & 0xFF);
            out[5] = (byte) ((totalDataLen >> 8) & 0xFF);
            out[6] = (byte) ((totalDataLen >> 16) & 0xFF);
            out[7] = (byte) ((totalDataLen >> 24) & 0xFF);
            out[8] = 'W'; out[9] = 'A'; out[10] = 'V'; out[11] = 'E';
            out[12] = 'f'; out[13] = 'm'; out[14] = 't'; out[15] = ' ';
            out[16] = 16;
            out[20] = 1;
            out[22] = 1;
            out[24] = (byte) (16000 & 0xFF);
            out[25] = (byte) ((16000 >> 8) & 0xFF);
            out[26] = (byte) ((16000 >> 16) & 0xFF);
            out[27] = (byte) ((16000 >> 24) & 0xFF);
            out[28] = (byte) (byteRate & 0xFF);
            out[29] = (byte) ((byteRate >> 8) & 0xFF);
            out[30] = (byte) ((byteRate >> 16) & 0xFF);
            out[31] = (byte) ((byteRate >> 24) & 0xFF);
            out[32] = 2;
            out[34] = 16;
            out[36] = 'd'; out[37] = 'a'; out[38] = 't'; out[39] = 'a';
            out[40] = (byte) (dataLen & 0xFF);
            out[41] = (byte) ((dataLen >> 8) & 0xFF);
            out[42] = (byte) ((dataLen >> 16) & 0xFF);
            out[43] = (byte) ((dataLen >> 24) & 0xFF);
            System.arraycopy(pcm16k, 0, out, 44, dataLen);
            return out;
        } catch (Throwable t) {
            CustomLogger.e(TAG, "Failed preparing 16k WAV for transcript recovery", t);
            return null;
        }
    }

    private static String buildLocalMergedCallerData(String oldData, List<CallerProfileStore.HistoryNote> notes) {
        StringBuilder sb = new StringBuilder();
        if (!oldData.isEmpty()) {
            sb.append(oldData);
        }
        if (notes != null && !notes.isEmpty()) {
            String latest = notes.get(0).note;
            if (!latest.isEmpty() && !oldData.contains(latest)) {
                if (sb.length() > 0) sb.append("\n• ");
                else sb.append("• ");
                sb.append(latest);
            }
        }
        String res = sb.toString().trim();
        return res.length() > 600 ? res.substring(0, 597) + "..." : res;
    }

    private static final class SummaryResult {
        final String textSummary;
        final String voiceWavPath;
        final String rollingMemory;
        final boolean aiSucceeded;

        SummaryResult(String textSummary, String voiceWavPath, String rollingMemory, boolean aiSucceeded) {
            this.textSummary = textSummary;
            this.voiceWavPath = voiceWavPath;
            this.rollingMemory = rollingMemory;
            this.aiSucceeded = aiSucceeded;
        }
    }

    private static SummaryResult generateWithSelectedAiOrFallback(
            AiCallHistoryStore.CallRecord record,
            List<String> aiPhaseSummaries,
            List<String> ownerPhaseSummaries) {
        AiCallConfig config = AiCallConfig.getInstance();
        String apiKey = config.getApiKey();
        String transcript = formatMessages(record.messages);
        if (transcript.isEmpty()) {
            String fb = buildDeterministicFallback(record, aiPhaseSummaries, ownerPhaseSummaries);
            return new SummaryResult(fb, "", buildShortMemoryFromText(fb), true);
        }
        if (apiKey.isEmpty() || !ApplicationLoader.isNetworkOnline()) {
            String fb = buildDeterministicFallback(record, aiPhaseSummaries, ownerPhaseSummaries);
            return new SummaryResult(fb, "", buildShortMemoryFromText(fb), false);
        }

        final StringBuilder textOut = new StringBuilder();
        final ByteArrayOutputStream audioPcmOut = new ByteArrayOutputStream();
        final int[] outputRate = new int[]{24000};
        final CountDownLatch done = new CountDownLatch(1);
        WebSocket ws = null;

        String selectedModel = config.getModelId();
        if (selectedModel.contains("transcribe")) {
            selectedModel = "gemini-3.8-live";
        }
        final String modelId = selectedModel;
        final String apiVersion = "gemini-3.8-live-extended-thinking".equals(modelId) ? "v1alpha" : config.getApiVersion();
        final String voiceName = config.getVoiceName();

        try {
            String url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage."
                    + apiVersion
                    + ".GenerativeService.BidiGenerateContent?key="
                    + URLEncoder.encode(apiKey, "UTF-8");
            ws = new WebSocketFactory().setConnectionTimeout(12000).createSocket(url);

            final String promptText = buildBengaliPrompt(record, aiPhaseSummaries, ownerPhaseSummaries, transcript);
            ws.addListener(new WebSocketAdapter() {
                @Override
                public void onConnected(WebSocket websocket, Map<String, List<String>> headers) {
                    try {
                        JSONObject genConfig = new JSONObject();
                        genConfig.put("responseModalities", new JSONArray().put("AUDIO"));
                        genConfig.put("speechConfig", new JSONObject().put("voiceConfig",
                                new JSONObject().put("prebuiltVoiceConfig", new JSONObject().put("voiceName", voiceName))));

                        JSONObject setup = new JSONObject();
                        setup.put("model", modelId.startsWith("models/") ? modelId : "models/" + modelId);
                        setup.put("generationConfig", genConfig);
                        setup.put("outputAudioTranscription", new JSONObject());
                        setup.put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(
                                new JSONObject().put("text", "You are the owner's personal call analyst. Explain the entire phone call clearly in natural Bengali (বাংলা) so the owner understands everything in seconds."))));
                        websocket.sendText(new JSONObject().put("setup", setup).toString());
                    } catch (Throwable t) {
                        done.countDown();
                    }
                }

                @Override
                public void onTextMessage(WebSocket websocket, String text) {
                    handleReply(websocket, text, promptText, textOut, audioPcmOut, outputRate, done);
                }

                @Override
                public void onBinaryMessage(WebSocket websocket, byte[] binary) {
                    if (binary != null && binary.length > 0) {
                        handleReply(websocket, new String(binary, StandardCharsets.UTF_8), promptText, textOut, audioPcmOut, outputRate, done);
                    }
                }

                @Override
                public void onError(WebSocket websocket, com.neovisionaries.ws.client.WebSocketException cause) {
                    done.countDown();
                }
            });

            ws.connect();
            done.await(24, TimeUnit.SECONDS);
        } catch (Throwable t) {
            CustomLogger.e(TAG, "Post-call Bengali summary failed; keeping pending retry job", t);
        } finally {
            if (ws != null) {
                try {
                    ws.disconnect();
                } catch (Throwable ignored) {}
            }
        }

        String generated = textOut.toString().trim();
        boolean aiSucceeded = !generated.isEmpty();
        if (!aiSucceeded) {
            generated = buildDeterministicFallback(record, aiPhaseSummaries, ownerPhaseSummaries);
        }

        String wavPath = "";
        byte[] pcmBytes = audioPcmOut.toByteArray();
        if (pcmBytes.length > 960) {
            wavPath = writeSummaryWavFile(record.serialId, pcmBytes, outputRate[0]);
        }

        String rollingMem = buildShortMemoryFromText(generated);
        return new SummaryResult(generated, wavPath, rollingMem, aiSucceeded);
    }

    private static void handleReply(
            WebSocket ws,
            String rawText,
            String promptText,
            StringBuilder textOut,
            ByteArrayOutputStream audioPcmOut,
            int[] outputRate,
            CountDownLatch done) {
        try {
            JSONObject data = new JSONObject(rawText);
            if (data.has("setupComplete")) {
                JSONObject turn = new JSONObject()
                        .put("role", "user")
                        .put("parts", new JSONArray().put(new JSONObject().put("text", promptText)));
                JSONObject clientContent = new JSONObject()
                        .put("turns", new JSONArray().put(turn))
                        .put("turnComplete", true);
                ws.sendText(new JSONObject().put("clientContent", clientContent).toString());
                return;
            }
            JSONObject sc = data.optJSONObject("serverContent");
            if (sc == null) return;

            JSONObject outTrans = sc.optJSONObject("outputTranscription");
            if (outTrans != null) {
                String txt = outTrans.optString("text", "");
                if (!txt.isEmpty()) textOut.append(txt);
            }
            JSONObject modelTurn = sc.optJSONObject("modelTurn");
            if (modelTurn != null) {
                JSONArray parts = modelTurn.optJSONArray("parts");
                if (parts != null) {
                    for (int i = 0; i < parts.length(); i++) {
                        JSONObject p = parts.optJSONObject(i);
                        if (p == null) continue;
                        if (!p.optBoolean("thought", false)) {
                            String txt = p.optString("text", "");
                            if (!txt.isEmpty()) textOut.append(txt);
                        }
                        JSONObject inlineData = p.optJSONObject("inlineData");
                        if (inlineData != null) {
                            String mime = inlineData.optString("mimeType", "");
                            String b64 = inlineData.optString("data", "");
                            if (mime.startsWith("audio/") && !b64.isEmpty()) {
                                Matcher m = RATE_PATTERN.matcher(mime);
                                if (m.find()) {
                                    try {
                                        int r = Integer.parseInt(m.group(1));
                                        if (r > 0) outputRate[0] = r;
                                    } catch (NumberFormatException ignored) {}
                                }
                                byte[] pcm = Base64.decode(b64, Base64.DEFAULT);
                                audioPcmOut.write(pcm, 0, pcm.length);
                            }
                        }
                    }
                }
            }
            if (sc.optBoolean("turnComplete", false)) {
                done.countDown();
            }
        } catch (Throwable ignored) {}
    }

    // ---- Pending Offline Retry Queue Persistence ----

    private static File getPendingDir() {
        File dir = new File(ApplicationLoader.getFilesDirFixed(), PENDING_DIR_NAME);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    private static void savePendingJob(
            AiCallHistoryStore.CallRecord record,
            List<String> aiPhases,
            List<String> ownerPhases,
            int account,
            long callId,
            boolean upload) {
        if (record == null || record.serialId == null || record.serialId.isEmpty()) return;
        try {
            JSONObject job = new JSONObject();
            job.put("account", account);
            job.put("callId", callId);
            job.put("upload", upload);
            job.put("aiPhases", new JSONArray(aiPhases != null ? aiPhases : new ArrayList<>()));
            job.put("ownerPhases", new JSONArray(ownerPhases != null ? ownerPhases : new ArrayList<>()));

            JSONObject rec = new JSONObject();
            rec.put("serialId", record.serialId);
            rec.put("peerUserId", record.peerUserId);
            rec.put("peerName", record.peerName != null ? record.peerName : "Caller");
            rec.put("direction", record.direction != null ? record.direction : "INCOMING");
            rec.put("startedAtMs", record.startedAtMs);
            rec.put("durationSec", record.durationSec);
            rec.put("handoverCount", record.handoverCount);
            rec.put("audioFilePath", record.audioFilePath != null ? record.audioFilePath : "");
            JSONArray msgs = new JSONArray();
            if (record.messages != null) {
                for (CallContextMemory.ChatEntry e : record.messages) {
                    JSONObject m = new JSONObject();
                    m.put("role", e.role);
                    m.put("text", e.text);
                    m.put("ts", e.timestampMs);
                    msgs.put(m);
                }
            }
            rec.put("messages", msgs);
            job.put("record", rec);

            File f = new File(getPendingDir(), record.serialId + ".json");
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(job.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable t) {
            CustomLogger.e(TAG, "Failed saving pending summary job", t);
        }
    }

    private static void deletePendingJob(String serialId) {
        if (serialId == null || serialId.isEmpty()) return;
        File f = new File(getPendingDir(), serialId + ".json");
        if (f.exists()) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    private static AiCallHistoryStore.CallRecord parseRecord(JSONObject obj) {
        AiCallHistoryStore.CallRecord r = new AiCallHistoryStore.CallRecord();
        r.serialId = obj.optString("serialId", "");
        r.peerUserId = obj.optLong("peerUserId", 0L);
        r.peerName = obj.optString("peerName", "Caller");
        r.direction = obj.optString("direction", "INCOMING");
        r.startedAtMs = obj.optLong("startedAtMs", 0L);
        r.durationSec = obj.optLong("durationSec", 0L);
        r.handoverCount = obj.optInt("handoverCount", 0);
        r.audioFilePath = obj.optString("audioFilePath", "");
        JSONArray arr = obj.optJSONArray("messages");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject m = arr.optJSONObject(i);
                if (m != null) {
                    r.messages.add(new CallContextMemory.ChatEntry(
                            m.optString("role", "CALLER"),
                            m.optString("text", ""),
                            m.optLong("ts", r.startedAtMs)
                    ));
                }
            }
        }
        return r;
    }

    private static List<String> parseStringList(JSONArray arr) {
        List<String> out = new ArrayList<>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                out.add(arr.optString(i, ""));
            }
        }
        return out;
    }

    private static String readAll(File f) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }

    private static String buildBengaliPrompt(
            AiCallHistoryStore.CallRecord record,
            List<String> aiPhaseSummaries,
            List<String> ownerPhaseSummaries,
            String transcript) {
        StringBuilder sb = new StringBuilder();
        sb.append("নিচের সম্পূর্ণ ফোন কলের কথোপকথন বিশ্লেষণ করে পুরোপুরি সহজ ও সাবলীল বাংলায় মালিককে বুঝিয়ে বলো (এটিই টেক্সট এবং ভয়েস সামারি হিসেবে সেভ ও শোনানো হবে):\n");
        sb.append("১. মূল বিষয়: কলার কী বিষয়ে কল করেছিল।\n");
        sb.append("২. বিস্তারিত আলোচনা: কে কী বলেছে এবং কী উত্তর দেওয়া হয়েছে (সব হ্যান্ডওভারসহ)।\n");
        sb.append("৩. কোনো মেসেজ বা কাজ: কলার মালিকের জন্য কোনো জরুরি বার্তা বা কাজ রেখে গেছে কি না।\n");
        sb.append("৪. পরবর্তী করণীয়: মালিকের এখন কী করা উচিত।\n\n");
        sb.append("Call ID: ").append(record.serialId).append("\n");
        sb.append("Caller: ").append(record.peerName)
                .append(" | Duration: ").append(record.durationSec).append("s")
                .append(" | Handovers: ").append(record.handoverCount).append("\n\n");
        if (aiPhaseSummaries != null && !aiPhaseSummaries.isEmpty()) {
            sb.append("AI Phase Notes:\n");
            for (String s : aiPhaseSummaries) sb.append("- ").append(s).append("\n");
            sb.append("\n");
        }
        if (ownerPhaseSummaries != null && !ownerPhaseSummaries.isEmpty()) {
            sb.append("Owner Phase Notes:\n");
            for (String s : ownerPhaseSummaries) sb.append("- ").append(s).append("\n");
            sb.append("\n");
        }
        sb.append("Full Call Transcript:\n").append(transcript);
        return sb.toString();
    }

    private static String writeSummaryWavFile(String serialId, byte[] pcmBytes, int sampleRate) {
        try {
            File dir = new File(ApplicationLoader.getFilesDirFixed(), "ai_call_recordings");
            if (!dir.exists() && !dir.mkdirs()) return "";
            File outFile = new File(dir, serialId + "_summary.wav");
            int dataLen = pcmBytes.length;
            int totalDataLen = dataLen + 36;
            int byteRate = sampleRate * 2;
            byte[] header = new byte[44];
            header[0] = 'R'; header[1] = 'I'; header[2] = 'F'; header[3] = 'F';
            header[4] = (byte) (totalDataLen & 0xFF);
            header[5] = (byte) ((totalDataLen >> 8) & 0xFF);
            header[6] = (byte) ((totalDataLen >> 16) & 0xFF);
            header[7] = (byte) ((totalDataLen >> 24) & 0xFF);
            header[8] = 'W'; header[9] = 'A'; header[10] = 'V'; header[11] = 'E';
            header[12] = 'f'; header[13] = 'm'; header[14] = 't'; header[15] = ' ';
            header[16] = 16;
            header[20] = 1; // PCM
            header[22] = 1; // Mono
            header[24] = (byte) (sampleRate & 0xFF);
            header[25] = (byte) ((sampleRate >> 8) & 0xFF);
            header[26] = (byte) ((sampleRate >> 16) & 0xFF);
            header[27] = (byte) ((sampleRate >> 24) & 0xFF);
            header[28] = (byte) (byteRate & 0xFF);
            header[29] = (byte) ((byteRate >> 8) & 0xFF);
            header[30] = (byte) ((byteRate >> 16) & 0xFF);
            header[31] = (byte) ((byteRate >> 24) & 0xFF);
            header[32] = 2;
            header[34] = 16;
            header[36] = 'd'; header[37] = 'a'; header[38] = 't'; header[39] = 'a';
            header[40] = (byte) (dataLen & 0xFF);
            header[41] = (byte) ((dataLen >> 8) & 0xFF);
            header[42] = (byte) ((dataLen >> 16) & 0xFF);
            header[43] = (byte) ((dataLen >> 24) & 0xFF);

            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                fos.write(header);
                fos.write(pcmBytes);
            }
            return outFile.getAbsolutePath();
        } catch (IOException e) {
            CustomLogger.e(TAG, "Failed writing summary WAV file", e);
            return "";
        }
    }

    private static String buildShortMemoryFromText(String fullSummary) {
        if (fullSummary == null || fullSummary.trim().isEmpty()) return "";
        String[] lines = fullSummary.trim().split("\\r?\\n");
        StringBuilder sb = new StringBuilder();
        int added = 0;
        for (String line : lines) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            if (sb.length() > 0) sb.append(" ");
            sb.append(t);
            added++;
            if (added >= 3 || sb.length() >= 240) break;
        }
        String res = sb.toString().trim();
        if (res.length() > 280) {
            res = res.substring(0, 277) + "...";
        }
        return res;
    }

    private static String buildDeterministicFallback(
            AiCallHistoryStore.CallRecord record,
            List<String> aiPhaseSummaries,
            List<String> ownerPhaseSummaries) {
        StringBuilder sb = new StringBuilder();
        sb.append("কলার: ").append(record.peerName)
                .append(" | সময়কাল: ").append(record.durationSec).append(" সেকেন্ড")
                .append(" | হ্যান্ডওভার: ").append(record.handoverCount).append("\n");
        if (aiPhaseSummaries != null && !aiPhaseSummaries.isEmpty()) {
            sb.append("\nAI অংশ:\n");
            for (String s : aiPhaseSummaries) sb.append("• ").append(s).append("\n");
        }
        if (ownerPhaseSummaries != null && !ownerPhaseSummaries.isEmpty()) {
            sb.append("\nমালিকের অংশ:\n");
            for (String s : ownerPhaseSummaries) sb.append("• ").append(s).append("\n");
        }
        if (record.messages != null && !record.messages.isEmpty()) {
            sb.append("\nমোট রেকর্ডকৃত মেসেজ: ").append(record.messages.size());
        } else {
            sb.append("\nএই কলের কোনো স্পিচ ট্রান্সক্রিপ্ট পাওয়া যায়নি।");
        }
        return sb.toString().trim();
    }

    private static String formatMessages(List<CallContextMemory.ChatEntry> messages) {
        if (messages == null || messages.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (CallContextMemory.ChatEntry e : messages) {
            sb.append("[").append(e.role).append("]: ").append(e.text).append("\n");
        }
        return sb.toString().trim();
    }
}
