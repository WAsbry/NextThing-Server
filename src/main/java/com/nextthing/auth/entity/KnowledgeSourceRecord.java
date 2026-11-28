package com.nextthing.auth.entity;

import jakarta.persistence.*;

@Entity
@Table(
        name = "knowledge_sources",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_knowledge_source_user_reference",
                columnNames = {"user_id", "source_type", "reference_id"}
        ),
        indexes = {
                @Index(name = "idx_knowledge_source_user_cursor", columnList = "user_id,source_id"),
                @Index(name = "idx_knowledge_source_user_type_cursor", columnList = "user_id,source_type,source_id")
        }
)
public class KnowledgeSourceRecord {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "source_id")
    private Long sourceId;
    @Column(name = "user_id", nullable = false)
    private Long userId;
    @Column(name = "source_type", nullable = false, length = 32)
    private String sourceType;
    @Column(name = "reference_id", nullable = false, length = 100)
    private String referenceId;
    @Column(name = "title", nullable = false, length = 200)
    private String title;
    @Column(name = "content", nullable = false, columnDefinition = "TEXT")
    private String content;
    @Column(name = "source_version", nullable = false)
    private Long sourceVersion;
    @Column(name = "updated_at", nullable = false)
    private Long updatedAt;
    @Column(name = "deleted", nullable = false)
    private Boolean deleted;

    public Long getSourceId() { return sourceId; }
    public void setSourceId(Long sourceId) { this.sourceId = sourceId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }
    public String getReferenceId() { return referenceId; }
    public void setReferenceId(String referenceId) { this.referenceId = referenceId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public Long getSourceVersion() { return sourceVersion; }
    public void setSourceVersion(Long sourceVersion) { this.sourceVersion = sourceVersion; }
    public Long getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Long updatedAt) { this.updatedAt = updatedAt; }
    public Boolean getDeleted() { return deleted; }
    public void setDeleted(Boolean deleted) { this.deleted = deleted; }
}
