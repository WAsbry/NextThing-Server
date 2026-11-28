package com.nextthing.auth.knowledge;

import com.nextthing.auth.entity.KnowledgeIndexOutboxRecord;
import com.nextthing.auth.entity.KnowledgeSourceRecord;
import com.nextthing.auth.entity.SyncedTask;
import com.nextthing.auth.entity.TaskReflectionRecord;
import com.nextthing.auth.repository.KnowledgeIndexOutboxRecordRepository;
import com.nextthing.auth.repository.KnowledgeSourceRecordRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

@Service
public class KnowledgeSourceService {
    public static final String TASK_DESCRIPTION = "TASK_DESCRIPTION";
    public static final String TASK_REFLECTION = "TASK_REFLECTION";
    private static final int MAX_PAGE_SIZE = 200;

    private final KnowledgeSourceRecordRepository sourceRepository;
    private final KnowledgeIndexOutboxRecordRepository outboxRepository;

    public KnowledgeSourceService(
            KnowledgeSourceRecordRepository sourceRepository,
            KnowledgeIndexOutboxRecordRepository outboxRepository
    ) {
        this.sourceRepository = sourceRepository;
        this.outboxRepository = outboxRepository;
    }

    @Transactional
    public KnowledgeSourceRecord synchronizeTaskDescription(long userId, SyncedTask task, long now) {
        String title = normalizeTitle(task.getTitle());
        String content = normalizeContent(task.getDescription());
        boolean deleted = Boolean.TRUE.equals(task.getDeleted()) || content.isBlank();
        return upsert(userId, TASK_DESCRIPTION, task.getId(), title, content, deleted, now);
    }

    @Transactional
    public KnowledgeSourceRecord addReflection(long userId, TaskReflectionRecord reflection, String taskTitle, long now) {
        String title = normalizeTitle(taskTitle) + " · " + reflectionTitle(reflection.getReflectionType());
        return upsert(userId, TASK_REFLECTION, String.valueOf(reflection.getReflectionId()),
                title, normalizeContent(reflection.getContent()), false, now);
    }

    @Transactional(readOnly = true)
    public List<KnowledgeSourceView> list(long userId, String type, long after, int requestedLimit) {
        int limit = Math.max(1, Math.min(requestedLimit, MAX_PAGE_SIZE));
        List<KnowledgeSourceRecord> records = type == null || type.isBlank()
                ? sourceRepository.findByUserIdAndSourceIdGreaterThanAndDeletedFalseOrderBySourceIdAsc(
                        userId, Math.max(0, after), PageRequest.of(0, limit))
                : sourceRepository.findByUserIdAndSourceTypeAndSourceIdGreaterThanAndDeletedFalseOrderBySourceIdAsc(
                        userId, type.trim().toUpperCase(), Math.max(0, after), PageRequest.of(0, limit));
        return records.stream().map(this::toView).toList();
    }

    private KnowledgeSourceRecord upsert(long userId, String type, String referenceId,
            String title, String content, boolean deleted, long now) {
        KnowledgeSourceRecord source = sourceRepository.findForUpdate(userId, type, referenceId).orElse(null);
        if (source == null && deleted) return null;
        if (source != null
                && Objects.equals(source.getTitle(), title)
                && Objects.equals(source.getContent(), content)
                && Objects.equals(source.getDeleted(), deleted)) {
            return source;
        }

        if (source == null) {
            source = new KnowledgeSourceRecord();
            source.setUserId(userId);
            source.setSourceType(type);
            source.setReferenceId(referenceId);
            source.setSourceVersion(1L);
        } else {
            source.setSourceVersion(source.getSourceVersion() + 1L);
        }
        source.setTitle(title);
        source.setContent(content);
        source.setDeleted(deleted);
        source.setUpdatedAt(Math.max(now, source.getUpdatedAt() != null ? source.getUpdatedAt() + 1L : now));
        KnowledgeSourceRecord saved = sourceRepository.saveAndFlush(source);
        enqueue(saved, deleted ? "DELETE" : "UPSERT", now);
        return saved;
    }

    private void enqueue(KnowledgeSourceRecord source, String operation, long now) {
        KnowledgeIndexOutboxRecord outbox = new KnowledgeIndexOutboxRecord();
        outbox.setUserId(source.getUserId());
        outbox.setSourceId(source.getSourceId());
        outbox.setSourceVersion(source.getSourceVersion());
        outbox.setOperation(operation);
        outbox.setStatus("PENDING");
        outbox.setAttempts(0);
        outbox.setCreatedAt(now);
        outbox.setAvailableAt(now);
        outboxRepository.save(outbox);
    }

    private String normalizeTitle(String value) {
        String title = value == null ? "任务" : value.trim();
        if (title.isBlank()) title = "任务";
        return title.length() <= 180 ? title : title.substring(0, 180);
    }

    private String normalizeContent(String value) {
        return value == null ? "" : value.trim();
    }

    private String reflectionTitle(String type) {
        return switch (type) {
            case "DELAY_REASON" -> "延期原因";
            case "ABANDON_REASON" -> "放弃原因";
            case "COMPLETION_REVIEW" -> "完成复盘";
            default -> "任务复盘";
        };
    }

    private KnowledgeSourceView toView(KnowledgeSourceRecord source) {
        return new KnowledgeSourceView(source.getSourceId(), source.getSourceType(), source.getReferenceId(),
                source.getTitle(), source.getContent(), source.getSourceVersion(), source.getUpdatedAt());
    }

    public record KnowledgeSourceView(long sourceId, String type, String referenceId,
            String title, String content, long version, long updatedAt) { }
}
