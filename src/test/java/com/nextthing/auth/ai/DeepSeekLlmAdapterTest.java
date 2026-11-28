package com.nextthing.auth.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.adk.models.LlmRequest;
import com.google.adk.models.LlmResponse;
import com.google.genai.types.Content;
import com.google.genai.types.FunctionCall;
import com.google.genai.types.FunctionResponse;
import com.google.genai.types.Part;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeepSeekLlmAdapterTest {

    private final DeepSeekLlmAdapter adapter = new DeepSeekLlmAdapter(
            "deepseek-v4-flash",
            "https://api.deepseek.com/",
            "test-key"
    );

    @Test
    void parsesPlainTextResponse() throws Exception {
        LlmResponse response = adapter.parseOpenAiResponse("""
                {
                  "choices": [{
                    "message": {"role": "assistant", "content": "你好，我是 NextThing 助手"},
                    "finish_reason": "stop"
                  }]
                }
                """);

        assertEquals("你好，我是 NextThing 助手", firstPart(response).text().orElseThrow());
        assertTrue(response.turnComplete().orElse(false));
    }

    @Test
    void preservesStructuredJsonText() throws Exception {
        LlmResponse response = adapter.parseOpenAiResponse("""
                {
                  "choices": [{
                    "message": {"role": "assistant", "content": "{\\\"title\\\":\\\"开会\\\",\\\"urgent\\\":true}"},
                    "finish_reason": "stop"
                  }]
                }
                """);

        assertEquals("{\"title\":\"开会\",\"urgent\":true}", firstPart(response).text().orElseThrow());
    }

    @Test
    void preservesToolCallIdFromModelResponse() throws Exception {
        LlmResponse response = adapter.parseOpenAiResponse("""
                {
                  "choices": [{
                    "message": {
                      "role": "assistant",
                      "content": null,
                      "tool_calls": [{
                        "id": "call_create_1",
                        "type": "function",
                        "function": {"name": "createTask", "arguments": "{\\\"title\\\":\\\"开会\\\"}"}
                      }]
                    },
                    "finish_reason": "tool_calls"
                  }]
                }
                """);

        FunctionCall call = firstPart(response).functionCall().orElseThrow();
        assertEquals("call_create_1", call.id().orElseThrow());
        assertEquals("createTask", call.name().orElseThrow());
        assertEquals("开会", call.args().orElseThrow().get("title"));
    }

    @Test
    void replaysMatchingToolCallIdInMultiTurnRequest() {
        FunctionCall call = FunctionCall.builder()
                .id("call_create_1")
                .name("createTask")
                .args(Map.of("title", "开会"))
                .build();
        FunctionResponse toolResult = FunctionResponse.builder()
                .id("call_create_1")
                .name("createTask")
                .response(Map.of("success", true, "taskId", "task-1"))
                .build();
        LlmRequest request = LlmRequest.builder()
                .model("deepseek-v4-flash")
                .contents(List.of(
                        Content.builder()
                                .role("model")
                                .parts(List.of(Part.builder().functionCall(call).build()))
                                .build(),
                        Content.builder()
                                .role("user")
                                .parts(List.of(Part.builder().functionResponse(toolResult).build()))
                                .build()
                ))
                .build();

        ObjectNode openAiRequest = adapter.buildOpenAiRequest(request, false);
        JsonNode messages = openAiRequest.path("messages");

        assertEquals(2, messages.size());
        assertEquals("call_create_1", messages.get(0).path("tool_calls").get(0).path("id").asText());
        assertEquals("call_create_1", messages.get(1).path("tool_call_id").asText());
    }

    @Test
    void requestsStreamingUsageForTokenAccounting() {
        var request = adapter.buildOpenAiRequest(LlmRequest.builder().build(), true);
        assertTrue(request.path("stream").asBoolean());
        assertTrue(request.path("stream_options").path("include_usage").asBoolean());
    }

    @Test
    void mapsDeepSeekUsageAndCacheTokensToAdkMetadata() throws Exception {
        LlmResponse response = adapter.parseOpenAiResponse("""
                {
                  "choices": [{
                    "message": {"role": "assistant", "content": "ok"},
                    "finish_reason": "stop"
                  }],
                  "usage": {
                    "prompt_tokens": 120,
                    "completion_tokens": 30,
                    "total_tokens": 150,
                    "prompt_cache_hit_tokens": 80,
                    "prompt_cache_miss_tokens": 40
                  }
                }
                """);

        var usage = response.usageMetadata().orElseThrow();
        assertEquals(120, usage.promptTokenCount().orElseThrow());
        assertEquals(30, usage.candidatesTokenCount().orElseThrow());
        assertEquals(150, usage.totalTokenCount().orElseThrow());
        assertEquals(80, usage.cachedContentTokenCount().orElseThrow());
    }

    private Part firstPart(LlmResponse response) {
        return response.content().orElseThrow().parts().orElseThrow().get(0);
    }
}
