package com.nextthing.auth.knowledge;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
public class KnowledgeRetrievalService {
    private static final Logger log = LoggerFactory.getLogger(KnowledgeRetrievalService.class);

    private final KnowledgeVectorStore vectorStore;
    private final ObjectProvider<KnowledgeRelevanceGate> gateProvider;
    private final KnowledgeRelevanceProperties properties;

    public KnowledgeRetrievalService(
            KnowledgeVectorStore vectorStore,
            ObjectProvider<KnowledgeRelevanceGate> gateProvider,
            KnowledgeRelevanceProperties properties
    ) {
        this.vectorStore = vectorStore;
        this.gateProvider = gateProvider;
        this.properties = properties;
    }

    public RetrievalResult retrieve(long userId, String query, int requestedLimit) {
        long startedNanos = System.nanoTime();
        KnowledgeRelevanceGate gate = gateProvider.getIfAvailable();
        if (gate == null || !properties.isEnabled()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "知识相关性判断未启用");
        }
        int limit = Math.max(1, Math.min(requestedLimit, 10));
        int candidateLimit = Math.max(limit, Math.max(1, properties.getMaxCandidates()));
        long vectorStartedNanos = System.nanoTime();
        List<KnowledgeVectorStore.SearchHit> candidates = vectorStore.search(userId, query, candidateLimit);
        long vectorLatencyMs = elapsedMillis(vectorStartedNanos);
        if (candidates.isEmpty()) {
            return new RetrievalResult(List.of(), 0, vectorLatencyMs, 0,
                    elapsedMillis(startedNanos), 0, 0, 0, "NO_EVIDENCE");
        }
        long gateStartedNanos = System.nanoTime();
        try {
            KnowledgeRelevanceGate.GateResult result = gate.filter(query, candidates);
            List<KnowledgeVectorStore.SearchHit> accepted =
                    result.accepted().stream().limit(limit).toList();
            return new RetrievalResult(
                    accepted,
                    candidates.size(), vectorLatencyMs, result.latencyMs(),
                    elapsedMillis(startedNanos), result.promptTokens(),
                    result.completionTokens(), result.totalTokens(),
                    accepted.isEmpty() ? "NO_EVIDENCE" : "OK");
        } catch (RuntimeException e) {
            log.warn("Knowledge relevance gate failed closed: type={}", e.getClass().getSimpleName());
            return new RetrievalResult(List.of(), candidates.size(), vectorLatencyMs,
                    elapsedMillis(gateStartedNanos), elapsedMillis(startedNanos), 0, 0, 0,
                    "DEGRADED_GATE");
        }
    }

    private long elapsedMillis(long startedNanos) {
        return Math.max(0, (System.nanoTime() - startedNanos) / 1_000_000L);
    }

    public record RetrievalResult(
            List<KnowledgeVectorStore.SearchHit> hits,
            int candidateCount,
            long vectorLatencyMs,
            long gateLatencyMs,
            long totalLatencyMs,
            long promptTokens,
            long completionTokens,
            long totalTokens,
            String traceStatus
    ) {
        public RetrievalResult(
                List<KnowledgeVectorStore.SearchHit> hits,
                int candidateCount,
                long vectorLatencyMs,
                long gateLatencyMs,
                long totalLatencyMs,
                long promptTokens,
                long completionTokens,
                long totalTokens
        ) {
            this(hits, candidateCount, vectorLatencyMs, gateLatencyMs, totalLatencyMs,
                    promptTokens, completionTokens, totalTokens,
                    hits == null || hits.isEmpty() ? "NO_EVIDENCE" : "OK");
        }
    }
}
