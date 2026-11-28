package com.nextthing.auth.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "ai_eval_batch_items", indexes = {
        @Index(name = "idx_ai_eval_item_batch_case", columnList = "batch_id,case_id")
})
public class AiEvalBatchItemRecord {
    @Id @Column(length = 36) private String id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "batch_id", nullable = false, foreignKey = @ForeignKey(name = "fk_ai_eval_item_batch"))
    private AiEvalBatchRecord batch;
    @Column(name = "case_id", nullable = false, length = 80) private String caseId;
    @Column(name = "run_id", nullable = false, unique = true, length = 36) private String runId;
    @Column(nullable = false, length = 24) private String status;
    @Column private Boolean passed;
    @Column(name = "evaluated_at") private Long evaluatedAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public AiEvalBatchRecord getBatch() { return batch; }
    public void setBatch(AiEvalBatchRecord batch) { this.batch = batch; }
    public String getCaseId() { return caseId; }
    public void setCaseId(String caseId) { this.caseId = caseId; }
    public String getRunId() { return runId; }
    public void setRunId(String runId) { this.runId = runId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Boolean getPassed() { return passed; }
    public void setPassed(Boolean passed) { this.passed = passed; }
    public Long getEvaluatedAt() { return evaluatedAt; }
    public void setEvaluatedAt(Long evaluatedAt) { this.evaluatedAt = evaluatedAt; }
}
