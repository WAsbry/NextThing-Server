package com.nextthing.auth.knowledge;

import com.nextthing.auth.entity.KnowledgeChunkRecord;
import io.qdrant.client.QdrantClient;
import io.qdrant.client.grpc.Collections;
import io.qdrant.client.grpc.Common;
import io.qdrant.client.grpc.JsonWithInt;
import io.qdrant.client.grpc.Points;
import io.grpc.Status;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;

import static io.qdrant.client.ConditionFactory.match;
import static io.qdrant.client.PointIdFactory.id;
import static io.qdrant.client.QueryFactory.nearest;
import static io.qdrant.client.ValueFactory.value;
import static io.qdrant.client.VectorsFactory.vectors;

@Component
@ConditionalOnProperty(prefix = "knowledge.vector-store", name = "enabled", havingValue = "true")
public class QdrantKnowledgeVectorStore implements KnowledgeVectorStore {
    private static final Logger log = LoggerFactory.getLogger(QdrantKnowledgeVectorStore.class);

    private final QdrantClient client;
    private final QdrantProperties properties;
    private volatile boolean collectionReady;

    public QdrantKnowledgeVectorStore(QdrantClient client, QdrantProperties properties) {
        this.client = client;
        this.properties = properties;
    }

    @Override
    public void replaceSource(long userId, long sourceId, long sourceVersion, List<KnowledgeChunkRecord> chunks) {
        deleteSource(userId, sourceId);
        if (chunks.isEmpty()) return;

        List<Points.PointStruct> points = chunks.stream()
                .map(chunk -> Points.PointStruct.newBuilder()
                        .setId(id(pointId(sourceId, chunk.getChunkIndex())))
                        .setVectors(vectors(document(chunk.getContent())))
                        .putAllPayload(payload(userId, sourceId, sourceVersion, chunk))
                        .build())
                .toList();
        executeWithRetry(
                () -> client.upsertAsync(properties.getCollection(), points, requestTimeout()),
                "upsert knowledge vectors"
        );
    }

    @Override
    public void deleteSource(long userId, long sourceId) {
        ensureCollection();
        Common.Filter filter = sourceFilter(userId, sourceId);
        executeWithRetry(
                () -> client.deleteAsync(properties.getCollection(), filter, requestTimeout()),
                "delete source vectors"
        );
    }

    @Override
    public List<SearchHit> search(long userId, String query, int requestedLimit) {
        String text = query == null ? "" : query.trim();
        if (text.isEmpty()) throw new IllegalArgumentException("Search query must not be blank");
        ensureCollection();
        int limit = Math.max(1, Math.min(requestedLimit, 20));

        Points.QueryPoints request = Points.QueryPoints.newBuilder()
                .setCollectionName(properties.getCollection())
                .setQuery(nearest(document(text)))
                .setFilter(Common.Filter.newBuilder().addMust(match("user_id", userId)).build())
                .setWithPayload(Points.WithPayloadSelector.newBuilder().setEnable(true).build())
                .setLimit(limit)
                .build();
        List<Points.ScoredPoint> points = executeWithRetry(
                () -> client.queryAsync(request, requestTimeout()),
                "search knowledge vectors"
        );
        try {
            return points.stream().map(this::toHit).toList();
        } catch (RuntimeException e) {
            throw new KnowledgeVectorStoreException(
                    KnowledgeVectorStoreException.Kind.INVALID_RESPONSE,
                    "decode knowledge vectors",
                    1,
                    e
            );
        }
    }

    private synchronized void ensureCollection() {
        if (collectionReady) return;
        boolean exists = executeWithRetry(
                () -> client.collectionExistsAsync(properties.getCollection(), requestTimeout()),
                "check Qdrant collection"
        );
        if (exists) {
            ensurePayloadIndexes();
            collectionReady = true;
            return;
        }

        Collections.VectorParams vectors = Collections.VectorParams.newBuilder()
                .setSize(properties.getVectorSize())
                .setDistance(Collections.Distance.Cosine)
                .build();
        executeWithRetry(
                () -> client.createCollectionAsync(properties.getCollection(), vectors, requestTimeout()),
                "create Qdrant collection"
        );
        ensurePayloadIndexes();
        collectionReady = true;
    }

    private void ensurePayloadIndexes() {
        Collections.CollectionInfo info = executeWithRetry(
                () -> client.getCollectionInfoAsync(properties.getCollection(), requestTimeout()),
                "read Qdrant collection schema"
        );
        ensureIntegerPayloadIndex(info, "user_id");
        ensureIntegerPayloadIndex(info, "source_id");
    }

    private void ensureIntegerPayloadIndex(Collections.CollectionInfo info, String field) {
        if (info.containsPayloadSchema(field)) return;
        executeWithRetry(
                () -> client.createPayloadIndexAsync(
                        properties.getCollection(),
                        field,
                        Collections.PayloadSchemaType.Integer,
                        null,
                        true,
                        null,
                        requestTimeout()
                ),
                "create Qdrant payload index " + field
        );
    }

    private Points.Document document(String text) {
        return Points.Document.newBuilder()
                .setText(text)
                .setModel(properties.getModel())
                .build();
    }

    private Map<String, JsonWithInt.Value> payload(
            long userId,
            long sourceId,
            long sourceVersion,
            KnowledgeChunkRecord chunk
    ) {
        return Map.of(
                "user_id", value(userId),
                "source_id", value(sourceId),
                "source_version", value(sourceVersion),
                "chunk_index", value(chunk.getChunkIndex().longValue()),
                "content", value(chunk.getContent()),
                "content_hash", value(chunk.getContentHash())
        );
    }

    private Common.Filter sourceFilter(long userId, long sourceId) {
        return Common.Filter.newBuilder()
                .addMust(match("user_id", userId))
                .addMust(match("source_id", sourceId))
                .build();
    }

    private SearchHit toHit(Points.ScoredPoint point) {
        Map<String, JsonWithInt.Value> payload = point.getPayloadMap();
        return new SearchHit(
                integer(payload, "source_id"),
                integer(payload, "source_version"),
                Math.toIntExact(integer(payload, "chunk_index")),
                string(payload, "content"),
                point.getScore()
        );
    }

    private long integer(Map<String, JsonWithInt.Value> payload, String key) {
        JsonWithInt.Value value = payload.get(key);
        if (value == null || !value.hasIntegerValue()) {
            throw new IllegalStateException("Qdrant payload is missing integer field: " + key);
        }
        return value.getIntegerValue();
    }

    private String string(Map<String, JsonWithInt.Value> payload, String key) {
        JsonWithInt.Value value = payload.get(key);
        if (value == null || !value.hasStringValue()) {
            throw new IllegalStateException("Qdrant payload is missing string field: " + key);
        }
        return value.getStringValue();
    }

    private UUID pointId(long sourceId, int chunkIndex) {
        String stableKey = "nextthing:knowledge:" + sourceId + ":" + chunkIndex;
        return UUID.nameUUIDFromBytes(stableKey.getBytes(StandardCharsets.UTF_8));
    }

    <T> T executeWithRetry(
            Supplier<com.google.common.util.concurrent.ListenableFuture<T>> request,
            String operation
    ) {
        int maxAttempts = Math.max(1, Math.min(properties.getMaxAttempts(), 3));
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                return request.get().get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new KnowledgeVectorStoreException(
                        KnowledgeVectorStoreException.Kind.INTERRUPTED,
                        operation,
                        attempt,
                        e
                );
            } catch (ExecutionException | RuntimeException e) {
                Throwable cause = e instanceof ExecutionException && e.getCause() != null
                        ? e.getCause()
                        : e;
                KnowledgeVectorStoreException.Kind kind = classify(cause);
                if (kind != KnowledgeVectorStoreException.Kind.TRANSIENT_UPSTREAM
                        || attempt == maxAttempts) {
                    throw new KnowledgeVectorStoreException(kind, operation, attempt, cause);
                }
                log.warn("Retrying Qdrant operation: operation={}, attempt={}, maxAttempts={}, kind={}",
                        operation, attempt, maxAttempts, kind);
                pauseBeforeRetry(attempt, operation);
            }
        }
        throw new IllegalStateException("unreachable");
    }

    private KnowledgeVectorStoreException.Kind classify(Throwable error) {
        Status.Code code = Status.fromThrowable(error).getCode();
        return switch (code) {
            case DEADLINE_EXCEEDED, UNAVAILABLE, RESOURCE_EXHAUSTED, ABORTED, INTERNAL ->
                    KnowledgeVectorStoreException.Kind.TRANSIENT_UPSTREAM;
            case INVALID_ARGUMENT, NOT_FOUND, ALREADY_EXISTS, FAILED_PRECONDITION,
                    OUT_OF_RANGE, UNAUTHENTICATED, PERMISSION_DENIED, UNIMPLEMENTED ->
                    KnowledgeVectorStoreException.Kind.PERMANENT_UPSTREAM;
            default -> KnowledgeVectorStoreException.Kind.PERMANENT_UPSTREAM;
        };
    }

    private void pauseBeforeRetry(int attempt, String operation) {
        Duration configured = properties.getRetryBackoff();
        long baseMillis = configured == null ? 0 : Math.max(0, configured.toMillis());
        long delayMillis = Math.min(5_000, baseMillis * attempt);
        if (delayMillis == 0) return;
        try {
            Thread.sleep(delayMillis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new KnowledgeVectorStoreException(
                    KnowledgeVectorStoreException.Kind.INTERRUPTED,
                    operation,
                    attempt,
                    e
            );
        }
    }

    private Duration requestTimeout() {
        Duration configured = properties.getRequestTimeout();
        if (configured == null || configured.isNegative() || configured.isZero()) {
            return Duration.ofSeconds(30);
        }
        if (configured.compareTo(Duration.ofSeconds(60)) > 0) {
            return Duration.ofSeconds(60);
        }
        return configured;
    }
}
