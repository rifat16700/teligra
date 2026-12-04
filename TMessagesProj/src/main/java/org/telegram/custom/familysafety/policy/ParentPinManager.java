package org.telegram.custom.familysafety.policy;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import org.telegram.messenger.ApplicationLoader;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * Manages the Parent PIN using salted SHA-256 and brute-force lockout protection.
 */
public final class ParentPinManager {
    private static final String PREFS_NAME = "custom_family_safety_pin_prefs";
    private static final String KEY_PIN_SALT = "fs_pin_salt";
    private static final String KEY_PIN_HASH = "fs_pin_hash";
    private static final String KEY_FAILED_ATTEMPTS = "fs_pin_failed_attempts";
    private static final String KEY_LOCKOUT_UNTIL_MS = "fs_pin_lockout_until_ms";

    private static final int MAX_FAILED_ATTEMPTS = 5;
    private static final long LOCKOUT_DURATION_MS = 30_000L;

    public static final class VerifyResult {
        public final boolean ok;
        public final boolean lockedOut;
        public final int remainingLockSeconds;
        public final int attemptsLeft;

        VerifyResult(boolean ok, boolean lockedOut, int remainingLockSeconds, int attemptsLeft) {
            this.ok = ok;
            this.lockedOut = lockedOut;
            this.remainingLockSeconds = remainingLockSeconds;
            this.attemptsLeft = attemptsLeft;
        }
    }

    private static ParentPinManager instance;
    private final SharedPreferences prefs;
    private final SecureRandom secureRandom = new SecureRandom();

    private ParentPinManager(Context context) {
        Context appCtx = context != null ? context.getApplicationContext() : ApplicationLoader.applicationContext;
        this.prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static synchronized ParentPinManager getInstance() {
        if (instance == null) {
            instance = new ParentPinManager(ApplicationLoader.applicationContext);
        }
        return instance;
    }

    public synchronized boolean hasPin() {
        return !TextUtils.isEmpty(prefs.getString(KEY_PIN_SALT, ""))
                && !TextUtils.isEmpty(prefs.getString(KEY_PIN_HASH, ""));
    }

    public static boolean isValidPinFormat(String pin) {
        return pin != null && pin.matches("^\\d{4,6}$");
    }

    public synchronized boolean setPin(String pin) {
        if (!isValidPinFormat(pin)) {
            return false;
        }
        byte[] saltBytes = new byte[16];
        secureRandom.nextBytes(saltBytes);
        String saltHex = toHex(saltBytes);
        String hashHex = sha256Hex(saltHex, pin);
        if (TextUtils.isEmpty(hashHex)) {
            return false;
        }
        prefs.edit()
                .putString(KEY_PIN_SALT, saltHex)
                .putString(KEY_PIN_HASH, hashHex)
                .putInt(KEY_FAILED_ATTEMPTS, 0)
                .putLong(KEY_LOCKOUT_UNTIL_MS, 0L)
                .apply();
        return true;
    }

    public synchronized VerifyResult verifyPin(String pin) {
        if (!hasPin()) {
            return new VerifyResult(true, false, 0, MAX_FAILED_ATTEMPTS);
        }
        long now = System.currentTimeMillis();
        long lockoutUntil = prefs.getLong(KEY_LOCKOUT_UNTIL_MS, 0L);
        if (lockoutUntil > now) {
            int remSec = (int) Math.max(1L, (lockoutUntil - now + 999L) / 1000L);
            return new VerifyResult(false, true, remSec, 0);
        }

        String saltHex = prefs.getString(KEY_PIN_SALT, "");
        String expectedHash = prefs.getString(KEY_PIN_HASH, "");
        String candidateHash = isValidPinFormat(pin) ? sha256Hex(saltHex, pin) : "";

        if (!TextUtils.isEmpty(candidateHash) && constantTimeEquals(expectedHash, candidateHash)) {
            prefs.edit()
                    .putInt(KEY_FAILED_ATTEMPTS, 0)
                    .putLong(KEY_LOCKOUT_UNTIL_MS, 0L)
                    .apply();
            return new VerifyResult(true, false, 0, MAX_FAILED_ATTEMPTS);
        }

        int failed = prefs.getInt(KEY_FAILED_ATTEMPTS, 0) + 1;
        if (failed >= MAX_FAILED_ATTEMPTS) {
            prefs.edit()
                    .putInt(KEY_FAILED_ATTEMPTS, 0)
                    .putLong(KEY_LOCKOUT_UNTIL_MS, now + LOCKOUT_DURATION_MS)
                    .apply();
            return new VerifyResult(false, true, (int) (LOCKOUT_DURATION_MS / 1000L), 0);
        }

        prefs.edit().putInt(KEY_FAILED_ATTEMPTS, failed).apply();
        return new VerifyResult(false, false, 0, MAX_FAILED_ATTEMPTS - failed);
    }

    /**
     * Clears the PIN. Callers must verify the current PIN first when hasPin() is true.
     */
    public synchronized void clearPin() {
        prefs.edit()
                .remove(KEY_PIN_SALT)
                .remove(KEY_PIN_HASH)
                .putInt(KEY_FAILED_ATTEMPTS, 0)
                .putLong(KEY_LOCKOUT_UNTIL_MS, 0L)
                .apply();
    }

    private static String sha256Hex(String saltHex, String pin) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(saltHex.getBytes(StandardCharsets.UTF_8));
            md.update((byte) ':');
            md.update(pin.getBytes(StandardCharsets.UTF_8));
            return toHex(md.digest());
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null || a.length() != b.length()) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < a.length(); i++) {
            diff |= a.charAt(i) ^ b.charAt(i);
        }
        return diff == 0;
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            int v = b & 0xFF;
            if (v < 16) {
                sb.append('0');
            }
            sb.append(Integer.toHexString(v));
        }
        return sb.toString();
    }
}
