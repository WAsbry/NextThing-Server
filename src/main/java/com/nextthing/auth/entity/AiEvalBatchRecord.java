package com.nextthing.auth.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

@Entity
@Table(name = "ai_eval_batches", indexes = {
        @Index(name = "idx_ai_eval_batch_user_created", columnList = "user_id,created_at")
})
public class AiEvalBatchRecord {
    @Id @Column(length = 36) private String id;
    @Column(name = "user_id", nullable = false, length = 64) private String userId;
    @Column(nullable = false, length = 24) private String status;
    @Column(name = "suite_version", nullable = false, length = 50) private String suiteVersion;
    @Column(name = "model_name", nullable = false, length = 100) private String modelName;
    @Column(name = "prompt_version", nullable = false, length = 50) private String promptVersion;
    @Column(name = "total_cases", nullable = false) private Integer totalCases;
    @Column(name = "created_at", nullable = false) private Long createdAt;
    @Column(name = "completed_at") private Long completedAt;
    @Version @Column(name = "row_version") private Long rowVersion;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getSuiteVersion() { return suiteVersion; }
    public void setSuiteVersion(String suiteVersion) { this.suiteVersion = suiteVersion; }
    public String getModelName() { return modelName; }
    public void setModelName(String modelName) { this.modelName = modelName; }
    public String getPromptVersion() { return promptVersion; }
    public void setPromptVersion(String promptVersion) { this.promptVersion = promptVersion; }
    public Integer getTotalCases() { return totalCases; }
    public void setTotalCases(Integer totalCases) { this.totalCases = totalCases; }
    public Long getCreatedAt() { return createdAt; }
    public void setCreatedAt(Long createdAt) { this.createdAt = createdAt; }
    public Long getCompletedAt() { return completedAt; }
    public void setCompletedAt(Long completedAt) { this.completedAt = completedAt; }
    public Long getRowVersion() { return rowVersion; }
    public void setRowVersion(Long rowVersion) { this.rowVersion = rowVersion; }
}
