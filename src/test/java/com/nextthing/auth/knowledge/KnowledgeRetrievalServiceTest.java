package com.nextthing.auth.knowledge;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KnowledgeRetrievalServiceTest {

    @Test
    void retrievesCandidatesThenReturnsOnlyGateAcceptedHits() {
        KnowledgeVectorStore store = mock(KnowledgeVectorStore.class);
        List<KnowledgeVectorStore.SearchHit> candidates = candidates();
        when(store.search(eq(7L), eq("query"), anyInt())).thenReturn(candidates);
        KnowledgeRelevanceGate gate = (query, values) -> new KnowledgeRelevanceGate.GateResult(
                List.of(values.get(1)), 25, 100, 5, 105);
        KnowledgeRetrievalService service = service(store, gate, true);

        KnowledgeRetrievalService.RetrievalResult result = service.retrieve(7L, "query", 3);

        assertEquals(3, result.candidateCount());
        assertEquals(List.of(2L), result.hits().stream().map(
                KnowledgeVectorStore.SearchHit::sourceId).toList());
        assertEquals(25, result.gateLatencyMs());
        assertEquals(105, result.totalTokens());
        assertEquals("OK", result.traceStatus());
        org.junit.jupiter.api.Assertions.assertTrue(result.vectorLatencyMs() >= 0);
        org.junit.jupiter.api.Assertions.assertTrue(result.totalLatencyMs() >= result.vectorLatencyMs());
    }

    @Test
    void failsClosedWhenGateThrows() {
        KnowledgeVectorStore store = mock(KnowledgeVectorStore.class);
        when(store.search(eq(7L), eq("query"), anyInt())).thenReturn(candidates());
        KnowledgeRelevanceGate gate = (query, values) -> {
            throw new IllegalStateException("provider unavailable");
        };
        KnowledgeRetrievalService service = service(store, gate, true);

        KnowledgeRetrievalService.RetrievalResult result = service.retrieve(7L, "query", 3);

        assertEquals(0, result.hits().size());
        assertEquals(3, result.candidateCount());
        assertEquals("DEGRADED_GATE", result.traceStatus());
        org.junit.jupiter.api.Assertions.assertTrue(result.gateLatencyMs() >= 0);
    }

    @Test
    void rejectsGatedEndpointWhenFeatureIsDisabled() {
        KnowledgeRetrievalService service = service(mock(KnowledgeVectorStore.class), null, false);

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class, () -> service.retrieve(7L, "query", 3));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, error.getStatusCode());
    }

    @SuppressWarnings("unchecked")
    private KnowledgeRetrievalService service(
            KnowledgeVectorStore store,
            KnowledgeRelevanceGate gate,
            boolean enabled
    ) {
        ObjectProvider<KnowledgeRelevanceGate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(gate);
        KnowledgeRelevanceProperties properties = new KnowledgeRelevanceProperties();
        properties.setEnabled(enabled);
        properties.setMaxCandidates(3);
        return new KnowledgeRetrievalService(store, provider, properties);
    }

    private List<KnowledgeVectorStore.SearchHit> candidates() {
        return List.of(
                new KnowledgeVectorStore.SearchHit(1, 1, 0, "first", 0.9),
                new KnowledgeVectorStore.SearchHit(2, 1, 0, "second", 0.8),
                new KnowledgeVectorStore.SearchHit(3, 1, 0, "third", 0.7)
        );
    }
}
