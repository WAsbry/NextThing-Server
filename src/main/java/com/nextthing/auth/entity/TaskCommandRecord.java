package com.nextthing.auth.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;

@Entity
@Table(
        name = "task_command_records",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_task_command_user_idempotency",
                columnNames = {"user_id", "idempotency_key"}
        ),
        indexes = {
                @Index(name = "idx_task_command_user_status", columnList = "user_id,status"),
                @Index(name = "idx_task_command_expires_at", columnList = "expires_at")
        }
)
public class TaskCommandRecord {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(nullable = false, length = 16)
    private String operation;

    @Column(name = "payload_json", nullable = false, columnDefinition = "TEXT")
    private String payloadJson;

    @Column(name = "target_task_id", length = 100)
    private String targetTaskId;

    @Column(name = "expected_updated_at")
    private Long expectedUpdatedAt;

    @Column(name = "confirmation_code", nullable = false, length = 8)
    private String confirmationCode;

    @Column(name = "idempotency_key", nullable = false, length = 36)
    private String idempotencyKey;

    @Column(nullable = false, length = 16)
    private String status;

    @Column(name = "result_task_id", length = 100)
    private String resultTaskId;

    @Column(name = "preview_invocation_id", nullable = false, length = 100)
    private String previewInvocationId;

    @Column(name = "created_at", nullable = false)
    private Long createdAt;

    @Column(name = "expires_at", nullable = false)
    private Long expiresAt;

    @Column(name = "committed_at")
    private Long committedAt;

    @Version
    @Column(name = "row_version")
    private Long rowVersion;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getOperation() { return operation; }
    public void setOperation(String operation) { this.operation = operation; }
    public String getPayloadJson() { return payloadJson; }
    public void setPayloadJson(String payloadJson) { this.payloadJson = payloadJson; }
    public String getTargetTaskId() { return targetTaskId; }
    public void setTargetTaskId(String targetTaskId) { this.targetTaskId = targetTaskId; }
    public Long getExpectedUpdatedAt() { return expectedUpdatedAt; }
    public void setExpectedUpdatedAt(Long expectedUpdatedAt) { this.expectedUpdatedAt = expectedUpdatedAt; }
    public String getConfirmationCode() { return confirmationCode; }
    public void setConfirmationCode(String confirmationCode) { this.confirmationCode = confirmationCode; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getResultTaskId() { return resultTaskId; }
    public void setResultTaskId(String resultTaskId) { this.resultTaskId = resultTaskId; }
    public String getPreviewInvocationId() { return previewInvocationId; }
    public void setPreviewInvocationId(String previewInvocationId) { this.previewInvocationId = previewInvocationId; }
    public Long getCreatedAt() { return createdAt; }
    public void setCreatedAt(Long createdAt) { this.createdAt = createdAt; }
    public Long getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Long expiresAt) { this.expiresAt = expiresAt; }
    public Long getCommittedAt() { return committedAt; }
    public void setCommittedAt(Long committedAt) { this.committedAt = committedAt; }
    public Long getRowVersion() { return rowVersion; }
    public void setRowVersion(Long rowVersion) { this.rowVersion = rowVersion; }
}
