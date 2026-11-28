package com.nextthing.auth.entity;

import jakarta.persistence.*;

@Entity
@Table(
        name = "task_events",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_task_event_user_idempotency",
                columnNames = {"user_id", "idempotency_key"}
        ),
        indexes = {
                @Index(name = "idx_task_event_user_cursor", columnList = "user_id,event_id"),
                @Index(name = "idx_task_event_user_task_cursor", columnList = "user_id,task_id,event_id")
        }
)
public class TaskEventRecord {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "event_id")
    private Long eventId;
    @Column(name = "user_id", nullable = false)
    private Long userId;
    @Column(name = "task_id", nullable = false, length = 100)
    private String taskId;
    @Column(name = "event_type", nullable = false, length = 48)
    private String eventType;
    @Column(name = "source", nullable = false, length = 32)
    private String source;
    @Column(name = "occurred_at", nullable = false)
    private Long occurredAt;
    @Column(name = "before_json", columnDefinition = "TEXT")
    private String beforeJson;
    @Column(name = "after_json", columnDefinition = "TEXT")
    private String afterJson;
    @Column(name = "idempotency_key", nullable = false, length = 160)
    private String idempotencyKey;
    @Column(name = "schema_version", nullable = false)
    private Integer schemaVersion;

    public Long getEventId() { return eventId; }
    public void setEventId(Long eventId) { this.eventId = eventId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getTaskId() { return taskId; }
    public void setTaskId(String taskId) { this.taskId = taskId; }
    public String getEventType() { return eventType; }
    public void setEventType(String eventType) { this.eventType = eventType; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public Long getOccurredAt() { return occurredAt; }
    public void setOccurredAt(Long occurredAt) { this.occurredAt = occurredAt; }
    public String getBeforeJson() { return beforeJson; }
    public void setBeforeJson(String beforeJson) { this.beforeJson = beforeJson; }
    public String getAfterJson() { return afterJson; }
    public void setAfterJson(String afterJson) { this.afterJson = afterJson; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
    public Integer getSchemaVersion() { return schemaVersion; }
    public void setSchemaVersion(Integer schemaVersion) { this.schemaVersion = schemaVersion; }
}
