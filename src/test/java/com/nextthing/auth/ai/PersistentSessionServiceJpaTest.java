package com.nextthing.auth.ai;

import com.google.adk.events.Event;
import com.google.adk.sessions.GetSessionConfig;
import com.google.adk.sessions.Session;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ai-session-test;MODE=MySQL;NON_KEYWORDS=USER;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "ai.agent.max-session-events=4"
})
@Import(PersistentSessionService.class)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class PersistentSessionServiceJpaTest {

    @Autowired
    private PersistentSessionService service;

    @Test
    void restoresSessionStateAndOrderedEventsFromDatabase() {
        ConcurrentHashMap<String, Object> initialState = new ConcurrentHashMap<>();
        initialState.put("mode", "assistant");
        Session session = service.createSession(
                "nextthing-assistant",
                "42",
                initialState,
                "assistant-main"
        ).blockingGet();

        service.appendEvent(session, event("event-1", 1_000L)).blockingGet();
        service.appendEvent(session, event("event-2", 2_000L)).blockingGet();

        Session restored = service.getSession(
                "nextthing-assistant",
                "42",
                "assistant-main",
                Optional.empty()
        ).blockingGet();

        assertEquals("assistant-main", restored.id());
        assertEquals("assistant", restored.state().get("mode"));
        assertEquals(2, restored.events().size());
        assertEquals("event-1", restored.events().get(0).id());
        assertEquals("event-2", restored.events().get(1).id());
        assertEquals(2, service.listEvents(
                "nextthing-assistant", "42", "assistant-main").blockingGet().events().size());
    }

    @Test
    void supportsRecentEventFilteringAndIdempotentAppend() {
        Session session = service.createSession(
                "nextthing-assistant", "43", new ConcurrentHashMap<>(), "assistant-main"
        ).blockingGet();
        Event first = event("event-1", 1_000L);
        service.appendEvent(session, first).blockingGet();
        service.appendEvent(session, first).blockingGet();
        service.appendEvent(session, event("event-2", 2_000L)).blockingGet();

        GetSessionConfig recentOnly = GetSessionConfig.builder().numRecentEvents(1).build();
        Session restored = service.getSession(
                "nextthing-assistant", "43", "assistant-main", Optional.of(recentOnly)
        ).blockingGet();

        assertEquals(1, restored.events().size());
        assertEquals("event-2", restored.events().get(0).id());
        assertEquals(2, service.listEvents(
                "nextthing-assistant", "43", "assistant-main").blockingGet().events().size());
    }

    @Test
    void isolatesUsersAndDeletesEventsWithTheSession() {
        service.createSession(
                "nextthing-assistant", "44", new ConcurrentHashMap<>(), "assistant-main"
        ).blockingGet();
        Session secondUser = service.createSession(
                "nextthing-assistant", "45", new ConcurrentHashMap<>(), "assistant-main"
        ).blockingGet();
        service.appendEvent(secondUser, event("event-1", Instant.now().toEpochMilli())).blockingGet();

        service.deleteSession("nextthing-assistant", "45", "assistant-main").blockingAwait();

        assertTrue(service.getSession(
                "nextthing-assistant", "45", "assistant-main", Optional.empty()
        ).isEmpty().blockingGet());
        assertFalse(service.getSession(
                "nextthing-assistant", "44", "assistant-main", Optional.empty()
        ).isEmpty().blockingGet());
        assertTrue(service.listEvents(
                "nextthing-assistant", "45", "assistant-main").blockingGet().events().isEmpty());
    }

    @Test
    void prunesWholeOldInvocationsAndKeepsRecentContext() {
        Session session = service.createSession(
                "nextthing-assistant", "46", new ConcurrentHashMap<>(), "assistant-main"
        ).blockingGet();

        service.appendEvent(session, event("turn-1-user", "turn-1", 1_000L)).blockingGet();
        service.appendEvent(session, event("turn-1-model", "turn-1", 1_001L)).blockingGet();
        service.appendEvent(session, event("turn-2-user", "turn-2", 2_000L)).blockingGet();
        service.appendEvent(session, event("turn-2-model", "turn-2", 2_001L)).blockingGet();
        service.appendEvent(session, event("turn-3-user", "turn-3", 3_000L)).blockingGet();
        service.appendEvent(session, event("turn-3-model", "turn-3", 3_001L)).blockingGet();

        Session restored = service.getSession(
                "nextthing-assistant", "46", "assistant-main", Optional.empty()
        ).blockingGet();

        assertEquals(4, restored.events().size());
        assertEquals("turn-2-user", restored.events().get(0).id());
        assertEquals("turn-3-model", restored.events().get(3).id());
        assertEquals(4, session.events().size());
    }

    private Event event(String id, long timestamp) {
        return Event.builder()
                .id(id)
                .author("test")
                .timestamp(timestamp)
                .build();
    }

    private Event event(String id, String invocationId, long timestamp) {
        return Event.builder()
                .id(id)
                .invocationId(invocationId)
                .author("test")
                .timestamp(timestamp)
                .build();
    }
}
