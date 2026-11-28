package com.nextthing.auth.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.adk.models.LlmResponse;
import com.google.genai.types.Part;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DeepSeekStreamAccumulatorTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final DeepSeekStreamAccumulator accumulator = new DeepSeekStreamAccumulator(mapper);

    @Test
    void emitsTextImmediatelyAndRetainsSnapshotAndUsage() throws Exception {
        LlmResponse first = accumulator.accept(chunk(Map.of("content", "你好"), null)).orElseThrow();
        assertTrue(first.partial().orElseThrow());
        assertEquals("你好", text(first));
        assertEquals("世界", text(accumulator.accept(chunk(Map.of("content", "世界"), "stop")).orElseThrow()));
        accumulator.accept("""
                {"choices":[],"usage":{"prompt_tokens":12,"completion_tokens":4,
                "total_tokens":16,"prompt_cache_hit_tokens":8}}
                """);
        LlmResponse result = accumulator.finish();
        assertEquals("你好世界", text(result));
        assertFalse(result.partial().orElseThrow());
        assertTrue(result.turnComplete().orElseThrow());
        assertEquals(8, result.usageMetadata().orElseThrow().cachedContentTokenCount().orElseThrow());
    }

    @Test
    void assemblesInterleavedToolArgumentsWithoutEmittingIncompleteTools() throws Exception {
        assertTrue(accumulator.accept(tool(1, "call-b", "queryTasks", "{\"status\":" )).isEmpty());
        assertTrue(accumulator.accept(tool(0, "call-a", "getTask", "{\"id\":" )).isEmpty());
        assertTrue(accumulator.accept(tool(1, "", "", "\"pending\"}" )).isEmpty());
        assertTrue(accumulator.accept(tool(0, "", "", "\"task-1\"}" )).isEmpty());
        accumulator.accept(chunk(Map.of(), "tool_calls"));
        LlmResponse result = accumulator.finish();
        var parts = result.content().orElseThrow().parts().orElseThrow();
        assertEquals(2, parts.size());
        var first = parts.get(0).functionCall().orElseThrow();
        assertEquals("call-a", first.id().orElseThrow());
        assertEquals("task-1", first.args().orElseThrow().get("id"));
        assertEquals("pending", parts.get(1).functionCall().orElseThrow().args().orElseThrow().get("status"));
        assertFalse(result.turnComplete().orElseThrow());
    }

    @Test
    void rejectsTruncatedOrMalformedToolCallsAndIncompleteCompletions() throws Exception {
        accumulator.accept(tool(0, "call-a", "createTask", "{\"title\":"));
        assertThrows(IOException.class, accumulator::finish);
        accumulator.accept(chunk(Map.of(), "tool_calls"));
        assertThrows(IOException.class, accumulator::finish);
    }

    @Test
    void ignoresReasoningAndRejectsOversizedText() throws Exception {
        assertTrue(accumulator.accept(chunk(Map.of("reasoning_content", "private reasoning"), null)).isEmpty());
        assertThrows(IOException.class, () -> accumulator.accept(chunk(
                Map.of("content", "x".repeat(AiSafetyLimits.MAX_MODEL_REPLY_CHARS + 1)), null)));
    }

    @Test
    void rejectsLengthLimitAndProviderErrors() throws Exception {
        accumulator.accept(chunk(Map.of("content", "partial"), "length"));
        assertThrows(IOException.class, accumulator::finish);
        assertThrows(IOException.class, () -> new DeepSeekStreamAccumulator(mapper).accept(
                "{\"error\":{\"message\":\"provider failed\"}}"));
    }

    private String text(LlmResponse response) {
        return response.content().orElseThrow().parts().orElseThrow().stream()
                .map(Part::text).flatMap(java.util.Optional::stream).reduce("", String::concat);
    }

    private String chunk(Map<String, Object> delta, String finish) throws Exception {
        var root = mapper.createObjectNode();
        var choice = root.putArray("choices").addObject();
        choice.set("delta", mapper.valueToTree(delta));
        choice.put("finish_reason", finish);
        return root.toString();
    }

    private String tool(int index, String id, String name, String args) throws Exception {
        return chunk(Map.of("tool_calls", java.util.List.of(Map.of("index", index, "id", id,
                "function", Map.of("name", name, "arguments", args)))), null);
    }
}
