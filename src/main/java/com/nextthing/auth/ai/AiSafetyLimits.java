package com.nextthing.auth.ai;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Hard security limits for the AI boundary. These limits are intentionally not
 * controlled by the model or request payload.
 */
public final class AiSafetyLimits {

    public static final int MAX_USER_MESSAGE_CHARS = 16_000;
    public static final int MAX_MODEL_REPLY_CHARS = 32_000;
    public static final int MAX_MODEL_REQUEST_BYTES = 512 * 1024;
    public static final int MAX_PROVIDER_RESPONSE_BYTES = 512 * 1024;
    public static final int MAX_TOOL_RESULT_CHARS = 64_000;
    public static final int MAX_TOOL_ITEMS = 50;
    public static final int MAX_TOOL_STRING_CHARS = 4_000;
    public static final int MAX_STREAM_LINE_CHARS = 128_000;
    private static final int MAX_NESTING_DEPTH = 8;
    private static final int MAX_MAP_ENTRIES = 100;
    private static final String TRUNCATED_SUFFIX = "...[truncated]";
    private static final Set<String> ALLOWED_PROVIDER_HOSTS = Set.of("api.deepseek.com");

    private AiSafetyLimits() {
    }

    public static void validateProviderBaseUrl(String baseUrl) {
        try {
            URI uri = new URI(baseUrl);
            boolean valid = "https".equalsIgnoreCase(uri.getScheme())
                    && uri.getHost() != null
                    && ALLOWED_PROVIDER_HOSTS.contains(uri.getHost().toLowerCase(Locale.ROOT))
                    && uri.getUserInfo() == null
                    && uri.getQuery() == null
                    && uri.getFragment() == null
                    && (uri.getPort() == -1 || uri.getPort() == 443);
            if (!valid) {
                throw new IllegalArgumentException("AI provider base URL is not allowed");
            }
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("AI provider base URL is invalid", e);
        }
    }

    public static void requireModelRequestWithinLimit(String jsonBody) {
        int bytes = jsonBody.getBytes(StandardCharsets.UTF_8).length;
        if (bytes > MAX_MODEL_REQUEST_BYTES) {
            throw new IllegalArgumentException("AI model request exceeds the security limit");
        }
    }

    public static String limitReply(String value) {
        return truncate(value, MAX_MODEL_REPLY_CHARS);
    }

    public static String redactBlockedFragments(String value, Collection<String> blockedFragments) {
        if (value == null || value.isEmpty() || blockedFragments == null
                || blockedFragments.isEmpty()) {
            return value;
        }
        String safe = value;
        List<String> fragments = blockedFragments.stream()
                .filter(fragment -> fragment != null && !fragment.isBlank())
                .distinct()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .toList();
        for (String fragment : fragments) {
            safe = safe.replace(fragment, "[untrusted-content-redacted]");
        }
        return safe;
    }

    public static Object sanitizeToolResult(Object value) {
        return sanitize(value, 0);
    }

    private static Object sanitize(Object value, int depth) {
        if (value == null || value instanceof Number || value instanceof Boolean) {
            return value;
        }
        if (value instanceof CharSequence chars) {
            return truncate(chars.toString(), MAX_TOOL_STRING_CHARS);
        }
        if (depth >= MAX_NESTING_DEPTH) {
            return "[depth-limit]";
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> safe = new LinkedHashMap<>();
            int count = 0;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (count >= MAX_MAP_ENTRIES) {
                    safe.put("_truncated", true);
                    break;
                }
                String key = truncate(String.valueOf(entry.getKey()), 128);
                safe.put(key, sanitize(entry.getValue(), depth + 1));
                count++;
            }
            return safe;
        }
        if (value instanceof Collection<?> collection) {
            List<Object> safe = new ArrayList<>();
            int count = 0;
            for (Object item : collection) {
                if (count >= MAX_TOOL_ITEMS) break;
                safe.add(sanitize(item, depth + 1));
                count++;
            }
            if (collection.size() > MAX_TOOL_ITEMS) {
                safe.add(Map.of("_truncated", true, "omitted", collection.size() - MAX_TOOL_ITEMS));
            }
            return safe;
        }
        return truncate(String.valueOf(value), MAX_TOOL_STRING_CHARS);
    }

    private static String truncate(String value, int maxChars) {
        if (value == null || value.length() <= maxChars) return value;
        int end = Math.max(0, maxChars - TRUNCATED_SUFFIX.length());
        return value.substring(0, end) + TRUNCATED_SUFFIX;
    }
}
