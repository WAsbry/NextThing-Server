package com.nextthing.auth.knowledge;

import com.nextthing.auth.entity.KnowledgeChunkRecord;
import com.nextthing.auth.entity.KnowledgeIndexOutboxRecord;
import com.nextthing.auth.entity.KnowledgeSourceRecord;
import com.nextthing.auth.repository.KnowledgeChunkRecordRepository;
import com.nextthing.auth.repository.KnowledgeIndexOutboxRecordRepository;
import com.nextthing.auth.repository.KnowledgeSourceRecordRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class KnowledgeIndexOutboxService {
    static final String PENDING = "PENDING";
    static final String PROCESSING = "PROCESSING";
    static final String COMPLETED = "COMPLETED";
    static final String SUPERSEDED = "SUPERSEDED";
    static final String FAILED = "FAILED";
    private static final int MAX_ATTEMPTS = 5;
    private static final long LEASE_MS = 60_000L;
    private static final long BASE_RETRY_MS = 5_000L;
    private static final long MAX_RETRY_MS = 60 * 60_000L;

    private final KnowledgeIndexOutboxRecordRepository outboxRepository;
    private final KnowledgeSourceRecordRepository sourceRepository;
    private final KnowledgeChunkRecordRepository chunkRepository;
    private final KnowledgeChunker chunker;
    private final KnowledgeVectorStore vectorStore;

    public KnowledgeIndexOutboxService(
            KnowledgeIndexOutboxRecordRepository outboxRepository,
            KnowledgeSourceRecordRepository sourceRepository,
            KnowledgeChunkRecordRepository chunkRepository,
            KnowledgeChunker chunker,
            KnowledgeVectorStore vectorStore
    ) {
        this.outboxRepository = outboxRepository;
        this.sourceRepository = sourceRepository;
        this.chunkRepository = chunkRepository;
        this.chunker = chunker;
        this.vectorStore = vectorStore;
    }

    @Transactional
    public List<Long> claimBatch(int requestedBatchSize, long now) {
        int batchSize = Math.max(1, Math.min(requestedBatchSize, 100));
        List<KnowledgeIndexOutboxRecord> records = outboxRepository.findReadyForUpdate(
                now, PageRequest.of(0, batchSize));
        List<Long> claimed = new java.util.ArrayList<>();
        for (KnowledgeIndexOutboxRecord record : records) {
            if (record.getAttempts() >= MAX_ATTEMPTS) {
                record.setStatus(FAILED);
                record.setProcessedAt(now);
                record.setAvailableAt(now);
                record.setLastError("Processing lease expired after maximum attempts");
                continue;
            }
            record.setStatus(PROCESSING);
            record.setAttempts(record.getAttempts() + 1);
            record.setAvailableAt(now + LEASE_MS);
            record.setProcessedAt(null);
            claimed.add(record.getOutboxId());
        }
        outboxRepository.saveAll(records);
        return List.copyOf(claimed);
    }

    @Transactional
    public void processOne(long outboxId, long now) {
        KnowledgeIndexOutboxRecord outbox = outboxRepository.findByIdForUpdate(outboxId)
                .orElseThrow(() -> new IllegalStateException("Outbox message not found: " + outboxId));
        if (!PROCESSING.equals(outbox.getStatus())) return;

        KnowledgeSourceRecord source = sourceRepository.findByIdForUpdate(outbox.getSourceId())
                .orElseThrow(() -> new IllegalStateException("Knowledge source not found: " + outbox.getSourceId()));
        if (!source.getUserId().equals(outbox.getUserId())) {
            throw new IllegalStateException("Outbox source owner mismatch");
        }
        if (source.getSourceVersion() > outbox.getSourceVersion()) {
            finish(outbox, SUPERSEDED, now);
            return;
        }
        if (source.getSourceVersion() < outbox.getSourceVersion()) {
            throw new IllegalStateException("Outbox version is newer than source version");
        }

        if ("DELETE".equals(outbox.getOperation()) || Boolean.TRUE.equals(source.getDeleted())) {
            vectorStore.deleteSource(source.getUserId(), source.getSourceId());
            chunkRepository.deleteBySourceId(source.getSourceId());
            finish(outbox, COMPLETED, now);
            return;
        }
        if (!"UPSERT".equals(outbox.getOperation())) {
            throw new IllegalStateException("Unsupported outbox operation: " + outbox.getOperation());
        }

        List<KnowledgeChunker.ChunkDraft> drafts = chunker.split(source.getContent());
        chunkRepository.deleteBySourceId(source.getSourceId());
        List<KnowledgeChunkRecord> chunks = drafts.stream()
                .map(draft -> toRecord(source, draft, now))
                .toList();
        chunkRepository.saveAll(chunks);
        vectorStore.replaceSource(
                source.getUserId(), source.getSourceId(), source.getSourceVersion(), chunks);
        finish(outbox, COMPLETED, now);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markFailure(long outboxId, String error, long now) {
        KnowledgeIndexOutboxRecord outbox = outboxRepository.findByIdForUpdate(outboxId).orElse(null);
        if (outbox == null || COMPLETED.equals(outbox.getStatus())) return;

        outbox.setLastError(limitError(error));
        if (outbox.getAttempts() >= MAX_ATTEMPTS) {
            outbox.setStatus(FAILED);
            outbox.setProcessedAt(now);
            outbox.setAvailableAt(now);
        } else {
            outbox.setStatus(PENDING);
            outbox.setProcessedAt(null);
            outbox.setAvailableAt(now + retryDelay(outbox.getAttempts()));
        }
        outboxRepository.save(outbox);
    }

    private KnowledgeChunkRecord toRecord(
            KnowledgeSourceRecord source,
            KnowledgeChunker.ChunkDraft draft,
            long now
    ) {
        KnowledgeChunkRecord chunk = new KnowledgeChunkRecord();
        chunk.setUserId(source.getUserId());
        chunk.setSourceId(source.getSourceId());
        chunk.setSourceVersion(source.getSourceVersion());
        chunk.setChunkIndex(draft.index());
        chunk.setContent(draft.content());
        chunk.setContentHash(draft.contentHash());
        chunk.setCreatedAt(now);
        return chunk;
    }

    private void finish(KnowledgeIndexOutboxRecord outbox, String status, long now) {
        outbox.setStatus(status);
        outbox.setProcessedAt(now);
        outbox.setAvailableAt(now);
        outbox.setLastError(null);
        outboxRepository.save(outbox);
    }

    private long retryDelay(int attempts) {
        int exponent = Math.max(0, Math.min(attempts - 1, 10));
        return Math.min(MAX_RETRY_MS, BASE_RETRY_MS * (1L << exponent));
    }

    private String limitError(String value) {
        String error = value == null || value.isBlank() ? "Unknown indexing failure" : value.trim();
        return error.length() <= 500 ? error : error.substring(0, 500);
    }
}
