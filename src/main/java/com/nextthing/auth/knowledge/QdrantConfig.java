package com.nextthing.auth.knowledge;

import io.qdrant.client.QdrantClient;
import io.qdrant.client.QdrantGrpcClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
public class QdrantConfig {
    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(prefix = "knowledge.vector-store", name = "enabled", havingValue = "true")
    QdrantClient qdrantClient(QdrantProperties properties) {
        requireText(properties.getHost(), "QDRANT_HOST");
        requireText(properties.getApiKey(), "QDRANT_API_KEY");
        requireText(properties.getCollection(), "QDRANT_COLLECTION");
        requireText(properties.getModel(), "QDRANT_EMBEDDING_MODEL");
        if (properties.getPort() <= 0 || properties.getPort() > 65535) {
            throw new IllegalStateException("QDRANT_PORT is invalid");
        }
        if (properties.getVectorSize() <= 0) {
            throw new IllegalStateException("QDRANT_VECTOR_SIZE must be positive");
        }
        return new QdrantClient(
                QdrantGrpcClient.newBuilder(properties.getHost(), properties.getPort(), properties.isTls())
                        .withApiKey(properties.getApiKey())
                        .withTimeout(Duration.ofSeconds(15))
                        .build()
        );
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " is required when Qdrant is enabled");
        }
    }
}
