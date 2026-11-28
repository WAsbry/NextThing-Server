package com.nextthing.auth.ai;

import com.google.adk.tools.Annotations;
import com.google.adk.tools.ToolContext;
import com.nextthing.auth.entity.SyncedCategory;
import com.nextthing.auth.entity.SyncedTask;
import com.nextthing.auth.repository.SyncedCategoryRepository;
import com.nextthing.auth.repository.SyncedTaskRepository;
import com.nextthing.auth.task.TaskStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

@Component
public class PlanningTools {

    private static final Logger log = LoggerFactory.getLogger(PlanningTools.class);

    private final SyncedTaskRepository taskRepo;
    private final SyncedCategoryRepository categoryRepo;

    public PlanningTools(SyncedTaskRepository taskRepo, SyncedCategoryRepository categoryRepo) {
        this.taskRepo = taskRepo;
        this.categoryRepo = categoryRepo;
    }

    /**
     * 日程规划数据
     */
    public Map<String, Object> getScheduleData(
            ToolContext toolContext,
            @Annotations.Schema(name = "date", description = "目标日期，格式 YYYY-MM-DD，不传则为今天", optional = true) String date
    ) {
        long userId = TrustedToolUser.requireUserId(toolContext);
        try {
            LocalDate targetDate = date != null && !date.isEmpty()
                    ? LocalDate.parse(date)
                    : LocalDate.now(ZoneId.systemDefault());

            long dayStart = targetDate.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
            long dayEnd = targetDate.atTime(LocalTime.MAX).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            long threeDaysAgo = targetDate.minusDays(3).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();

            Map<String, String> categoryNames = buildCategoryNameMap(userId);

            // 逾期任务
            List<Map<String, Object>> overdue = taskRepo.findOverdueTasks(userId, dayStart).stream()
                    .map(t -> formatScheduleTask(t, categoryNames))
                    .limit(AiSafetyLimits.MAX_TOOL_ITEMS)
                    .toList();

            // 当日到期
            List<Map<String, Object>> dueOnDate = taskRepo.findByUserIdAndDeletedFalse(userId).stream()
                    .filter(t -> t.getDueDate() != null && t.getDueDate() >= dayStart && t.getDueDate() <= dayEnd
                            && TaskStatus.isActionable(t.getStatus()))
                    .map(t -> formatScheduleTask(t, categoryNames))
                    .limit(AiSafetyLimits.MAX_TOOL_ITEMS)
                    .toList();

            // 紧急未完成
            List<Map<String, Object>> urgentIncomplete = taskRepo.findByUserIdAndDeletedFalse(userId).stream()
                    .filter(t -> Boolean.TRUE.equals(t.getIsUrgent()) && TaskStatus.isActionable(t.getStatus()))
                    .map(t -> formatScheduleTask(t, categoryNames))
                    .limit(AiSafetyLimits.MAX_TOOL_ITEMS)
                    .toList();

            // 待处理
            List<Map<String, Object>> pending = taskRepo.findByUserIdAndDeletedFalse(userId).stream()
                    .filter(t -> TaskStatus.matches(t.getStatus(), TaskStatus.PENDING))
                    .map(t -> formatScheduleTask(t, categoryNames))
                    .limit(AiSafetyLimits.MAX_TOOL_ITEMS)
                    .toList();

            // 最近3天完成
            List<Map<String, Object>> recentlyCompleted = taskRepo.findByUserIdAndDeletedFalse(userId).stream()
                    .filter(t -> TaskStatus.isCompleted(t.getStatus()) && t.getCompletedAt() != null
                            && t.getCompletedAt() >= threeDaysAgo)
                    .map(t -> formatScheduleTask(t, categoryNames))
                    .limit(AiSafetyLimits.MAX_TOOL_ITEMS)
                    .toList();

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("success", true);
            result.put("targetDate", targetDate.toString());
            result.put("totalOverdue", overdue.size());
            result.put("totalDueOnDate", dueOnDate.size());
            result.put("overdue", overdue);
            result.put("dueOnDate", dueOnDate);
            result.put("urgentIncomplete", urgentIncomplete);
            result.put("pending", pending);
            result.put("recentlyCompleted", recentlyCompleted);

            return result;
        } catch (Exception e) {
            log.error("getScheduleData error for userId={}", userId, e);
            return Map.of("success", false, "error", e.getMessage());
        }
    }

    /**
     * 时间估算参考数据
     */
    public Map<String, Object> getTimeEstimateData(
            ToolContext toolContext,
            @Annotations.Schema(name = "categoryId", description = "按分类筛选", optional = true) String categoryId
    ) {
        long userId = TrustedToolUser.requireUserId(toolContext);
        try {
            List<SyncedTask> completedWithTiming = taskRepo
                    .findByUserIdAndStatusInAndEstimatedDurationNotNullAndDeletedFalse(
                            userId, TaskStatus.completedStorageValues());

            if (categoryId != null && !categoryId.isEmpty()) {
                completedWithTiming = completedWithTiming.stream()
                        .filter(t -> categoryId.equals(t.getCategoryId()))
                        .toList();
            }

            Map<String, String> categoryNames = buildCategoryNameMap(userId);

            List<Map<String, Object>> taskTimingList = completedWithTiming.stream()
                    .limit(20)
                    .map(t -> {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("title", t.getTitle());
                        item.put("category", t.getCategoryId() != null ? categoryNames.getOrDefault(t.getCategoryId(), t.getCategoryId()) : null);
                        item.put("estimatedMinutes", t.getEstimatedDuration());
                        item.put("actualMinutes", t.getActualDuration());
                        return item;
                    }).toList();

            double avgEstimated = taskTimingList.stream()
                    .mapToLong(m -> ((Number) m.get("estimatedMinutes")).longValue()).average().orElse(0);
            double avgActual = taskTimingList.stream()
                    .filter(m -> m.get("actualMinutes") != null)
                    .mapToLong(m -> ((Number) m.get("actualMinutes")).longValue()).average().orElse(0);

            // 按分类统计平均
            Map<String, Double> categoryAvgMap = new LinkedHashMap<>();
            completedWithTiming.stream()
                    .filter(t -> t.getCategoryId() != null)
                    .collect(Collectors.groupingBy(SyncedTask::getCategoryId))
                    .forEach((catId, tasks) -> {
                        double avg = tasks.stream()
                                .mapToDouble(t -> t.getActualDuration() != null ? t.getActualDuration() : t.getEstimatedDuration())
                                .average().orElse(0);
                        String name = categoryNames.getOrDefault(catId, catId);
                        categoryAvgMap.put(name, Math.round(avg * 10.0) / 10.0);
                    });

            return Map.of(
                    "success", true,
                    "completedWithTiming", taskTimingList,
                    "totalReferenceTasks", completedWithTiming.size(),
                    "avgEstimatedMinutes", Math.round(avgEstimated * 10.0) / 10.0,
                    "avgActualMinutes", Math.round(avgActual * 10.0) / 10.0,
                    "categoryAverages", categoryAvgMap
            );
        } catch (Exception e) {
            log.error("getTimeEstimateData error for userId={}", userId, e);
            return Map.of("success", false, "error", e.getMessage());
        }
    }

    /**
     * 子任务拆解上下文
     */
    public Map<String, Object> getTaskForSubtasks(
            ToolContext toolContext,
            @Annotations.Schema(name = "taskId", description = "要拆解的任务ID") String taskId
    ) {
        long userId = TrustedToolUser.requireUserId(toolContext);
        try {
            var optTask = taskRepo.findByIdAndUserId(taskId, userId);
            if (optTask.isEmpty()) {
                return Map.of("success", false, "error", "任务不存在或无权操作");
            }

            SyncedTask task = optTask.get();
            Map<String, String> categoryNames = buildCategoryNameMap(userId);

            Map<String, Object> taskInfo = new LinkedHashMap<>();
            taskInfo.put("id", task.getId());
            taskInfo.put("title", task.getTitle());
            taskInfo.put("description", task.getDescription());
            taskInfo.put("category", task.getCategoryId() != null ? categoryNames.getOrDefault(task.getCategoryId(), task.getCategoryId()) : null);
            taskInfo.put("status", TaskStatus.fromWireValueOrDefault(task.getStatus(), TaskStatus.PENDING).name());
            taskInfo.put("existingSubtasks", task.getSubtasksJson());
            taskInfo.put("estimatedDuration", task.getEstimatedDuration());
            taskInfo.put("isUrgent", task.getIsUrgent());
            taskInfo.put("importanceUrgency", task.getImportanceUrgencyJson());

            return Map.of("success", true, "task", taskInfo);
        } catch (Exception e) {
            log.error("getTaskForSubtasks error for userId={}, taskId={}", userId, taskId, e);
            return Map.of("success", false, "error", e.getMessage());
        }
    }

    /**
     * 任务搜索（返回候选列表，LLM 做语义匹配）
     */
    public Map<String, Object> searchTasks(
            ToolContext toolContext,
            @Annotations.Schema(name = "status", description = "按状态筛选：PENDING/COMPLETED/DELAYED/OVERDUE/CANCELLED", optional = true) String status,
            @Annotations.Schema(name = "categoryId", description = "按分类筛选", optional = true) String categoryId,
            @Annotations.Schema(name = "limit", description = "最多返回多少条，默认20", optional = true) Integer limit
    ) {
        long userId = TrustedToolUser.requireUserId(toolContext);
        try {
            int requestedLimit = limit != null ? limit : 20;
            int maxResults = Math.max(1, Math.min(requestedLimit, AiSafetyLimits.MAX_TOOL_ITEMS));

            List<SyncedTask> tasks = taskRepo.findByUserIdAndDeletedFalse(userId);

            if (status != null && !status.isEmpty()) {
                TaskStatus statusFilter = TaskStatus.fromWireValue(status);
                tasks = tasks.stream().filter(t -> TaskStatus.matches(t.getStatus(), statusFilter)).toList();
            }
            if (categoryId != null && !categoryId.isEmpty()) {
                tasks = tasks.stream().filter(t -> categoryId.equals(t.getCategoryId())).toList();
            }

            Map<String, String> categoryNames = buildCategoryNameMap(userId);

            List<Map<String, Object>> candidates = tasks.stream()
                    .limit(maxResults)
                    .map(t -> {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("id", t.getId());
                        item.put("title", t.getTitle());
                        item.put("description", t.getDescription());
                        item.put("status", TaskStatus.fromWireValueOrDefault(t.getStatus(), TaskStatus.PENDING).name());
                        item.put("category", t.getCategoryId() != null ? categoryNames.getOrDefault(t.getCategoryId(), t.getCategoryId()) : null);
                        item.put("tags", t.getTagsJson());
                        item.put("isUrgent", t.getIsUrgent());
                        item.put("dueDate", t.getDueDate());
                        item.put("createdAt", t.getCreatedAt());
                        // 标记完成的时间与截止时间分开返回，避免用计划时间推断实际发生时间。
                        item.put("completedAt", t.getCompletedAt());
                        return item;
                    }).toList();

            return Map.of(
                    "success", true,
                    "totalCandidates", tasks.size(),
                    "candidates", candidates
            );
        } catch (Exception e) {
            log.error("searchTasks error for userId={}", userId, e);
            return Map.of("success", false, "error", e.getMessage());
        }
    }

    // --- helper methods ---

    private Map<String, String> buildCategoryNameMap(Long userId) {
        return categoryRepo.findByUserIdAndDeletedFalse(userId).stream()
                .collect(Collectors.toMap(SyncedCategory::getId, SyncedCategory::getName, (a, b) -> a));
    }

    private Map<String, Object> formatScheduleTask(SyncedTask t, Map<String, String> categoryNames) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", t.getId());
        item.put("title", t.getTitle());
        item.put("status", TaskStatus.fromWireValueOrDefault(t.getStatus(), TaskStatus.PENDING).name());
        item.put("category", t.getCategoryId() != null ? categoryNames.getOrDefault(t.getCategoryId(), t.getCategoryId()) : null);
        item.put("isUrgent", t.getIsUrgent());
        item.put("dueDate", t.getDueDate());
        item.put("estimatedDuration", t.getEstimatedDuration());
        return item;
    }
}
