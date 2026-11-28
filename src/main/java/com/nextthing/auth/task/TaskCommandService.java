package com.nextthing.auth.task;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nextthing.auth.entity.SyncedCategory;
import com.nextthing.auth.entity.SyncedTask;
import com.nextthing.auth.entity.TaskCommandRecord;
import com.nextthing.auth.repository.SyncedCategoryRepository;
import com.nextthing.auth.repository.SyncedTaskRepository;
import com.nextthing.auth.repository.TaskCommandRecordRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class TaskCommandService {

    private static final long PREVIEW_TTL_MS = 10 * 60 * 1000L;
    private static final int MAX_DESCRIPTION_CHARS = 10_000;
    private static final int MAX_TAGS = 20;
    private static final int MAX_TAG_CHARS = 50;
    private static final int MAX_TAG_INPUT_CHARS = 2_000;
    private static final int MAX_JSON_BYTES = 64 * 1024;
    private static final String PENDING = "PENDING";
    private static final String COMMITTED = "COMMITTED";
    private static final String EXPIRED = "EXPIRED";
    private static final String CONFLICT = "CONFLICT";
    private static final String CREATE = "CREATE";
    private static final String UPDATE = "UPDATE";
    private static final char[] CONFIRMATION_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();

    private final SyncedTaskRepository taskRepository;
    private final SyncedCategoryRepository categoryRepository;
    private final TaskCommandRecordRepository commandRepository;
    private final ObjectMapper objectMapper;
    private final TaskEventService taskEventService;
    private final SecureRandom secureRandom = new SecureRandom();

    public TaskCommandService(
            SyncedTaskRepository taskRepository,
            SyncedCategoryRepository categoryRepository,
            TaskCommandRecordRepository commandRepository,
            ObjectMapper objectMapper,
            TaskEventService taskEventService
    ) {
        this.taskRepository = taskRepository;
        this.categoryRepository = categoryRepository;
        this.commandRepository = commandRepository;
        this.objectMapper = objectMapper;
        this.taskEventService = taskEventService;
    }

    @Transactional
    public CommandPreview previewCreate(long userId, String invocationId, CreateTaskCommand command) {
        String taskId = UUID.randomUUID().toString();
        String categoryId = resolveCategoryId(userId, command.categoryId());

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("taskId", taskId);
        payload.put("title", normalizeTitle(command.title()));
        payload.put("description", normalizeDescription(command.description()));
        payload.put("categoryId", categoryId);
        payload.put("dueDate", validateDueDate(command.dueDate()));
        payload.put("isUrgent", Boolean.TRUE.equals(command.isUrgent()));
        payload.put("tags", normalizeTags(command.tags()));

        TaskCommandRecord record = newRecord(
                userId, CREATE, taskId, null, invocationId, payload
        );
        commandRepository.save(record);
        return toPreview(record, payload);
    }

    @Transactional
    public CommandPreview previewUpdate(long userId, String invocationId, UpdateTaskCommand command) {
        SyncedTask task = taskRepository.findByIdAndUserId(command.taskId(), userId)
                .filter(item -> !Boolean.TRUE.equals(item.getDeleted()))
                .orElseThrow(() -> new IllegalArgumentException("任务不存在或无权操作"));

        Map<String, Object> changes = new LinkedHashMap<>();
        if (command.title() != null) changes.put("title", normalizeTitle(command.title()));
        if (command.description() != null) changes.put("description", normalizeDescription(command.description()));
        if (command.status() != null) {
            changes.put("status", TaskStatus.fromWireValue(command.status()).name());
        }
        if (command.categoryId() != null && !command.categoryId().isBlank()) {
            changes.put("categoryId", resolveCategoryId(userId, command.categoryId()));
        }
        if (command.dueDate() != null) changes.put("dueDate", validateDueDate(command.dueDate()));
        if (command.isUrgent() != null) changes.put("isUrgent", command.isUrgent());
        if (changes.isEmpty()) {
            throw new IllegalArgumentException("没有可更新的任务字段");
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("taskId", task.getId());
        payload.put("changes", changes);

        TaskCommandRecord record = newRecord(
                userId, UPDATE, task.getId(), task.getUpdatedAt(), invocationId, payload
        );
        commandRepository.save(record);

        Map<String, Object> preview = new LinkedHashMap<>();
        preview.put("taskId", task.getId());
        preview.put("currentTitle", task.getTitle());
        preview.put("expectedVersion", task.getUpdatedAt());
        preview.put("changes", changes);
        return toPreview(record, preview);
    }

    @Transactional
    public CommandCommitResult confirm(
            long userId,
            String confirmationToken,
            String idempotencyKey,
            String currentUserMessage,
            String currentInvocationId
    ) {
        if (confirmationToken == null || confirmationToken.isBlank()
                || idempotencyKey == null || idempotencyKey.isBlank()) {
            return CommandCommitResult.rejected("确认令牌和幂等键不能为空");
        }

        TaskCommandRecord record = commandRepository
                .findByIdAndUserIdForUpdate(confirmationToken, userId)
                .orElse(null);
        if (record == null || !Objects.equals(record.getIdempotencyKey(), idempotencyKey)) {
            return CommandCommitResult.rejected("确认记录不存在或无权操作");
        }
        if (COMMITTED.equals(record.getStatus())) {
            return CommandCommitResult.committed(record.getResultTaskId(), true);
        }
        if (!PENDING.equals(record.getStatus())) {
            return CommandCommitResult.rejected("该确认记录已失效，请重新生成预览");
        }

        long now = System.currentTimeMillis();
        if (now > record.getExpiresAt()) {
            record.setStatus(EXPIRED);
            commandRepository.save(record);
            return CommandCommitResult.rejected("确认已过期，请重新生成预览");
        }
        if (Objects.equals(record.getPreviewInvocationId(), currentInvocationId)) {
            return CommandCommitResult.rejected("写操作必须由下一轮用户确认后执行");
        }
        if (!containsConfirmationCode(currentUserMessage, record.getConfirmationCode())) {
            return CommandCommitResult.rejected(
                    "请在当前消息中明确回复：确认 " + record.getConfirmationCode()
            );
        }

        Map<String, Object> payload = readPayload(record.getPayloadJson());
        String taskId;
        Map<String, Object> before = null;
        SyncedTask committedTask;
        if (CREATE.equals(record.getOperation())) {
            committedTask = commitCreate(userId, payload, now);
            taskId = committedTask.getId();
        } else if (UPDATE.equals(record.getOperation())) {
            SyncedTask current = taskRepository
                    .findByIdAndUserIdForUpdate(record.getTargetTaskId(), userId)
                    .filter(item -> !Boolean.TRUE.equals(item.getDeleted()))
                    .orElse(null);
            if (current == null || !Objects.equals(current.getUpdatedAt(), record.getExpectedUpdatedAt())) {
                record.setStatus(CONFLICT);
                commandRepository.save(record);
                return CommandCommitResult.conflict("任务在预览后已被修改，请重新确认最新内容");
            }
            before = taskEventService.snapshot(current);
            committedTask = commitUpdate(userId, current, payload, now);
            taskId = committedTask.getId();
        } else {
            return CommandCommitResult.rejected("不支持的任务操作");
        }

        record.setStatus(COMMITTED);
        record.setResultTaskId(taskId);
        record.setCommittedAt(now);
        commandRepository.save(record);
        taskEventService.recordMutation(
                userId, before, committedTask, "AI", "AI_COMMAND:" + record.getId(), now
        );
        return CommandCommitResult.committed(taskId, false);
    }

    @Transactional
    public SyncWriteResult applySyncTask(
            long userId,
            Map<String, Object> clientTask,
            Long lastSyncTimestamp,
            long serverNow
    ) {
        String taskId = requireTaskId(clientTask.get("id"));
        Long clientUpdatedAt = toLong(clientTask.get("updatedAt"));
        long clientVersion = clientUpdatedAt != null ? clientUpdatedAt : 0L;
        boolean isDeleted = Boolean.TRUE.equals(clientTask.get("deleted"));
        String eventKey = syncEventKey("SYNC", taskId, clientVersion, isDeleted);

        SyncedTask existing = findOwnedTaskForSync(taskId, userId);
        if (existing == null && !isDeleted) {
            SyncedTask logicalInstance = findLogicalRecurringInstanceForSync(clientTask, userId);
            if (logicalInstance != null && !Objects.equals(logicalInstance.getId(), taskId)) {
                long serverVersion = Objects.requireNonNullElse(logicalInstance.getUpdatedAt(), 0L);
                SyncedTask canonical = logicalInstance;
                if (clientVersion > serverVersion) {
                    Map<String, Object> before = taskEventService.snapshot(logicalInstance);
                    canonical = applySyncPayload(userId, logicalInstance, clientTask, serverNow);
                    taskEventService.recordMutation(
                            userId, before, canonical, "SYNC", eventKey, serverNow
                    );
                }
                return SyncWriteResult.deduplicated(canonical);
            }
        }

        if (existing != null) {
            long serverVersion = existing.getUpdatedAt() != null ? existing.getUpdatedAt() : 0L;
            if (lastSyncTimestamp != null
                    && serverVersion > lastSyncTimestamp
                    && clientVersion > lastSyncTimestamp) {
                return SyncWriteResult.conflict(existing);
            }
            if (serverVersion >= clientVersion) {
                return SyncWriteResult.skipped(existing);
            }
        }

        if (isDeleted) {
            if (existing != null) {
                Map<String, Object> before = taskEventService.snapshot(existing);
                existing.setDeleted(true);
                existing.setUpdatedAt(nextVersion(existing.getUpdatedAt(), serverNow));
                SyncedTask saved = taskRepository.save(existing);
                taskEventService.recordMutation(userId, before, saved, "SYNC", eventKey, serverNow);
            }
            return SyncWriteResult.applied(existing);
        }

        Map<String, Object> before = taskEventService.snapshot(existing);
        SyncedTask saved = applySyncPayload(userId, existing, clientTask, serverNow);
        taskEventService.recordMutation(userId, before, saved, "SYNC", eventKey, serverNow);
        return SyncWriteResult.applied(saved);
    }

    @Transactional
    public SyncedTask forceApplySyncTask(long userId, Map<String, Object> clientTask, long serverNow) {
        String taskId = requireTaskId(clientTask.get("id"));
        SyncedTask existing = findOwnedTaskForSync(taskId, userId);
        if (existing == null && !Boolean.TRUE.equals(clientTask.get("deleted"))) {
            existing = findLogicalRecurringInstanceForSync(clientTask, userId);
        }
        long clientVersion = Objects.requireNonNullElse(toLong(clientTask.get("updatedAt")), 0L);
        boolean isDeleted = Boolean.TRUE.equals(clientTask.get("deleted"));
        String eventKey = syncEventKey("CONFLICT_RESOLUTION", taskId, clientVersion, isDeleted);
        if (taskEventService.alreadyRecorded(userId, eventKey) && existing != null) {
            return existing;
        }
        Map<String, Object> before = taskEventService.snapshot(existing);
        SyncedTask saved;
        if (isDeleted) {
            if (existing == null) {
                throw new IllegalStateException("待删除任务不存在");
            }
            existing.setDeleted(true);
            existing.setUpdatedAt(nextVersion(existing.getUpdatedAt(), serverNow));
            saved = taskRepository.save(existing);
        } else {
            saved = applySyncPayload(userId, existing, clientTask, serverNow);
        }
        taskEventService.recordMutation(
                userId, before, saved, "CONFLICT_RESOLUTION", eventKey, serverNow
        );
        return saved;
    }

    private String syncEventKey(String source, String taskId, long clientVersion, boolean deleted) {
        return source + ":" + taskId + ":" + clientVersion + ":" + deleted;
    }

    private SyncedTask findOwnedTaskForSync(String taskId, long userId) {
        SyncedTask existing = taskRepository.findByIdForUpdate(taskId).orElse(null);
        if (existing != null && !Objects.equals(existing.getUserId(), userId)) {
            throw new SecurityException("任务 ID 不属于当前用户");
        }
        return existing;
    }

    private SyncedTask findLogicalRecurringInstanceForSync(
            Map<String, Object> clientTask,
            long userId
    ) {
        String templateTaskId = asString(clientTask.get("templateTaskId"));
        Long instanceDate = toLong(clientTask.get("instanceDate"));
        if (templateTaskId == null || templateTaskId.isBlank() || instanceDate == null) {
            return null;
        }
        return taskRepository.findRecurringInstanceForUpdate(
                userId,
                templateTaskId,
                instanceDate
        ).orElse(null);
    }

    private TaskCommandRecord newRecord(
            long userId,
            String operation,
            String targetTaskId,
            Long expectedUpdatedAt,
            String invocationId,
            Map<String, Object> payload
    ) {
        if (invocationId == null || invocationId.isBlank()) {
            throw new IllegalStateException("缺少 Agent invocationId，无法建立确认边界");
        }
        long now = System.currentTimeMillis();
        TaskCommandRecord record = new TaskCommandRecord();
        record.setId(UUID.randomUUID().toString());
        record.setUserId(userId);
        record.setOperation(operation);
        record.setPayloadJson(writePayload(payload));
        record.setTargetTaskId(targetTaskId);
        record.setExpectedUpdatedAt(expectedUpdatedAt);
        record.setConfirmationCode(newConfirmationCode());
        record.setIdempotencyKey(UUID.randomUUID().toString());
        record.setStatus(PENDING);
        record.setPreviewInvocationId(invocationId);
        record.setCreatedAt(now);
        record.setExpiresAt(now + PREVIEW_TTL_MS);
        return record;
    }

    private CommandPreview toPreview(TaskCommandRecord record, Map<String, Object> preview) {
        return new CommandPreview(
                record.getId(),
                record.getIdempotencyKey(),
                record.getConfirmationCode(),
                record.getOperation(),
                record.getExpiresAt(),
                preview
        );
    }

    private SyncedTask commitCreate(long userId, Map<String, Object> payload, long now) {
        String taskId = requireTaskId(payload.get("taskId"));
        if (taskRepository.existsById(taskId)) {
            throw new IllegalStateException("任务 ID 已存在");
        }

        SyncedTask task = new SyncedTask();
        task.setId(taskId);
        task.setUserId(userId);
        task.setTitle(normalizeTitle(asString(payload.get("title"))));
        task.setDescription(normalizeDescription(Objects.toString(payload.get("description"), "")));
        task.setCategoryId(resolveCategoryId(userId, asString(payload.get("categoryId"))));
        task.setStatus(TaskStatus.PENDING.name());
        task.setCreatedAt(now);
        task.setUpdatedAt(now);
        task.setDueDate(validateDueDate(toLong(payload.get("dueDate"))));
        task.setCompletedAt(null);
        task.setTagsJson(writePayload(asList(payload.get("tags"))));
        task.setIsUrgent(Boolean.TRUE.equals(payload.get("isUrgent")));
        applyDefaults(task);
        return taskRepository.saveAndFlush(task);
    }

    @SuppressWarnings("unchecked")
    private SyncedTask commitUpdate(long userId, SyncedTask task, Map<String, Object> payload, long now) {
        Object rawChanges = payload.get("changes");
        if (!(rawChanges instanceof Map<?, ?> rawMap)) {
            throw new IllegalArgumentException("更新内容无效");
        }
        Map<String, Object> changes = (Map<String, Object>) rawMap;
        if (changes.containsKey("title")) task.setTitle(normalizeTitle(asString(changes.get("title"))));
        if (changes.containsKey("description")) {
            task.setDescription(normalizeDescription(Objects.toString(changes.get("description"), "")));
        }
        if (changes.containsKey("status")) {
            TaskStatus status = TaskStatus.fromWireValue(asString(changes.get("status")));
            task.setStatus(status.name());
            task.setCompletedAt(status == TaskStatus.COMPLETED ? now : null);
        }
        if (changes.containsKey("categoryId")) {
            task.setCategoryId(resolveCategoryId(userId, asString(changes.get("categoryId"))));
        }
        if (changes.containsKey("dueDate")) task.setDueDate(validateDueDate(toLong(changes.get("dueDate"))));
        if (changes.containsKey("isUrgent")) task.setIsUrgent(Boolean.TRUE.equals(changes.get("isUrgent")));
        task.setUpdatedAt(nextVersion(task.getUpdatedAt(), now));
        applyDefaults(task);
        return taskRepository.saveAndFlush(task);
    }

    private SyncedTask applySyncPayload(
            long userId,
            SyncedTask existing,
            Map<String, Object> dto,
            long serverNow
    ) {
        SyncedTask task = existing != null ? existing : new SyncedTask();
        if (existing == null) {
            task.setId(requireTaskId(dto.get("id")));
            task.setUserId(userId);
            Long createdAt = toLong(dto.get("createdAt"));
            task.setCreatedAt(createdAt != null ? createdAt : serverNow);
        }

        task.setTitle(normalizeTitle(asString(dto.get("title"))));
        task.setDescription(normalizeDescription(Objects.toString(dto.get("description"), "")));
        task.setCategoryId(resolveCategoryId(userId, asString(dto.get("categoryId"))));
        TaskStatus status = TaskStatus.fromWireValueOrDefault(asString(dto.get("status")), TaskStatus.PENDING);
        task.setStatus(status.name());
        task.setDueDate(validateDueDate(toLong(dto.get("dueDate"))));
        Long completedAt = toLong(dto.get("completedAt"));
        task.setCompletedAt(status == TaskStatus.COMPLETED
                ? (completedAt != null ? completedAt : serverNow)
                : null);
        task.setTagsJson(writePayload(normalizeTagValues(dto.get("tags"))));
        task.setIsUrgent(toBoolean(dto.get("isUrgent")));
        task.setEstimatedDuration(toInt(dto.get("estimatedDuration")));
        task.setActualDuration(toInt(dto.get("actualDuration")));
        task.setSubtasksJson(writePayload(dto.getOrDefault("subtasks", List.of())));
        task.setImageUri(asString(dto.get("imageUri")));
        task.setRepeatFrequencyJson(writeNullablePayload(dto.get("repeatFrequency")));
        task.setLocationInfoJson(writeNullablePayload(dto.get("locationInfo")));
        task.setImportanceUrgencyJson(writeNullablePayload(dto.get("importanceUrgency")));
        task.setNotificationStrategyId(asString(dto.get("notificationStrategyId")));
        task.setIsTemplate(toBoolean(dto.get("isTemplate")));
        task.setTemplateTaskId(asString(dto.get("templateTaskId")));
        task.setInstanceDate(toLong(dto.get("instanceDate")));
        task.setDeleted(false);
        Long clientUpdatedAt = toLong(dto.get("updatedAt"));
        long versionCandidate = clientUpdatedAt != null
                ? Math.max(serverNow, clientUpdatedAt)
                : serverNow;
        task.setUpdatedAt(nextVersion(existing != null ? existing.getUpdatedAt() : null, versionCandidate));
        applyDefaults(task);
        return taskRepository.save(task);
    }

    private void applyDefaults(SyncedTask task) {
        if (task.getDescription() == null) task.setDescription("");
        if (task.getTagsJson() == null) task.setTagsJson("[]");
        if (task.getSubtasksJson() == null) task.setSubtasksJson("[]");
        if (task.getIsUrgent() == null) task.setIsUrgent(false);
        if (task.getEstimatedDuration() == null) task.setEstimatedDuration(0);
        if (task.getActualDuration() == null) task.setActualDuration(0);
        if (task.getIsTemplate() == null) task.setIsTemplate(false);
        if (task.getDeleted() == null) task.setDeleted(false);
    }

    private String resolveCategoryId(long userId, String requestedCategoryId) {
        if (requestedCategoryId != null && !requestedCategoryId.isBlank()) {
            SyncedCategory category = categoryRepository.findByIdAndUserId(requestedCategoryId, userId)
                    .filter(item -> !Boolean.TRUE.equals(item.getDeleted()))
                    .orElseThrow(() -> new IllegalArgumentException("分类不存在或无权使用"));
            return category.getId();
        }

        return categoryRepository.findByUserIdAndDeletedFalse(userId).stream()
                .filter(category -> !Boolean.FALSE.equals(category.getIsEnabled()))
                .sorted(Comparator.comparing(
                        SyncedCategory::getSortOrder,
                        Comparator.nullsLast(Integer::compareTo)
                ))
                .map(SyncedCategory::getId)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("请先同步至少一个任务分类"));
    }

    private String normalizeTitle(String title) {
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("任务标题不能为空");
        }
        String normalized = title.trim();
        if (normalized.length() > 200) {
            throw new IllegalArgumentException("任务标题不能超过 200 个字符");
        }
        return normalized;
    }

    private List<String> normalizeTags(String tags) {
        if (tags == null || tags.isBlank()) return List.of();
        if (tags.length() > MAX_TAG_INPUT_CHARS) {
            throw new IllegalArgumentException("任务标签内容过长");
        }
        return normalizeTagValues(Arrays.asList(tags.split(",")));
    }

    private List<String> normalizeTagValues(Object tags) {
        if (!(tags instanceof List<?> values)) return List.of();
        if (values.size() > 1_000) {
            throw new IllegalArgumentException("任务标签数量过多");
        }
        List<String> normalized = values.stream()
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .map(String::trim)
                .filter(tag -> !tag.isEmpty())
                .distinct()
                .limit(MAX_TAGS + 1L)
                .toList();
        if (normalized.size() > MAX_TAGS) {
            throw new IllegalArgumentException("任务标签不能超过 " + MAX_TAGS + " 个");
        }
        if (normalized.stream().anyMatch(tag -> tag.length() > MAX_TAG_CHARS)) {
            throw new IllegalArgumentException("单个任务标签不能超过 " + MAX_TAG_CHARS + " 个字符");
        }
        return normalized;
    }

    private String normalizeDescription(String description) {
        String normalized = description != null ? description : "";
        if (normalized.length() > MAX_DESCRIPTION_CHARS) {
            throw new IllegalArgumentException("任务描述不能超过 " + MAX_DESCRIPTION_CHARS + " 个字符");
        }
        return normalized;
    }

    private Long validateDueDate(Long dueDate) {
        if (dueDate != null && dueDate < 0) {
            throw new IllegalArgumentException("截止时间不能为负数");
        }
        return dueDate;
    }

    private long nextVersion(Long current, long now) {
        return current == null ? now : Math.max(now, current + 1);
    }

    private boolean containsConfirmationCode(String message, String code) {
        if (message == null) return false;
        String confirmationPattern = "^(确认|CONFIRM)\\s*[:：]?\\s*"
                + Pattern.quote(code.toUpperCase(Locale.ROOT))
                + "\\s*[。.!！]?$";
        return message.trim().toUpperCase(Locale.ROOT).matches(confirmationPattern);
    }

    private String newConfirmationCode() {
        StringBuilder result = new StringBuilder(6);
        for (int i = 0; i < 6; i++) {
            result.append(CONFIRMATION_CHARS[secureRandom.nextInt(CONFIRMATION_CHARS.length)]);
        }
        return result.toString();
    }

    private String writePayload(Object value) {
        try {
            String json = objectMapper.writeValueAsString(value);
            if (json.getBytes(StandardCharsets.UTF_8).length > MAX_JSON_BYTES) {
                throw new IllegalArgumentException("任务结构化数据超过安全上限");
            }
            return json;
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("任务数据无法序列化", e);
        }
    }

    private String writeNullablePayload(Object value) {
        return value == null ? null : writePayload(value);
    }

    private Map<String, Object> readPayload(String json) {
        if (json == null || json.getBytes(StandardCharsets.UTF_8).length > MAX_JSON_BYTES) {
            throw new IllegalStateException("确认记录内容超过安全上限");
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("确认记录内容损坏", e);
        }
    }

    private String requireTaskId(Object value) {
        String taskId = asString(value);
        if (taskId == null || taskId.isBlank() || taskId.length() > 100) {
            throw new IllegalArgumentException("任务 ID 无效");
        }
        return taskId;
    }

    private String asString(Object value) {
        return value instanceof String string ? string : null;
    }

    private Long toLong(Object value) {
        return value instanceof Number number ? number.longValue() : null;
    }

    private Integer toInt(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }

    private Boolean toBoolean(Object value) {
        return value instanceof Boolean bool ? bool : false;
    }

    private List<?> asList(Object value) {
        return value instanceof List<?> list ? list : new ArrayList<>();
    }

    public record CreateTaskCommand(
            String title,
            String description,
            String categoryId,
            Long dueDate,
            Boolean isUrgent,
            String tags
    ) {}

    public record UpdateTaskCommand(
            String taskId,
            String title,
            String description,
            String status,
            String categoryId,
            Long dueDate,
            Boolean isUrgent
    ) {}

    public record CommandPreview(
            String confirmationToken,
            String idempotencyKey,
            String confirmationCode,
            String operation,
            long expiresAt,
            Map<String, Object> preview
    ) {}

    public record CommandCommitResult(
            boolean success,
            String taskId,
            boolean idempotentReplay,
            boolean conflict,
            String error
    ) {
        static CommandCommitResult committed(String taskId, boolean replay) {
            return new CommandCommitResult(true, taskId, replay, false, null);
        }

        static CommandCommitResult rejected(String error) {
            return new CommandCommitResult(false, null, false, false, error);
        }

        static CommandCommitResult conflict(String error) {
            return new CommandCommitResult(false, null, false, true, error);
        }
    }

    public enum SyncDisposition {
        APPLIED,
        SKIPPED,
        DEDUPLICATED,
        CONFLICT
    }

    public record SyncWriteResult(SyncDisposition disposition, SyncedTask serverTask) {
        static SyncWriteResult applied(SyncedTask task) {
            return new SyncWriteResult(SyncDisposition.APPLIED, task);
        }

        static SyncWriteResult skipped(SyncedTask task) {
            return new SyncWriteResult(SyncDisposition.SKIPPED, task);
        }

        static SyncWriteResult deduplicated(SyncedTask task) {
            return new SyncWriteResult(SyncDisposition.DEDUPLICATED, task);
        }

        static SyncWriteResult conflict(SyncedTask task) {
            return new SyncWriteResult(SyncDisposition.CONFLICT, task);
        }
    }
}
