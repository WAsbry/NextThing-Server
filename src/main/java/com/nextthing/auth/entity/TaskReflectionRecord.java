package com.nextthing.auth.entity;

import jakarta.persistence.*;

@Entity
@Table(
        name = "task_reflections",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_task_reflection_user_idempotency",
                columnNames = {"user_id", "idempotency_key"}
        ),
        indexes = {
                @Index(name = "idx_task_reflection_user_cursor", columnList = "user_id,reflection_id"),
                @Index(name = "idx_task_reflection_user_task", columnList = "user_id,task_id,reflection_id")
        }
)
public class TaskReflectionRecord {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "reflection_id")
    private Long reflectionId;
    @Column(name = "user_id", nullable = false)
    private Long userId;
    @Column(name = "task_id", nullable = false, length = 100)
    private String taskId;
    @Column(name = "reflection_type", nullable = false, length = 32)
    private String reflectionType;
    @Column(name = "content", nullable = false, columnDefinition = "TEXT")
    private String content;
    @Column(name = "created_at", nullable = false)
    private Long createdAt;
    @Column(name = "idempotency_key", nullable = false, length = 100)
    private String idempotencyKey;

    public Long getReflectionId() { return reflectionId; }
    public void setReflectionId(Long reflectionId) { this.reflectionId = reflectionId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getTaskId() { return taskId; }
    public void setTaskId(String taskId) { this.taskId = taskId; }
    public String getReflectionType() { return reflectionType; }
    public void setReflectionType(String reflectionType) { this.reflectionType = reflectionType; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public Long getCreatedAt() { return createdAt; }
    public void setCreatedAt(Long createdAt) { this.createdAt = createdAt; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
}
