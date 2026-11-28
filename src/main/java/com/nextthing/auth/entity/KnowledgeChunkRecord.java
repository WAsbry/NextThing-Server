package com.nextthing.auth.entity;

import jakarta.persistence.*;

@Entity
@Table(
        name = "knowledge_chunks",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_knowledge_chunk_source_index",
                columnNames = {"source_id", "chunk_index"}
        ),
        indexes = {
                @Index(name = "idx_knowledge_chunk_user_source", columnList = "user_id,source_id"),
                @Index(name = "idx_knowledge_chunk_source_version", columnList = "source_id,source_version")
        }
)
public class KnowledgeChunkRecord {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "chunk_id")
    private Long chunkId;
    @Column(name = "user_id", nullable = false)
    private Long userId;
    @Column(name = "source_id", nullable = false)
    private Long sourceId;
    @Column(name = "source_version", nullable = false)
    private Long sourceVersion;
    @Column(name = "chunk_index", nullable = false)
    private Integer chunkIndex;
    @Column(name = "content", nullable = false, columnDefinition = "TEXT")
    private String content;
    @Column(name = "content_hash", nullable = false, length = 64)
    private String contentHash;
    @Column(name = "created_at", nullable = false)
    private Long createdAt;

    public Long getChunkId() { return chunkId; }
    public void setChunkId(Long chunkId) { this.chunkId = chunkId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public Long getSourceId() { return sourceId; }
    public void setSourceId(Long sourceId) { this.sourceId = sourceId; }
    public Long getSourceVersion() { return sourceVersion; }
    public void setSourceVersion(Long sourceVersion) { this.sourceVersion = sourceVersion; }
    public Integer getChunkIndex() { return chunkIndex; }
    public void setChunkIndex(Integer chunkIndex) { this.chunkIndex = chunkIndex; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public String getContentHash() { return contentHash; }
    public void setContentHash(String contentHash) { this.contentHash = contentHash; }
    public Long getCreatedAt() { return createdAt; }
    public void setCreatedAt(Long createdAt) { this.createdAt = createdAt; }
}
