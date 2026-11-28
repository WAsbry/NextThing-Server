package com.nextthing.auth.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.adk.events.Event;
import com.google.adk.agents.RunConfig;
import com.google.adk.runner.Runner;
import com.google.genai.types.Content;
import com.google.genai.types.FunctionCall;
import com.google.genai.types.FunctionResponse;
import com.google.genai.types.Part;
import io.reactivex.rxjava3.core.Flowable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

@Service
public class AiRunExecutionService {

    private static final Logger log = LoggerFactory.getLogger(AiRunExecutionService.class);
    private static final long RUN_TIMEOUT_SECONDS = 90;

    private final Runner runner;
    private final SessionManager sessionManager;
    private final AiRunService runService;
    private final TaskExecutor taskExecutor;
    private final ObjectMapper objectMapper;
    private final AiModelRegistry modelRegistry;
    private final AiUsageCostService usageCostService;
    private final AgentKnowledgeContextEnricher knowledgeContextEnricher;

    @Autowired
    public AiRunExecutionService(
            @Qualifier("runner") Runner runner,
            SessionManager sessionManager,
            AiRunService runService,
            @Qualifier("aiRunTaskExecutor") TaskExecutor taskExecutor,
            ObjectMapper objectMapper,
            AiModelRegistry modelRegistry,
            AiUsageCostService usageCostService,
            AgentKnowledgeContextEnricher knowledgeContextEnricher
    ) {
        this.runner = runner;
        this.sessionManager = sessionManager;
        this.runService = runService;
        this.taskExecutor = taskExecutor;
        this.objectMapper = objectMapper;
        this.modelRegistry = modelRegistry;
        this.usageCostService = usageCostService;
        this.knowledgeContextEnricher = knowledgeContextEnricher;
    }

    AiRunExecutionService(
            Runner runner,
            SessionManager sessionManager,
            AiRunService runService,
            TaskExecutor taskExecutor,
            ObjectMapper objectMapper,
            AiModelRegistry modelRegistry
    ) {
        this(runner, sessionManager, runService, taskExecutor, objectMapper, modelRegistry,
                new AiUsageCostService(new AiProperties()), null);
    }

    public void submit(long userId, String runId, String sessionId, String message) {
        submit(userId, runId, sessionId, message, false);
    }

    public void submitEphemeral(long userId, String runId, String sessionId, String message) {
        submit(userId, runId, sessionId, message, true);
    }

    private void submit(long userId, String runId, String sessionId, String message, boolean ephemeralSession) {
        try {
            taskExecutor.execute(() -> execute(userId, runId, sessionId, message, ephemeralSession));
        } catch (RejectedExecutionException e) {
            failRun(userId, runId, "EXECUTOR_SATURATED");
            throw e;
        }
    }

    void execute(long userId, String runId, String sessionId, String message) {
        execute(userId, runId, sessionId, message, false);
    }

    private void execute(long userId, String runId, String sessionId, String message, boolean ephemeralSession) {
        long startedNanos = System.nanoTime();
        TraceCounters counters = new TraceCounters();
        try {
            runService.transition(userId, runId, AiRunService.RunStatus.RUNNING, null);
            try (SessionManager.SessionLease lease = sessionManager.acquireSession(userId, sessionId)) {
                AgentKnowledgeContextEnricher.EnrichedMessage enriched = knowledgeContextEnricher == null
                        ? null
                        : knowledgeContextEnricher.enrich(userId, message);
                String effectiveMessage = enriched == null ? message : enriched.text();
                if (enriched != null) {
                    counters.ragTrace = enriched.trace();
                    counters.blockedOutputFragments = enriched.blockedOutputFragments();
                }
                Content userMessage = Content.builder()
                        .role("user")
                        .parts(List.of(Part.fromText(effectiveMessage)))
                        .build();
                counters.agentStartedNanos = System.nanoTime();
                Flowable<Event> events = runner.runAsync(
                        String.valueOf(userId), lease.session().id(), userMessage,
                        RunConfig.builder().streamingMode(RunConfig.StreamingMode.SSE).build()
                );
                events.timeout(RUN_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                        .doOnNext(event -> persistEventParts(userId, runId, event, counters))
                        .blockingSubscribe();
                flushPendingText(userId, runId, counters);
                counters.agentLatencyMs = elapsedMillis(counters.agentStartedNanos);
            }
            updateTrace(userId, runId, startedNanos, counters);
            runService.transition(userId, runId, AiRunService.RunStatus.COMPLETED, null);
        } catch (Exception e) {
            log.error("AI run failed: runId={}, userId={}", runId, userId, e);
            try {
                flushPendingText(userId, runId, counters);
            } catch (Exception flushError) {
                log.warn("Failed to flush guarded AI text: runId={}, userId={}, type={}",
                        runId, userId, flushError.getClass().getSimpleName());
            }
            updateTrace(userId, runId, startedNanos, counters);
            failRun(userId, runId, errorCode(e));
        } finally {
            if (ephemeralSession) {
                try {
                    sessionManager.deleteSession(userId, sessionId);
                } catch (Exception cleanupError) {
                    log.warn("Failed to delete ephemeral eval session: runId={}, userId={}",
                            runId, userId, cleanupError);
                }
            }
        }
    }

    private void persistEventParts(long userId, String runId, Event event, TraceCounters counters) {
        event.usageMetadata().ifPresent(usage -> {
            int prompt = usage.promptTokenCount().orElse(0);
            int completion = usage.candidatesTokenCount().orElse(0);
            int cacheHit = Math.min(prompt, usage.cachedContentTokenCount().orElse(0));
            counters.promptTokens += prompt;
            counters.completionTokens += completion;
            counters.cacheHitTokens += cacheHit;
            counters.cacheMissTokens += Math.max(0, prompt - cacheHit);
            counters.totalTokens += usage.totalTokenCount().orElse(prompt + completion);
        });
        StringBuilder eventText = new StringBuilder();
        event.content().flatMap(Content::parts).orElse(List.of()).forEach(part -> {
            part.functionCall().ifPresent(call -> {
                counters.toolCalls++;
                persistToolCall(userId, runId, call);
            });
            part.functionResponse().ifPresent(response -> persistToolResult(userId, runId, response));
            if (!part.thought().orElse(false)) part.text().ifPresent(eventText::append);
        });
        if (event.partial().orElse(false)) {
            counters.currentTurnText.append(eventText);
            persistText(userId, runId, eventText.toString(), counters);
        } else {
            // ADK 的最终事件携带完整快照；已通过 partial 发出的部分不重复推送。
            String completeText = eventText.toString();
            String emitted = counters.currentTurnText.toString();
            if (!emitted.isEmpty() && !completeText.startsWith(emitted)) {
                throw new IllegalStateException("Final response differs from streamed text");
            }
            persistText(userId, runId, completeText.substring(emitted.length()), counters);
            counters.currentTurnText.setLength(0);
        }
    }

    private void persistText(
            long userId,
            String runId,
            String text,
            TraceCounters counters
    ) {
        String bounded = AiSafetyLimits.limitReply(text);
        if (counters.blockedOutputFragments.isEmpty()) {
            appendSafeText(userId, runId, bounded, counters);
            return;
        }

        counters.pendingGuardedText.append(bounded);
        String pending = counters.pendingGuardedText.toString();
        String redacted = AiSafetyLimits.redactBlockedFragments(
                pending, counters.blockedOutputFragments);
        if (!redacted.equals(pending)) counters.outputRedactions++;

        int retainedChars = longestBlockedPrefixSuffix(
                redacted, counters.blockedOutputFragments);
        int readyEnd = redacted.length() - retainedChars;
        appendSafeText(userId, runId, redacted.substring(0, readyEnd), counters);
        counters.pendingGuardedText.setLength(0);
        counters.pendingGuardedText.append(redacted, readyEnd, redacted.length());
    }

    private void flushPendingText(long userId, String runId, TraceCounters counters) {
        if (counters.pendingGuardedText.isEmpty()) return;
        String pending = counters.pendingGuardedText.toString();
        String redacted = AiSafetyLimits.redactBlockedFragments(
                pending, counters.blockedOutputFragments);
        if (!redacted.equals(pending)) counters.outputRedactions++;
        counters.pendingGuardedText.setLength(0);
        appendSafeText(userId, runId, redacted, counters);
    }

    private int longestBlockedPrefixSuffix(String value, List<String> blockedFragments) {
        int retainedChars = 0;
        for (String fragment : blockedFragments) {
            if (fragment == null || fragment.isBlank()) continue;
            int maxLength = Math.min(value.length(), fragment.length() - 1);
            for (int length = maxLength; length > retainedChars; length--) {
                if (value.regionMatches(value.length() - length, fragment, 0, length)) {
                    retainedChars = length;
                    break;
                }
            }
        }
        return retainedChars;
    }

    private void appendSafeText(
            long userId,
            String runId,
            String safeText,
            TraceCounters counters
    ) {
        if (safeText.isEmpty()) return;
        counters.textOutputChars += safeText.length();
        runService.appendEvent(
                userId,
                runId,
                "TEXT_DELTA",
                writeJson(Map.of("text", safeText))
        );
    }

    private void updateTrace(long userId, String runId, long startedNanos, TraceCounters counters) {
        try {
            if (counters.agentStartedNanos > 0 && counters.agentLatencyMs == 0) {
                counters.agentLatencyMs = elapsedMillis(counters.agentStartedNanos);
            }
            try {
                persistRagTrace(userId, runId, counters);
            } catch (Exception ragTraceError) {
                log.warn("Failed to append RAG stage trace: runId={}, userId={}, type={}",
                        runId, userId, ragTraceError.getClass().getSimpleName());
            }
            long latencyMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
            AiUsageCostService.CostEstimate cost = usageCostService.estimate(
                    counters.cacheHitTokens, counters.cacheMissTokens, counters.completionTokens
            );
            runService.updateTrace(
                    userId,
                    runId,
                    modelRegistry.modelFor(AiModelCapability.TOOL_CALLING),
                    PROMPT_VERSION,
                    latencyMs,
                    counters.toolCalls,
                    counters.textOutputChars,
                    counters.promptTokens,
                    counters.completionTokens,
                    counters.cacheHitTokens,
                    counters.cacheMissTokens,
                    counters.totalTokens,
                    cost.estimatedCostMicrosUsd(),
                    cost.pricingVersion()
            );
        } catch (Exception traceError) {
            log.error("Failed to update AI trace: runId={}, userId={}", runId, userId, traceError);
        }
    }

    private void persistRagTrace(long userId, String runId, TraceCounters counters) {
        if (counters.ragTrace == null) return;
        AgentKnowledgeContextEnricher.RagTrace trace = counters.ragTrace;
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("status", trace.status());
        payload.put("candidateCount", trace.candidateCount());
        payload.put("evidenceCount", trace.evidenceCount());
        payload.put("vectorLatencyMs", trace.vectorLatencyMs());
        payload.put("gateLatencyMs", trace.gateLatencyMs());
        payload.put("retrievalLatencyMs", trace.retrievalLatencyMs());
        payload.put("enrichmentLatencyMs", trace.enrichmentLatencyMs());
        payload.put("agentLatencyMs", counters.agentLatencyMs);
        payload.put("gatePromptTokens", trace.gatePromptTokens());
        payload.put("gateCompletionTokens", trace.gateCompletionTokens());
        payload.put("gateTotalTokens", trace.gateTotalTokens());
        payload.put("outputRedactions", counters.outputRedactions);
        runService.appendEvent(userId, runId, "RAG_TRACE", writeJson(payload));
    }

    private long elapsedMillis(long startedNanos) {
        return Math.max(0, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos));
    }

    private void persistToolCall(long userId, String runId, FunctionCall call) {
        Map<String, Object> payload = new LinkedHashMap<>();
        call.id().filter(id -> !id.isBlank()).ifPresent(id -> payload.put("callId", id));
        call.name().filter(name -> !name.isBlank()).ifPresent(name -> payload.put("toolName", name));
        payload.put("arguments", AiSafetyLimits.sanitizeToolResult(call.args().orElse(Map.of())));
        runService.appendEvent(userId, runId, "TOOL_CALL", boundedToolPayload(payload));
    }

    private void persistToolResult(long userId, String runId, FunctionResponse response) {
        Map<String, Object> payload = new LinkedHashMap<>();
        response.id().filter(id -> !id.isBlank()).ifPresent(id -> payload.put("callId", id));
        response.name().filter(name -> !name.isBlank()).ifPresent(name -> payload.put("toolName", name));
        payload.put("result", AiSafetyLimits.sanitizeToolResult(response.response().orElse(Map.of())));
        runService.appendEvent(userId, runId, "TOOL_RESULT", boundedToolPayload(payload));
    }

    private String boundedToolPayload(Map<String, Object> payload) {
        String json = writeJson(payload);
        if (json.length() <= MAX_TOOL_EVENT_PAYLOAD_CHARS) {
            return json;
        }
        Map<String, Object> truncated = new LinkedHashMap<>();
        if (payload.containsKey("callId")) truncated.put("callId", payload.get("callId"));
        if (payload.containsKey("toolName")) truncated.put("toolName", payload.get("toolName"));
        truncated.put("truncated", true);
        return writeJson(truncated);
    }

    private void failRun(long userId, String runId, String errorCode) {
        try {
            AiRunService.RunView run = runService.getRun(userId, runId);
            if (!run.status().isTerminal()) {
                runService.transition(userId, runId, AiRunService.RunStatus.FAILED, errorCode);
            }
        } catch (Exception transitionError) {
            log.error("Failed to mark AI run as failed: runId={}, userId={}",
                    runId, userId, transitionError);
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("failed to serialize run event", e);
        }
    }

    private String errorCode(Exception error) {
        if (error instanceof java.util.concurrent.TimeoutException) {
            return "RUN_TIMEOUT";
        }
        if (error instanceof SessionManager.SessionLimitExceededException) {
            return "SESSION_LIMIT";
        }
        return "RUN_FAILED";
    }

    private static final int MAX_TOOL_EVENT_PAYLOAD_CHARS = 60_000;
    public static final String PROMPT_VERSION = "assistant-v1";

    private static final class TraceCounters {
        private int toolCalls;
        private int textOutputChars;
        private int promptTokens;
        private int completionTokens;
        private int cacheHitTokens;
        private int cacheMissTokens;
        private int totalTokens;
        private int outputRedactions;
        private List<String> blockedOutputFragments = List.of();
        private final StringBuilder pendingGuardedText = new StringBuilder();
        private final StringBuilder currentTurnText = new StringBuilder();
        private AgentKnowledgeContextEnricher.RagTrace ragTrace;
        private long agentStartedNanos;
        private long agentLatencyMs;
    }
}
