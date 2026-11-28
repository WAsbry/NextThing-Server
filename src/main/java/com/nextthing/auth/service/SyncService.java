package com.nextthing.auth.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nextthing.auth.entity.SyncedCategory;
import com.nextthing.auth.entity.SyncedTask;
import com.nextthing.auth.repository.SyncedCategoryRepository;
import com.nextthing.auth.repository.SyncedTaskRepository;
import com.nextthing.auth.task.TaskCommandService;
import com.nextthing.auth.task.TaskStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
public class SyncService {

    private static final Logger log = LoggerFactory.getLogger(SyncService.class);

    private final SyncedTaskRepository taskRepo;
    private final SyncedCategoryRepository categoryRepo;
    private final ObjectMapper objectMapper;
    private final TaskCommandService taskCommandService;

    public SyncService(
            SyncedTaskRepository taskRepo,
            SyncedCategoryRepository categoryRepo,
            ObjectMapper objectMapper,
            TaskCommandService taskCommandService
    ) {
        this.taskRepo = taskRepo;
        this.categoryRepo = categoryRepo;
        this.objectMapper = objectMapper;
        this.taskCommandService = taskCommandService;
    }

    // ========== Task Sync ==========

    @Transactional
    public Map<String, Object> syncTasks(Long userId, List<Map<String, Object>> clientTasks, Long lastSyncTimestamp) {
        long now = System.currentTimeMillis();
        List<Map<String, Object>> conflicts = new ArrayList<>();
        List<String> deduplicatedTaskIds = new ArrayList<>();
        Map<String, SyncedTask> canonicalRecurringTasks = new LinkedHashMap<>();
        for (Map<String, Object> clientTask : clientTasks) {
            String taskId = (String) clientTask.get("id");
            TaskCommandService.SyncWriteResult writeResult = taskCommandService.applySyncTask(
                    userId, clientTask, lastSyncTimestamp, now
            );
            if (writeResult.disposition() == TaskCommandService.SyncDisposition.CONFLICT) {
                conflicts.add(Map.of(
                        "taskId", taskId,
                        "conflictType", "BOTH_MODIFIED",
                        "localVersion", clientTask,
                        "serverVersion", toDto(writeResult.serverTask())
                ));
            } else if (writeResult.disposition() == TaskCommandService.SyncDisposition.DEDUPLICATED) {
                deduplicatedTaskIds.add(taskId);
                canonicalRecurringTasks.put(
                        writeResult.serverTask().getId(),
                        writeResult.serverTask()
                );
            }
        }

        // Fetch server updates since lastSyncTimestamp
        List<Map<String, Object>> serverUpdates;
        if (lastSyncTimestamp != null) {
            serverUpdates = new ArrayList<>(taskRepo.findByUserIdAndUpdatedAtGreaterThanEqual(userId, lastSyncTimestamp)
                .stream().filter(t -> t.getUpdatedAt() > lastSyncTimestamp || Boolean.TRUE.equals(t.getDeleted()))
                .map(this::toDto).toList());
        } else {
            serverUpdates = new ArrayList<>();
        }

        Set<String> updateIds = new HashSet<>();
        serverUpdates.forEach(task -> updateIds.add((String) task.get("id")));
        canonicalRecurringTasks.values().stream()
                .filter(task -> updateIds.add(task.getId()))
                .map(this::toDto)
                .forEach(serverUpdates::add);

        return Map.of(
            "tasks", serverUpdates,
            "serverTimestamp", now,
            "conflicts", conflicts,
            "deduplicatedTaskIds", deduplicatedTaskIds
        );
    }

    public Map<String, Object> fetchTaskUpdates(Long userId, Long lastSyncTimestamp) {
        long now = System.currentTimeMillis();
        List<Map<String, Object>> updates;
        if (lastSyncTimestamp != null) {
            updates = taskRepo.findByUserIdAndUpdatedAtGreaterThanEqual(userId, lastSyncTimestamp)
                .stream().map(this::toDto).toList();
        } else {
            updates = List.of();
        }
        return Map.of("tasks", updates, "serverTimestamp", now, "conflicts", List.of());
    }

    public Map<String, Object> fullSync(Long userId) {
        long now = System.currentTimeMillis();
        List<Map<String, Object>> tasks = taskRepo.findByUserIdAndDeletedFalse(userId)
            .stream().map(this::toDto).toList();
        // Full restore must include category tombstones: active historical tasks may
        // still reference those parent IDs, and Android enforces that foreign key.
        List<Map<String, Object>> categories = categoryRepo.findByUserId(userId)
            .stream().map(this::toDto).toList();
        return Map.of("tasks", tasks, "categories", categories, "serverTimestamp", now, "userSettings", Map.of());
    }

    @Transactional
    public Map<String, Object> resolveConflictUseServer(Long userId, String taskId) {
        SyncedTask server = taskRepo.findByIdAndUserId(taskId, userId)
            .orElseThrow(() -> new RuntimeException("Task not found: " + taskId));
        return toDto(server);
    }

    @Transactional
    public Map<String, Object> resolveConflictUseLocal(Long userId, String taskId, Map<String, Object> localTask) {
        long now = System.currentTimeMillis();
        if (!Objects.equals(taskId, localTask.get("id"))) {
            throw new IllegalArgumentException("任务 ID 与冲突记录不一致");
        }
        SyncedTask entity = taskCommandService.forceApplySyncTask(userId, localTask, now);
        return toDto(entity);
    }

    // ========== Category Sync ==========

    @Transactional
    public Map<String, Object> syncCategories(Long userId, List<Map<String, Object>> clientCategories, Long lastSyncTimestamp) {
        long now = System.currentTimeMillis();
        List<Map<String, Object>> conflicts = new ArrayList<>();
        int uploaded = 0;

        for (Map<String, Object> clientCat : clientCategories) {
            String catId = (String) clientCat.get("id");
            Long clientUpdatedAt = toLong(clientCat.get("createdAt"));
            boolean isDeleted = Boolean.TRUE.equals(clientCat.get("deleted"));

            Optional<SyncedCategory> existing = categoryRepo.findByIdForUpdate(catId);
            if (existing.isPresent() && !Objects.equals(existing.get().getUserId(), userId)) {
                throw new SecurityException("分类 ID 不属于当前用户");
            }

            if (existing.isPresent()) {
                SyncedCategory server = existing.get();
                if (lastSyncTimestamp != null && server.getUpdatedAt() > lastSyncTimestamp) {
                    conflicts.add(Map.of(
                            "categoryId", catId,
                            "conflictType", "BOTH_MODIFIED",
                            "localVersion", clientCat,
                            "serverVersion", toDto(server)
                    ));
                    continue;
                }
            }

            if (isDeleted && existing.isPresent()) {
                categoryRepo.softDelete(catId, userId, now);
            } else if (!isDeleted) {
                SyncedCategory entity = toCategoryEntity(clientCat, userId);
                entity.setUpdatedAt(now);
                categoryRepo.save(entity);
            }
            uploaded++;
        }

        List<Map<String, Object>> serverUpdates;
        if (lastSyncTimestamp != null) {
            serverUpdates = categoryRepo.findByUserIdAndUpdatedAtGreaterThanEqual(userId, lastSyncTimestamp)
                .stream().map(this::toDto).toList();
        } else {
            serverUpdates = List.of();
        }

        return Map.of("categories", serverUpdates, "serverTimestamp", now, "conflicts", conflicts);
    }

    public Map<String, Object> fetchCategoryUpdates(Long userId, Long lastSyncTimestamp) {
        long now = System.currentTimeMillis();
        List<Map<String, Object>> updates;
        if (lastSyncTimestamp != null) {
            updates = categoryRepo.findByUserIdAndUpdatedAtGreaterThanEqual(userId, lastSyncTimestamp)
                .stream().map(this::toDto).toList();
        } else {
            updates = List.of();
        }
        return Map.of("categories", updates, "serverTimestamp", now, "conflicts", List.of());
    }

    // ========== Sync Status ==========

    public Map<String, Object> getSyncStatus(Long userId, Long lastSyncTimestamp) {
        int serverUpdates = lastSyncTimestamp != null ? taskRepo.countServerUpdates(userId, lastSyncTimestamp) : 0;
        return Map.of(
            "pendingUploads", 0,
            "pendingDownloads", serverUpdates,
            "conflicts", 0,
            "lastSyncTimestamp", lastSyncTimestamp != null ? lastSyncTimestamp : 0L,
            "isSyncing", false
        );
    }

    // ========== Entity <-> DTO conversion ==========

    private Map<String, Object> toDto(SyncedTask e) {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("id", e.getId());
        dto.put("title", e.getTitle());
        dto.put("description", e.getDescription() != null ? e.getDescription() : "");
        dto.put("categoryId", e.getCategoryId() != null ? e.getCategoryId() : "");
        dto.put("status", TaskStatus.fromWireValueOrDefault(e.getStatus(), TaskStatus.PENDING).name());
        dto.put("createdAt", e.getCreatedAt() != null ? e.getCreatedAt() : 0L);
        dto.put("updatedAt", e.getUpdatedAt() != null ? e.getUpdatedAt() : 0L);
        dto.put("dueDate", e.getDueDate());
        dto.put("completedAt", e.getCompletedAt());
        dto.put("tags", parseJsonList(e.getTagsJson()));
        dto.put("isUrgent", e.getIsUrgent() != null ? e.getIsUrgent() : false);
        dto.put("estimatedDuration", e.getEstimatedDuration() != null ? e.getEstimatedDuration() : 0);
        dto.put("actualDuration", e.getActualDuration() != null ? e.getActualDuration() : 0);
        dto.put("subtasks", parseJsonList(e.getSubtasksJson()));
        dto.put("imageUri", e.getImageUri());
        dto.put("repeatFrequency", parseJson(e.getRepeatFrequencyJson()));
        dto.put("locationInfo", parseJson(e.getLocationInfoJson()));
        dto.put("importanceUrgency", parseJson(e.getImportanceUrgencyJson()));
        dto.put("notificationStrategyId", e.getNotificationStrategyId());
        dto.put("isTemplate", e.getIsTemplate() != null ? e.getIsTemplate() : false);
        dto.put("templateTaskId", e.getTemplateTaskId());
        dto.put("instanceDate", e.getInstanceDate());
        dto.put("deleted", e.getDeleted() != null ? e.getDeleted() : false);
        return dto;
    }

    private SyncedCategory toCategoryEntity(Map<String, Object> dto, Long userId) {
        SyncedCategory e = new SyncedCategory();
        e.setId((String) dto.get("id"));
        e.setUserId(userId);
        e.setName((String) dto.getOrDefault("name", ""));
        e.setType(toInt(dto.get("type")));
        e.setIcon((String) dto.getOrDefault("icon", ""));
        e.setColorHex((String) dto.getOrDefault("colorHex", "#9E9E9E"));
        e.setSortOrder(toInt(dto.get("sortOrder")));
        e.setCreatedAt(toLong(dto.get("createdAt")));
        e.setIsEnabled(toBoolean(dto.get("isEnabled")));
        e.setUpdatedAt(toLong(dto.get("createdAt")));
        e.setDeleted(false);
        return e;
    }

    private Map<String, Object> toDto(SyncedCategory e) {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("id", e.getId());
        dto.put("name", e.getName());
        dto.put("type", e.getType() != null ? e.getType() : 0);
        dto.put("icon", e.getIcon() != null ? e.getIcon() : "");
        dto.put("colorHex", e.getColorHex() != null ? e.getColorHex() : "#9E9E9E");
        dto.put("sortOrder", e.getSortOrder() != null ? e.getSortOrder() : 0);
        dto.put("createdAt", e.getCreatedAt() != null ? e.getCreatedAt() : 0L);
        dto.put("isEnabled", e.getIsEnabled() != null ? e.getIsEnabled() : true);
        dto.put("deleted", e.getDeleted() != null ? e.getDeleted() : false);
        return dto;
    }

    // ========== Helpers ==========

    private Long toLong(Object val) {
        if (val == null) return null;
        if (val instanceof Number) return ((Number) val).longValue();
        return null;
    }

    private Integer toInt(Object val) {
        if (val == null) return 0;
        if (val instanceof Number) return ((Number) val).intValue();
        return 0;
    }

    private Boolean toBoolean(Object val) {
        if (val == null) return false;
        if (val instanceof Boolean) return (Boolean) val;
        return false;
    }

    private String toJsonString(Object obj) {
        if (obj == null) return null;
        if (obj instanceof String) return (String) obj;
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private Object parseJson(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            return objectMapper.readValue(json, new TypeReference<Object>() {});
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private List<?> parseJsonList(String json) {
        Object value = parseJson(json);
        return value instanceof List<?> list ? list : List.of();
    }
}
