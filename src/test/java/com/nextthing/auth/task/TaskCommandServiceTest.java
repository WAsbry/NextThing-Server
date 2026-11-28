package com.nextthing.auth.task;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nextthing.auth.entity.SyncedCategory;
import com.nextthing.auth.entity.SyncedTask;
import com.nextthing.auth.entity.TaskCommandRecord;
import com.nextthing.auth.repository.SyncedCategoryRepository;
import com.nextthing.auth.repository.SyncedTaskRepository;
import com.nextthing.auth.repository.TaskCommandRecordRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TaskCommandServiceTest {

    @Test
    void previewRequiresLaterExplicitConfirmationAndCommitIsIdempotent() {
        Fixture fixture = new Fixture();

        TaskCommandService.CommandPreview preview = fixture.service.previewCreate(
                7L,
                "preview-invocation",
                new TaskCommandService.CreateTaskCommand(
                        "  Prepare interview  ", null, null, 1_800_000_000_000L, true,
                        "Android, interview,Android"
                )
        );

        verify(fixture.taskRepository, never()).saveAndFlush(any(SyncedTask.class));

        TaskCommandService.CommandCommitResult sameTurn = fixture.service.confirm(
                7L,
                preview.confirmationToken(),
                preview.idempotencyKey(),
                "确认 " + preview.confirmationCode(),
                "preview-invocation"
        );
        assertFalse(sameTurn.success());

        TaskCommandService.CommandCommitResult missingCode = fixture.service.confirm(
                7L,
                preview.confirmationToken(),
                preview.idempotencyKey(),
                "确认创建",
                "confirm-invocation"
        );
        assertFalse(missingCode.success());

        TaskCommandService.CommandCommitResult negatedConfirmation = fixture.service.confirm(
                7L,
                preview.confirmationToken(),
                preview.idempotencyKey(),
                "不要确认 " + preview.confirmationCode(),
                "confirm-invocation"
        );
        assertFalse(negatedConfirmation.success());

        TaskCommandService.CommandCommitResult committed = fixture.service.confirm(
                7L,
                preview.confirmationToken(),
                preview.idempotencyKey(),
                "确认 " + preview.confirmationCode(),
                "confirm-invocation"
        );
        TaskCommandService.CommandCommitResult replay = fixture.service.confirm(
                7L,
                preview.confirmationToken(),
                preview.idempotencyKey(),
                "确认 " + preview.confirmationCode(),
                "retry-invocation"
        );

        assertTrue(committed.success());
        assertFalse(committed.idempotentReplay());
        assertTrue(replay.success());
        assertTrue(replay.idempotentReplay());
        assertEquals(committed.taskId(), replay.taskId());

        ArgumentCaptor<SyncedTask> savedTask = ArgumentCaptor.forClass(SyncedTask.class);
        verify(fixture.taskRepository, times(1)).saveAndFlush(savedTask.capture());
        assertEquals(7L, savedTask.getValue().getUserId());
        assertEquals("Prepare interview", savedTask.getValue().getTitle());
        assertEquals("category-work", savedTask.getValue().getCategoryId());
        assertEquals("[\"Android\",\"interview\"]", savedTask.getValue().getTagsJson());
        assertEquals("PENDING", savedTask.getValue().getStatus());
    }

    @Test
    void updateRejectsVersionChangedAfterPreview() {
        Fixture fixture = new Fixture();
        SyncedTask existing = task("task-1", 7L, 100L);
        when(fixture.taskRepository.findByIdAndUserId("task-1", 7L))
                .thenReturn(Optional.of(existing));
        when(fixture.taskRepository.findByIdAndUserIdForUpdate("task-1", 7L))
                .thenReturn(Optional.of(existing));

        TaskCommandService.CommandPreview preview = fixture.service.previewUpdate(
                7L,
                "preview-invocation",
                new TaskCommandService.UpdateTaskCommand(
                        "task-1", "New title", null, null, null, null, null
                )
        );

        existing.setUpdatedAt(101L);
        TaskCommandService.CommandCommitResult result = fixture.service.confirm(
                7L,
                preview.confirmationToken(),
                preview.idempotencyKey(),
                "确认 " + preview.confirmationCode(),
                "confirm-invocation"
        );

        assertFalse(result.success());
        assertTrue(result.conflict());
        assertEquals("CONFLICT", fixture.commandRecord.get().getStatus());
        verify(fixture.taskRepository, never()).saveAndFlush(any(SyncedTask.class));
    }

    @Test
    void syncWriteUsesTheSameNormalizationAndDefaults() {
        Fixture fixture = new Fixture();
        when(fixture.taskRepository.findByIdForUpdate("sync-task"))
                .thenReturn(Optional.empty());

        TaskCommandService.SyncWriteResult result = fixture.service.applySyncTask(
                7L,
                Map.of(
                        "id", "sync-task",
                        "title", "  Synced task  ",
                        "categoryId", "category-work",
                        "status", "DONE",
                        "createdAt", 10L,
                        "updatedAt", 20L,
                        "tags", List.of("Android", "", "Android", " AI ")
                ),
                null,
                100L
        );

        assertEquals(TaskCommandService.SyncDisposition.APPLIED, result.disposition());
        ArgumentCaptor<SyncedTask> savedTask = ArgumentCaptor.forClass(SyncedTask.class);
        verify(fixture.taskRepository).save(savedTask.capture());
        SyncedTask task = savedTask.getValue();
        assertEquals("Synced task", task.getTitle());
        assertEquals("COMPLETED", task.getStatus());
        assertEquals(100L, task.getCompletedAt());
        assertEquals(100L, task.getUpdatedAt());
        assertEquals("[\"Android\",\"AI\"]", task.getTagsJson());
        assertEquals("[]", task.getSubtasksJson());
        assertFalse(task.getIsTemplate());
        assertNotNull(task.getDescription());
    }

    @Test
    void syncCannotOverwriteAnotherUsersTaskByReusingItsId() {
        Fixture fixture = new Fixture();
        SyncedTask otherUsersTask = task("shared-task-id", 99L, 10L);
        when(fixture.taskRepository.findByIdForUpdate("shared-task-id"))
                .thenReturn(Optional.of(otherUsersTask));

        assertThrows(SecurityException.class, () -> fixture.service.applySyncTask(
                7L,
                Map.of("id", "shared-task-id", "updatedAt", 20L, "deleted", true),
                null,
                100L
        ));
        verify(fixture.taskRepository, never()).save(any(SyncedTask.class));
    }

    @Test
    void recurringInstanceSyncKeepsCanonicalServerIdAndMergesNewerClientVersion() {
        Fixture fixture = new Fixture();
        SyncedTask canonical = task("canonical-instance", 7L, 10L);
        canonical.setTemplateTaskId("template-1");
        canonical.setInstanceDate(1_801_440_000_000L);
        when(fixture.taskRepository.findByIdForUpdate("device-b-instance"))
                .thenReturn(Optional.empty());
        when(fixture.taskRepository.findRecurringInstanceForUpdate(
                7L,
                "template-1",
                1_801_440_000_000L
        )).thenReturn(Optional.of(canonical));

        TaskCommandService.SyncWriteResult result = fixture.service.applySyncTask(
                7L,
                Map.ofEntries(
                        Map.entry("id", "device-b-instance"),
                        Map.entry("title", "Newer recurring title"),
                        Map.entry("categoryId", "category-work"),
                        Map.entry("status", "PENDING"),
                        Map.entry("createdAt", 1L),
                        Map.entry("updatedAt", 20L),
                        Map.entry("templateTaskId", "template-1"),
                        Map.entry("instanceDate", 1_801_440_000_000L)
                ),
                null,
                100L
        );

        assertEquals(TaskCommandService.SyncDisposition.DEDUPLICATED, result.disposition());
        assertEquals("canonical-instance", result.serverTask().getId());
        assertEquals("Newer recurring title", result.serverTask().getTitle());
        ArgumentCaptor<SyncedTask> saved = ArgumentCaptor.forClass(SyncedTask.class);
        verify(fixture.taskRepository).save(saved.capture());
        assertEquals("canonical-instance", saved.getValue().getId());
    }

    @Test
    void resolvingConflictWithLocalDeletionKeepsTheTaskDeleted() {
        Fixture fixture = new Fixture();
        SyncedTask existing = task("deleted-conflict", 7L, 10L);
        when(fixture.taskRepository.findByIdForUpdate("deleted-conflict"))
                .thenReturn(Optional.of(existing));

        SyncedTask resolved = fixture.service.forceApplySyncTask(
                7L,
                Map.of("id", "deleted-conflict", "updatedAt", 20L, "deleted", true),
                100L
        );

        assertTrue(resolved.getDeleted());
        assertEquals(100L, resolved.getUpdatedAt());
        verify(fixture.taskRepository).save(existing);
    }

    @Test
    void commandTokenCannotBeCommittedByAnotherUser() {
        Fixture fixture = new Fixture();
        TaskCommandService.CommandPreview preview = fixture.service.previewCreate(
                7L,
                "preview-invocation",
                new TaskCommandService.CreateTaskCommand("Private task", null, null, null, false, null)
        );

        TaskCommandService.CommandCommitResult result = fixture.service.confirm(
                8L,
                preview.confirmationToken(),
                preview.idempotencyKey(),
                "确认 " + preview.confirmationCode(),
                "confirm-invocation"
        );

        assertFalse(result.success());
        verify(fixture.taskRepository, never()).saveAndFlush(any(SyncedTask.class));
    }

    @Test
    void rejectsOversizedTaskFieldsBeforePersistingPreview() {
        Fixture fixture = new Fixture();

        assertThrows(IllegalArgumentException.class, () -> fixture.service.previewCreate(
                7L,
                "preview-invocation",
                new TaskCommandService.CreateTaskCommand(
                        "Safe title", "d".repeat(10_001), null, null, false, null
                )
        ));
        verify(fixture.commandRepository, never()).save(any(TaskCommandRecord.class));
    }

    private static SyncedTask task(String id, long userId, long updatedAt) {
        SyncedTask task = new SyncedTask();
        task.setId(id);
        task.setUserId(userId);
        task.setTitle("Old title");
        task.setDescription("");
        task.setCategoryId("category-work");
        task.setStatus("PENDING");
        task.setCreatedAt(1L);
        task.setUpdatedAt(updatedAt);
        task.setDeleted(false);
        return task;
    }

    private static final class Fixture {
        final SyncedTaskRepository taskRepository = mock(SyncedTaskRepository.class);
        final SyncedCategoryRepository categoryRepository = mock(SyncedCategoryRepository.class);
        final TaskCommandRecordRepository commandRepository = mock(TaskCommandRecordRepository.class);
        final AtomicReference<TaskCommandRecord> commandRecord = new AtomicReference<>();
        final TaskCommandService service;

        Fixture() {
            SyncedCategory category = new SyncedCategory();
            category.setId("category-work");
            category.setUserId(7L);
            category.setName("Work");
            category.setSortOrder(0);
            category.setIsEnabled(true);
            category.setDeleted(false);

            when(categoryRepository.findByUserIdAndDeletedFalse(7L)).thenReturn(List.of(category));
            when(categoryRepository.findByIdAndUserId("category-work", 7L))
                    .thenReturn(Optional.of(category));
            when(commandRepository.save(any(TaskCommandRecord.class))).thenAnswer(invocation -> {
                TaskCommandRecord record = invocation.getArgument(0);
                commandRecord.set(record);
                return record;
            });
            when(commandRepository.findByIdAndUserIdForUpdate(anyString(), anyLong()))
                    .thenAnswer(invocation -> {
                        TaskCommandRecord record = commandRecord.get();
                        long requestedUser = invocation.getArgument(1);
                        return record != null && record.getUserId() == requestedUser
                                ? Optional.of(record)
                                : Optional.empty();
                    });
            when(taskRepository.save(any(SyncedTask.class)))
                    .thenAnswer(invocation -> invocation.getArgument(0));
            when(taskRepository.saveAndFlush(any(SyncedTask.class)))
                    .thenAnswer(invocation -> invocation.getArgument(0));

            service = new TaskCommandService(
                    taskRepository, categoryRepository, commandRepository, new ObjectMapper(),
                    mock(TaskEventService.class)
            );
        }
    }
}
