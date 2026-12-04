package org.telegram.custom.aicall;

import android.content.Context;
import android.media.MediaPlayer;
import android.util.Base64;

import com.neovisionaries.ws.client.WebSocket;
import com.neovisionaries.ws.client.WebSocketAdapter;
import com.neovisionaries.ws.client.WebSocketFactory;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.custom.utils.CustomLogger;
import org.telegram.messenger.AndroidUtilities;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Generates (and caches locally) short natural Bengali voice samples using
 * the user's selected Gemini Live model so users can audition any of the 30
 * studio voices before choosing one in Settings.
 */
public final class VoicePreviewPlayer {
    private static final String TAG = "VoicePreviewPlayer";
    private static final Pattern RATE_PATTERN = Pattern.compile("rate=(\\d+)", Pattern.CASE_INSENSITIVE);

    public interface PreviewCallback {
        void onState(boolean loading, boolean playing, String error);
    }

    private static MediaPlayer activePlayer;
    private static Thread activeFetchThread;
    private static volatile int activeRequestId = 0;

    private VoicePreviewPlayer() {}

    public static synchronized void stopCurrent() {
        activeRequestId++;
        if (activeFetchThread != null) {
            activeFetchThread.interrupt();
            activeFetchThread = null;
        }
        if (activePlayer != null) {
            try {
                if (activePlayer.isPlaying()) {
                    activePlayer.stop();
                }
            } catch (Throwable ignored) {}
            try {
                activePlayer.release();
            } catch (Throwable ignored) {}
            activePlayer = null;
        }
    }

    public static synchronized void previewVoice(
            final Context context,
            final String voiceName,
            final PreviewCallback callback) {
        stopCurrent();
        if (context == null || voiceName == null || voiceName.trim().isEmpty()) {
            notifyState(callback, false, false, "Invalid voice");
            return;
        }
        final int reqId = activeRequestId;
        final File cacheDir = new File(context.getCacheDir(), "ai_voice_previews");
        if (!cacheDir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            cacheDir.mkdirs();
        }
        final File wavFile = new File(cacheDir, voiceName + ".wav");
        if (wavFile.exists() && wavFile.length() > 1000L) {
            playWavFile(wavFile, reqId, callback);
            return;
        }

        final String apiKey = AiCallConfig.getInstance().getApiKey();
        if (apiKey.isEmpty()) {
            notifyState(callback, false, false, "Add Google AI Studio API Key first to preview voices");
            return;
        }

        notifyState(callback, true, false, null);
        activeFetchThread = new Thread(() -> {
            String err = fetchPreviewWav(apiKey, voiceName, wavFile);
            if (reqId != activeRequestId) {
                return;
            }
            if (err == null && wavFile.exists() && wavFile.length() > 1000L) {
                AndroidUtilities.runOnUIThread(() -> {
                    if (reqId == activeRequestId) {
                        playWavFile(wavFile, reqId, callback);
                    }
                });
            } else {
                notifyState(callback, false, false, err != null ? err : "Preview failed");
            }
        }, "VoicePreviewFetchThread");
        activeFetchThread.start();
    }

    private static String fetchPreviewWav(String apiKey, String voiceName, File outFile) {
        AiCallConfig cfg = AiCallConfig.getInstance();
        String model = cfg.getModelId();
        if (model.contains("transcribe")) {
            model = "gemini-3.8-live";
        }
        final String modelId = model;
        final String apiVersion = "gemini-3.8-live-extended-thinking".equals(modelId) ? "v1alpha" : cfg.getApiVersion();

        final ByteArrayOutputStream pcmOut = new ByteArrayOutputStream();
        final int[] rateHolder = new int[]{24000};
        final CountDownLatch latch = new CountDownLatch(1);
        final String[] errorHolder = new String[]{null};
        WebSocket ws = null;

        try {
            String url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage."
                    + apiVersion
                    + ".GenerativeService.BidiGenerateContent?key="
                    + URLEncoder.encode(apiKey, "UTF-8");
            ws = new WebSocketFactory().setConnectionTimeout(10000).createSocket(url);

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
                        websocket.sendText(new JSONObject().put("setup", setup).toString());
                    } catch (Throwable t) {
                        errorHolder[0] = t.getMessage();
                        latch.countDown();
                    }
                }

                @Override
                public void onTextMessage(WebSocket websocket, String text) {
                    handleMsg(websocket, text, pcmOut, rateHolder, latch);
                }

                @Override
                public void onBinaryMessage(WebSocket websocket, byte[] binary) {
                    if (binary != null && binary.length > 0) {
                        handleMsg(websocket, new String(binary, StandardCharsets.UTF_8), pcmOut, rateHolder, latch);
                    }
                }

                @Override
                public void onError(WebSocket websocket, com.neovisionaries.ws.client.WebSocketException cause) {
                    errorHolder[0] = cause.getMessage();
                    latch.countDown();
                }
            });

            ws.connect();
            latch.await(15, TimeUnit.SECONDS);
        } catch (Throwable t) {
            errorHolder[0] = t.getMessage();
            CustomLogger.e(TAG, "Voice preview fetch error", t);
        } finally {
            if (ws != null) {
                try {
                    ws.disconnect();
                } catch (Throwable ignored) {}
            }
        }

        byte[] pcm = pcmOut.toByteArray();
        if (pcm.length <= 960) {
            return errorHolder[0] != null ? errorHolder[0] : "No preview audio received";
        }
        try {
            writeWav(outFile, pcm, rateHolder[0]);
            return null;
        } catch (Throwable t) {
            return t.getMessage();
        }
    }

    private static void handleMsg(
            WebSocket ws,
            String rawText,
            ByteArrayOutputStream pcmOut,
            int[] rateHolder,
            CountDownLatch latch) {
        try {
            JSONObject data = new JSONObject(rawText);
            if (data.has("setupComplete")) {
                JSONObject turn = new JSONObject()
                        .put("role", "user")
                        .put("parts", new JSONArray().put(new JSONObject().put("text",
                                "Say only this short greeting naturally in Bengali: আসসালামু আলাইকুম, আমি আপনার এআই অ্যাসিস্ট্যান্ট।")));
                JSONObject clientContent = new JSONObject()
                        .put("turns", new JSONArray().put(turn))
                        .put("turnComplete", true);
                ws.sendText(new JSONObject().put("clientContent", clientContent).toString());
                return;
            }
            JSONObject sc = data.optJSONObject("serverContent");
            if (sc == null) return;

            JSONObject modelTurn = sc.optJSONObject("modelTurn");
            if (modelTurn != null) {
                JSONArray parts = modelTurn.optJSONArray("parts");
                if (parts != null) {
                    for (int i = 0; i < parts.length(); i++) {
                        JSONObject p = parts.optJSONObject(i);
                        if (p == null) continue;
                        JSONObject inlineData = p.optJSONObject("inlineData");
                        if (inlineData != null) {
                            String mime = inlineData.optString("mimeType", "");
                            String b64 = inlineData.optString("data", "");
                            if (mime.startsWith("audio/") && !b64.isEmpty()) {
                                Matcher m = RATE_PATTERN.matcher(mime);
                                if (m.find()) {
                                    try {
                                        int r = Integer.parseInt(m.group(1));
                                        if (r > 0) rateHolder[0] = r;
                                    } catch (NumberFormatException ignored) {}
                                }
                                byte[] decoded = Base64.decode(b64, Base64.DEFAULT);
                                pcmOut.write(decoded, 0, decoded.length);
                            }
                        }
                    }
                }
            }
            if (sc.optBoolean("turnComplete", false)) {
                latch.countDown();
            }
        } catch (Throwable ignored) {}
    }

    private static void playWavFile(final File wavFile, final int reqId, final PreviewCallback callback) {
        try {
            activePlayer = new MediaPlayer();
            activePlayer.setDataSource(wavFile.getAbsolutePath());
            activePlayer.setOnCompletionListener(mp -> {
                if (reqId == activeRequestId) {
                    stopCurrent();
                    notifyState(callback, false, false, null);
                }
            });
            activePlayer.prepare();
            activePlayer.start();
            notifyState(callback, false, true, null);
        } catch (Throwable t) {
            CustomLogger.e(TAG, "Playback error on preview WAV", t);
            stopCurrent();
            notifyState(callback, false, false, "Cannot play preview audio");
        }
    }

    private static void writeWav(File outFile, byte[] pcmBytes, int sampleRate) throws Exception {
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
        header[20] = 1;
        header[22] = 1;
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
    }

    private static void notifyState(final PreviewCallback cb, final boolean loading, final boolean playing, final String err) {
        if (cb == null) return;
        AndroidUtilities.runOnUIThread(() -> cb.onState(loading, playing, err));
    }
}
