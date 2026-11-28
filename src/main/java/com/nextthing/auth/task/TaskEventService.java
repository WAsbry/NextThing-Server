package com.nextthing.auth.task;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nextthing.auth.entity.SyncedTask;
import com.nextthing.auth.entity.TaskEventRecord;
import com.nextthing.auth.knowledge.KnowledgeSourceService;
import com.nextthing.auth.repository.TaskEventRecordRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class TaskEventService {
    private static final int SCHEMA_VERSION = 1;
    private static final int MAX_PAGE_SIZE = 200;

    private final TaskEventRecordRepository eventRepository;
    private final ObjectMapper objectMapper;
    private final KnowledgeSourceService knowledgeSourceService;

    public TaskEventService(TaskEventRecordRepository eventRepository, ObjectMapper objectMapper,
            KnowledgeSourceService knowledgeSourceService) {
        this.eventRepository = eventRepository;
        this.objectMapper = objectMapper;
        this.knowledgeSourceService = knowledgeSourceService;
    }

    public boolean alreadyRecorded(long userId, String idempotencyKey) {
        return eventRepository.existsByUserIdAndIdempotencyKey(userId, idempotencyKey);
    }

    public TaskEventRecord recordMutation(long userId, Map<String, Object> before, SyncedTask after,
            String source, String idempotencyKey, long occurredAt) {
        if (alreadyRecorded(userId, idempotencyKey)) return null;
        Map<String, Object> afterSnapshot = snapshot(after);
        TaskEventRecord event = new TaskEventRecord();
        event.setUserId(userId);
        event.setTaskId(after.getId());
        event.setEventType(classify(before, afterSnapshot));
        event.setSource(source);
        event.setOccurredAt(occurredAt);
        event.setBeforeJson(writeNullable(before));
        event.setAfterJson(writeNullable(afterSnapshot));
        event.setIdempotencyKey(idempotencyKey);
        event.setSchemaVersion(SCHEMA_VERSION);
        TaskEventRecord saved = eventRepository.save(event);
        knowledgeSourceService.synchronizeTaskDescription(userId, after, occurredAt);
        return saved;
    }

    public Map<String, Object> snapshot(SyncedTask task) {
        if (task == null) return null;
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", task.getId());
        value.put("title", task.getTitle());
        value.put("description", task.getDescription());
        value.put("categoryId", task.getCategoryId());
        value.put("status", task.getStatus());
        value.put("createdAt", task.getCreatedAt());
        value.put("updatedAt", task.getUpdatedAt());
        value.put("dueDate", task.getDueDate());
        value.put("completedAt", task.getCompletedAt());
        value.put("isUrgent", task.getIsUrgent());
        value.put("deleted", task.getDeleted());
        return value;
    }

    public List<TaskEventView> list(long userId, String taskId, long after, int requestedLimit) {
        int limit = Math.max(1, Math.min(requestedLimit, MAX_PAGE_SIZE));
        List<TaskEventRecord> records = taskId == null || taskId.isBlank()
                ? eventRepository.findByUserIdAndEventIdGreaterThanOrderByEventIdAsc(
                        userId, Math.max(0, after), PageRequest.of(0, limit))
                : eventRepository.findByUserIdAndTaskIdAndEventIdGreaterThanOrderByEventIdAsc(
                        userId, taskId, Math.max(0, after), PageRequest.of(0, limit));
        return records.stream().map(this::toView).toList();
    }

    private String classify(Map<String, Object> before, Map<String, Object> after) {
        if (before == null) return "TASK_CREATED";
        if (Boolean.TRUE.equals(after.get("deleted"))) return "TASK_DELETED";
        String beforeStatus = Objects.toString(before.get("status"), "");
        String afterStatus = Objects.toString(after.get("status"), "");
        if (!Objects.equals(beforeStatus, afterStatus)) {
            if (TaskStatus.COMPLETED.name().equals(afterStatus)) return "TASK_COMPLETED";
            if (TaskStatus.COMPLETED.name().equals(beforeStatus)) return "TASK_REOPENED";
            if (TaskStatus.CANCELLED.name().equals(afterStatus)) return "TASK_CANCELLED";
            return "TASK_STATUS_CHANGED";
        }
        if (!Objects.equals(before.get("dueDate"), after.get("dueDate"))) return "TASK_RESCHEDULED";
        return "TASK_UPDATED";
    }

    private TaskEventView toView(TaskEventRecord event) {
        return new TaskEventView(event.getEventId(), event.getTaskId(), event.getEventType(), event.getSource(),
                event.getOccurredAt(), readNullable(event.getBeforeJson()), readNullable(event.getAfterJson()),
                event.getSchemaVersion());
    }

    private String writeNullable(Map<String, Object> value) {
        if (value == null) return null;
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("无法序列化任务事件", e);
        }
    }

    private Map<String, Object> readNullable(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return objectMapper.readValue(value, new TypeReference<>() { });
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("无法读取任务事件", e);
        }
    }

    public record TaskEventView(long eventId, String taskId, String type, String source, long occurredAt,
            Map<String, Object> before, Map<String, Object> after, int schemaVersion) { }
}
