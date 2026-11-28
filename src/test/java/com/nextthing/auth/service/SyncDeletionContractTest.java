package com.nextthing.auth.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nextthing.auth.entity.SyncedCategory;
import com.nextthing.auth.entity.SyncedTask;
import com.nextthing.auth.repository.SyncedCategoryRepository;
import com.nextthing.auth.repository.SyncedTaskRepository;
import com.nextthing.auth.task.TaskCommandService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SyncDeletionContractTest {

    @Test
    @SuppressWarnings("unchecked")
    void incrementalFetchIncludesTaskAndCategoryTombstones() {
        long userId = 7L;
        long lastSyncTimestamp = 100L;
        SyncedTaskRepository taskRepository = mock(SyncedTaskRepository.class);
        SyncedCategoryRepository categoryRepository = mock(SyncedCategoryRepository.class);
        SyncService syncService = new SyncService(
                taskRepository,
                categoryRepository,
                new ObjectMapper(),
                mock(TaskCommandService.class)
        );

        SyncedTask deletedTask = task("task-deleted", userId, 200L, true);
        SyncedCategory deletedCategory = category("category-deleted", userId, 210L, true);
        when(taskRepository.findByUserIdAndUpdatedAtGreaterThanEqual(userId, lastSyncTimestamp))
                .thenReturn(List.of(deletedTask));
        when(categoryRepository.findByUserIdAndUpdatedAtGreaterThanEqual(userId, lastSyncTimestamp))
                .thenReturn(List.of(deletedCategory));

        Map<String, Object> taskResult = syncService.fetchTaskUpdates(userId, lastSyncTimestamp);
        Map<String, Object> categoryResult = syncService.fetchCategoryUpdates(userId, lastSyncTimestamp);
        Map<String, Object> taskDto =
                ((List<Map<String, Object>>) taskResult.get("tasks")).get(0);
        Map<String, Object> categoryDto =
                ((List<Map<String, Object>>) categoryResult.get("categories")).get(0);

        assertEquals("task-deleted", taskDto.get("id"));
        assertEquals(true, taskDto.get("deleted"));
        assertEquals("category-deleted", categoryDto.get("id"));
        assertEquals(true, categoryDto.get("deleted"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void fullSyncIncludesCategoryTombstonesNeededByHistoricalTaskForeignKeys() {
        long userId = 7L;
        SyncedTaskRepository taskRepository = mock(SyncedTaskRepository.class);
        SyncedCategoryRepository categoryRepository = mock(SyncedCategoryRepository.class);
        SyncService syncService = new SyncService(
                taskRepository,
                categoryRepository,
                new ObjectMapper(),
                mock(TaskCommandService.class)
        );

        SyncedTask activeTask = task("task-active", userId, 200L, false);
        activeTask.setCategoryId("category-deleted");
        SyncedCategory deletedCategory = category("category-deleted", userId, 210L, true);
        when(taskRepository.findByUserIdAndDeletedFalse(userId))
                .thenReturn(List.of(activeTask));
        when(categoryRepository.findByUserId(userId))
                .thenReturn(List.of(deletedCategory));

        Map<String, Object> result = syncService.fullSync(userId);
        List<Map<String, Object>> categories =
                (List<Map<String, Object>>) result.get("categories");

        assertEquals(1, categories.size());
        assertEquals("category-deleted", categories.get(0).get("id"));
        assertEquals(true, categories.get(0).get("deleted"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void categoryConflictIsReturnedInsteadOfSilentlyAcknowledged() {
        long userId = 7L;
        long lastSyncTimestamp = 100L;
        SyncedTaskRepository taskRepository = mock(SyncedTaskRepository.class);
        SyncedCategoryRepository categoryRepository = mock(SyncedCategoryRepository.class);
        SyncService syncService = new SyncService(
                taskRepository,
                categoryRepository,
                new ObjectMapper(),
                mock(TaskCommandService.class)
        );

        SyncedCategory serverCategory = category("category-work", userId, 200L, false);
        when(categoryRepository.findByIdForUpdate("category-work"))
                .thenReturn(Optional.of(serverCategory));
        when(categoryRepository.findByUserIdAndUpdatedAtGreaterThanEqual(userId, lastSyncTimestamp))
                .thenReturn(List.of(serverCategory));

        Map<String, Object> localCategory = Map.of(
                "id", "category-work",
                "name", "本地名称",
                "type", 1,
                "icon", "work",
                "colorHex", "#42A5F5",
                "sortOrder", 0,
                "createdAt", 50L,
                "isEnabled", true,
                "deleted", false
        );
        Map<String, Object> result =
                syncService.syncCategories(userId, List.of(localCategory), lastSyncTimestamp);
        List<Map<String, Object>> conflicts =
                (List<Map<String, Object>>) result.get("conflicts");

        assertFalse(conflicts.isEmpty());
        assertEquals("category-work", conflicts.get(0).get("categoryId"));
        assertEquals("BOTH_MODIFIED", conflicts.get(0).get("conflictType"));
        assertTrue(((Map<String, Object>) conflicts.get(0).get("serverVersion"))
                .containsKey("deleted"));
    }

    @Test
    void categorySyncCannotOverwriteAnotherUsersCategoryByReusingItsId() {
        long userId = 7L;
        SyncedTaskRepository taskRepository = mock(SyncedTaskRepository.class);
        SyncedCategoryRepository categoryRepository = mock(SyncedCategoryRepository.class);
        SyncService syncService = new SyncService(
                taskRepository,
                categoryRepository,
                new ObjectMapper(),
                mock(TaskCommandService.class)
        );
        SyncedCategory otherUsersCategory = category("shared-category-id", 99L, 10L, false);
        when(categoryRepository.findByIdForUpdate("shared-category-id"))
                .thenReturn(Optional.of(otherUsersCategory));

        Map<String, Object> localCategory = Map.of(
                "id", "shared-category-id",
                "createdAt", 20L,
                "deleted", true
        );

        org.junit.jupiter.api.Assertions.assertThrows(
                SecurityException.class,
                () -> syncService.syncCategories(userId, List.of(localCategory), null)
        );
    }

    private SyncedTask task(String id, long userId, long updatedAt, boolean deleted) {
        SyncedTask task = new SyncedTask();
        task.setId(id);
        task.setUserId(userId);
        task.setTitle("测试任务");
        task.setDescription("");
        task.setCategoryId("category-work");
        task.setStatus("PENDING");
        task.setCreatedAt(1L);
        task.setUpdatedAt(updatedAt);
        task.setTagsJson("[]");
        task.setSubtasksJson("[]");
        task.setDeleted(deleted);
        return task;
    }

    private SyncedCategory category(String id, long userId, long updatedAt, boolean deleted) {
        SyncedCategory category = new SyncedCategory();
        category.setId(id);
        category.setUserId(userId);
        category.setName("工作");
        category.setType(1);
        category.setIcon("work");
        category.setColorHex("#42A5F5");
        category.setSortOrder(0);
        category.setCreatedAt(1L);
        category.setUpdatedAt(updatedAt);
        category.setIsEnabled(true);
        category.setDeleted(deleted);
        return category;
    }
}
