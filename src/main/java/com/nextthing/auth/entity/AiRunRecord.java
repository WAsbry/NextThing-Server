package com.nextthing.auth.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

@Entity
@Table(
        name = "ai_runs",
        indexes = {
                @Index(name = "idx_ai_run_user_created", columnList = "user_id,created_at"),
                @Index(name = "idx_ai_run_session_created", columnList = "user_id,session_id,created_at")
        }
)
public class AiRunRecord {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "user_id", nullable = false, length = 64)
    private String userId;

    @Column(name = "session_id", nullable = false, length = 100)
    private String sessionId;

    @Column(nullable = false, length = 24)
    private String status;

    @Column(name = "request_json", nullable = false, columnDefinition = "TEXT")
    private String requestJson;

    @Column(name = "error_code", length = 64)
    private String errorCode;

    // Legacy Runs predate tracing; all newly created Runs always receive a trace ID.
    @Column(name = "trace_id", unique = true, length = 36)
    private String traceId;

    @Column(name = "model_name", length = 100)
    private String modelName;

    @Column(name = "prompt_version", length = 50)
    private String promptVersion;

    @Column(name = "latency_ms")
    private Long latencyMs;

    @Column(name = "tool_call_count")
    private Integer toolCallCount;

    @Column(name = "text_output_chars")
    private Integer textOutputChars;

    @Column(name = "prompt_token_count")
    private Integer promptTokenCount;

    @Column(name = "completion_token_count")
    private Integer completionTokenCount;

    @Column(name = "cache_hit_token_count")
    private Integer cacheHitTokenCount;

    @Column(name = "cache_miss_token_count")
    private Integer cacheMissTokenCount;

    @Column(name = "total_token_count")
    private Integer totalTokenCount;

    @Column(name = "estimated_cost_micros_usd")
    private Long estimatedCostMicrosUsd;

    @Column(name = "pricing_version", length = 50)
    private String pricingVersion;

    @Column(name = "created_at", nullable = false)
    private Long createdAt;

    @Column(name = "started_at")
    private Long startedAt;

    @Column(name = "completed_at")
    private Long completedAt;

    @Column(name = "updated_at", nullable = false)
    private Long updatedAt;

    @Version
    @Column(name = "row_version")
    private Long rowVersion;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getRequestJson() { return requestJson; }
    public void setRequestJson(String requestJson) { this.requestJson = requestJson; }
    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String errorCode) { this.errorCode = errorCode; }
    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }
    public String getModelName() { return modelName; }
    public void setModelName(String modelName) { this.modelName = modelName; }
    public String getPromptVersion() { return promptVersion; }
    public void setPromptVersion(String promptVersion) { this.promptVersion = promptVersion; }
    public Long getLatencyMs() { return latencyMs; }
    public void setLatencyMs(Long latencyMs) { this.latencyMs = latencyMs; }
    public Integer getToolCallCount() { return toolCallCount; }
    public void setToolCallCount(Integer toolCallCount) { this.toolCallCount = toolCallCount; }
    public Integer getTextOutputChars() { return textOutputChars; }
    public void setTextOutputChars(Integer textOutputChars) { this.textOutputChars = textOutputChars; }
    public Integer getPromptTokenCount() { return promptTokenCount; }
    public void setPromptTokenCount(Integer promptTokenCount) { this.promptTokenCount = promptTokenCount; }
    public Integer getCompletionTokenCount() { return completionTokenCount; }
    public void setCompletionTokenCount(Integer completionTokenCount) { this.completionTokenCount = completionTokenCount; }
    public Integer getCacheHitTokenCount() { return cacheHitTokenCount; }
    public void setCacheHitTokenCount(Integer cacheHitTokenCount) { this.cacheHitTokenCount = cacheHitTokenCount; }
    public Integer getCacheMissTokenCount() { return cacheMissTokenCount; }
    public void setCacheMissTokenCount(Integer cacheMissTokenCount) { this.cacheMissTokenCount = cacheMissTokenCount; }
    public Integer getTotalTokenCount() { return totalTokenCount; }
    public void setTotalTokenCount(Integer totalTokenCount) { this.totalTokenCount = totalTokenCount; }
    public Long getEstimatedCostMicrosUsd() { return estimatedCostMicrosUsd; }
    public void setEstimatedCostMicrosUsd(Long estimatedCostMicrosUsd) { this.estimatedCostMicrosUsd = estimatedCostMicrosUsd; }
    public String getPricingVersion() { return pricingVersion; }
    public void setPricingVersion(String pricingVersion) { this.pricingVersion = pricingVersion; }
    public Long getCreatedAt() { return createdAt; }
    public void setCreatedAt(Long createdAt) { this.createdAt = createdAt; }
    public Long getStartedAt() { return startedAt; }
    public void setStartedAt(Long startedAt) { this.startedAt = startedAt; }
    public Long getCompletedAt() { return completedAt; }
    public void setCompletedAt(Long completedAt) { this.completedAt = completedAt; }
    public Long getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Long updatedAt) { this.updatedAt = updatedAt; }
    public Long getRowVersion() { return rowVersion; }
    public void setRowVersion(Long rowVersion) { this.rowVersion = rowVersion; }
}
