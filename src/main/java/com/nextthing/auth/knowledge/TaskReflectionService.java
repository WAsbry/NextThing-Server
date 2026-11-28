package com.nextthing.auth.knowledge;

import com.nextthing.auth.entity.SyncedTask;
import com.nextthing.auth.entity.TaskReflectionRecord;
import com.nextthing.auth.repository.SyncedTaskRepository;
import com.nextthing.auth.repository.TaskReflectionRecordRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
public class TaskReflectionService {
    private static final Set<String> ALLOWED_TYPES = Set.of(
            "DELAY_REASON", "ABANDON_REASON", "COMPLETION_REVIEW", "GENERAL_REVIEW"
    );
    private static final int MAX_CONTENT_CHARS = 10_000;
    private static final int MAX_PAGE_SIZE = 200;

    private final TaskReflectionRecordRepository reflectionRepository;
    private final SyncedTaskRepository taskRepository;
    private final KnowledgeSourceService knowledgeSourceService;

    public TaskReflectionService(TaskReflectionRecordRepository reflectionRepository,
            SyncedTaskRepository taskRepository, KnowledgeSourceService knowledgeSourceService) {
        this.reflectionRepository = reflectionRepository;
        this.taskRepository = taskRepository;
        this.knowledgeSourceService = knowledgeSourceService;
    }

    @Transactional
    public ReflectionView create(long userId, CreateReflectionCommand command) {
        String idempotencyKey = normalizeIdempotencyKey(command.idempotencyKey());
        TaskReflectionRecord replay = reflectionRepository
                .findByUserIdAndIdempotencyKey(userId, idempotencyKey).orElse(null);
        if (replay != null) return toView(replay, true);

        SyncedTask task = taskRepository.findByIdAndUserId(command.taskId(), userId)
                .filter(item -> !Boolean.TRUE.equals(item.getDeleted()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "任务不存在"));
        String type = normalizeType(command.type());
        String content = normalizeContent(command.content());
        long now = System.currentTimeMillis();

        TaskReflectionRecord reflection = new TaskReflectionRecord();
        reflection.setUserId(userId);
        reflection.setTaskId(task.getId());
        reflection.setReflectionType(type);
        reflection.setContent(content);
        reflection.setCreatedAt(now);
        reflection.setIdempotencyKey(idempotencyKey);
        TaskReflectionRecord saved = reflectionRepository.saveAndFlush(reflection);
        knowledgeSourceService.addReflection(userId, saved, task.getTitle(), now);
        return toView(saved, false);
    }

    @Transactional(readOnly = true)
    public List<ReflectionView> list(long userId, String taskId, long after, int requestedLimit) {
        int limit = Math.max(1, Math.min(requestedLimit, MAX_PAGE_SIZE));
        List<TaskReflectionRecord> records = taskId == null || taskId.isBlank()
                ? reflectionRepository.findByUserIdAndReflectionIdGreaterThanOrderByReflectionIdAsc(
                        userId, Math.max(0, after), PageRequest.of(0, limit))
                : reflectionRepository.findByUserIdAndTaskIdAndReflectionIdGreaterThanOrderByReflectionIdAsc(
                        userId, taskId, Math.max(0, after), PageRequest.of(0, limit));
        return records.stream().map(item -> toView(item, false)).toList();
    }

    private String normalizeType(String value) {
        String type = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_TYPES.contains(type)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "不支持的复盘类型");
        }
        return type;
    }

    private String normalizeContent(String value) {
        String content = value == null ? "" : value.trim();
        if (content.isBlank() || content.length() > MAX_CONTENT_CHARS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "复盘内容为空或超过 10000 字符");
        }
        return content;
    }

    private String normalizeIdempotencyKey(String value) {
        String key = value == null ? "" : value.trim();
        if (key.isBlank() || key.length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "幂等键为空或过长");
        }
        return key;
    }

    private ReflectionView toView(TaskReflectionRecord value, boolean replay) {
        return new ReflectionView(value.getReflectionId(), value.getTaskId(), value.getReflectionType(),
                value.getContent(), value.getCreatedAt(), replay);
    }

    public record CreateReflectionCommand(String taskId, String type, String content, String idempotencyKey) { }
    public record ReflectionView(long reflectionId, String taskId, String type,
            String content, long createdAt, boolean idempotentReplay) { }
}
