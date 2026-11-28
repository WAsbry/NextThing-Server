package com.nextthing.auth.knowledge;

import com.nextthing.auth.entity.KnowledgeIndexOutboxRecord;
import com.nextthing.auth.entity.SyncedTask;
import com.nextthing.auth.repository.KnowledgeChunkRecordRepository;
import com.nextthing.auth.repository.KnowledgeIndexOutboxRecordRepository;
import com.nextthing.auth.repository.KnowledgeSourceRecordRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:knowledge-index-test;MODE=MySQL;NON_KEYWORDS=USER;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({
        KnowledgeChunker.class,
        KnowledgeSourceService.class,
        KnowledgeIndexOutboxService.class,
        NoOpKnowledgeVectorStore.class
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class KnowledgeIndexOutboxJpaIntegrationTest {
    @Autowired private KnowledgeSourceService sourceService;
    @Autowired private KnowledgeIndexOutboxService outboxService;
    @Autowired private KnowledgeChunkRecordRepository chunkRepository;
    @Autowired private KnowledgeIndexOutboxRecordRepository outboxRepository;
    @Autowired private KnowledgeSourceRecordRepository sourceRepository;

    @BeforeEach
    void resetDatabase() {
        chunkRepository.deleteAll();
        outboxRepository.deleteAll();
        sourceRepository.deleteAll();
    }

    @Test
    void upsertBuildsCurrentChunksAndOlderMessageCannotOverwriteNewVersion() {
        SyncedTask task = task("versioned-task", "第一版内容。".repeat(100));
        sourceService.synchronizeTaskDescription(31L, task, 1_000L);
        task.setDescription("第二版内容。".repeat(100));
        sourceService.synchronizeTaskDescription(31L, task, 2_000L);

        var claimed = outboxService.claimBatch(10, 3_000L);
        assertEquals(2, claimed.size());

        outboxService.processOne(claimed.get(0), 3_100L);
        assertTrue(chunkRepository.findAll().isEmpty());
        assertEquals("SUPERSEDED", outboxRepository.findById(claimed.get(0)).orElseThrow().getStatus());
        assertNull(outboxRepository.findById(claimed.get(0)).orElseThrow().getLastError());

        outboxService.processOne(claimed.get(1), 3_200L);
        var source = sourceRepository.findAll().get(0);
        var chunks = chunkRepository.findBySourceIdOrderByChunkIndexAsc(source.getSourceId());
        assertFalse(chunks.isEmpty());
        assertTrue(chunks.stream().allMatch(chunk -> chunk.getSourceVersion() == 2L));
        assertTrue(chunks.stream().allMatch(chunk -> chunk.getContent().contains("第二版内容")));
        assertEquals("COMPLETED", outboxRepository.findById(claimed.get(1)).orElseThrow().getStatus());
    }

    @Test
    void deleteOperationRemovesExistingChunks() {
        SyncedTask task = task("deleted-task", "需要先建立索引的任务描述");
        sourceService.synchronizeTaskDescription(41L, task, 1_000L);
        long upsertId = outboxService.claimBatch(1, 1_100L).get(0);
        outboxService.processOne(upsertId, 1_200L);
        assertEquals(1, chunkRepository.count());

        task.setDescription(" ");
        sourceService.synchronizeTaskDescription(41L, task, 2_000L);
        long deleteId = outboxService.claimBatch(1, 2_100L).get(0);
        outboxService.processOne(deleteId, 2_200L);

        assertEquals(0, chunkRepository.count());
        assertEquals("COMPLETED", outboxRepository.findById(deleteId).orElseThrow().getStatus());
    }

    @Test
    void failedMessageRetriesWithBackoffAndEventuallyStops() {
        KnowledgeIndexOutboxRecord outbox = new KnowledgeIndexOutboxRecord();
        outbox.setUserId(51L);
        outbox.setSourceId(999_999L);
        outbox.setSourceVersion(1L);
        outbox.setOperation("UPSERT");
        outbox.setStatus("PENDING");
        outbox.setAttempts(0);
        outbox.setCreatedAt(1_000L);
        outbox.setAvailableAt(1_000L);
        long outboxId = outboxRepository.save(outbox).getOutboxId();

        long now = 10_000L;
        for (int attempt = 1; attempt <= 5; attempt++) {
            assertEquals(outboxId, outboxService.claimBatch(1, now).get(0));
            long attemptNow = now;
            assertThrows(IllegalStateException.class,
                    () -> outboxService.processOne(outboxId, attemptNow + 1));
            outboxService.markFailure(outboxId, "missing source", now + 2);
            KnowledgeIndexOutboxRecord failed = outboxRepository.findById(outboxId).orElseThrow();
            assertEquals(attempt, failed.getAttempts());
            if (attempt < 5) {
                assertEquals("PENDING", failed.getStatus());
                assertTrue(failed.getAvailableAt() > now);
                now = failed.getAvailableAt();
            } else {
                assertEquals("FAILED", failed.getStatus());
                assertEquals(now + 2, failed.getProcessedAt());
            }
        }
        assertTrue(outboxService.claimBatch(1, Long.MAX_VALUE).isEmpty());
    }

    @Test
    void expiredProcessingLeaseIsReclaimedButStopsAfterMaximumCrashes() {
        SyncedTask task = task("lease-task", "验证消费租约恢复");
        sourceService.synchronizeTaskDescription(61L, task, 1_000L);

        long now = 10_000L;
        long outboxId = outboxService.claimBatch(1, now).get(0);
        assertTrue(outboxService.claimBatch(1, now + 59_999L).isEmpty());

        for (int attempt = 2; attempt <= 5; attempt++) {
            now += 60_000L;
            assertEquals(outboxId, outboxService.claimBatch(1, now).get(0));
        }

        now += 60_000L;
        assertTrue(outboxService.claimBatch(1, now).isEmpty());
        KnowledgeIndexOutboxRecord failed = outboxRepository.findById(outboxId).orElseThrow();
        assertEquals("FAILED", failed.getStatus());
        assertEquals(5, failed.getAttempts());
        assertTrue(failed.getLastError().contains("lease expired"));
    }

    private SyncedTask task(String id, String description) {
        SyncedTask task = new SyncedTask();
        task.setId(id);
        task.setUserId(31L);
        task.setTitle("知识索引任务");
        task.setDescription(description);
        task.setDeleted(false);
        return task;
    }
}
