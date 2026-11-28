package com.nextthing.auth.knowledge;

import com.google.common.util.concurrent.Futures;
import io.grpc.Status;
import io.qdrant.client.QdrantClient;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

class QdrantKnowledgeVectorStoreTest {

    @Test
    void retriesTransientFailureAndReturnsSecondAttempt() {
        QdrantKnowledgeVectorStore store = store(2);
        AtomicInteger attempts = new AtomicInteger();

        String result = store.executeWithRetry(() -> {
            if (attempts.incrementAndGet() == 1) {
                return Futures.immediateFailedFuture(
                        Status.DEADLINE_EXCEEDED.asRuntimeException());
            }
            return Futures.immediateFuture("ok");
        }, "search");

        assertEquals("ok", result);
        assertEquals(2, attempts.get());
    }

    @Test
    void doesNotRetryPermanentFailure() {
        QdrantKnowledgeVectorStore store = store(3);
        AtomicInteger attempts = new AtomicInteger();

        KnowledgeVectorStoreException error = assertThrows(
                KnowledgeVectorStoreException.class,
                () -> store.executeWithRetry(() -> {
                    attempts.incrementAndGet();
                    return Futures.immediateFailedFuture(
                            Status.INVALID_ARGUMENT.asRuntimeException());
                }, "search")
        );

        assertEquals(KnowledgeVectorStoreException.Kind.PERMANENT_UPSTREAM, error.kind());
        assertEquals(1, error.attempts());
        assertEquals(1, attempts.get());
    }

    @Test
    void stopsAfterConfiguredTransientAttempts() {
        QdrantKnowledgeVectorStore store = store(2);
        AtomicInteger attempts = new AtomicInteger();

        KnowledgeVectorStoreException error = assertThrows(
                KnowledgeVectorStoreException.class,
                () -> store.executeWithRetry(() -> {
                    attempts.incrementAndGet();
                    return Futures.immediateFailedFuture(
                            Status.UNAVAILABLE.asRuntimeException());
                }, "search")
        );

        assertEquals(KnowledgeVectorStoreException.Kind.TRANSIENT_UPSTREAM, error.kind());
        assertEquals(2, error.attempts());
        assertEquals(2, attempts.get());
    }

    private QdrantKnowledgeVectorStore store(int maxAttempts) {
        QdrantProperties properties = new QdrantProperties();
        properties.setMaxAttempts(maxAttempts);
        properties.setRetryBackoff(Duration.ZERO);
        return new QdrantKnowledgeVectorStore(mock(QdrantClient.class), properties);
    }
}
