package com.nextthing.auth.ai;

import com.google.adk.tools.Annotations;
import com.google.adk.tools.ToolContext;
import com.nextthing.auth.entity.SyncedTask;
import com.nextthing.auth.repository.SyncedTaskRepository;
import com.nextthing.auth.task.TaskCommandService;
import com.nextthing.auth.task.TaskStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AI Agent 可调用的工具方法
 *
 * 每个方法使用 @Annotations.Schema 注解声明参数名和描述，
 * ADK 的 FunctionTool 通过反射调用这些方法。
 *
 * 用户身份由 ADK ToolContext 注入，不暴露给模型控制，
 * 返回 Map<String, Object> 给 LLM 解析。
 */
@Component
public class TaskTools {

    private static final Logger log = LoggerFactory.getLogger(TaskTools.class);
    private final SyncedTaskRepository taskRepository;
    private final TaskCommandService taskCommandService;

    public TaskTools(SyncedTaskRepository taskRepository, TaskCommandService taskCommandService) {
        this.taskRepository = taskRepository;
        this.taskCommandService = taskCommandService;
    }

    /**
     * 查询任务列表
     */
    public Map<String, Object> queryTasks(
            ToolContext toolContext,
            @Annotations.Schema(name = "status", description = "任务状态筛选：PENDING/COMPLETED/DELAYED/OVERDUE/CANCELLED，不传则查全部", optional = true) String status,
            @Annotations.Schema(name = "categoryId", description = "分类ID筛选", optional = true) String categoryId,
            @Annotations.Schema(name = "keyword", description = "标题关键词搜索", optional = true) String keyword
    ) {
        long userId = TrustedToolUser.requireUserId(toolContext);
        try {
            List<SyncedTask> tasks = taskRepository.findByUserIdAndDeletedFalse(userId);

            // 内存筛选（数据量不大，不需要复杂 SQL）
            if (status != null && !status.isEmpty()) {
                TaskStatus statusFilter = TaskStatus.fromWireValue(status);
                tasks = tasks.stream().filter(t -> TaskStatus.matches(t.getStatus(), statusFilter)).toList();
            }
            if (categoryId != null && !categoryId.isEmpty()) {
                tasks = tasks.stream().filter(t -> categoryId.equals(t.getCategoryId())).toList();
            }
            if (keyword != null && !keyword.isEmpty()) {
                String lowerKeyword = keyword.toLowerCase();
                tasks = tasks.stream()
                        .filter(t -> t.getTitle() != null && t.getTitle().toLowerCase().contains(lowerKeyword))
                        .toList();
            }

            int totalCount = tasks.size();
            tasks = tasks.stream().limit(AiSafetyLimits.MAX_TOOL_ITEMS).toList();

            List<Map<String, Object>> taskList = new ArrayList<>();
            for (SyncedTask t : tasks) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", t.getId());
                item.put("title", t.getTitle());
                item.put("description", t.getDescription());
                item.put("status", TaskStatus.fromWireValueOrDefault(t.getStatus(), TaskStatus.PENDING).name());
                item.put("categoryId", t.getCategoryId());
                item.put("isUrgent", t.getIsUrgent());
                item.put("dueDate", t.getDueDate());
                item.put("createdAt", t.getCreatedAt());
                item.put("completedAt", t.getCompletedAt());
                taskList.add(item);
            }

            return Map.of(
                    "success", true,
                    "count", taskList.size(),
                    "totalCount", totalCount,
                    "truncated", totalCount > taskList.size(),
                    "tasks", taskList
            );
        } catch (Exception e) {
            log.error("queryTasks error for userId={}", userId, e);
            return Map.of("success", false, "error", e.getMessage());
        }
    }

    /**
     * 创建新任务
     */
    public Map<String, Object> createTask(
            ToolContext toolContext,
            @Annotations.Schema(name = "title", description = "任务标题，必填") String title,
            @Annotations.Schema(name = "description", description = "任务描述", optional = true) String description,
            @Annotations.Schema(name = "categoryId", description = "所属分类ID", optional = true) String categoryId,
            @Annotations.Schema(name = "dueDate", description = "截止日期，Unix时间戳毫秒", optional = true) Long dueDate,
            @Annotations.Schema(name = "isUrgent", description = "是否紧急", optional = true) Boolean isUrgent,
            @Annotations.Schema(name = "tags", description = "标签列表，逗号分隔", optional = true) String tags
    ) {
        long userId = TrustedToolUser.requireUserId(toolContext);
        try {
            TaskCommandService.CommandPreview preview = taskCommandService.previewCreate(
                    userId,
                    toolContext.invocationId(),
                    new TaskCommandService.CreateTaskCommand(
                            title, description, categoryId, dueDate, isUrgent, tags
                    )
            );
            return previewResponse(preview);
        } catch (Exception e) {
            log.error("createTask error for userId={}", userId, e);
            return Map.of("success", false, "error", e.getMessage());
        }
    }

    /**
     * 更新已有任务
     */
    public Map<String, Object> updateTask(
            ToolContext toolContext,
            @Annotations.Schema(name = "taskId", description = "要更新的任务ID，必填") String taskId,
            @Annotations.Schema(name = "title", description = "新标题", optional = true) String title,
            @Annotations.Schema(name = "description", description = "新描述", optional = true) String description,
            @Annotations.Schema(name = "status", description = "新状态：PENDING/COMPLETED/DELAYED/OVERDUE/CANCELLED", optional = true) String status,
            @Annotations.Schema(name = "categoryId", description = "新分类ID", optional = true) String categoryId,
            @Annotations.Schema(name = "dueDate", description = "新截止日期，Unix时间戳毫秒", optional = true) Long dueDate,
            @Annotations.Schema(name = "isUrgent", description = "是否紧急", optional = true) Boolean isUrgent
    ) {
        long userId = TrustedToolUser.requireUserId(toolContext);
        try {
            TaskCommandService.CommandPreview preview = taskCommandService.previewUpdate(
                    userId,
                    toolContext.invocationId(),
                    new TaskCommandService.UpdateTaskCommand(
                            taskId, title, description, status, categoryId, dueDate, isUrgent
                    )
            );
            return previewResponse(preview);
        } catch (Exception e) {
            log.error("updateTask error for userId={}, taskId={}", userId, taskId, e);
            return Map.of("success", false, "error", e.getMessage());
        }
    }

    public Map<String, Object> confirmTaskChange(
            ToolContext toolContext,
            @Annotations.Schema(name = "confirmationToken", description = "预览返回的确认令牌") String confirmationToken,
            @Annotations.Schema(name = "idempotencyKey", description = "预览返回的幂等键") String idempotencyKey
    ) {
        long userId = TrustedToolUser.requireUserId(toolContext);
        try {
            TaskCommandService.CommandCommitResult result = taskCommandService.confirm(
                    userId,
                    confirmationToken,
                    idempotencyKey,
                    currentUserMessage(toolContext),
                    toolContext.invocationId()
            );
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("success", result.success());
            response.put("committed", result.success());
            response.put("idempotentReplay", result.idempotentReplay());
            response.put("conflict", result.conflict());
            if (result.taskId() != null) response.put("taskId", result.taskId());
            if (result.error() != null) response.put("error", result.error());
            return response;
        } catch (Exception e) {
            log.error("confirmTaskChange error for userId={}", userId, e);
            return Map.of("success", false, "error", e.getMessage());
        }
    }

    private Map<String, Object> previewResponse(TaskCommandService.CommandPreview preview) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("success", true);
        response.put("committed", false);
        response.put("requiresConfirmation", true);
        response.put("operation", preview.operation());
        response.put("confirmationToken", preview.confirmationToken());
        response.put("idempotencyKey", preview.idempotencyKey());
        response.put("confirmationCode", preview.confirmationCode());
        response.put("expiresAt", preview.expiresAt());
        response.put("preview", preview.preview());
        response.put("message", "尚未写入，请让用户回复：确认 " + preview.confirmationCode());
        return response;
    }

    private String currentUserMessage(ToolContext toolContext) {
        StringBuilder message = new StringBuilder();
        toolContext.userContent().ifPresent(content ->
                content.parts().ifPresent(parts ->
                        parts.forEach(part -> part.text().ifPresent(text -> {
                            if (!message.isEmpty()) message.append('\n');
                            message.append(text);
                        }))
                )
        );
        return message.toString();
    }
}
