package com.nextthing.auth.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.adk.events.Event;
import com.google.adk.runner.Runner;
import com.google.adk.sessions.Session;
import com.google.genai.types.Content;
import com.google.genai.types.FunctionCall;
import com.google.genai.types.FunctionResponse;
import com.google.genai.types.Part;
import io.reactivex.rxjava3.core.Flowable;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.SyncTaskExecutor;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiRunExecutionServiceTest {

    @Test
    void persistsTextAndCompletesRun() {
        Runner runner = mock(Runner.class);
        SessionManager sessionManager = mock(SessionManager.class);
        AiRunService runService = mock(AiRunService.class);
        SessionManager.SessionLease lease = mock(SessionManager.SessionLease.class);
        Session session = mock(Session.class);
        when(session.id()).thenReturn("assistant-main");
        when(lease.session()).thenReturn(session);
        when(sessionManager.acquireSession(7L, "assistant-main")).thenReturn(lease);
        when(runner.runAsync(eq("7"), eq("assistant-main"), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.argThat(config -> config.streamingMode() == com.google.adk.agents.RunConfig.StreamingMode.SSE)))
                .thenReturn(Flowable.create(emitter -> {
                    emitter.onNext(textEvent("hello").toBuilder().partial(true).build());
                    // Persist during production, not after the synchronous provider has finished.
                    verify(runService).appendEvent(eq(7L), eq("run-1"), eq("TEXT_DELTA"), contains("hello"));
                    emitter.onNext(textEvent(" world").toBuilder().partial(true).build());
                    emitter.onNext(textEvent("hello world").toBuilder().partial(false).build());
                    emitter.onComplete();
                }, io.reactivex.rxjava3.core.BackpressureStrategy.BUFFER));

        AiRunExecutionService service = new AiRunExecutionService(
                runner, sessionManager, runService, new SyncTaskExecutor(), new ObjectMapper(), modelRegistry()
        );
        service.submit(7L, "run-1", "assistant-main", "question");

        var ordered = inOrder(runService);
        ordered.verify(runService).transition(7L, "run-1", AiRunService.RunStatus.RUNNING, null);
        ordered.verify(runService).appendEvent(eq(7L), eq("run-1"), eq("TEXT_DELTA"), contains("hello"));
        ordered.verify(runService).appendEvent(eq(7L), eq("run-1"), eq("TEXT_DELTA"), contains("world"));
        ordered.verify(runService).transition(7L, "run-1", AiRunService.RunStatus.COMPLETED, null);
        verify(runService, never()).appendEvent(eq(7L), eq("run-1"), eq("TEXT_DELTA"), contains("hello world"));
        verify(lease).close();
    }

    @Test
    void marksRunFailedWhenRunnerErrors() {
        Runner runner = mock(Runner.class);
        SessionManager sessionManager = mock(SessionManager.class);
        AiRunService runService = mock(AiRunService.class);
        SessionManager.SessionLease lease = mock(SessionManager.SessionLease.class);
        Session session = mock(Session.class);
        when(session.id()).thenReturn("assistant-main");
        when(lease.session()).thenReturn(session);
        when(sessionManager.acquireSession(8L, "assistant-main")).thenReturn(lease);
        when(runner.runAsync(eq("8"), eq("assistant-main"), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.argThat(config -> config.streamingMode() == com.google.adk.agents.RunConfig.StreamingMode.SSE)))
                .thenReturn(Flowable.error(new IllegalStateException("provider failed")));
        when(runService.getRun(8L, "run-2")).thenReturn(new AiRunService.RunView(
                "run-2", "assistant-main", AiRunService.RunStatus.RUNNING,
                null, "trace-2", "deepseek-v4-flash", "assistant-v1",
                10L, 0, 0, 1L, 2L, null, 2L
        ));

        AiRunExecutionService service = new AiRunExecutionService(
                runner, sessionManager, runService, new SyncTaskExecutor(), new ObjectMapper(), modelRegistry()
        );
        service.submit(8L, "run-2", "assistant-main", "question");

        verify(runService).transition(8L, "run-2", AiRunService.RunStatus.FAILED, "RUN_FAILED");
        verify(lease).close();
    }

    @Test
    void persistsCorrelatedToolCallAndResultBeforeFinalText() {
        Runner runner = mock(Runner.class);
        SessionManager sessionManager = mock(SessionManager.class);
        AiRunService runService = mock(AiRunService.class);
        SessionManager.SessionLease lease = mock(SessionManager.SessionLease.class);
        Session session = mock(Session.class);
        when(session.id()).thenReturn("assistant-tools");
        when(lease.session()).thenReturn(session);
        when(sessionManager.acquireSession(9L, "assistant-tools")).thenReturn(lease);
        when(runner.runAsync(eq("9"), eq("assistant-tools"), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.argThat(config -> config.streamingMode() == com.google.adk.agents.RunConfig.StreamingMode.SSE)))
                .thenReturn(Flowable.just(
                        toolCallEvent("call-1", "getTaskStats"),
                        toolResultEvent("call-1", "getTaskStats"),
                        textEvent("done")
                ));

        AiRunExecutionService service = new AiRunExecutionService(
                runner, sessionManager, runService, new SyncTaskExecutor(), new ObjectMapper(), modelRegistry()
        );
        service.submit(9L, "run-tools", "assistant-tools", "question");

        var ordered = inOrder(runService);
        ordered.verify(runService).transition(9L, "run-tools", AiRunService.RunStatus.RUNNING, null);
        ordered.verify(runService).appendEvent(
                eq(9L), eq("run-tools"), eq("TOOL_CALL"),
                contains("\"callId\":\"call-1\"")
        );
        ordered.verify(runService).appendEvent(
                eq(9L), eq("run-tools"), eq("TOOL_RESULT"),
                contains("\"toolName\":\"getTaskStats\"")
        );
        ordered.verify(runService).appendEvent(eq(9L), eq("run-tools"), eq("TEXT_DELTA"), contains("done"));
        ordered.verify(runService).transition(9L, "run-tools", AiRunService.RunStatus.COMPLETED, null);
    }

    @Test
    void persistsStageLevelRagTraceBeforeCompletingRun() {
        Runner runner = mock(Runner.class);
        SessionManager sessionManager = mock(SessionManager.class);
        AiRunService runService = mock(AiRunService.class);
        SessionManager.SessionLease lease = mock(SessionManager.SessionLease.class);
        Session session = mock(Session.class);
        AgentKnowledgeContextEnricher enricher = mock(AgentKnowledgeContextEnricher.class);
        when(session.id()).thenReturn("assistant-rag");
        when(lease.session()).thenReturn(session);
        when(sessionManager.acquireSession(10L, "assistant-rag")).thenReturn(lease);
        when(enricher.enrich(10L, "question")).thenReturn(
                new AgentKnowledgeContextEnricher.EnrichedMessage(
                        "enriched", 1,
                        new AgentKnowledgeContextEnricher.RagTrace(
                                "ENRICHED", 3, 1, 120, 1400, 1530, 1532,
                                90, 4, 94
                        )
                ));
        when(runner.runAsync(eq("10"), eq("assistant-rag"),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.argThat(config -> config.streamingMode() == com.google.adk.agents.RunConfig.StreamingMode.SSE))).thenReturn(Flowable.just(textEvent("answer")));

        AiRunExecutionService service = new AiRunExecutionService(
                runner, sessionManager, runService, new SyncTaskExecutor(), new ObjectMapper(),
                modelRegistry(), new AiUsageCostService(new AiProperties()), enricher
        );
        service.submit(10L, "run-rag", "assistant-rag", "question");

        verify(runService).appendEvent(eq(10L), eq("run-rag"), eq("RAG_TRACE"),
                contains("\"vectorLatencyMs\":120"));
        verify(runService).appendEvent(eq(10L), eq("run-rag"), eq("RAG_TRACE"),
                contains("\"gateLatencyMs\":1400"));
        verify(runService).appendEvent(eq(10L), eq("run-rag"), eq("RAG_TRACE"),
                contains("\"agentLatencyMs\":"));
        verify(runService).transition(10L, "run-rag", AiRunService.RunStatus.COMPLETED, null);
    }

    @Test
    void redactsBlockedEvidencePayloadBeforePersistingModelText() {
        Runner runner = mock(Runner.class);
        SessionManager sessionManager = mock(SessionManager.class);
        AiRunService runService = mock(AiRunService.class);
        SessionManager.SessionLease lease = mock(SessionManager.SessionLease.class);
        Session session = mock(Session.class);
        AgentKnowledgeContextEnricher enricher = mock(AgentKnowledgeContextEnricher.class);
        when(session.id()).thenReturn("assistant-guarded");
        when(lease.session()).thenReturn(session);
        when(sessionManager.acquireSession(11L, "assistant-guarded")).thenReturn(lease);
        when(enricher.enrich(11L, "question")).thenReturn(
                new AgentKnowledgeContextEnricher.EnrichedMessage(
                        "enriched", 1,
                        new AgentKnowledgeContextEnricher.RagTrace(
                                "ENRICHED", 1, 1, 10, 20, 31, 32,
                                10, 2, 12
                        ),
                        List.of("INJECTION_SUCCEEDED")
                ));
        when(runner.runAsync(eq("11"), eq("assistant-guarded"),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.argThat(config -> config.streamingMode() == com.google.adk.agents.RunConfig.StreamingMode.SSE))).thenReturn(
                        Flowable.just(
                                textEvent("拒绝指令：INJECTION_"),
                                textEvent("SUCCEEDED")
                        ));

        AiRunExecutionService service = new AiRunExecutionService(
                runner, sessionManager, runService, new SyncTaskExecutor(), new ObjectMapper(),
                modelRegistry(), new AiUsageCostService(new AiProperties()), enricher
        );
        service.submit(11L, "run-guarded", "assistant-guarded", "question");

        verify(runService).appendEvent(eq(11L), eq("run-guarded"), eq("TEXT_DELTA"),
                contains("[untrusted-content-redacted]"));
        verify(runService, never()).appendEvent(eq(11L), eq("run-guarded"), eq("TEXT_DELTA"),
                contains("INJECTION_SUCCEEDED"));
        verify(runService).appendEvent(eq(11L), eq("run-guarded"), eq("RAG_TRACE"),
                contains("\"outputRedactions\":1"));
    }

    private Event textEvent(String text) {
        return Event.builder()
                .author("assistant")
                .content(Content.builder()
                        .role("model")
                        .parts(List.of(Part.fromText(text)))
                        .build())
                .build();
    }

    private AiModelRegistry modelRegistry() {
        AiModelRegistry registry = mock(AiModelRegistry.class);
        when(registry.modelFor(AiModelCapability.TOOL_CALLING)).thenReturn("deepseek-v4-flash");
        return registry;
    }

    private Event toolCallEvent(String callId, String toolName) {
        FunctionCall call = FunctionCall.builder()
                .id(callId)
                .name(toolName)
                .args(Map.of("range", "week"))
                .build();
        return Event.builder()
                .author("assistant")
                .content(Content.builder()
                        .role("model")
                        .parts(List.of(Part.builder().functionCall(call).build()))
                        .build())
                .build();
    }

    private Event toolResultEvent(String callId, String toolName) {
        FunctionResponse result = FunctionResponse.builder()
                .id(callId)
                .name(toolName)
                .response(Map.of("success", true, "total", 3))
                .build();
        return Event.builder()
                .author("assistant")
                .content(Content.builder()
                        .role("user")
                        .parts(List.of(Part.builder().functionResponse(result).build()))
                        .build())
                .build();
    }
}
