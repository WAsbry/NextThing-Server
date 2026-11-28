package com.nextthing.auth.entity;

import jakarta.persistence.*;

@Entity
@Table(
        name = "knowledge_index_outbox",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_knowledge_outbox_source_version_operation",
                columnNames = {"source_id", "source_version", "operation"}
        ),
        indexes = {
                @Index(name = "idx_knowledge_outbox_status_id", columnList = "status,outbox_id"),
                @Index(name = "idx_knowledge_outbox_ready", columnList = "status,available_at,outbox_id")
        }
)
public class KnowledgeIndexOutboxRecord {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "outbox_id")
    private Long outboxId;
    @Column(name = "user_id", nullable = false)
    private Long userId;
    @Column(name = "source_id", nullable = false)
    private Long sourceId;
    @Column(name = "source_version", nullable = false)
    private Long sourceVersion;
    @Column(name = "operation", nullable = false, length = 16)
    private String operation;
    @Column(name = "status", nullable = false, length = 16)
    private String status;
    @Column(name = "attempts", nullable = false)
    private Integer attempts;
    @Column(name = "created_at", nullable = false)
    private Long createdAt;
    @Column(name = "available_at", nullable = false)
    private Long availableAt;
    @Column(name = "last_error", length = 500)
    private String lastError;
    @Column(name = "processed_at")
    private Long processedAt;

    public Long getOutboxId() { return outboxId; }
    public void setOutboxId(Long outboxId) { this.outboxId = outboxId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public Long getSourceId() { return sourceId; }
    public void setSourceId(Long sourceId) { this.sourceId = sourceId; }
    public Long getSourceVersion() { return sourceVersion; }
    public void setSourceVersion(Long sourceVersion) { this.sourceVersion = sourceVersion; }
    public String getOperation() { return operation; }
    public void setOperation(String operation) { this.operation = operation; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Integer getAttempts() { return attempts; }
    public void setAttempts(Integer attempts) { this.attempts = attempts; }
    public Long getCreatedAt() { return createdAt; }
    public void setCreatedAt(Long createdAt) { this.createdAt = createdAt; }
    public Long getAvailableAt() { return availableAt; }
    public void setAvailableAt(Long availableAt) { this.availableAt = availableAt; }
    public String getLastError() { return lastError; }
    public void setLastError(String lastError) { this.lastError = lastError; }
    public Long getProcessedAt() { return processedAt; }
    public void setProcessedAt(Long processedAt) { this.processedAt = processedAt; }
}
