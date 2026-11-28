package com.nextthing.auth.knowledge;

import java.util.List;

public interface KnowledgeRelevanceGate {
    GateResult filter(String query, List<KnowledgeVectorStore.SearchHit> candidates);

    record GateResult(
            List<KnowledgeVectorStore.SearchHit> accepted,
            long latencyMs,
            long promptTokens,
            long completionTokens,
            long totalTokens
    ) {}
}
