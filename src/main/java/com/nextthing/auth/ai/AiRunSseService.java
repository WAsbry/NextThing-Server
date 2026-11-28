package com.nextthing.auth.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class AiRunSseService {

    private static final Logger log = LoggerFactory.getLogger(AiRunSseService.class);
    private static final long EMITTER_TIMEOUT_MS = 120_000L;
    private static final long POLL_INTERVAL_MS = 250L;
    private static final long HEARTBEAT_INTERVAL_MS = 15_000L;
    private static final int EVENT_BATCH_SIZE = 200;

    private final AiRunService runService;
    private final TaskExecutor taskExecutor;
    private final ObjectMapper objectMapper;

    public AiRunSseService(
            AiRunService runService,
            @Qualifier("aiSseTaskExecutor") TaskExecutor taskExecutor,
            ObjectMapper objectMapper
    ) {
        this.runService = runService;
        this.taskExecutor = taskExecutor;
        this.objectMapper = objectMapper;
    }

    public SseEmitter stream(long userId, String runId, long afterSequence) {
        runService.getRun(userId, runId);
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        AtomicBoolean closed = new AtomicBoolean(false);
        emitter.onCompletion(() -> closed.set(true));
        emitter.onTimeout(() -> closed.set(true));
        emitter.onError(error -> closed.set(true));
        try {
            taskExecutor.execute(() -> pump(userId, runId, afterSequence, emitter, closed));
        } catch (RejectedExecutionException e) {
            emitter.completeWithError(e);
        }
        return emitter;
    }

    void pump(
            long userId,
            String runId,
            long afterSequence,
            SseEmitter emitter,
            AtomicBoolean closed
    ) {
        long cursor = Math.max(0, afterSequence);
        long lastHeartbeat = System.currentTimeMillis();
        try {
            while (!closed.get()) {
                List<AiRunService.RunEventView> events = runService.listEvents(
                        userId, runId, cursor, EVENT_BATCH_SIZE
                );
                for (AiRunService.RunEventView event : events) {
                    sendEvent(emitter, event);
                    cursor = event.sequence();
                }

                AiRunService.RunView run = runService.getRun(userId, runId);
                if (run.status().isTerminal()
                        && runService.listEvents(userId, runId, cursor, 1).isEmpty()) {
                    emitter.complete();
                    return;
                }

                long now = System.currentTimeMillis();
                if (events.isEmpty() && now - lastHeartbeat >= HEARTBEAT_INTERVAL_MS) {
                    emitter.send(SseEmitter.event().comment("heartbeat"));
                    lastHeartbeat = now;
                }
                Thread.sleep(POLL_INTERVAL_MS);
            }
        } catch (InvalidStoredEventException e) {
            emitter.completeWithError(e);
        } catch (IOException | IllegalStateException e) {
            closed.set(true);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            emitter.completeWithError(e);
        } catch (Exception e) {
            log.error("AI SSE stream failed: runId={}, userId={}", runId, userId, e);
            emitter.completeWithError(e);
        }
    }

    private void sendEvent(SseEmitter emitter, AiRunService.RunEventView event) throws IOException {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("eventId", event.eventId());
        data.put("sequence", event.sequence());
        data.put("type", event.type());
        data.put("payload", readPayload(event.payloadJson()));
        data.put("createdAt", event.createdAt());
        emitter.send(SseEmitter.event()
                .id(String.valueOf(event.sequence()))
                .name(event.type())
                .data(data, MediaType.APPLICATION_JSON));
    }

    private JsonNode readPayload(String payloadJson) {
        try {
            return objectMapper.readTree(payloadJson);
        } catch (JsonProcessingException e) {
            throw new InvalidStoredEventException(e);
        }
    }

    private static final class InvalidStoredEventException extends RuntimeException {
        private InvalidStoredEventException(Throwable cause) {
            super("stored run event payload is invalid", cause);
        }
    }
}
