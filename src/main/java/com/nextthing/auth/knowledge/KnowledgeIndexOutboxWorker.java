package com.nextthing.auth.knowledge;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@ConditionalOnProperty(name = "knowledge.indexer.enabled", havingValue = "true", matchIfMissing = true)
public class KnowledgeIndexOutboxWorker {
    private static final Logger log = LoggerFactory.getLogger(KnowledgeIndexOutboxWorker.class);

    private final KnowledgeIndexOutboxService outboxService;
    private final int batchSize;

    public KnowledgeIndexOutboxWorker(
            KnowledgeIndexOutboxService outboxService,
            @Value("${knowledge.indexer.batch-size:20}") int batchSize
    ) {
        this.outboxService = outboxService;
        this.batchSize = batchSize;
    }

    @Scheduled(
            fixedDelayString = "${knowledge.indexer.poll-interval-ms:5000}",
            initialDelayString = "${knowledge.indexer.initial-delay-ms:5000}"
    )
    public void consume() {
        long claimedAt = System.currentTimeMillis();
        List<Long> claimed = outboxService.claimBatch(batchSize, claimedAt);
        for (Long outboxId : claimed) {
            try {
                outboxService.processOne(outboxId, System.currentTimeMillis());
            } catch (RuntimeException error) {
                log.warn("Knowledge index outbox processing failed: outboxId={}", outboxId, error);
                outboxService.markFailure(outboxId, error.getMessage(), System.currentTimeMillis());
            }
        }
    }
}
