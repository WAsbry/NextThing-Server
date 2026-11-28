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
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.stream.Collectors;

@Component
public class AnalysisTools {

    private static final Logger log = LoggerFactory.getLogger(AnalysisTools.class);

    private final SyncedTaskRepository taskRepo;
    private final SyncedCategoryRepository categoryRepo;

    public AnalysisTools(SyncedTaskRepository taskRepo, SyncedCategoryRepository categoryRepo) {
        this.taskRepo = taskRepo;
        this.categoryRepo = categoryRepo;
    }

    /**
     * 任务统计数据
     */
    public Map<String, Object> getTaskStats(
            ToolContext toolContext,
            @Annotations.Schema(name = "startDate", description = "起始日期，格式 YYYY-MM-DD，不传则查全部", optional = true) String startDate,
            @Annotations.Schema(name = "endDate", description = "结束日期，格式 YYYY-MM-DD，不传则查全部", optional = true) String endDate
    ) {
        long userId = TrustedToolUser.requireUserId(toolContext);
        try {
            List<SyncedTask> tasks = taskRepo.findByUserIdAndDeletedFalse(userId);

            // 时间范围过滤
            if (startDate != null && !startDate.isEmpty()) {
                long start = LocalDate.parse(startDate).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
                tasks = tasks.stream().filter(t -> t.getCreatedAt() != null && t.getCreatedAt() >= start).toList();
            }
            if (endDate != null && !endDate.isEmpty()) {
                long end = LocalDate.parse(endDate).atTime(LocalTime.MAX).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
                tasks = tasks.stream().filter(t -> t.getCreatedAt() != null && t.getCreatedAt() <= end).toList();
            }

            int total = tasks.size();
            long completed = tasks.stream().filter(t -> TaskStatus.isCompleted(t.getStatus())).count();
            long pending = tasks.stream().filter(t -> TaskStatus.matches(t.getStatus(), TaskStatus.PENDING)).count();
            long delayed = tasks.stream().filter(t -> TaskStatus.matches(t.getStatus(), TaskStatus.DELAYED)).count();
            long overdue = tasks.stream().filter(t -> TaskStatus.matches(t.getStatus(), TaskStatus.OVERDUE)).count();
            long cancelled = tasks.stream().filter(t -> TaskStatus.matches(t.getStatus(), TaskStatus.CANCELLED)).count();

            // 分类分布
            Map<String, Long> byCategory = tasks.stream()
                    .filter(t -> t.getCategoryId() != null)
                    .collect(Collectors.groupingBy(SyncedTask::getCategoryId, Collectors.counting()));

            // 用分类名替换分类ID
            Map<String, String> categoryNames = buildCategoryNameMap(userId);
            Map<String, Long> byCategoryName = new LinkedHashMap<>();
            byCategory.forEach((catId, count) ->
                    byCategoryName.put(categoryNames.getOrDefault(catId, catId), count));

            // 完成率
            double completionRate = total > 0 ? (double) completed / total * 100 : 0;

            // 平均完成时间（小时）
            List<SyncedTask> doneTasks = tasks.stream()
                    .filter(t -> TaskStatus.isCompleted(t.getStatus()) && t.getCompletedAt() != null && t.getCreatedAt() != null)
                    .toList();
            double avgCompletionHours = doneTasks.isEmpty() ? 0 :
                    doneTasks.stream()
                            .mapToLong(t -> (t.getCompletedAt() - t.getCreatedAt()) / 3_600_000)
                            .average().orElse(0);

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("success", true);
            result.put("total", total);
            result.put("completed", completed);
            result.put("pending", pending);
            result.put("delayed", delayed);
            result.put("overdue", overdue);
            result.put("cancelled", cancelled);
            result.put("completionRate", Math.round(completionRate * 10.0) / 10.0);
            result.put("avgCompletionHours", Math.round(avgCompletionHours * 10.0) / 10.0);
            result.put("byCategory", byCategoryName);
            return result;
        } catch (Exception e) {
            log.error("getTaskStats error for userId={}", userId, e);
            return Map.of("success", false, "error", e.getMessage());
        }
    }

    /**
     * 行为模式数据
     */
    public Map<String, Object> getBehaviorPatterns(
            ToolContext toolContext,
            @Annotations.Schema(name = "days", description = "分析最近多少天的数据，默认30", optional = true) Integer days
    ) {
        long userId = TrustedToolUser.requireUserId(toolContext);
        try {
            int periodDays = days != null ? days : 30;
            long after = System.currentTimeMillis() - (long) periodDays * 24 * 60 * 60 * 1000;

            List<SyncedTask> completedTasks = taskRepo
                    .findByUserIdAndStatusInAndCompletedAtGreaterThanEqualAndDeletedFalse(
                            userId, TaskStatus.completedStorageValues(), after);

            if (completedTasks.isEmpty()) {
                return Map.of("success", true, "totalCompleted", 0, "periodDays", periodDays,
                        "message", "该时间段内没有已完成的任务");
            }

            // 星期分布 (1=Mon, 7=Sun)
            Map<String, Long> dayOfWeekDist = completedTasks.stream()
                    .filter(t -> t.getCompletedAt() != null)
                    .collect(Collectors.groupingBy(t ->
                            String.valueOf(Instant.ofEpochMilli(t.getCompletedAt())
                                    .atZone(ZoneId.systemDefault()).getDayOfWeek().getValue()),
                            Collectors.counting()));

            // 时段分布
            Map<String, Long> hourDist = completedTasks.stream()
                    .filter(t -> t.getCompletedAt() != null)
                    .collect(Collectors.groupingBy(t -> {
                        int hour = Instant.ofEpochMilli(t.getCompletedAt())
                                .atZone(ZoneId.systemDefault()).getHour();
                        if (hour < 6) return "0-6";
                        if (hour < 12) return "6-12";
                        if (hour < 18) return "12-18";
                        return "18-24";
                    }, Collectors.counting()));

            // 分类分布
            Map<String, String> categoryNames = buildCategoryNameMap(userId);
            Map<String, Long> categoryDist = completedTasks.stream()
                    .filter(t -> t.getCategoryId() != null)
                    .collect(Collectors.groupingBy(t ->
                            categoryNames.getOrDefault(t.getCategoryId(), t.getCategoryId()),
                            Collectors.counting()));

            double avgDaily = (double) completedTasks.size() / periodDays;

            // 峰值星期和时段
            String peakDay = dayOfWeekDist.entrySet().stream()
                    .max(Map.Entry.comparingByValue())
                    .map(e -> {
                        String[] names = {"", "周一", "周二", "周三", "周四", "周五", "周六", "周日"};
                        return names[Integer.parseInt(e.getKey())];
                    }).orElse("无数据");

            String peakHour = hourDist.entrySet().stream()
                    .max(Map.Entry.comparingByValue())
                    .map(Map.Entry::getKey).orElse("无数据");

            return Map.of(
                    "success", true,
                    "periodDays", periodDays,
                    "totalCompleted", completedTasks.size(),
                    "avgDailyCompletions", Math.round(avgDaily * 100.0) / 100.0,
                    "dayOfWeekDistribution", dayOfWeekDist,
                    "hourDistribution", hourDist,
                    "categoryDistribution", categoryDist,
                    "peakDay", peakDay,
                    "peakHour", peakHour
            );
        } catch (Exception e) {
            log.error("getBehaviorPatterns error for userId={}", userId, e);
            return Map.of("success", false, "error", e.getMessage());
        }
    }

    /**
     * 周报数据
     */
    public Map<String, Object> getWeeklyReport(
            ToolContext toolContext,
            @Annotations.Schema(name = "weekOffset", description = "0=本周,-1=上周,-2=上上周", optional = true) Integer weekOffset
    ) {
        long userId = TrustedToolUser.requireUserId(toolContext);
        try {
            int offset = weekOffset != null ? weekOffset : 0;
            LocalDate today = LocalDate.now(ZoneId.systemDefault());
            LocalDate weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusWeeks(offset);
            LocalDate weekEnd = weekStart.plusDays(6);

            long startMillis = weekStart.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
            long endMillis = weekEnd.atTime(LocalTime.MAX).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();

            List<SyncedTask> allTasks = taskRepo.findByUserIdAndDeletedFalse(userId);

            List<SyncedTask> createdInWeek = allTasks.stream()
                    .filter(t -> t.getCreatedAt() != null && t.getCreatedAt() >= startMillis && t.getCreatedAt() <= endMillis)
                    .toList();

            List<SyncedTask> completedInWeek = allTasks.stream()
                    .filter(t -> t.getCompletedAt() != null && t.getCompletedAt() >= startMillis && t.getCompletedAt() <= endMillis)
                    .toList();

            List<SyncedTask> stillPending = allTasks.stream()
                    .filter(t -> TaskStatus.isActionable(t.getStatus())
                            && t.getCreatedAt() != null && t.getCreatedAt() < endMillis)
                    .toList();

            Map<String, String> categoryNames = buildCategoryNameMap(userId);

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("success", true);
            result.put("weekStart", weekStart.toString());
            result.put("weekEnd", weekEnd.toString());
            result.put("createdCount", createdInWeek.size());
            result.put("completedCount", completedInWeek.size());
            result.put("stillPendingCount", stillPending.size());
            result.put("created", formatTaskList(createdInWeek, categoryNames));
            result.put("completed", formatTaskList(completedInWeek, categoryNames));
            result.put("stillPending", formatTaskList(stillPending, categoryNames));

            return result;
        } catch (Exception e) {
            log.error("getWeeklyReport error for userId={}", userId, e);
            return Map.of("success", false, "error", e.getMessage());
        }
    }

    /**
     * 拖延分析数据
     */
    public Map<String, Object> getProcrastinationData(
            ToolContext toolContext,
            @Annotations.Schema(name = "taskId", description = "要分析的任务ID") String taskId
    ) {
        long userId = TrustedToolUser.requireUserId(toolContext);
        try {
            var optTask = taskRepo.findByIdAndUserId(taskId, userId);
            if (optTask.isEmpty()) {
                return Map.of("success", false, "error", "任务不存在或无权操作");
            }

            SyncedTask task = optTask.get();
            long now = System.currentTimeMillis();

            long daysSinceCreation = task.getCreatedAt() != null
                    ? ChronoUnit.DAYS.between(Instant.ofEpochMilli(task.getCreatedAt()), Instant.ofEpochMilli(now))
                    : 0;

            long daysPastDue = 0;
            if (task.getDueDate() != null && task.getDueDate() < now && TaskStatus.isActionable(task.getStatus())) {
                daysPastDue = ChronoUnit.DAYS.between(Instant.ofEpochMilli(task.getDueDate()), Instant.ofEpochMilli(now));
            }

            // 同分类已完成任务的平均完成天数
            double avgCompletionDays = 0;
            if (task.getCategoryId() != null) {
                List<SyncedTask> sameCategoryDone = taskRepo.findByUserIdAndDeletedFalse(userId).stream()
                        .filter(t -> TaskStatus.isCompleted(t.getStatus()) && task.getCategoryId().equals(t.getCategoryId())
                                && t.getCompletedAt() != null && t.getCreatedAt() != null)
                        .toList();
                if (!sameCategoryDone.isEmpty()) {
                    avgCompletionDays = sameCategoryDone.stream()
                            .mapToLong(t -> (t.getCompletedAt() - t.getCreatedAt()) / 86_400_000)
                            .average().orElse(0);
                }
            }

            Map<String, String> categoryNames = buildCategoryNameMap(userId);
            String categoryName = task.getCategoryId() != null
                    ? categoryNames.getOrDefault(task.getCategoryId(), task.getCategoryId()) : "无分类";

            Map<String, Object> taskInfo = new LinkedHashMap<>();
            taskInfo.put("id", task.getId());
            taskInfo.put("title", task.getTitle());
            taskInfo.put("description", task.getDescription());
            taskInfo.put("status", TaskStatus.fromWireValueOrDefault(task.getStatus(), TaskStatus.PENDING).name());
            taskInfo.put("category", categoryName);
            taskInfo.put("isUrgent", task.getIsUrgent());
            taskInfo.put("dueDate", task.getDueDate());
            taskInfo.put("createdAt", task.getCreatedAt());

            return Map.of(
                    "success", true,
                    "task", taskInfo,
                    "daysSinceCreation", daysSinceCreation,
                    "daysPastDue", daysPastDue,
                    "avgCompletionDaysForCategory", Math.round(avgCompletionDays * 10.0) / 10.0,
                    "isOverdue", daysPastDue > 0
            );
        } catch (Exception e) {
            log.error("getProcrastinationData error for userId={}, taskId={}", userId, taskId, e);
            return Map.of("success", false, "error", e.getMessage());
        }
    }

    /**
     * 每日简报数据
     */
    public Map<String, Object> getBriefingData(
            ToolContext toolContext,
            @Annotations.Schema(name = "type", description = "morning 或 evening", optional = true) String type
    ) {
        long userId = TrustedToolUser.requireUserId(toolContext);
        try {
            LocalDate today = LocalDate.now(ZoneId.systemDefault());
            long todayStart = today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
            long todayEnd = today.atTime(LocalTime.MAX).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            long tomorrowEnd = today.plusDays(1).atTime(LocalTime.MAX).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();

            Map<String, String> categoryNames = buildCategoryNameMap(userId);

            List<SyncedTask> allTasks = taskRepo.findByUserIdAndDeletedFalse(userId);

            // 逾期
            List<Map<String, Object>> overdue = allTasks.stream()
                    .filter(t -> t.getDueDate() != null && t.getDueDate() < todayStart
                            && TaskStatus.isActionable(t.getStatus()))
                    .map(t -> formatTaskBrief(t, categoryNames))
                    .limit(AiSafetyLimits.MAX_TOOL_ITEMS)
                    .toList();

            // 今日到期
            List<Map<String, Object>> dueToday = allTasks.stream()
                    .filter(t -> t.getDueDate() != null && t.getDueDate() >= todayStart && t.getDueDate() <= todayEnd
                            && TaskStatus.isActionable(t.getStatus()))
                    .map(t -> formatTaskBrief(t, categoryNames))
                    .limit(AiSafetyLimits.MAX_TOOL_ITEMS)
                    .toList();

            // 紧急未完成
            List<Map<String, Object>> urgentIncomplete = allTasks.stream()
                    .filter(t -> Boolean.TRUE.equals(t.getIsUrgent()) && TaskStatus.isActionable(t.getStatus()))
                    .map(t -> formatTaskBrief(t, categoryNames))
                    .limit(AiSafetyLimits.MAX_TOOL_ITEMS)
                    .toList();

            // 待处理
            List<Map<String, Object>> pending = allTasks.stream()
                    .filter(t -> TaskStatus.matches(t.getStatus(), TaskStatus.PENDING))
                    .map(t -> formatTaskBrief(t, categoryNames))
                    .limit(AiSafetyLimits.MAX_TOOL_ITEMS)
                    .toList();

            // 今日完成
            List<Map<String, Object>> completedToday = allTasks.stream()
                    .filter(t -> t.getCompletedAt() != null && t.getCompletedAt() >= todayStart && t.getCompletedAt() <= todayEnd)
                    .map(t -> formatTaskBrief(t, categoryNames))
                    .limit(AiSafetyLimits.MAX_TOOL_ITEMS)
                    .toList();

            // 明日到期
            List<Map<String, Object>> dueTomorrow = allTasks.stream()
                    .filter(t -> t.getDueDate() != null && t.getDueDate() > todayEnd && t.getDueDate() <= tomorrowEnd
                            && TaskStatus.isActionable(t.getStatus()))
                    .map(t -> formatTaskBrief(t, categoryNames))
                    .limit(AiSafetyLimits.MAX_TOOL_ITEMS)
                    .toList();

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("success", true);
            result.put("type", type != null ? type : "morning");
            result.put("date", today.toString());
            result.put("overdue", overdue);
            result.put("dueToday", dueToday);
            result.put("urgentIncomplete", urgentIncomplete);
            result.put("pending", pending);
            result.put("completedToday", completedToday);
            result.put("dueTomorrow", dueTomorrow);

            return result;
        } catch (Exception e) {
            log.error("getBriefingData error for userId={}", userId, e);
            return Map.of("success", false, "error", e.getMessage());
        }
    }

    // --- helper methods ---

    private Map<String, String> buildCategoryNameMap(Long userId) {
        return categoryRepo.findByUserIdAndDeletedFalse(userId).stream()
                .collect(Collectors.toMap(SyncedCategory::getId, SyncedCategory::getName, (a, b) -> a));
    }

    private List<Map<String, Object>> formatTaskList(List<SyncedTask> tasks, Map<String, String> categoryNames) {
        return tasks.stream().limit(AiSafetyLimits.MAX_TOOL_ITEMS).map(t -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", t.getId());
            item.put("title", t.getTitle());
            item.put("status", TaskStatus.fromWireValueOrDefault(t.getStatus(), TaskStatus.PENDING).name());
            item.put("category", t.getCategoryId() != null ? categoryNames.getOrDefault(t.getCategoryId(), t.getCategoryId()) : null);
            item.put("isUrgent", t.getIsUrgent());
            item.put("dueDate", t.getDueDate());
            return item;
        }).toList();
    }

    private Map<String, Object> formatTaskBrief(SyncedTask t, Map<String, String> categoryNames) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", t.getId());
        item.put("title", t.getTitle());
        item.put("status", TaskStatus.fromWireValueOrDefault(t.getStatus(), TaskStatus.PENDING).name());
        item.put("category", t.getCategoryId() != null ? categoryNames.getOrDefault(t.getCategoryId(), t.getCategoryId()) : null);
        item.put("isUrgent", t.getIsUrgent());
        item.put("dueDate", t.getDueDate());
        return item;
    }
}
