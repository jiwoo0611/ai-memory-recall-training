package com.konkuk.memory.service;

import java.util.regex.Pattern;

/** Defense in depth for necessary short text. No raw input manifest, quotes or images are persisted. */
public final class VerificationStoredTextSanitizer {
    private VerificationStoredTextSanitizer() {}
    private static final Pattern SECRETS = Pattern.compile(
            "(?i)data:image/[^\\s]+|Bearer\\s+[^\\s]+|sk-[A-Za-z0-9_-]{12,}|AIza[A-Za-z0-9_-]{20,}|"
            + "eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+|"
            + "(?:api[_-]?key|password|secret|token)\\s*[:=]\\s*[^\\s,;]+|"
            + "[A-Za-z0-9+/]{200,}={0,2}|-----BEGIN[\\s\\S]*?PRIVATE KEY-----[\\s\\S]*?-----END[\\s\\S]*?PRIVATE KEY-----");
    public static String clean(String text, int max) {
        if (text == null) return null;
        String safe = SECRETS.matcher(text).replaceAll("[REDACTED]");
        return safe.substring(0, Math.min(max, safe.length()));
    }
    public static boolean unsafe(String text) { return text != null && SECRETS.matcher(text).find(); }
    public static String code(String text) {
        return text != null && text.matches("[A-Z][A-Z0-9_]{0,63}") ? text : "INVALID_ERROR_CODE";
    }
}
