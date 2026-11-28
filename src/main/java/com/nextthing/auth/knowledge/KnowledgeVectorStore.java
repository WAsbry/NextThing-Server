package com.nextthing.auth.knowledge;

import com.nextthing.auth.entity.KnowledgeChunkRecord;

import java.util.List;

public interface KnowledgeVectorStore {
    void replaceSource(long userId, long sourceId, long sourceVersion, List<KnowledgeChunkRecord> chunks);

    void deleteSource(long userId, long sourceId);

    List<SearchHit> search(long userId, String query, int limit);

    record SearchHit(
            long sourceId,
            long sourceVersion,
            int chunkIndex,
            String content,
            double score
    ) {}
}
