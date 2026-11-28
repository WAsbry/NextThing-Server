package com.nextthing.auth.ai;

import com.nextthing.auth.ai.AiRunService.RunStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ai-run-test;MODE=MySQL;NON_KEYWORDS=USER;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect"
})
@Import(AiRunService.class)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class AiRunServiceJpaTest {

    @Autowired
    private AiRunService service;

    @Test
    void createsQueuedRunAndInitialEvent() {
        AiRunService.RunView run = service.createRun(7L, "assistant-main", "{\"message\":\"hello\"}");

        assertEquals(RunStatus.QUEUED, run.status());
        assertNotNull(run.traceId());
        List<AiRunService.RunEventView> events = service.listEvents(7L, run.runId(), 0, 100);
        assertEquals(1, events.size());
        assertEquals(1L, events.get(0).sequence());
        assertEquals("RUN_CREATED", events.get(0).type());
    }

    @Test
    void persistsTraceMetrics() {
        AiRunService.RunView run = service.createRun(12L, "trace-session", "{}");

        service.updateTrace(
                12L, run.runId(), "deepseek-v4-flash", "assistant-v1", 1234L, 2, 88,
                120, 30, 80, 40, 150, 19, "deepseek-v4-2026-07-17"
        );
        AiRunService.RunView traced = service.getRun(12L, run.runId());

        assertEquals("deepseek-v4-flash", traced.modelName());
        assertEquals("assistant-v1", traced.promptVersion());
        assertEquals(1234L, traced.latencyMs());
        assertEquals(2, traced.toolCallCount());
        assertEquals(88, traced.textOutputChars());
        assertEquals(120, traced.promptTokenCount());
        assertEquals(30, traced.completionTokenCount());
        assertEquals(80, traced.cacheHitTokenCount());
        assertEquals(40, traced.cacheMissTokenCount());
        assertEquals(150, traced.totalTokenCount());
        assertEquals(19, traced.estimatedCostMicrosUsd());
        assertEquals("deepseek-v4-2026-07-17", traced.pricingVersion());
    }

    @Test
    void appendsOrderedEventsAndSupportsIncrementalReads() {
        AiRunService.RunView run = service.createRun(8L, "assistant-main", "{}");
        service.transition(8L, run.runId(), RunStatus.RUNNING, null);
        service.appendEvent(8L, run.runId(), "TEXT_DELTA", "{\"text\":\"A\"}");
        service.appendEvent(8L, run.runId(), "TEXT_DELTA", "{\"text\":\"B\"}");

        List<AiRunService.RunEventView> events = service.listEvents(8L, run.runId(), 2, 100);
        assertEquals(2, events.size());
        assertEquals(3L, events.get(0).sequence());
        assertEquals(4L, events.get(1).sequence());
    }

    @Test
    void enforcesOwnershipAndTerminalState() {
        AiRunService.RunView run = service.createRun(9L, "assistant-main", "{}");
        assertThrows(AiRunService.RunNotFoundException.class,
                () -> service.getRun(10L, run.runId()));

        service.transition(9L, run.runId(), RunStatus.RUNNING, null);
        AiRunService.RunView completed = service.transition(
                9L, run.runId(), RunStatus.COMPLETED, null
        );

        assertEquals(RunStatus.COMPLETED, completed.status());
        assertThrows(IllegalStateException.class,
                () -> service.appendEvent(9L, run.runId(), "TEXT_DELTA", "{}"));
        assertThrows(AiRunService.IllegalRunTransitionException.class,
                () -> service.transition(9L, run.runId(), RunStatus.RUNNING, null));
    }

    @Test
    void rejectsMalformedEventData() {
        AiRunService.RunView run = service.createRun(11L, "assistant-main", "{}");

        assertThrows(IllegalArgumentException.class,
                () -> service.appendEvent(11L, run.runId(), "bad-type", "{}"));
        assertThrows(IllegalArgumentException.class,
                () -> service.appendEvent(11L, run.runId(), "TEXT_DELTA", "not-json"));
    }
}
