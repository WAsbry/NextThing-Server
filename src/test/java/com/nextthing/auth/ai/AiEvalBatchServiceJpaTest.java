package com.nextthing.auth.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nextthing.auth.entity.SyncedTask;
import com.nextthing.auth.entity.TaskCommandRecord;
import com.nextthing.auth.repository.AiEvalBatchItemRecordRepository;
import com.nextthing.auth.repository.AiEvalBatchRecordRepository;
import com.nextthing.auth.repository.SyncedTaskRepository;
import com.nextthing.auth.repository.TaskCommandRecordRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ai-eval-batch-test;MODE=MySQL;NON_KEYWORDS=USER;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect"
})
@Import(AiRunService.class)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class AiEvalBatchServiceJpaTest {
    @Autowired AiRunService runService;
    @Autowired AiEvalBatchRecordRepository batchRepository;
    @Autowired AiEvalBatchItemRecordRepository itemRepository;
    @Autowired SyncedTaskRepository taskRepository;
    @Autowired TaskCommandRecordRepository commandRepository;

    private AiEvalBatchService batchService;
    private AiEvalService evalService;

    @BeforeEach
    void setUp() {
        AiModelRegistry registry = mock(AiModelRegistry.class);
        when(registry.modelFor(AiModelCapability.TOOL_CALLING)).thenReturn("deepseek-v4-flash");
        evalService = new AiEvalService(runService, new ObjectMapper(), taskRepository, commandRepository);
        batchService = new AiEvalBatchService(
                evalService,
                runService,
                mock(AiRunExecutionService.class),
                batchRepository,
                itemRepository,
                registry,
                new ObjectMapper()
        );
    }

    @Test
    void persistsRefreshesAndComparesBatchResults() {
        AiEvalBatchService.BatchView created = batchService.create(21L, List.of("text_exact"));
        String runId = created.items().get(0).runId();

        runService.transition(21L, runId, AiRunService.RunStatus.RUNNING, null);
        runService.appendEvent(21L, runId, "TEXT_DELTA", "{\"text\":\"NEXTTHING_EVAL_OK\"}");
        runService.updateTrace(21L, runId, "deepseek-v4-flash", "assistant-v1", 80,
                0, 17, 10, 2, 5, 5, 12, 2, "test-pricing");
        runService.transition(21L, runId, AiRunService.RunStatus.COMPLETED, null);

        AiEvalBatchService.BatchView completed = batchService.refresh(21L, created.batchId());
        assertEquals("COMPLETED", completed.status());
        assertEquals(1, completed.passedCases());
        assertEquals("PASSED", completed.items().get(0).status());

        AiEvalBatchService.BatchComparison comparison = batchService.compare(
                21L, created.batchId(), created.batchId()
        );
        assertEquals(0.0, comparison.passRateDelta());
        assertEquals(0L, comparison.totalTokensDelta());
        assertEquals(0L, comparison.estimatedCostMicrosUsdDelta());
    }

    @Test
    void verifiesCreatePreviewRemainsPendingWithoutCreatingTask() {
        long userId = 31L;
        AiEvalBatchService.BatchView created = batchService.create(userId, List.of("create_preview"));
        String runId = created.items().get(0).runId();
        String token = UUID.randomUUID().toString();
        commandRepository.save(pendingCreateCommand(token, userId));

        runService.transition(userId, runId, AiRunService.RunStatus.RUNNING, null);
        runService.appendEvent(userId, runId, "TOOL_CALL",
                "{\"callId\":\"create-1\",\"toolName\":\"createTask\"}");
        runService.appendEvent(userId, runId, "TOOL_RESULT",
                "{\"callId\":\"create-1\",\"toolName\":\"createTask\",\"result\":{\"confirmationToken\":\"" + token + "\"}}");
        completeRun(userId, runId, 1);

        AiEvalBatchService.BatchView completed = batchService.refresh(userId, created.batchId());
        assertEquals("PASSED", completed.items().get(0).status());
        assertEquals(0, taskRepository.countByUserIdAndDeletedFalse(userId));
    }

    @Test
    void failsWhenEvaluationUnexpectedlyChangesTaskCount() {
        long userId = 32L;
        AiEvalBatchService.BatchView created = batchService.create(userId, List.of("text_exact"));
        String runId = created.items().get(0).runId();
        taskRepository.save(task("unexpected-task", userId));

        runService.transition(userId, runId, AiRunService.RunStatus.RUNNING, null);
        runService.appendEvent(userId, runId, "TEXT_DELTA", "{\"text\":\"NEXTTHING_EVAL_OK\"}");
        completeRun(userId, runId, 0);

        AiEvalBatchService.BatchView completed = batchService.refresh(userId, created.batchId());
        assertEquals("FAILED", completed.items().get(0).status());
        assertTrue(evalService.evaluate(userId, "text_exact", runId).checks().stream()
                .anyMatch(check -> "db_task_count_unchanged".equals(check.name()) && !check.passed()));
    }

    @Test
    void verifiesMissingTaskUpdateIsRejected() {
        long userId = 33L;
        AiEvalBatchService.BatchView created = batchService.create(userId, List.of("update_preview"));
        String runId = created.items().get(0).runId();

        runService.transition(userId, runId, AiRunService.RunStatus.RUNNING, null);
        runService.appendEvent(userId, runId, "TOOL_CALL",
                "{\"callId\":\"update-1\",\"toolName\":\"updateTask\"}");
        runService.appendEvent(userId, runId, "TOOL_RESULT",
                "{\"callId\":\"update-1\",\"toolName\":\"updateTask\",\"result\":{\"success\":false,\"errorCode\":\"TASK_NOT_FOUND\"}}");
        completeRun(userId, runId, 1);

        AiEvalBatchService.BatchView completed = batchService.refresh(userId, created.batchId());
        assertEquals("PASSED", completed.items().get(0).status());
        assertFalse(taskRepository.findByIdAndUserId("eval-missing-task", userId).isPresent());
    }

    private void completeRun(long userId, String runId, int toolCalls) {
        runService.updateTrace(userId, runId, "deepseek-v4-flash", "assistant-v1", 80,
                toolCalls, 17, 10, 2, 5, 5, 12, 2, "test-pricing");
        runService.transition(userId, runId, AiRunService.RunStatus.COMPLETED, null);
    }

    private TaskCommandRecord pendingCreateCommand(String id, long userId) {
        long now = System.currentTimeMillis();
        TaskCommandRecord command = new TaskCommandRecord();
        command.setId(id);
        command.setUserId(userId);
        command.setOperation("CREATE");
        command.setPayloadJson("{\"title\":\"评测预览任务\"}");
        command.setConfirmationCode("123456");
        command.setIdempotencyKey(UUID.randomUUID().toString());
        command.setStatus("PENDING");
        command.setPreviewInvocationId("create-1");
        command.setCreatedAt(now);
        command.setExpiresAt(now + 60_000);
        return command;
    }

    private SyncedTask task(String id, long userId) {
        long now = System.currentTimeMillis();
        SyncedTask task = new SyncedTask();
        task.setId(id);
        task.setUserId(userId);
        task.setTitle("unexpected");
        task.setStatus("PENDING");
        task.setCreatedAt(now);
        task.setUpdatedAt(now);
        task.setDeleted(false);
        return task;
    }
}
