package org.telegram.custom.aicall;

import android.os.Bundle;
import android.text.TextUtils;

import org.telegram.custom.utils.CustomLogger;
import org.telegram.messenger.AccountInstance;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Uploads #nc-call-r call artifacts (Call Recording WAV, Bengali Voice Summary WAV,
 * detailed AI summary text, and chunked transcript) to Saved Messages under a unified
 * Call Serial ID.
 *
 * Uses TLRPC.TL_document + FileLoader.MEDIA_DIR_AUDIO/CACHE directly so Telegram
 * never triggers ERROR_TYPE_UNSUPPORTED on internal filesDir paths.
 */
public final class SavedMessagesUploader implements AiCallActionBus.CommandListener {
    private static final String TAG = "SavedMessagesUploader";
    private static final int MAX_TEXT_CHUNK = 3400;

    public static final String EXTRA_SERIAL_ID = "serial_id";
    public static final String EXTRA_PEER_NAME = "peer_name";
    public static final String EXTRA_FILE_PATH = "file_path";
    public static final String EXTRA_SUMMARY_AUDIO_PATH = "summary_audio_path";
    public static final String EXTRA_DURATION_SEC = "duration_sec";
    public static final String EXTRA_MODE = "mode";
    public static final String EXTRA_DETAILED_SUMMARY = "detailed_summary";
    public static final String EXTRA_TRANSCRIPT = "transcript";
    public static final String EXTRA_STARTED_AT = "started_at";
    public static final String EXTRA_HANDOVER_COUNT = "handover_count";

    @Override
    public void onAiCallCommand(String action, Bundle extras) {
        if (!AiCallActionBus.ACTION_SEND_RECORDING_TO_SAVED_MESSAGES.equals(action) || extras == null) {
            return;
        }

        final int account = extras.getInt(AiCallActionBus.EXTRA_ACCOUNT, UserConfig.selectedAccount);
        final long savedDialogId = UserConfig.getInstance(account).getClientUserId();
        if (savedDialogId == 0L) {
            CustomLogger.w(TAG, "Client user ID is 0 for account=" + account + "; skipping Saved Messages upload.");
            return;
        }

        final String serialId = extras.getString(EXTRA_SERIAL_ID, CallContextMemory.generateSerialId(0L, 0L));
        final String peerName = extras.getString(EXTRA_PEER_NAME, "Caller");
        final String filePath = extras.getString(EXTRA_FILE_PATH, "");
        final String summaryAudioPath = extras.getString(EXTRA_SUMMARY_AUDIO_PATH, "");
        final long durationSec = extras.getLong(EXTRA_DURATION_SEC, 0L);
        final String mode = extras.getString(EXTRA_MODE, "INCOMING");
        final String detailedSummary = extras.getString(EXTRA_DETAILED_SUMMARY, "");
        final String transcript = extras.getString(EXTRA_TRANSCRIPT, "");
        final long startedAt = extras.getLong(EXTRA_STARTED_AT, System.currentTimeMillis());
        final int handovers = extras.getInt(EXTRA_HANDOVER_COUNT, 0);

        final String timeStr = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(startedAt));
        final String headerPrefix = CallContextMemory.HIDDEN_TAG
                + " | ID: " + serialId
                + " | Time: " + timeStr
                + " | Caller: " + peerName
                + " | Dir: " + mode
                + " | Dur: " + durationSec + "s"
                + " | Handovers: " + handovers;

        AndroidUtilities.runOnUIThread(() -> {
            // 1. Upload Call Recording WAV directly as TLRPC.TL_document
            if (!TextUtils.isEmpty(filePath)) {
                sendAudioDocDirect(
                        account,
                        savedDialogId,
                        filePath,
                        serialId + "_call_recording.wav",
                        "Call Recording — " + peerName,
                        headerPrefix + " | PART: AUDIO",
                        (int) Math.max(1L, durationSec)
                );
            }

            // 2. Upload Bengali Voice Summary WAV directly
            if (!TextUtils.isEmpty(summaryAudioPath)) {
                sendAudioDocDirect(
                        account,
                        savedDialogId,
                        summaryAudioPath,
                        serialId + "_bangla_summary.wav",
                        "বাংলা ভয়েস সামারি — " + peerName,
                        headerPrefix + " | PART: BANGLA VOICE SUMMARY",
                        15
                );
            }

            // 3. Upload detailed post-call AI summary
            if (!TextUtils.isEmpty(detailedSummary)) {
                sendTextPart(account, savedDialogId, headerPrefix + " | PART: SUMMARY\n\n" + detailedSummary.trim());
            }

            // 4. Upload full conversation transcript in numbered serial chunks
            if (!TextUtils.isEmpty(transcript)) {
                List<String> chunks = splitChunks(transcript.trim(), MAX_TEXT_CHUNK);
                int total = chunks.size();
                for (int i = 0; i < total; i++) {
                    String partMsg = headerPrefix + " | PART: TRANSCRIPT " + (i + 1) + "/" + total + "\n\n" + chunks.get(i);
                    sendTextPart(account, savedDialogId, partMsg);
                }
            }
        });
    }

    private static void sendAudioDocDirect(
            int account,
            long savedDialogId,
            String srcPath,
            String fileNameStr,
            String title,
            String caption,
            int durationSec) {
        try {
            File srcFile = new File(srcPath);
            if (!srcFile.exists() || srcFile.length() <= 44L) {
                return;
            }
            File exportDir = FileLoader.getDirectory(FileLoader.MEDIA_DIR_AUDIO);
            if (exportDir == null || (!exportDir.exists() && !exportDir.mkdirs())) {
                exportDir = FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE);
            }
            if (exportDir == null) {
                CustomLogger.w(TAG, "No export dir available for Saved Messages audio upload.");
                return;
            }
            if (!exportDir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                exportDir.mkdirs();
            }
            File destFile = new File(exportDir, fileNameStr);
            copyFile(srcFile, destFile);
            if (!destFile.exists() || destFile.length() <= 44L) {
                return;
            }

            AccountInstance ai = AccountInstance.getInstance(account);
            TLRPC.TL_document doc = new TLRPC.TL_document();
            doc.id = 0;
            doc.date = ai.getConnectionsManager().getCurrentTime();
            doc.file_reference = new byte[0];
            doc.size = destFile.length();
            doc.dc_id = 0;
            doc.mime_type = "audio/wav";

            TLRPC.TL_documentAttributeFilename fnAttr = new TLRPC.TL_documentAttributeFilename();
            fnAttr.file_name = destFile.getName();
            doc.attributes.add(fnAttr);

            TLRPC.TL_documentAttributeAudio audioAttr = new TLRPC.TL_documentAttributeAudio();
            audioAttr.duration = Math.max(1, durationSec);
            audioAttr.title = title;
            audioAttr.performer = "AI Call Assistant";
            audioAttr.voice = false;
            audioAttr.flags |= 3;
            doc.attributes.add(audioAttr);

            SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of(
                    doc,
                    null,
                    destFile.getAbsolutePath(),
                    savedDialogId,
                    null,
                    null,
                    caption,
                    null,
                    null,
                    null,
                    true,
                    0,
                    0,
                    0,
                    null,
                    null,
                    false
            );
            ai.getSendMessagesHelper().sendMessage(params);
            CustomLogger.i(TAG, "Queued Saved Messages audio upload: " + destFile.getName());
        } catch (Throwable t) {
            CustomLogger.e(TAG, "Failed uploading Saved Messages audio: " + srcPath, t);
        }
    }

    private static void copyFile(File src, File dst) throws Exception {
        byte[] buf = new byte[16384];
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            int read;
            while ((read = in.read(buf)) > 0) {
                out.write(buf, 0, read);
            }
        }
    }

    private static void sendTextPart(int account, long savedDialogId, String text) {
        try {
            SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of(
                    text,
                    savedDialogId,
                    null, null, null,
                    false,
                    null, null, null,
                    true,
                    0, 0,
                    null,
                    false
            );
            SendMessagesHelper.getInstance(account).sendMessage(params);
        } catch (Throwable t) {
            CustomLogger.e(TAG, "Failed sending Saved Messages text part", t);
        }
    }

    private static List<String> splitChunks(String text, int maxLen) {
        List<String> out = new ArrayList<>();
        int len = text.length();
        int idx = 0;
        while (idx < len) {
            int end = Math.min(len, idx + maxLen);
            if (end < len) {
                int nl = text.lastIndexOf('\n', end);
                if (nl > idx + (maxLen / 2)) {
                    end = nl + 1;
                }
            }
            out.add(text.substring(idx, end));
            idx = end;
        }
        return out;
    }
}
