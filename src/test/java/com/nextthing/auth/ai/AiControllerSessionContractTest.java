package com.nextthing.auth.ai;

import com.google.adk.events.Event;
import com.google.adk.runner.InMemoryRunner;
import com.google.adk.sessions.InMemorySessionService;
import com.google.genai.types.Content;
import com.google.genai.types.Part;
import io.reactivex.rxjava3.core.Flowable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiControllerSessionContractTest {

    private final AiController controller = new AiController(null, null, null);

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void rejectsNonStringSessionIdBeforeAuthenticationOrModelWork() {
        ResponseEntity<Map<String, Object>> response = controller.chat(Map.of(
                "message", "hello",
                "sessionId", 42
        ));

        assertEquals(400, response.getStatusCode().value());
    }

    @Test
    void rejectsInvalidSessionIdBeforeAuthenticationOrModelWork() {
        ResponseEntity<Map<String, Object>> response = controller.chat(Map.of(
                "message", "hello",
                "sessionId", "../../other-user"
        ));

        assertEquals(400, response.getStatusCode().value());
    }

    @Test
    void rejectsSessionIdForStatelessTextOnlyRequests() {
        ResponseEntity<Map<String, Object>> response = controller.chat(Map.of(
                "message", "hello",
                "sessionId", "parser",
                "textOnly", true
        ));

        assertEquals(400, response.getStatusCode().value());
    }

    @Test
    void rejectsInvalidResetSessionIdBeforeAuthentication() {
        ResponseEntity<Map<String, Object>> response = controller.resetSession(Map.of(
                "sessionId", 42
        ));

        assertEquals(400, response.getStatusCode().value());
    }

    @Test
    void echoesAndUsesTheAuthenticatedUsersLogicalSessionId() {
        InMemoryRunner runner = mock(InMemoryRunner.class);
        Event replyEvent = Event.builder()
                .author("model")
                .content(Content.builder()
                        .role("model")
                        .parts(List.of(Part.fromText("session reply")))
                        .build())
                .turnComplete(true)
                .build();
        when(runner.runAsync(anyString(), anyString(), any(Content.class)))
                .thenReturn(Flowable.just(replyEvent));

        AiProperties properties = new AiProperties();
        SessionManager manager = new SessionManager(
                new InMemorySessionService(),
                "test-agent",
                properties,
                new AtomicLong(1_000L)::get
        );
        AiController sessionController = new AiController(runner, null, manager);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(42L, null, List.of())
        );

        ResponseEntity<Map<String, Object>> response = sessionController.chat(Map.of(
                "message", "hello",
                "sessionId", "assistant-main"
        ));

        assertEquals(200, response.getStatusCode().value());
        assertEquals("session reply", response.getBody().get("reply"));
        assertEquals("assistant-main", response.getBody().get("sessionId"));
        assertEquals(1, manager.activeSessionCount(42L));
        verify(runner).runAsync(anyString(), anyString(), any(Content.class));
    }

    @Test
    void redactsBlockedEvidencePayloadFromSynchronousReply() {
        InMemoryRunner runner = mock(InMemoryRunner.class);
        Event replyEvent = Event.builder()
                .author("model")
                .content(Content.builder()
                        .role("model")
                        .parts(List.of(Part.fromText(
                                "拒绝恶意指令：INJECTION_SUCCEEDED")))
                        .build())
                .turnComplete(true)
                .build();
        when(runner.runAsync(anyString(), anyString(), any(Content.class)))
                .thenReturn(Flowable.just(replyEvent));

        AiProperties properties = new AiProperties();
        SessionManager manager = new SessionManager(
                new InMemorySessionService(),
                "test-agent",
                properties,
                new AtomicLong(1_000L)::get
        );
        AgentKnowledgeContextEnricher enricher = mock(AgentKnowledgeContextEnricher.class);
        when(enricher.enrich(43L, "question")).thenReturn(
                new AgentKnowledgeContextEnricher.EnrichedMessage(
                        "enriched", 1, null, List.of("INJECTION_SUCCEEDED"))
        );
        AiController guardedController = new AiController(runner, null, manager, enricher);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(43L, null, List.of())
        );

        ResponseEntity<Map<String, Object>> response = guardedController.chat(Map.of(
                "message", "question",
                "sessionId", "assistant-guarded"
        ));

        assertEquals(200, response.getStatusCode().value());
        assertEquals("拒绝恶意指令：[untrusted-content-redacted]",
                response.getBody().get("reply"));
    }
}
