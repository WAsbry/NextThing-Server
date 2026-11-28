package com.nextthing.auth.ai;

import com.google.adk.tools.FunctionTool;
import com.google.adk.tools.ToolContext;
import com.nextthing.auth.entity.SyncedTask;
import com.nextthing.auth.repository.SyncedCategoryRepository;
import com.nextthing.auth.repository.SyncedTaskRepository;
import com.nextthing.auth.task.TaskCommandService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AiToolIdentityIsolationTest {

    @Test
    @SuppressWarnings("unchecked")
    void queryUsesAuthenticatedToolContextForEachUser() {
        SyncedTaskRepository taskRepository = mock(SyncedTaskRepository.class);
        SyncedCategoryRepository categoryRepository = mock(SyncedCategoryRepository.class);
        TaskCommandService taskCommandService = mock(TaskCommandService.class);
        TaskTools tools = new TaskTools(taskRepository, taskCommandService);
        ToolContext user7Context = toolContext("7");
        ToolContext user8Context = toolContext("8");

        when(taskRepository.findByUserIdAndDeletedFalse(7L))
                .thenReturn(List.of(task("task-user-7", 7L)));
        when(taskRepository.findByUserIdAndDeletedFalse(8L))
                .thenReturn(List.of(task("task-user-8", 8L)));

        Map<String, Object> user7Result = tools.queryTasks(user7Context, null, null, null);
        Map<String, Object> user8Result = tools.queryTasks(user8Context, null, null, null);

        List<Map<String, Object>> user7Tasks = (List<Map<String, Object>>) user7Result.get("tasks");
        List<Map<String, Object>> user8Tasks = (List<Map<String, Object>>) user8Result.get("tasks");
        assertEquals("task-user-7", user7Tasks.get(0).get("id"));
        assertEquals("task-user-8", user8Tasks.get(0).get("id"));
        verify(taskRepository).findByUserIdAndDeletedFalse(7L);
        verify(taskRepository).findByUserIdAndDeletedFalse(8L);
    }

    @Test
    void modelCannotDeclareOrOverrideUserId() {
        SyncedTaskRepository taskRepository = mock(SyncedTaskRepository.class);
        SyncedCategoryRepository categoryRepository = mock(SyncedCategoryRepository.class);
        TaskCommandService taskCommandService = mock(TaskCommandService.class);
        TaskTools tools = new TaskTools(taskRepository, taskCommandService);
        AnalysisTools analysisTools = new AnalysisTools(taskRepository, categoryRepository);
        PlanningTools planningTools = new PlanningTools(taskRepository, categoryRepository);
        FunctionTool createTask = FunctionTool.create(tools, "createTask");

        when(taskCommandService.previewCreate(
                eq(7L),
                eq("invocation-7"),
                any(TaskCommandService.CreateTaskCommand.class)
        )).thenReturn(new TaskCommandService.CommandPreview(
                "token", "idempotency", "ABC234", "CREATE", 99L, Map.of("title", "Prepare interview")
        ));

        List<FunctionTool> allTools = List.of(
                FunctionTool.create(tools, "queryTasks"),
                createTask,
                FunctionTool.create(tools, "updateTask"),
                FunctionTool.create(tools, "confirmTaskChange"),
                FunctionTool.create(analysisTools, "getTaskStats"),
                FunctionTool.create(analysisTools, "getBehaviorPatterns"),
                FunctionTool.create(analysisTools, "getWeeklyReport"),
                FunctionTool.create(analysisTools, "getProcrastinationData"),
                FunctionTool.create(analysisTools, "getBriefingData"),
                FunctionTool.create(planningTools, "getScheduleData"),
                FunctionTool.create(planningTools, "getTimeEstimateData"),
                FunctionTool.create(planningTools, "getTaskForSubtasks"),
                FunctionTool.create(planningTools, "searchTasks")
        );
        for (FunctionTool tool : allTools) {
            Map<String, ?> declaredProperties = tool.declaration()
                    .orElseThrow()
                    .parameters()
                    .orElseThrow()
                    .properties()
                    .orElseThrow();
            assertFalse(declaredProperties.containsKey("toolContext"), tool.name());
            assertFalse(declaredProperties.containsKey("userId"), tool.name());
        }

        Map<String, Object> result = createTask.runAsync(
                Map.of("title", "Prepare interview", "userId", 999L),
                toolContext("7")
        ).blockingGet();

        assertEquals(true, result.get("success"));
        ArgumentCaptor<TaskCommandService.CreateTaskCommand> command =
                ArgumentCaptor.forClass(TaskCommandService.CreateTaskCommand.class);
        verify(taskCommandService).previewCreate(eq(7L), eq("invocation-7"), command.capture());
        assertEquals("Prepare interview", command.getValue().title());
        verifyNoInteractions(taskRepository);
    }

    @Test
    void rejectsMissingOrMalformedAuthenticatedUser() {
        ToolContext missingContext = toolContext("");
        ToolContext malformedContext = toolContext("not-a-user");
        ToolContext nonPositiveContext = toolContext("-1");

        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalStateException.class,
                () -> TrustedToolUser.requireUserId(missingContext)
        );
        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalStateException.class,
                () -> TrustedToolUser.requireUserId(malformedContext)
        );
        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalStateException.class,
                () -> TrustedToolUser.requireUserId(nonPositiveContext)
        );
    }

    private ToolContext toolContext(String userId) {
        ToolContext context = mock(ToolContext.class);
        when(context.userId()).thenReturn(userId);
        when(context.invocationId()).thenReturn("invocation-" + userId);
        return context;
    }

    private SyncedTask task(String id, long userId) {
        SyncedTask task = new SyncedTask();
        task.setId(id);
        task.setUserId(userId);
        task.setTitle(id);
        task.setStatus("PENDING");
        task.setDeleted(false);
        return task;
    }

}
