package com.nextthing.auth.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.adk.tools.ToolContext;
import com.google.genai.types.Content;
import com.google.genai.types.Part;
import com.nextthing.auth.entity.SyncedCategory;
import com.nextthing.auth.entity.SyncedTask;
import com.nextthing.auth.entity.TaskCommandRecord;
import com.nextthing.auth.repository.SyncedCategoryRepository;
import com.nextthing.auth.repository.SyncedTaskRepository;
import com.nextthing.auth.repository.TaskCommandRecordRepository;
import com.nextthing.auth.service.SyncService;
import com.nextthing.auth.task.TaskCommandService;
import com.nextthing.auth.task.TaskEventService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TaskSyncContractTest {

    @Test
    @SuppressWarnings("unchecked")
    void aiCreatedTaskCanBeConsumedByAndroidSyncContract() {
        long userId = 7L;
        SyncedTaskRepository taskRepository = mock(SyncedTaskRepository.class);
        SyncedCategoryRepository categoryRepository = mock(SyncedCategoryRepository.class);
        TaskCommandRecordRepository commandRepository = mock(TaskCommandRecordRepository.class);
        ObjectMapper objectMapper = new ObjectMapper();
        TaskCommandService commandService = new TaskCommandService(
                taskRepository, categoryRepository, commandRepository, objectMapper,
                mock(TaskEventService.class)
        );
        SyncedCategory defaultCategory = category("category-work", userId);
        ToolContext previewContext = mock(ToolContext.class);
        AtomicReference<TaskCommandRecord> commandRecord = new AtomicReference<>();

        when(previewContext.userId()).thenReturn(String.valueOf(userId));
        when(previewContext.invocationId()).thenReturn("preview-invocation");
        when(categoryRepository.findByUserIdAndDeletedFalse(userId)).thenReturn(List.of(defaultCategory));
        when(categoryRepository.findByIdAndUserId("category-work", userId))
                .thenReturn(Optional.of(defaultCategory));
        when(commandRepository.save(any(TaskCommandRecord.class))).thenAnswer(invocation -> {
            TaskCommandRecord record = invocation.getArgument(0);
            commandRecord.set(record);
            return record;
        });
        when(commandRepository.findByIdAndUserIdForUpdate(anyString(), eq(userId)))
                .thenAnswer(invocation -> Optional.ofNullable(commandRecord.get()));
        when(taskRepository.saveAndFlush(any(SyncedTask.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        TaskTools tools = new TaskTools(taskRepository, commandService);
        Map<String, Object> result = tools.createTask(
                previewContext,
                "准备项目面试",
                null,
                null,
                1_800_000_000_000L,
                true,
                "面试, Android,面试"
        );

        assertEquals(true, result.get("success"));
        assertEquals(true, result.get("requiresConfirmation"));
        verify(taskRepository, never()).saveAndFlush(any(SyncedTask.class));

        String confirmationCode = (String) result.get("confirmationCode");
        ToolContext confirmContext = mock(ToolContext.class);
        when(confirmContext.userId()).thenReturn(String.valueOf(userId));
        when(confirmContext.invocationId()).thenReturn("confirm-invocation");
        when(confirmContext.userContent()).thenReturn(Optional.of(Content.builder()
                .role("user")
                .parts(List.of(Part.fromText("确认 " + confirmationCode)))
                .build()));

        Map<String, Object> commitResult = tools.confirmTaskChange(
                confirmContext,
                (String) result.get("confirmationToken"),
                (String) result.get("idempotencyKey")
        );
        assertEquals(true, commitResult.get("success"));

        ArgumentCaptor<SyncedTask> captor = ArgumentCaptor.forClass(SyncedTask.class);
        verify(taskRepository).saveAndFlush(captor.capture());
        SyncedTask created = captor.getValue();

        assertEquals("PENDING", created.getStatus());
        assertEquals("category-work", created.getCategoryId());
        assertEquals("", created.getDescription());
        assertEquals("[\"面试\",\"Android\"]", created.getTagsJson());
        assertEquals("[]", created.getSubtasksJson());
        assertEquals(0, created.getEstimatedDuration());
        assertEquals(0, created.getActualDuration());
        assertFalse(created.getIsTemplate());

        when(taskRepository.findByUserIdAndDeletedFalse(userId)).thenReturn(List.of(created));
        SyncService syncService = new SyncService(
                taskRepository, categoryRepository, objectMapper, commandService
        );
        Map<String, Object> fullSync = syncService.fullSync(userId);
        List<Map<String, Object>> tasks = (List<Map<String, Object>>) fullSync.get("tasks");
        Map<String, Object> dto = tasks.get(0);

        assertEquals("PENDING", dto.get("status"));
        assertEquals("category-work", dto.get("categoryId"));
        assertEquals(List.of("面试", "Android"), dto.get("tags"));
        assertEquals(List.of(), dto.get("subtasks"));
        assertEquals(false, dto.get("deleted"));
        assertNotNull(dto.get("createdAt"));
        assertNotNull(dto.get("updatedAt"));
        assertTrue(((Long) dto.get("createdAt")) > 0L);
    }

    private SyncedCategory category(String id, long userId) {
        SyncedCategory category = new SyncedCategory();
        category.setId(id);
        category.setUserId(userId);
        category.setName("工作");
        category.setType(0);
        category.setIcon("briefcase");
        category.setColorHex("#42A5F5");
        category.setSortOrder(0);
        category.setCreatedAt(1L);
        category.setUpdatedAt(1L);
        category.setIsEnabled(true);
        category.setDeleted(false);
        return category;
    }
}
