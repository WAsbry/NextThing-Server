package com.nextthing.auth.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.adk.models.LlmResponse;
import com.google.genai.types.Content;
import com.google.genai.types.FunctionCall;
import com.google.genai.types.GenerateContentResponseUsageMetadata;
import com.google.genai.types.Part;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** One provider completion: emit text deltas, assemble tools, then produce an ADK history snapshot. */
final class DeepSeekStreamAccumulator {
    private final ObjectMapper mapper;
    private final StringBuilder text = new StringBuilder();
    private final Map<Integer, ToolDelta> tools = new TreeMap<>();
    private String finishReason;
    private GenerateContentResponseUsageMetadata usage;

    DeepSeekStreamAccumulator(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    Optional<LlmResponse> accept(String data) throws IOException {
        JsonNode root = mapper.readTree(data);
        if (root == null || !root.isObject() || root.has("error")) {
            throw new IOException("Invalid DeepSeek stream response");
        }
        JsonNode usageNode = root.path("usage");
        if (usageNode.isObject()) {
            int prompt = Math.max(0, usageNode.path("prompt_tokens").asInt());
            int completion = Math.max(0, usageNode.path("completion_tokens").asInt());
            usage = GenerateContentResponseUsageMetadata.builder()
                    .promptTokenCount(prompt)
                    .candidatesTokenCount(completion)
                    .totalTokenCount(Math.max(prompt + completion, usageNode.path("total_tokens").asInt()))
                    .cachedContentTokenCount(Math.min(prompt,
                            Math.max(0, usageNode.path("prompt_cache_hit_tokens").asInt())))
                    .build();
        }
        JsonNode choices = root.path("choices");
        if (!choices.isArray()) throw new IOException("Missing DeepSeek choices");
        if (choices.isEmpty()) return Optional.empty();
        if (finishReason != null) throw new IOException("Unexpected chunk after completion");
        JsonNode choice = choices.get(0);
        JsonNode delta = choice.path("delta");
        for (JsonNode fragment : delta.path("tool_calls")) {
            int index = fragment.path("index").asInt(-1);
            if (index < 0 || index >= 128) throw new IOException("Invalid tool call index");
            ToolDelta tool = tools.computeIfAbsent(index, ignored -> new ToolDelta());
            append(tool.id, fragment.path("id").asText(""));
            append(tool.name, fragment.path("function").path("name").asText(""));
            append(tool.arguments, fragment.path("function").path("arguments").asText(""));
        }
        String addedText = delta.path("content").asText("");
        append(text, addedText);
        if (choice.hasNonNull("finish_reason")) finishReason = choice.get("finish_reason").asText();
        if (addedText.isEmpty()) return Optional.empty();
        return Optional.of(LlmResponse.builder()
                .content(Content.builder().role("model").parts(List.of(Part.fromText(addedText))).build())
                .partial(true)
                .build());
    }

    LlmResponse finish() throws IOException {
        if (!"stop".equals(finishReason) && !"tool_calls".equals(finishReason)) {
            throw new IOException("Incomplete DeepSeek response: " + finishReason);
        }
        if ("tool_calls".equals(finishReason) != !tools.isEmpty()) {
            throw new IOException("Tool calls do not match completion reason");
        }
        List<Part> parts = new ArrayList<>();
        if (!text.isEmpty()) parts.add(Part.fromText(text.toString()));
        for (ToolDelta tool : tools.values()) {
            if (tool.id.isEmpty() || tool.name.isEmpty()) throw new IOException("Incomplete tool call");
            JsonNode args = mapper.readTree(tool.arguments.toString());
            if (args == null || !args.isObject()) throw new IOException("Invalid tool arguments");
            @SuppressWarnings("unchecked")
            Map<String, Object> values = mapper.convertValue(args, Map.class);
            parts.add(Part.builder().functionCall(FunctionCall.builder()
                    .id(tool.id.toString()).name(tool.name.toString()).args(values).build()).build());
        }
        LlmResponse.Builder response = LlmResponse.builder()
                .content(Content.builder().role("model").parts(parts).build())
                .partial(false)
                .turnComplete("stop".equals(finishReason));
        if (usage != null) response.usageMetadata(usage);
        return response.build();
    }

    private void append(StringBuilder target, String value) throws IOException {
        if (target.length() + value.length() > AiSafetyLimits.MAX_MODEL_REPLY_CHARS) {
            throw new IOException("DeepSeek stream output exceeds the security limit");
        }
        target.append(value);
    }

    private static final class ToolDelta {
        private final StringBuilder id = new StringBuilder();
        private final StringBuilder name = new StringBuilder();
        private final StringBuilder arguments = new StringBuilder();
    }
}
