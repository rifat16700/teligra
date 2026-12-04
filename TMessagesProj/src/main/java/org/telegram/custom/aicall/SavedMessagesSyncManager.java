package org.telegram.custom.aicall;

import android.text.TextUtils;

import org.telegram.custom.utils.CustomLogger;
import org.telegram.messenger.AccountInstance;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Syncs #nc-call-r call artifacts (summaries, transcripts, and cloud WAV audio pointers)
 * from Telegram Saved Messages into the local AiCallHistoryStore so users see their
 * complete call archive even after logging in on a brand-new device.
 */
public final class SavedMessagesSyncManager {
    private static final String TAG = "SavedMessagesSyncManager";
    private static final Pattern HEADER_ID = Pattern.compile("ID:\\s*([^|\\n]+)");
    private static final Pattern HEADER_TIME = Pattern.compile("Time:\\s*(\\d{4}-\\d{2}-\\d{2}\\s+\\d{2}:\\d{2}:\\d{2})");
    private static final Pattern HEADER_CALLER = Pattern.compile("Caller:\\s*([^|\\n]+)");
    private static final Pattern HEADER_DIR = Pattern.compile("Dir:\\s*([^|\\n]+)");
    private static final Pattern HEADER_DUR = Pattern.compile("Dur:\\s*(\\d+)s");
    private static final Pattern HEADER_HANDOVER = Pattern.compile("Handovers:\\s*(\\d+)");
    private static final Pattern HEADER_TRANSCRIPT_PART = Pattern.compile("PART:\\s*TRANSCRIPT\\s+(\\d+)/(\\d+)");
    private static final Pattern CHAT_LINE = Pattern.compile("^\\[(CALLER|AI|OWNER|SYSTEM)\\]:\\s*(.*)$");

    private static final ConcurrentHashMap<Integer, TLRPC.Message> cloudMessageCache = new ConcurrentHashMap<>();

    public interface SyncCallback {
        void onSyncFinished(int syncedCount);
    }

    public interface DownloadCallback {
        void onDownloaded(String localFilePath, String error);
    }

    private static final class PendingAssembly {
        AiCallHistoryStore.CallRecord record;
        final TreeMap<Integer, String> transcriptChunks = new TreeMap<>();
    }

    private SavedMessagesSyncManager() {}

    public static void syncFromSavedMessages(final int account, final SyncCallback callback) {
        final int targetAccount = account >= 0 ? account : UserConfig.selectedAccount;
        try {
            AccountInstance ai = AccountInstance.getInstance(targetAccount);
            if (ai == null || ai.getUserConfig().getClientUserId() == 0L) {
                if (callback != null) callback.onSyncFinished(0);
                return;
            }

            TLRPC.TL_messages_search req = new TLRPC.TL_messages_search();
            req.peer = new TLRPC.TL_inputPeerSelf();
            req.q = CallContextMemory.HIDDEN_TAG;
            req.filter = new TLRPC.TL_inputMessagesFilterEmpty();
            req.limit = 100;

            ai.getConnectionsManager().sendRequest(req, (response, error) -> {
                if (error != null || !(response instanceof TLRPC.messages_Messages)) {
                    CustomLogger.w(TAG, "Saved Messages sync error: " + (error != null ? error.text : "null"));
                    if (callback != null) {
                        AndroidUtilities.runOnUIThread(() -> callback.onSyncFinished(0));
                    }
                    return;
                }

                TLRPC.messages_Messages msgs = (TLRPC.messages_Messages) response;
                int count = processSearchResults(msgs.messages);
                if (callback != null) {
                    AndroidUtilities.runOnUIThread(() -> callback.onSyncFinished(count));
                }
            });
        } catch (Throwable t) {
            CustomLogger.e(TAG, "Saved Messages sync failed", t);
            if (callback != null) {
                AndroidUtilities.runOnUIThread(() -> callback.onSyncFinished(0));
            }
        }
    }

    private static int processSearchResults(ArrayList<TLRPC.Message> messages) {
        if (messages == null || messages.isEmpty()) {
            return 0;
        }
        Map<String, PendingAssembly> assembled = new LinkedHashMap<>();
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);

        for (TLRPC.Message msg : messages) {
            if (msg == null || TextUtils.isEmpty(msg.message) || !msg.message.contains(CallContextMemory.HIDDEN_TAG)) {
                continue;
            }
            cloudMessageCache.put(msg.id, msg);

            int splitIdx = msg.message.indexOf("\n\n");
            String headerLine = splitIdx >= 0 ? msg.message.substring(0, splitIdx) : msg.message;
            String body = splitIdx >= 0 ? msg.message.substring(splitIdx + 2).trim() : "";

            String serialId = extractGroup(HEADER_ID, headerLine);
            if (TextUtils.isEmpty(serialId)) {
                continue;
            }

            PendingAssembly pa = assembled.get(serialId);
            if (pa == null) {
                pa = new PendingAssembly();
                AiCallHistoryStore.CallRecord existing = AiCallHistoryStore.loadRecord(serialId);
                pa.record = existing != null ? existing : new AiCallHistoryStore.CallRecord();
                pa.record.serialId = serialId;
                assembled.put(serialId, pa);
            }

            String caller = extractGroup(HEADER_CALLER, headerLine);
            if (!TextUtils.isEmpty(caller) && (TextUtils.isEmpty(pa.record.peerName) || "Caller".equals(pa.record.peerName))) {
                pa.record.peerName = caller.trim();
            }
            String dir = extractGroup(HEADER_DIR, headerLine);
            if (!TextUtils.isEmpty(dir)) {
                pa.record.direction = dir.trim();
            }
            String dur = extractGroup(HEADER_DUR, headerLine);
            if (!TextUtils.isEmpty(dur) && pa.record.durationSec <= 0L) {
                try {
                    pa.record.durationSec = Long.parseLong(dur.trim());
                } catch (NumberFormatException ignore) {
                }
            }
            String ho = extractGroup(HEADER_HANDOVER, headerLine);
            if (!TextUtils.isEmpty(ho)) {
                try {
                    pa.record.handoverCount = Math.max(pa.record.handoverCount, Integer.parseInt(ho.trim()));
                } catch (NumberFormatException ignore) {
                }
            }
            if (pa.record.startedAtMs <= 0L) {
                String timeStr = extractGroup(HEADER_TIME, headerLine);
                if (!TextUtils.isEmpty(timeStr)) {
                    try {
                        Date parsed = sdf.parse(timeStr.trim());
                        if (parsed != null) {
                            pa.record.startedAtMs = parsed.getTime();
                        }
                    } catch (Throwable ignore) {
                    }
                }
                if (pa.record.startedAtMs <= 0L && msg.date > 0) {
                    pa.record.startedAtMs = msg.date * 1000L;
                }
            }

            if (headerLine.contains("PART: BANGLA VOICE SUMMARY") && msg.media != null && msg.media.document != null) {
                pa.record.summaryAudioMsgId = msg.id;
            } else if (headerLine.contains("PART: AUDIO") && msg.media != null && msg.media.document != null) {
                pa.record.audioMsgId = msg.id;
            } else if (headerLine.contains("PART: SUMMARY")) {
                if (!TextUtils.isEmpty(body)) {
                    pa.record.detailedSummary = body;
                }
            } else {
                Matcher tm = HEADER_TRANSCRIPT_PART.matcher(headerLine);
                if (tm.find() && !TextUtils.isEmpty(body)) {
                    int idx = 1;
                    try {
                        idx = Integer.parseInt(tm.group(1));
                    } catch (NumberFormatException ignore) {
                    }
                    pa.transcriptChunks.put(idx, body);
                }
            }
        }

        int saved = 0;
        for (PendingAssembly pa : assembled.values()) {
            AiCallHistoryStore.CallRecord rec = pa.record;
            if ((rec.messages == null || rec.messages.isEmpty()) && !pa.transcriptChunks.isEmpty()) {
                StringBuilder fullTranscript = new StringBuilder();
                for (String chunk : pa.transcriptChunks.values()) {
                    if (fullTranscript.length() > 0) fullTranscript.append('\n');
                    fullTranscript.append(chunk);
                }
                rec.messages = parseTranscriptLines(fullTranscript.toString(), rec.startedAtMs);
            }
            if (rec.peerUserId == 0L && !TextUtils.isEmpty(rec.peerName)) {
                rec.peerUserId = Math.abs((long) rec.peerName.toLowerCase(Locale.US).hashCode()) + 9000000000L;
            }
            AiCallHistoryStore.saveRecord(rec);
            saved++;
        }
        return saved;
    }

    private static List<CallContextMemory.ChatEntry> parseTranscriptLines(String text, long baseTs) {
        List<CallContextMemory.ChatEntry> list = new ArrayList<>();
        if (TextUtils.isEmpty(text)) return list;
        String[] lines = text.split("\n");
        long ts = baseTs > 0L ? baseTs : System.currentTimeMillis();
        CallContextMemory.ChatEntry last = null;
        for (String line : lines) {
            if (line == null) continue;
            Matcher m = CHAT_LINE.matcher(line);
            if (m.matches()) {
                String role = m.group(1);
                String msgText = m.group(2) != null ? m.group(2).trim() : "";
                if (!msgText.isEmpty()) {
                    last = new CallContextMemory.ChatEntry(role, msgText, ts);
                    list.add(last);
                    ts += 1500L;
                }
            } else if (last != null && !line.trim().isEmpty()) {
                int idx = list.size() - 1;
                last = new CallContextMemory.ChatEntry(last.role, last.text + "\n" + line.trim(), last.timestampMs);
                list.set(idx, last);
            }
        }
        return list;
    }

    public static void downloadCloudAudio(
            final int account,
            final int msgId,
            final String serialId,
            final boolean isSummary,
            final DownloadCallback cb) {
        final int targetAccount = account >= 0 ? account : UserConfig.selectedAccount;
        if (msgId == 0) {
            if (cb != null) cb.onDownloaded(null, "No cloud audio ID found");
            return;
        }
        TLRPC.Message cached = cloudMessageCache.get(msgId);
        if (cached == null) {
            syncFromSavedMessages(targetAccount, n -> {
                TLRPC.Message refreshed = cloudMessageCache.get(msgId);
                if (refreshed == null) {
                    if (cb != null) cb.onDownloaded(null, "Audio message not found in Saved Messages");
                } else {
                    downloadFromMessage(targetAccount, refreshed, serialId, isSummary, cb);
                }
            });
            return;
        }
        downloadFromMessage(targetAccount, cached, serialId, isSummary, cb);
    }

    private static void downloadFromMessage(
            final int account,
            final TLRPC.Message msg,
            final String serialId,
            final boolean isSummary,
            final DownloadCallback cb) {
        AndroidUtilities.runOnUIThread(() -> {
            try {
                FileLoader loader = FileLoader.getInstance(account);
                File path = loader.getPathToMessage(msg);
                if (path != null && path.exists() && path.length() > 44L) {
                    persistDownloadedPath(serialId, isSummary, path.getAbsolutePath());
                    if (cb != null) cb.onDownloaded(path.getAbsolutePath(), null);
                    return;
                }
                if (msg.media == null || msg.media.document == null) {
                    if (cb != null) cb.onDownloaded(null, "Document missing in message");
                    return;
                }
                final String attachName = FileLoader.getAttachFileName(msg.media.document);
                final NotificationCenter nc = NotificationCenter.getInstance(account);
                final NotificationCenter.NotificationCenterDelegate[] holder = new NotificationCenter.NotificationCenterDelegate[1];
                holder[0] = (id, acc, args) -> {
                    if (args == null || args.length == 0 || !(args[0] instanceof String)) {
                        return;
                    }
                    String location = (String) args[0];
                    if (!attachName.equals(location)) {
                        return;
                    }
                    nc.removeObserver(holder[0], NotificationCenter.fileLoaded);
                    nc.removeObserver(holder[0], NotificationCenter.fileLoadFailed);
                    if (id == NotificationCenter.fileLoaded) {
                        File loadedFile = loader.getPathToMessage(msg);
                        if (loadedFile != null && loadedFile.exists()) {
                            persistDownloadedPath(serialId, isSummary, loadedFile.getAbsolutePath());
                            if (cb != null) cb.onDownloaded(loadedFile.getAbsolutePath(), null);
                        } else {
                            if (cb != null) cb.onDownloaded(null, "Downloaded file missing");
                        }
                    } else if (id == NotificationCenter.fileLoadFailed) {
                        if (cb != null) cb.onDownloaded(null, "Cloud audio download failed");
                    }
                };
                nc.addObserver(holder[0], NotificationCenter.fileLoaded);
                nc.addObserver(holder[0], NotificationCenter.fileLoadFailed);
                loader.loadFile(msg.media.document, msg, FileLoader.PRIORITY_HIGH, 1);
            } catch (Throwable t) {
                if (cb != null) cb.onDownloaded(null, t.getMessage());
            }
        });
    }

    private static void persistDownloadedPath(String serialId, boolean isSummary, String filePath) {
        if (TextUtils.isEmpty(serialId) || TextUtils.isEmpty(filePath)) return;
        AiCallHistoryStore.CallRecord r = AiCallHistoryStore.loadRecord(serialId);
        if (r == null) return;
        if (isSummary) {
            r.summaryAudioFilePath = filePath;
        } else {
            r.audioFilePath = filePath;
        }
        AiCallHistoryStore.saveRecord(r);
    }

    private static String extractGroup(Pattern p, String line) {
        if (line == null) return "";
        Matcher m = p.matcher(line);
        return m.find() && m.groupCount() >= 1 ? m.group(1).trim() : "";
    }
}
