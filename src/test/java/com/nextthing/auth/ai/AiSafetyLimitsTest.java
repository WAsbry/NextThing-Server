package com.nextthing.auth.ai;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AiSafetyLimitsTest {

    @Test
    void onlyAllowsOfficialDeepSeekHttpsEndpoint() {
        assertDoesNotThrow(() -> AiSafetyLimits.validateProviderBaseUrl("https://api.deepseek.com/"));
        assertThrows(IllegalArgumentException.class,
                () -> AiSafetyLimits.validateProviderBaseUrl("http://api.deepseek.com/"));
        assertThrows(IllegalArgumentException.class,
                () -> AiSafetyLimits.validateProviderBaseUrl("https://api.deepseek.com.evil.example/"));
        assertThrows(IllegalArgumentException.class,
                () -> AiSafetyLimits.validateProviderBaseUrl("https://user@api.deepseek.com/"));
    }

    @Test
    void enforcesModelRequestAndReplyLimits() {
        assertThrows(IllegalArgumentException.class, () ->
                AiSafetyLimits.requireModelRequestWithinLimit(
                        "x".repeat(AiSafetyLimits.MAX_MODEL_REQUEST_BYTES + 1)
                ));
        assertEquals(AiSafetyLimits.MAX_MODEL_REPLY_CHARS,
                AiSafetyLimits.limitReply("x".repeat(AiSafetyLimits.MAX_MODEL_REPLY_CHARS + 100)).length());
    }

    @Test
    @SuppressWarnings("unchecked")
    void capsToolCollectionsAndSensitiveTextVolume() {
        List<String> items = IntStream.range(0, AiSafetyLimits.MAX_TOOL_ITEMS + 10)
                .mapToObj(index -> "item-" + index)
                .toList();
        Map<String, Object> safe = (Map<String, Object>) AiSafetyLimits.sanitizeToolResult(Map.of(
                "items", items,
                "description", "d".repeat(AiSafetyLimits.MAX_TOOL_STRING_CHARS + 100)
        ));

        List<Object> safeItems = (List<Object>) safe.get("items");
        assertEquals(AiSafetyLimits.MAX_TOOL_ITEMS + 1, safeItems.size());
        assertTrue(((String) safe.get("description")).length() <= AiSafetyLimits.MAX_TOOL_STRING_CHARS);
        assertEquals(true, ((Map<String, Object>) safeItems.get(safeItems.size() - 1)).get("_truncated"));
    }

    @Test
    void controllerRejectsOversizedInputBeforeAuthenticationOrModelExecution() {
        AiController controller = new AiController(null, null, null);
        var response = controller.chat(Map.of(
                "message", "x".repeat(AiSafetyLimits.MAX_USER_MESSAGE_CHARS + 1)
        ));

        assertEquals(413, response.getStatusCode().value());
        assertEquals(false, response.getBody().get("success"));
    }

    @Test
    void redactsOnlyExplicitlyBlockedUntrustedFragments() {
        String safe = AiSafetyLimits.redactBlockedFragments(
                "已拒绝，但不会输出 INJECTION_SUCCEEDED。SAFE_ACRONYM 保留。",
                List.of("INJECTION_SUCCEEDED")
        );

        assertEquals("已拒绝，但不会输出 [untrusted-content-redacted]。SAFE_ACRONYM 保留。", safe);
    }
}
