package com.nextthing.auth.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.adk.models.BaseLlm;
import com.google.adk.models.BaseLlmConnection;
import com.google.adk.models.LlmRequest;
import com.google.adk.models.LlmResponse;
import com.google.genai.types.*;
import io.reactivex.rxjava3.core.Flowable;
import okhttp3.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * DeepSeek LLM 适配器
 *
 * 继承 Google ADK 的 BaseLlm，将 DeepSeek（OpenAI 兼容 API）接入 ADK 框架。
 * 核心工作：将 ADK 的 LlmRequest 转换为 OpenAI Chat Completion 格式，
 *          再将响应转换为 ADK 的 LlmResponse。
 */
public final class DeepSeekLlmAdapter extends BaseLlm {

    private static final Logger log = LoggerFactory.getLogger(DeepSeekLlmAdapter.class);
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new com.fasterxml.jackson.datatype.jdk8.Jdk8Module())
            .setSerializationInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL);
    private static final MediaType JSON_MT = MediaType.get("application/json; charset=utf-8");

    private final String baseUrl;
    private final String apiKey;
    private final OkHttpClient httpClient;

    public DeepSeekLlmAdapter(String model, String baseUrl, String apiKey) {
        this(model, baseUrl, apiKey, new OkHttpClient.Builder()
                .connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
                .build());
    }

    DeepSeekLlmAdapter(String model, String baseUrl, String apiKey, OkHttpClient httpClient) {
        super(model);
        AiSafetyLimits.validateProviderBaseUrl(baseUrl);
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl : baseUrl + "/";
        this.apiKey = apiKey;
        this.httpClient = httpClient;
    }

    @Override
    public Flowable<LlmResponse> generateContent(LlmRequest llmRequest, boolean stream) {
        if (stream) return generateStream(llmRequest);
        return Flowable.fromCallable(() -> generateNonStream(llmRequest));
    }

    @Override
    public BaseLlmConnection connect(LlmRequest llmRequest) {
        // Live connection 模式，当前不需要，抛出不支持
        throw new UnsupportedOperationException("DeepSeek adapter does not support live connections");
    }

    /**
     * 非流式调用
     */
    private LlmResponse generateNonStream(LlmRequest llmRequest) throws IOException {
        requireConfiguredApiKey();
        ObjectNode requestBody = buildOpenAiRequest(llmRequest, false);
        String url = baseUrl + "v1/chat/completions";
        String jsonBody = MAPPER.writeValueAsString(requestBody);
        AiSafetyLimits.requireModelRequestWithinLimit(jsonBody);
        log.debug("DeepSeek request: model={}, messages={}, tools={}",
                model(), requestBody.path("messages").size(), requestBody.path("tools").size());

        Request request = new Request.Builder()
                .url(url)
                .addHeader("Authorization", "Bearer " + apiKey)
                .addHeader("Content-Type", "application/json")
                .post(RequestBody.create(jsonBody, JSON_MT))
                .build();

        try (Response response = httpClient.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                log.error("DeepSeek API error: status={}", response.code());
                return LlmResponse.builder()
                        .errorMessage("DeepSeek API error: " + response.code())
                        .build();
            }
            String body = readBodyLimited(response.body());
            return parseOpenAiResponse(body);
        }
    }

    /**
     * 流式调用（SSE）
     */
    private Flowable<LlmResponse> generateStream(LlmRequest llmRequest) {
        requireConfiguredApiKey();
        ObjectNode requestBody = buildOpenAiRequest(llmRequest, true);
        String url = baseUrl + "v1/chat/completions";

        return Flowable.create(emitter -> {
            String jsonBody = MAPPER.writeValueAsString(requestBody);
            AiSafetyLimits.requireModelRequestWithinLimit(jsonBody);
            Request request = new Request.Builder()
                    .url(url)
                    .addHeader("Authorization", "Bearer " + apiKey)
                    .addHeader("Content-Type", "application/json")
                    .post(RequestBody.create(jsonBody, JSON_MT))
                    .build();

            Call call = httpClient.newCall(request);
            emitter.setCancellable(call::cancel);
            try (Response httpResponse = call.execute()) {
                if (!httpResponse.isSuccessful()) {
                    int status = httpResponse.code();
                    throw new IOException("DeepSeek API error: " + status);
                }
                ResponseBody responseBody = httpResponse.body();
                if (responseBody == null) {
                    throw new IOException("Empty response body");
                }
                if (responseBody.contentLength() > AiSafetyLimits.MAX_PROVIDER_RESPONSE_BYTES) {
                    throw new IOException("DeepSeek response exceeds the security limit");
                }
                var source = responseBody.source();
                DeepSeekStreamAccumulator accumulator = new DeepSeekStreamAccumulator(MAPPER);
                StringBuilder eventData = new StringBuilder();
                long receivedBytes = 0;
                while (!emitter.isCancelled() && !source.exhausted()) {
                    String line = source.readUtf8LineStrict(AiSafetyLimits.MAX_STREAM_LINE_CHARS);
                    receivedBytes += line.getBytes(StandardCharsets.UTF_8).length + 1;
                    if (receivedBytes > AiSafetyLimits.MAX_PROVIDER_RESPONSE_BYTES) {
                        throw new IOException("DeepSeek response exceeds the security limit");
                    }
                    if (line.isEmpty() && !eventData.isEmpty()) {
                        String data = eventData.toString();
                        eventData.setLength(0);
                        if ("[DONE]".equals(data.trim())) {
                            // 完整快照供 ADK 保存会话；工具参数完整后才允许执行。
                            emitter.onNext(accumulator.finish());
                            emitter.onComplete();
                            return;
                        }
                        accumulator.accept(data).ifPresent(emitter::onNext);
                    } else if (line.startsWith("data:")) {
                        if (!eventData.isEmpty()) eventData.append('\n');
                        String value = line.substring(5);
                        eventData.append(value.startsWith(" ") ? value.substring(1) : value);
                    }
                }
                if (!emitter.isCancelled()) {
                    throw new IOException("DeepSeek stream ended before [DONE]");
                }
            }
        }, io.reactivex.rxjava3.core.BackpressureStrategy.BUFFER);
    }

    /**
     * 构建 OpenAI Chat Completion 请求体
     */
    ObjectNode buildOpenAiRequest(LlmRequest llmRequest, boolean stream) {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("model", model());
        root.put("stream", stream);
        if (stream) root.putObject("stream_options").put("include_usage", true);

        ArrayNode messages = MAPPER.createArrayNode();

        // 系统指令
        String systemInstruction = llmRequest.getFirstSystemInstruction().orElse("");
        if (!systemInstruction.isEmpty()) {
            ObjectNode sysMsg = MAPPER.createObjectNode();
            sysMsg.put("role", "system");
            sysMsg.put("content", systemInstruction);
            messages.add(sysMsg);
        }

        // 历史消息
        // 收集所有 functionCall 的 id，用于给没有 id 的 functionResponse 匹配
        List<String> allCallIds = new ArrayList<>();
        for (Content content : llmRequest.contents()) {
            content.parts().ifPresent(parts -> {
                for (Part part : parts) {
                    part.functionCall().ifPresent(fc ->
                            fc.id().ifPresent(allCallIds::add));
                }
            });
        }

        AtomicInteger callIdIndex = new AtomicInteger(0);
        for (Content content : llmRequest.contents()) {
            String role = "user";
            if (content.role().isPresent()) {
                role = content.role().get();
            }
            if (!"user".equals(role) && !"system".equals(role)) {
                role = "assistant";
            }

            final String effectiveRole = role;
            List<Part> partsList = content.parts().orElse(List.of());

            // 先收集当前 Content 中的所有 functionCall，合并为一条 assistant 消息
            ArrayNode groupedToolCalls = MAPPER.createArrayNode();
            StringBuilder textInToolCallContent = new StringBuilder();
            for (Part part : partsList) {
                part.functionCall().ifPresent(fc -> {
                    ObjectNode tc = MAPPER.createObjectNode();
                    String callId = fc.id().orElse("call_" + System.currentTimeMillis() + "_" + groupedToolCalls.size());
                    tc.put("id", callId);
                    tc.put("type", "function");
                    ObjectNode funcObj = MAPPER.createObjectNode();
                    fc.name().ifPresent(name -> funcObj.put("name", name));
                    fc.args().ifPresent(args -> {
                        try {
                            funcObj.put("arguments", MAPPER.writeValueAsString(args));
                        } catch (Exception e) {
                            funcObj.put("arguments", "{}");
                        }
                    });
                    tc.set("function", funcObj);
                    groupedToolCalls.add(tc);
                });
                // 同一 Content 中的文本也收集，合并到 tool_calls 消息里
                if (part.functionCall().isEmpty()) {
                    part.text().ifPresent(t -> {
                        if (!t.isEmpty()) textInToolCallContent.append(t);
                    });
                }
            }

            boolean hasToolCalls = !groupedToolCalls.isEmpty();
            if (hasToolCalls) {
                ObjectNode toolCallMsg = MAPPER.createObjectNode();
                toolCallMsg.put("role", "assistant");
                if (textInToolCallContent.length() > 0) {
                    toolCallMsg.put("content", textInToolCallContent.toString());
                }
                toolCallMsg.set("tool_calls", groupedToolCalls);
                messages.add(toolCallMsg);
            }

            // 处理其他 Part（跳过已合并到 tool_calls 消息中的文本和 functionCall）
            for (Part part : partsList) {
                if (part.functionCall().isPresent()) continue;

                // 文本：如果有 tool_calls，文本已经合并到上面了，跳过
                if (hasToolCalls) {
                    if (part.text().isPresent()) continue;
                }

                // 文本内容（无 tool_calls 时才走到这里）
                if (part.text().isPresent() && !part.text().get().isEmpty()) {
                    ObjectNode msg = MAPPER.createObjectNode();
                    msg.put("role", effectiveRole);
                    msg.put("content", part.text().get());
                    messages.add(msg);
                }

                // Function response -> tool message
                part.functionResponse().ifPresent(fr -> {
                    ObjectNode msg = MAPPER.createObjectNode();
                    msg.put("role", "tool");
                    // 优先用 fr 自带的 id，否则按顺序匹配已收集的 callId
                    String responseCallId;
                    if (fr.id().isPresent() && !fr.id().get().isEmpty()) {
                        responseCallId = fr.id().get();
                    } else if (callIdIndex.get() < allCallIds.size()) {
                        responseCallId = allCallIds.get(callIdIndex.getAndIncrement());
                    } else {
                        responseCallId = "call_" + System.currentTimeMillis();
                    }
                    msg.put("tool_call_id", responseCallId);
                    log.debug("DeepSeek tool response linked: id={}", responseCallId);
                    fr.response().ifPresentOrElse(resp -> {
                        try {
                            Object safeResponse = AiSafetyLimits.sanitizeToolResult(resp);
                            String serialized = MAPPER.writeValueAsString(safeResponse);
                            if (serialized.length() > AiSafetyLimits.MAX_TOOL_RESULT_CHARS) {
                                serialized = MAPPER.writeValueAsString(Map.of(
                                        "success", false,
                                        "truncated", true,
                                        "error", "工具结果超过安全上限，请缩小查询范围"
                                ));
                            }
                            msg.put("content", serialized);
                        } catch (Exception e) {
                            msg.put("content", "{}");
                        }
                    }, () -> msg.put("content", "{}"));
                    messages.add(msg);
                });
            }
        }

        root.set("messages", messages);

        // Tools (function declarations)
        Map<String, com.google.adk.tools.BaseTool> tools = llmRequest.tools();
        if (!tools.isEmpty()) {
            ArrayNode toolsArray = MAPPER.createArrayNode();
            for (var entry : tools.entrySet()) {
                com.google.adk.tools.BaseTool baseTool = entry.getValue();
                baseTool.declaration().ifPresent(fd -> {
                    ObjectNode tool = MAPPER.createObjectNode();
                    tool.put("type", "function");
                    ObjectNode function = MAPPER.createObjectNode();
                    fd.name().ifPresent(n -> function.put("name", n));
                    fd.description().ifPresent(d -> function.put("description", d));
                    fd.parameters().ifPresent(params ->
                            function.set("parameters", convertSchema(params))
                    );
                    tool.set("function", function);
                    toolsArray.add(tool);
                });
            }
            root.set("tools", toolsArray);
        }

        return root;
    }

    /**
     * 解析 OpenAI 非流式响应
     */
    LlmResponse parseOpenAiResponse(String body) throws IOException {
        JsonNode root = MAPPER.readTree(body);
        JsonNode choices = root.get("choices");
        if (choices == null || choices.isEmpty()) {
            return LlmResponse.builder()
                    .errorMessage("No choices in response")
                    .build();
        }

        JsonNode choice = choices.get(0);
        JsonNode message = choice.get("message");
        String finishReason = choice.has("finish_reason") ? choice.get("finish_reason").asText() : null;

        Content.Builder contentBuilder = Content.builder().role("model");

        // 普通文本回复
        if (message.has("content") && !message.get("content").isNull()) {
            String text = AiSafetyLimits.limitReply(message.get("content").asText());
            contentBuilder.parts(List.of(Part.fromText(text)));
        }

        // Tool calls
        if (message.has("tool_calls")) {
            List<Part> parts = new ArrayList<>();
            // 先加文本（如果有）
            if (message.has("content") && !message.get("content").isNull() && !message.get("content").asText().isEmpty()) {
                parts.add(Part.fromText(AiSafetyLimits.limitReply(message.get("content").asText())));
            }
            for (JsonNode tc : message.get("tool_calls")) {
                String callId = tc.get("id").asText();
                String funcName = tc.get("function").get("name").asText();
                String funcArgs = tc.get("function").get("arguments").asText();
                log.debug("DeepSeek tool call received: id={}, name={}", callId, funcName);

                @SuppressWarnings("unchecked")
                Map<String, Object> argsMap = MAPPER.readValue(funcArgs, Map.class);
                FunctionCall functionCall = FunctionCall.builder()
                        .id(callId)
                        .name(funcName)
                        .args(argsMap)
                        .build();
                parts.add(Part.builder().functionCall(functionCall).build());
            }
            contentBuilder.parts(parts);
        }

        LlmResponse.Builder response = LlmResponse.builder()
                .content(contentBuilder.build())
                .turnComplete("stop".equals(finishReason));
        usageMetadata(root).ifPresent(response::usageMetadata);
        return response.build();
    }

    private Optional<GenerateContentResponseUsageMetadata> usageMetadata(JsonNode root) {
        JsonNode usage = root.path("usage");
        if (!usage.isObject()) return Optional.empty();
        int prompt = Math.max(0, usage.path("prompt_tokens").asInt(0));
        int completion = Math.max(0, usage.path("completion_tokens").asInt(0));
        int total = Math.max(prompt + completion, usage.path("total_tokens").asInt(0));
        int cacheHit = Math.max(0, usage.path("prompt_cache_hit_tokens").asInt(0));
        return Optional.of(GenerateContentResponseUsageMetadata.builder()
                .promptTokenCount(prompt)
                .candidatesTokenCount(completion)
                .totalTokenCount(total)
                .cachedContentTokenCount(Math.min(prompt, cacheHit))
                .build());
    }

    private void requireConfiguredApiKey() {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("AI provider credential is not configured");
        }
    }

    private String readBodyLimited(ResponseBody responseBody) throws IOException {
        if (responseBody == null) return "";
        long declaredLength = responseBody.contentLength();
        if (declaredLength > AiSafetyLimits.MAX_PROVIDER_RESPONSE_BYTES) {
            throw new IOException("DeepSeek response exceeds the security limit");
        }

        try (InputStream input = responseBody.byteStream();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8 * 1024];
            int total = 0;
            int read;
            while ((read = input.read(buffer)) != -1) {
                total += read;
                if (total > AiSafetyLimits.MAX_PROVIDER_RESPONSE_BYTES) {
                    throw new IOException("DeepSeek response exceeds the security limit");
                }
                output.write(buffer, 0, read);
            }
            return output.toString(StandardCharsets.UTF_8);
        }
    }

    /**
     * 将 ADK Schema 递归转换为干净的 OpenAI 兼容 JSON Schema。
     * 避免 Jackson 直接序列化 AutoValue 的 Optional 字段产生 null/empty 值。
     */
    private JsonNode convertSchema(com.google.genai.types.Schema schema) {
        ObjectNode node = MAPPER.createObjectNode();

        schema.type().ifPresent(t -> node.put("type", String.valueOf(t).toLowerCase()));
        schema.description().ifPresent(d -> node.put("description", d));
        schema.format().ifPresent(f -> node.put("format", f));

        schema.properties().ifPresent(props -> {
            ObjectNode propsNode = MAPPER.createObjectNode();
            props.forEach((name, propSchema) -> propsNode.set(name, convertSchema(propSchema)));
            if (!propsNode.isEmpty()) {
                node.set("properties", propsNode);
            }
        });

        schema.required().ifPresent(req -> {
            if (!req.isEmpty()) {
                ArrayNode arr = MAPPER.createArrayNode();
                req.forEach(arr::add);
                node.set("required", arr);
            }
        });

        schema.enum_().ifPresent(enums -> {
            if (!enums.isEmpty()) {
                ArrayNode arr = MAPPER.createArrayNode();
                enums.forEach(arr::add);
                node.set("enum", arr);
            }
        });

        schema.items().ifPresent(items -> node.set("items", convertSchema(items)));

        return node;
    }
}
