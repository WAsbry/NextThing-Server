package com.nextthing.auth.ai;

import com.google.adk.sessions.InMemorySessionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionManagerTest {

    private final ExecutorService executor = Executors.newCachedThreadPool();

    @AfterEach
    void stopExecutor() {
        executor.shutdownNow();
    }

    @Test
    void validatesLogicalSessionId() {
        assertEquals("default", SessionManager.normalizeClientSessionId(null));
        assertEquals("briefing-morning", SessionManager.normalizeClientSessionId("briefing-morning"));
        assertThrows(IllegalArgumentException.class,
                () -> SessionManager.normalizeClientSessionId(" "));
        assertThrows(IllegalArgumentException.class,
                () -> SessionManager.normalizeClientSessionId("../../other-user"));
        assertThrows(IllegalArgumentException.class,
                () -> SessionManager.normalizeClientSessionId("x".repeat(65)));
    }

    @Test
    void reusesLogicalSessionButKeepsUsersAndSessionNamesIsolated() {
        Fixture fixture = fixture();

        String userOneFirst = acquireId(fixture.manager, 1L, "assistant");
        String userOneAgain = acquireId(fixture.manager, 1L, "assistant");
        String userOneBriefing = acquireId(fixture.manager, 1L, "briefing-morning");
        String userTwoAssistant = acquireId(fixture.manager, 2L, "assistant");

        assertEquals(userOneFirst, userOneAgain);
        assertNotEquals(userOneFirst, userOneBriefing);
        assertEquals(userOneFirst, userTwoAssistant);
        assertFalse(fixture.service.getSession(
                "test-agent", "1", userOneFirst, java.util.Optional.empty()).isEmpty().blockingGet());
        assertFalse(fixture.service.getSession(
                "test-agent", "2", userTwoAssistant, java.util.Optional.empty()).isEmpty().blockingGet());
        assertEquals(2, fixture.manager.activeSessionCount(1L));
        assertEquals(1, fixture.manager.activeSessionCount(2L));
    }

    @Test
    void expirationOnlyEvictsTheInMemoryLease() {
        Fixture fixture = fixture();
        String sessionId = acquireId(fixture.manager, 7L, "assistant");

        fixture.clock.addAndGet(61_000L);
        fixture.manager.cleanupExpired();

        assertEquals(0, fixture.manager.activeSessionCount(7L));
        assertFalse(fixture.service.getSession(
                        "test-agent", "7", sessionId, java.util.Optional.empty())
                .isEmpty().blockingGet());
    }

    @Test
    void resetClearsTheBackingSessionAndKeepsTheLogicalId() {
        Fixture fixture = fixture();
        String oldSessionId = acquireId(fixture.manager, 8L, "assistant");

        String newSessionId = fixture.manager.resetSession(8L, "assistant").id();

        assertEquals(oldSessionId, newSessionId);
        assertFalse(fixture.service.getSession(
                        "test-agent", "8", newSessionId, java.util.Optional.empty())
                .isEmpty().blockingGet());
    }

    @Test
    void deletesEphemeralSessionAndReleasesActiveSlot() {
        Fixture fixture = fixture();
        String sessionId = acquireId(fixture.manager, 18L, "eval-case");

        fixture.manager.deleteSession(18L, "eval-case");

        assertEquals(0, fixture.manager.activeSessionCount(18L));
        assertTrue(fixture.service.getSession(
                        "test-agent", "18", sessionId, java.util.Optional.empty())
                .isEmpty().blockingGet());
    }

    @Test
    void recoversTheSameSessionAfterManagerRestart() {
        Fixture fixture = fixture();
        String sessionId = acquireId(fixture.manager, 12L, "assistant");

        SessionManager restarted = new SessionManager(
                fixture.service,
                "test-agent",
                fixture.properties,
                fixture.clock::get
        );

        assertEquals(sessionId, acquireId(restarted, 12L, "assistant"));
    }

    @Test
    void resetAfterManagerRestartClearsThePersistedSession() {
        Fixture fixture = fixture();
        String sessionId = acquireId(fixture.manager, 13L, "assistant");
        fixture.service.appendEvent(
                fixture.service.getSession(
                        "test-agent", "13", sessionId, java.util.Optional.empty()
                ).blockingGet(),
                com.google.adk.events.Event.builder().id("before-reset").author("test").build()
        ).blockingGet();

        SessionManager restarted = new SessionManager(
                fixture.service,
                "test-agent",
                fixture.properties,
                fixture.clock::get
        );
        restarted.resetSession(13L, "assistant");

        assertTrue(fixture.service.getSession(
                        "test-agent", "13", sessionId, java.util.Optional.empty()
                ).blockingGet().events().isEmpty());
    }

    @Test
    void serializesTurnsForTheSameLogicalSession() throws Exception {
        Fixture fixture = fixture();
        Future<Boolean> secondTurn;

        try (SessionManager.SessionLease ignored = fixture.manager.acquireSession(9L, "assistant")) {
            secondTurn = executor.submit(() -> {
                try (SessionManager.SessionLease second =
                             fixture.manager.acquireSession(9L, "assistant")) {
                    return second.session() != null;
                }
            });
            assertThrows(TimeoutException.class,
                    () -> secondTurn.get(150, TimeUnit.MILLISECONDS));
            assertFalse(secondTurn.isDone());
        }

        assertTrue(secondTurn.get(2, TimeUnit.SECONDS));
    }

    @Test
    void allowsDifferentLogicalSessionsToRunConcurrently() throws Exception {
        Fixture fixture = fixture();

        try (SessionManager.SessionLease ignored = fixture.manager.acquireSession(10L, "assistant")) {
            Future<Boolean> briefing = executor.submit(() -> {
                try (SessionManager.SessionLease second =
                             fixture.manager.acquireSession(10L, "briefing-morning")) {
                    return second.session() != null;
                }
            });
            assertTrue(briefing.get(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void limitsActiveLogicalSessionsPerUser() {
        Fixture fixture = fixture();
        for (int i = 0; i < SessionManager.MAX_ACTIVE_SESSIONS_PER_USER; i++) {
            acquireId(fixture.manager, 11L, "session-" + i);
        }

        assertThrows(SessionManager.SessionLimitExceededException.class,
                () -> fixture.manager.acquireSession(11L, "one-too-many"));
    }

    private String acquireId(SessionManager manager, long userId, String clientSessionId) {
        try (SessionManager.SessionLease lease = manager.acquireSession(userId, clientSessionId)) {
            return lease.session().id();
        }
    }

    private Fixture fixture() {
        AiProperties properties = new AiProperties();
        properties.getAgent().setSessionTimeoutMinutes(1);
        AtomicLong clock = new AtomicLong(1_000L);
        InMemorySessionService service = new InMemorySessionService();
        SessionManager manager = new SessionManager(
                service,
                "test-agent",
                properties,
                clock::get
        );
        return new Fixture(service, manager, properties, clock);
    }

    private record Fixture(
            InMemorySessionService service,
            SessionManager manager,
            AiProperties properties,
            AtomicLong clock
    ) {
    }
}
