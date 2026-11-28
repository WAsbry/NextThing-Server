package com.nextthing.auth.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiRunSseServiceTest {

    @Test
    void sendsPersistedEventsAndClosesAfterTerminalState() {
        AiRunService runService = mock(AiRunService.class);
        AiRunService.RunEventView event = new AiRunService.RunEventView(
                "event-1", 6L, "TEXT_DELTA", "{\"text\":\"hello\"}", 10L
        );
        when(runService.listEvents(7L, "run-1", 5L, 200)).thenReturn(List.of(event));
        when(runService.listEvents(7L, "run-1", 6L, 1)).thenReturn(List.of());
        when(runService.getRun(7L, "run-1")).thenReturn(terminalRun("run-1"));
        CapturingEmitter emitter = new CapturingEmitter();

        AiRunSseService service = new AiRunSseService(
                runService, new SyncTaskExecutor(), new ObjectMapper()
        );
        service.pump(7L, "run-1", 5L, emitter, new AtomicBoolean(false));

        assertEquals(1, emitter.sent);
        assertTrue(emitter.completed);
        verify(runService).listEvents(7L, "run-1", 5L, 200);
    }

    @Test
    void rejectsInvalidStoredPayload() {
        AiRunService runService = mock(AiRunService.class);
        AiRunService.RunEventView event = new AiRunService.RunEventView(
                "event-2", 1L, "TEXT_DELTA", "broken", 10L
        );
        when(runService.listEvents(8L, "run-2", 0L, 200)).thenReturn(List.of(event));
        CapturingEmitter emitter = new CapturingEmitter();

        AiRunSseService service = new AiRunSseService(
                runService, new SyncTaskExecutor(), new ObjectMapper()
        );
        service.pump(8L, "run-2", 0L, emitter, new AtomicBoolean(false));

        assertTrue(emitter.failed);
    }

    private AiRunService.RunView terminalRun(String runId) {
        return new AiRunService.RunView(
                runId, "assistant-main", AiRunService.RunStatus.COMPLETED,
                null, "trace-1", "deepseek-v4-flash", "assistant-v1",
                1L, 0, 5, 1L, 2L, 3L, 3L
        );
    }

    private static final class CapturingEmitter extends SseEmitter {
        private int sent;
        private boolean completed;
        private boolean failed;

        @Override
        public synchronized void send(SseEventBuilder builder) throws IOException {
            sent++;
        }

        @Override
        public synchronized void complete() {
            completed = true;
        }

        @Override
        public synchronized void completeWithError(Throwable ex) {
            failed = true;
        }
    }
}
