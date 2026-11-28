package com.nextthing.auth.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nextthing.auth.entity.AiRunEventRecord;
import com.nextthing.auth.entity.AiRunRecord;
import com.nextthing.auth.repository.AiRunEventRecordRepository;
import com.nextthing.auth.repository.AiRunRecordRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class AiRunService {

    private static final int MAX_EVENT_PAGE_SIZE = 200;
    private static final int MAX_EVENT_PAYLOAD_CHARS = 65_536;
    private static final ObjectMapper JSON = new ObjectMapper();

    private final AiRunRecordRepository runRepository;
    private final AiRunEventRecordRepository eventRepository;

    public AiRunService(
            AiRunRecordRepository runRepository,
            AiRunEventRecordRepository eventRepository
    ) {
        this.runRepository = runRepository;
        this.eventRepository = eventRepository;
    }

    @Transactional
    public RunView createRun(long userId, String sessionId, String requestJson) {
        requireJson(requestJson, "requestJson");
        long now = Instant.now().toEpochMilli();
        AiRunRecord run = new AiRunRecord();
        run.setId(UUID.randomUUID().toString());
        run.setUserId(String.valueOf(userId));
        run.setSessionId(sessionId);
        run.setStatus(RunStatus.QUEUED.name());
        run.setRequestJson(requestJson);
        run.setTraceId(UUID.randomUUID().toString());
        run.setToolCallCount(0);
        run.setTextOutputChars(0);
        run.setCreatedAt(now);
        run.setUpdatedAt(now);
        runRepository.save(run);
        appendEventLocked(run, "RUN_CREATED", statusPayload(RunStatus.QUEUED, null), now);
        return toView(run);
    }

    @Transactional(readOnly = true)
    public RunView getRun(long userId, String runId) {
        return toView(findOwnedRun(userId, runId));
    }

    @Transactional(readOnly = true)
    public List<RunEventView> listEvents(long userId, String runId, long afterSequence, int limit) {
        AiRunRecord run = findOwnedRun(userId, runId);
        int pageSize = Math.max(1, Math.min(limit, MAX_EVENT_PAGE_SIZE));
        return eventRepository
                .findByRun_IdAndEventSequenceGreaterThanOrderByEventSequenceAsc(
                        run.getId(), Math.max(0, afterSequence), PageRequest.of(0, pageSize)
                )
                .stream()
                .map(this::toEventView)
                .toList();
    }

    @Transactional
    public RunView transition(long userId, String runId, RunStatus target, String errorCode) {
        AiRunRecord run = runRepository.findForUpdate(runId, String.valueOf(userId))
                .orElseThrow(RunNotFoundException::new);
        RunStatus current = RunStatus.valueOf(run.getStatus());
        if (!current.canTransitionTo(target)) {
            throw new IllegalRunTransitionException(current, target);
        }

        long now = Instant.now().toEpochMilli();
        run.setStatus(target.name());
        run.setUpdatedAt(now);
        if (target == RunStatus.RUNNING) {
            run.setStartedAt(now);
        }
        if (target.isTerminal()) {
            run.setCompletedAt(now);
            run.setErrorCode(errorCode);
        }
        runRepository.save(run);
        appendEventLocked(run, "RUN_STATUS_CHANGED", statusPayload(target, errorCode), now);
        return toView(run);
    }

    @Transactional
    public RunEventView appendEvent(
            long userId,
            String runId,
            String eventType,
            String payloadJson
    ) {
        AiRunRecord run = runRepository.findForUpdate(runId, String.valueOf(userId))
                .orElseThrow(RunNotFoundException::new);
        if (RunStatus.valueOf(run.getStatus()).isTerminal()) {
            throw new IllegalStateException("terminal run cannot accept new events");
        }
        return toEventView(appendEventLocked(
                run, eventType, payloadJson, Instant.now().toEpochMilli()
        ));
    }

    @Transactional
    public void updateTrace(
            long userId,
            String runId,
            String modelName,
            String promptVersion,
            long latencyMs,
            int toolCallCount,
            int textOutputChars,
            int promptTokenCount,
            int completionTokenCount,
            int cacheHitTokenCount,
            int cacheMissTokenCount,
            int totalTokenCount,
            long estimatedCostMicrosUsd,
            String pricingVersion
    ) {
        AiRunRecord run = runRepository.findForUpdate(runId, String.valueOf(userId))
                .orElseThrow(RunNotFoundException::new);
        run.setModelName(requireShortText(modelName, 100, "modelName"));
        run.setPromptVersion(requireShortText(promptVersion, 50, "promptVersion"));
        run.setLatencyMs(Math.max(0, latencyMs));
        run.setToolCallCount(Math.max(0, toolCallCount));
        run.setTextOutputChars(Math.max(0, textOutputChars));
        run.setPromptTokenCount(Math.max(0, promptTokenCount));
        run.setCompletionTokenCount(Math.max(0, completionTokenCount));
        run.setCacheHitTokenCount(Math.max(0, cacheHitTokenCount));
        run.setCacheMissTokenCount(Math.max(0, cacheMissTokenCount));
        run.setTotalTokenCount(Math.max(0, totalTokenCount));
        run.setEstimatedCostMicrosUsd(Math.max(0, estimatedCostMicrosUsd));
        run.setPricingVersion(requireShortText(pricingVersion, 50, "pricingVersion"));
        runRepository.save(run);
    }

    @Transactional
    public void updateTrace(
            long userId, String runId, String modelName, String promptVersion,
            long latencyMs, int toolCallCount, int textOutputChars
    ) {
        updateTrace(userId, runId, modelName, promptVersion, latencyMs, toolCallCount, textOutputChars,
                0, 0, 0, 0, 0, 0, "test-pricing");
    }

    private AiRunEventRecord appendEventLocked(
            AiRunRecord run,
            String eventType,
            String payloadJson,
            long now
    ) {
        if (eventType == null || !eventType.matches("[A-Z][A-Z0-9_]{0,47}")) {
            throw new IllegalArgumentException("invalid event type");
        }
        requireJson(payloadJson, "payloadJson");
        if (payloadJson.length() > MAX_EVENT_PAYLOAD_CHARS) {
            throw new IllegalArgumentException("event payload is too large");
        }
        long sequence = eventRepository.findTopByRun_IdOrderByEventSequenceDesc(run.getId())
                .map(AiRunEventRecord::getEventSequence)
                .orElse(0L) + 1L;
        AiRunEventRecord event = new AiRunEventRecord();
        event.setId(UUID.randomUUID().toString());
        event.setRun(run);
        event.setEventSequence(sequence);
        event.setEventType(eventType);
        event.setPayloadJson(payloadJson);
        event.setCreatedAt(now);
        return eventRepository.save(event);
    }

    private AiRunRecord findOwnedRun(long userId, String runId) {
        return runRepository.findByIdAndUserId(runId, String.valueOf(userId))
                .orElseThrow(RunNotFoundException::new);
    }

    private RunView toView(AiRunRecord run) {
        return new RunView(
                run.getId(),
                run.getSessionId(),
                RunStatus.valueOf(run.getStatus()),
                run.getErrorCode(),
                run.getTraceId(),
                run.getModelName(),
                run.getPromptVersion(),
                run.getLatencyMs(),
                run.getToolCallCount() == null ? 0 : run.getToolCallCount(),
                run.getTextOutputChars() == null ? 0 : run.getTextOutputChars(),
                run.getPromptTokenCount() == null ? 0 : run.getPromptTokenCount(),
                run.getCompletionTokenCount() == null ? 0 : run.getCompletionTokenCount(),
                run.getCacheHitTokenCount() == null ? 0 : run.getCacheHitTokenCount(),
                run.getCacheMissTokenCount() == null ? 0 : run.getCacheMissTokenCount(),
                run.getTotalTokenCount() == null ? 0 : run.getTotalTokenCount(),
                run.getEstimatedCostMicrosUsd() == null ? 0 : run.getEstimatedCostMicrosUsd(),
                run.getPricingVersion(),
                run.getCreatedAt(),
                run.getStartedAt(),
                run.getCompletedAt(),
                run.getUpdatedAt()
        );
    }

    private RunEventView toEventView(AiRunEventRecord event) {
        return new RunEventView(
                event.getId(),
                event.getEventSequence(),
                event.getEventType(),
                event.getPayloadJson(),
                event.getCreatedAt()
        );
    }

    private String statusPayload(RunStatus status, String errorCode) {
        Map<String, String> payload = new java.util.LinkedHashMap<>();
        payload.put("status", status.name());
        if (errorCode != null && !errorCode.isBlank()) {
            payload.put("errorCode", errorCode);
        }
        try {
            return JSON.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("failed to serialize run status", e);
        }
    }

    private void requireJson(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        try {
            JSON.readTree(value);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(field + " must be valid JSON", e);
        }
    }

    private String requireShortText(String value, int maxLength, String field) {
        if (value == null || value.isBlank() || value.length() > maxLength) {
            throw new IllegalArgumentException(field + " is invalid");
        }
        return value;
    }

    public enum RunStatus {
        QUEUED,
        RUNNING,
        COMPLETED,
        FAILED,
        CANCELLED;

        private static final Set<RunStatus> TERMINAL = Set.of(COMPLETED, FAILED, CANCELLED);

        public boolean isTerminal() {
            return TERMINAL.contains(this);
        }

        public boolean canTransitionTo(RunStatus target) {
            if (this == QUEUED) {
                return target == RUNNING || target == FAILED || target == CANCELLED;
            }
            return this == RUNNING && target.isTerminal();
        }
    }

    public record RunView(
            String runId,
            String sessionId,
            RunStatus status,
            String errorCode,
            String traceId,
            String modelName,
            String promptVersion,
            Long latencyMs,
            int toolCallCount,
            int textOutputChars,
            int promptTokenCount,
            int completionTokenCount,
            int cacheHitTokenCount,
            int cacheMissTokenCount,
            int totalTokenCount,
            long estimatedCostMicrosUsd,
            String pricingVersion,
            long createdAt,
            Long startedAt,
            Long completedAt,
            long updatedAt
    ) {
        public RunView(
                String runId, String sessionId, RunStatus status, String errorCode,
                String traceId, String modelName, String promptVersion, Long latencyMs,
                int toolCallCount, int textOutputChars, long createdAt, Long startedAt,
                Long completedAt, long updatedAt
        ) {
            this(runId, sessionId, status, errorCode, traceId, modelName, promptVersion, latencyMs,
                    toolCallCount, textOutputChars, 0, 0, 0, 0, 0, 0, null,
                    createdAt, startedAt, completedAt, updatedAt);
        }
    }

    public record RunEventView(
            String eventId,
            long sequence,
            String type,
            String payloadJson,
            long createdAt
    ) { }

    public static class RunNotFoundException extends RuntimeException { }

    public static class IllegalRunTransitionException extends RuntimeException {
        public IllegalRunTransitionException(RunStatus current, RunStatus target) {
            super("cannot transition run from " + current + " to " + target);
        }
    }
}
