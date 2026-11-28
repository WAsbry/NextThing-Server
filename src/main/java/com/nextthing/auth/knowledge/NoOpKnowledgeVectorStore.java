package com.nextthing.auth.knowledge;

import com.nextthing.auth.entity.KnowledgeChunkRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@ConditionalOnProperty(
        prefix = "knowledge.vector-store",
        name = "enabled",
        havingValue = "false",
        matchIfMissing = true
)
public class NoOpKnowledgeVectorStore implements KnowledgeVectorStore {
    @Override
    public void replaceSource(long userId, long sourceId, long sourceVersion, List<KnowledgeChunkRecord> chunks) {}

    @Override
    public void deleteSource(long userId, long sourceId) {}

    @Override
    public List<SearchHit> search(long userId, String query, int limit) {
        throw new IllegalStateException("Knowledge vector store is not configured");
    }
}
