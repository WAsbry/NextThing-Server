package com.nextthing.auth.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

@Component
public class DeepSeekStructuredAiClient implements StructuredAiClient {
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    private final AiProperties properties;
    private final AiModelRegistry modelRegistry;
    private final ObjectMapper objectMapper;
    private final OkHttpClient httpClient;

    public DeepSeekStructuredAiClient(
            AiProperties properties,
            AiModelRegistry modelRegistry,
            ObjectMapper objectMapper
    ) {
        this.properties = properties;
        this.modelRegistry = modelRegistry;
        this.objectMapper = objectMapper;
        AiSafetyLimits.validateProviderBaseUrl(properties.getDeepseek().getBaseUrl());
        this.httpClient = new OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .build();
    }

    @Override
    public Completion completeJson(String systemInstruction, String userMessage) {
        String apiKey = properties.getDeepseek().getApiKey();
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("DeepSeek API key is not configured");
        }

        ObjectNode root = objectMapper.createObjectNode();
        root.put("model", modelRegistry.modelFor(AiModelCapability.STRUCTURED_OUTPUT));
        root.put("stream", false);
        root.put("temperature", 0);
        root.put("max_tokens", 256);
        ObjectNode responseFormat = root.putObject("response_format");
        responseFormat.put("type", "json_object");
        ArrayNode messages = root.putArray("messages");
        messages.addObject().put("role", "system").put("content", systemInstruction);
        messages.addObject().put("role", "user").put("content", userMessage);

        try {
            String requestJson = objectMapper.writeValueAsString(root);
            AiSafetyLimits.requireModelRequestWithinLimit(requestJson);
            String baseUrl = properties.getDeepseek().getBaseUrl();
            String url = (baseUrl.endsWith("/") ? baseUrl : baseUrl + "/") + "v1/chat/completions";
            Request request = new Request.Builder()
                    .url(url)
                    .addHeader("Authorization", "Bearer " + apiKey)
                    .post(RequestBody.create(requestJson, JSON))
                    .build();
            try (Response response = httpClient.newCall(request).execute()) {
                if (!response.isSuccessful()) {
                    throw new IllegalStateException("DeepSeek relevance request failed: " + response.code());
                }
                ResponseBody body = response.body();
                if (body == null || body.contentLength() > AiSafetyLimits.MAX_PROVIDER_RESPONSE_BYTES) {
                    throw new IllegalStateException("DeepSeek relevance response is empty or too large");
                }
                JsonNode json = objectMapper.readTree(body.string());
                String text = json.path("choices").path(0).path("message").path("content").asText("");
                if (text.isBlank()) throw new IllegalStateException("DeepSeek relevance response has no content");
                JsonNode usage = json.path("usage");
                return new Completion(
                        AiSafetyLimits.limitReply(text),
                        usage.path("prompt_tokens").asLong(0),
                        usage.path("completion_tokens").asLong(0),
                        usage.path("total_tokens").asLong(0)
                );
            }
        } catch (IOException e) {
            throw new IllegalStateException("DeepSeek relevance request failed", e);
        }
    }
}
