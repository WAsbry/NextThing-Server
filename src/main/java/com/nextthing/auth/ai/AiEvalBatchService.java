package com.nextthing.auth.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nextthing.auth.entity.AiEvalBatchItemRecord;
import com.nextthing.auth.entity.AiEvalBatchRecord;
import com.nextthing.auth.repository.AiEvalBatchItemRecordRepository;
import com.nextthing.auth.repository.AiEvalBatchRecordRepository;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class AiEvalBatchService {
    private static final int MAX_BATCH_CASES = 50;

    private final AiEvalService evalService;
    private final AiRunService runService;
    private final AiRunExecutionService executionService;
    private final AiEvalBatchRecordRepository batchRepository;
    private final AiEvalBatchItemRecordRepository itemRepository;
    private final AiModelRegistry modelRegistry;
    private final ObjectMapper objectMapper;

    public AiEvalBatchService(
            AiEvalService evalService,
            AiRunService runService,
            AiRunExecutionService executionService,
            AiEvalBatchRecordRepository batchRepository,
            AiEvalBatchItemRecordRepository itemRepository,
            AiModelRegistry modelRegistry,
            ObjectMapper objectMapper
    ) {
        this.evalService = evalService;
        this.runService = runService;
        this.executionService = executionService;
        this.batchRepository = batchRepository;
        this.itemRepository = itemRepository;
        this.modelRegistry = modelRegistry;
        this.objectMapper = objectMapper;
    }

    public BatchView create(long userId, List<String> requestedCaseIds) {
        List<String> caseIds = normalizedCaseIds(requestedCaseIds);
        long now = Instant.now().toEpochMilli();
        AiEvalBatchRecord batch = new AiEvalBatchRecord();
        batch.setId(UUID.randomUUID().toString());
        batch.setUserId(String.valueOf(userId));
        batch.setStatus("RUNNING");
        batch.setSuiteVersion(caseIds.stream().map(evalService::requireCase)
                .map(AiEvalService.EvalCase::version).distinct().reduce((a, b) -> a + "+" + b).orElse("unknown"));
        batch.setModelName(modelRegistry.modelFor(AiModelCapability.TOOL_CALLING));
        batch.setPromptVersion(AiRunExecutionService.PROMPT_VERSION);
        batch.setTotalCases(caseIds.size());
        batch.setCreatedAt(now);
        batchRepository.save(batch);

        for (String caseId : caseIds) {
            AiEvalService.EvalCase evalCase = evalService.requireCase(caseId);
            try {
                String sessionId = "eval-" + caseId + "-" + UUID.randomUUID();
                String requestJson = objectMapper.writeValueAsString(Map.of(
                        "message", evalCase.prompt(), "evalCaseId", caseId, "evalBatchId", batch.getId()
                ));
                AiRunService.RunView run = runService.createRun(userId, sessionId, requestJson);
                runService.appendEvent(userId, run.runId(), "EVAL_CASE_ATTACHED",
                        objectMapper.writeValueAsString(evalService.attachment(userId, caseId, batch.getId())));
                AiEvalBatchItemRecord item = new AiEvalBatchItemRecord();
                item.setId(UUID.randomUUID().toString());
                item.setBatch(batch);
                item.setCaseId(caseId);
                item.setRunId(run.runId());
                item.setStatus("RUNNING");
                itemRepository.save(item);
                executionService.submitEphemeral(userId, run.runId(), sessionId, evalCase.prompt());
            } catch (Exception ignored) {
                // A failed/rejected Run is surfaced when the batch is refreshed.
            }
        }
        return refresh(userId, batch.getId());
    }

    public List<BatchSummary> list(long userId) {
        return batchRepository.findTop20ByUserIdOrderByCreatedAtDesc(String.valueOf(userId)).stream()
                .map(batch -> summary(refresh(userId, batch.getId())))
                .toList();
    }

    public BatchView refresh(long userId, String batchId) {
        AiEvalBatchRecord batch = ownedBatch(userId, batchId);
        List<AiEvalBatchItemRecord> items = itemRepository.findByBatch_IdOrderByCaseId(batchId);
        long now = Instant.now().toEpochMilli();
        for (AiEvalBatchItemRecord item : items) {
            if (!"RUNNING".equals(item.getStatus())) continue;
            AiRunService.RunView run = runService.getRun(userId, item.getRunId());
            if (run.status().isTerminal()) {
                AiEvalService.EvalResult result = evalService.evaluate(userId, item.getCaseId(), item.getRunId());
                item.setPassed(result.passed());
                item.setStatus(result.passed() ? "PASSED" : "FAILED");
                item.setEvaluatedAt(now);
                itemRepository.save(item);
            }
        }
        boolean complete = items.size() == batch.getTotalCases()
                && items.stream().noneMatch(item -> "RUNNING".equals(item.getStatus()));
        if (complete && !"COMPLETED".equals(batch.getStatus())) {
            batch.setStatus("COMPLETED");
            batch.setCompletedAt(now);
            batchRepository.save(batch);
        }
        return view(userId, batch, items);
    }

    public BatchComparison compare(long userId, String baselineId, String candidateId) {
        BatchMetrics baseline = metrics(refresh(userId, baselineId));
        BatchMetrics candidate = metrics(refresh(userId, candidateId));
        return new BatchComparison(
                baseline, candidate,
                candidate.passRate() - baseline.passRate(),
                candidate.averageLatencyMs() - baseline.averageLatencyMs(),
                candidate.totalTokens() - baseline.totalTokens(),
                candidate.estimatedCostMicrosUsd() - baseline.estimatedCostMicrosUsd()
        );
    }

    private List<String> normalizedCaseIds(List<String> requested) {
        List<String> source = requested == null || requested.isEmpty()
                ? evalService.listCases().stream().map(AiEvalService.EvalCaseView::id).toList()
                : requested;
        Set<String> unique = new LinkedHashSet<>(source);
        if (unique.isEmpty() || unique.size() > MAX_BATCH_CASES) throw new IllegalArgumentException("invalid batch size");
        unique.forEach(evalService::requireCase);
        return List.copyOf(unique);
    }

    private AiEvalBatchRecord ownedBatch(long userId, String batchId) {
        return batchRepository.findByIdAndUserId(batchId, String.valueOf(userId))
                .orElseThrow(BatchNotFoundException::new);
    }

    private BatchView view(long userId, AiEvalBatchRecord batch, List<AiEvalBatchItemRecord> items) {
        List<BatchItemView> itemViews = new ArrayList<>();
        for (AiEvalBatchItemRecord item : items) {
            AiRunService.RunView run = runService.getRun(userId, item.getRunId());
            itemViews.add(new BatchItemView(
                    item.getCaseId(), item.getRunId(), item.getStatus(), item.getPassed(),
                    run.latencyMs(), run.totalTokenCount(), run.estimatedCostMicrosUsd()
            ));
        }
        long passed = items.stream().filter(item -> Boolean.TRUE.equals(item.getPassed())).count();
        long failed = items.stream().filter(item -> Boolean.FALSE.equals(item.getPassed())).count();
        return new BatchView(
                batch.getId(), batch.getStatus(), batch.getSuiteVersion(), batch.getModelName(),
                batch.getPromptVersion(), batch.getTotalCases(), (int) passed, (int) failed,
                batch.getCreatedAt(), batch.getCompletedAt(), itemViews
        );
    }

    private BatchSummary summary(BatchView batch) {
        return new BatchSummary(batch.batchId(), batch.status(), batch.suiteVersion(), batch.modelName(),
                batch.promptVersion(), batch.totalCases(), batch.passedCases(), batch.failedCases(),
                batch.createdAt(), batch.completedAt());
    }

    private BatchMetrics metrics(BatchView batch) {
        List<BatchItemView> completed = batch.items().stream().filter(i -> !"RUNNING".equals(i.status())).toList();
        double passRate = completed.isEmpty() ? 0 : (double) batch.passedCases() / completed.size();
        double averageLatency = completed.stream().filter(i -> i.latencyMs() != null)
                .mapToLong(BatchItemView::latencyMs).average().orElse(0);
        long totalTokens = completed.stream().mapToLong(BatchItemView::totalTokens).sum();
        long cost = completed.stream().mapToLong(BatchItemView::estimatedCostMicrosUsd).sum();
        return new BatchMetrics(batch.batchId(), batch.modelName(), batch.promptVersion(), batch.status(),
                completed.size(), batch.passedCases(), passRate, averageLatency, totalTokens, cost);
    }

    public record BatchItemView(String caseId, String runId, String status, Boolean passed,
                                Long latencyMs, int totalTokens, long estimatedCostMicrosUsd) { }
    public record BatchView(String batchId, String status, String suiteVersion, String modelName,
                            String promptVersion, int totalCases, int passedCases, int failedCases,
                            long createdAt, Long completedAt, List<BatchItemView> items) { }
    public record BatchSummary(String batchId, String status, String suiteVersion, String modelName,
                               String promptVersion, int totalCases, int passedCases, int failedCases,
                               long createdAt, Long completedAt) { }
    public record BatchMetrics(String batchId, String modelName, String promptVersion, String status,
                               int completedCases, int passedCases, double passRate, double averageLatencyMs,
                               long totalTokens, long estimatedCostMicrosUsd) { }
    public record BatchComparison(BatchMetrics baseline, BatchMetrics candidate, double passRateDelta,
                                  double averageLatencyMsDelta, long totalTokensDelta,
                                  long estimatedCostMicrosUsdDelta) { }
    public static class BatchNotFoundException extends RuntimeException { }
}
