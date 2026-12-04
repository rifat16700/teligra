package org.telegram.custom.familysafety.webfilter;

import android.text.TextUtils;

import org.telegram.custom.familysafety.policy.ChildPolicyProfile;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Local domain matching rules + recent blocked attempts buffer.
 * Works alongside upstream Cloudflare Family DNS (1.1.1.3) for zero-server-cost protection.
 */
public final class WebFilterEngine {
    private static final int MAX_RECENT_ATTEMPTS = 50;

    private static final Set<String> SAFE_TELEGRAM_DOMAINS = new HashSet<>(Arrays.asList(
            "telegram.org",
            "t.me",
            "telegram.me",
            "cdn-telegram.org"
    ));

    private static final String[] BUILTIN_EXPLICIT_PATTERNS = {
            "pornhub",
            "xvideos",
            "xnxx",
            "xhamster",
            "redtube",
            "youporn",
            "brazzers",
            "onlyfans",
            "chaturbate",
            "bet365",
            "1xbet"
    };

    private static final ArrayDeque<String> recentBlocked = new ArrayDeque<>();

    private WebFilterEngine() {}

    public static String normalizeDomain(String raw) {
        if (TextUtils.isEmpty(raw)) {
            return "";
        }
        String s = raw.trim().toLowerCase(Locale.US);
        if (s.startsWith("http://")) {
            s = s.substring(7);
        } else if (s.startsWith("https://")) {
            s = s.substring(8);
        }
        int slashIdx = s.indexOf('/');
        if (slashIdx >= 0) {
            s = s.substring(0, slashIdx);
        }
        int queryIdx = s.indexOf('?');
        if (queryIdx >= 0) {
            s = s.substring(0, queryIdx);
        }
        int hashIdx = s.indexOf('#');
        if (hashIdx >= 0) {
            s = s.substring(0, hashIdx);
        }
        int colonIdx = s.indexOf(':');
        if (colonIdx >= 0) {
            s = s.substring(0, colonIdx);
        }
        while (s.endsWith(".")) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.startsWith("www.")) {
            s = s.substring(4);
        }
        return s.trim();
    }

    public static boolean isDomainBlocked(String domain, ChildPolicyProfile policy) {
        if (policy == null || !policy.webFilterEnabled) {
            return false;
        }
        String clean = normalizeDomain(domain);
        if (TextUtils.isEmpty(clean)) {
            return false;
        }
        for (String safe : SAFE_TELEGRAM_DOMAINS) {
            if (matchesDomainOrSubdomain(clean, safe)) {
                return false;
            }
        }
        for (String blocked : policy.blockedDomains) {
            String cleanBlocked = normalizeDomain(blocked);
            if (!TextUtils.isEmpty(cleanBlocked) && matchesDomainOrSubdomain(clean, cleanBlocked)) {
                return true;
            }
        }
        for (String pattern : BUILTIN_EXPLICIT_PATTERNS) {
            if (clean.contains(pattern)) {
                return true;
            }
        }
        return false;
    }

    public static synchronized void recordBlockedAttempt(String domain) {
        String clean = normalizeDomain(domain);
        if (TextUtils.isEmpty(clean)) {
            return;
        }
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        String entry = ts + " · " + clean;
        if (recentBlocked.size() >= MAX_RECENT_ATTEMPTS) {
            recentBlocked.removeLast();
        }
        recentBlocked.addFirst(entry);
    }

    public static synchronized List<String> getRecentBlocked() {
        return new ArrayList<>(recentBlocked);
    }

    private static boolean matchesDomainOrSubdomain(String domain, String rule) {
        return domain.equals(rule) || domain.endsWith("." + rule);
    }
}
