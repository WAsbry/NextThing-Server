package com.nextthing.auth.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/ai/evals")
public class AiEvalController {

    private final AiEvalService evalService;
    private final AiRunService runService;
    private final AiRunExecutionService executionService;
    private final ObjectMapper objectMapper;
    private final AiEvalBatchService batchService;

    public AiEvalController(
            AiEvalService evalService,
            AiRunService runService,
            AiRunExecutionService executionService,
            ObjectMapper objectMapper,
            AiEvalBatchService batchService
    ) {
        this.evalService = evalService;
        this.runService = runService;
        this.executionService = executionService;
        this.objectMapper = objectMapper;
        this.batchService = batchService;
    }

    @GetMapping("/cases")
    public ResponseEntity<?> listCases() {
        return ResponseEntity.ok(evalService.listCases());
    }

    @PostMapping("/{caseId}/runs")
    public ResponseEntity<?> createRun(@PathVariable String caseId) {
        try {
            AiEvalService.EvalCase evalCase = evalService.requireCase(caseId);
            long userId = getUserId();
            String sessionId = "eval-" + caseId + "-" + UUID.randomUUID();
            String requestJson = objectMapper.writeValueAsString(Map.of(
                    "message", evalCase.prompt(),
                    "evalCaseId", caseId
            ));
            AiRunService.RunView run = runService.createRun(userId, sessionId, requestJson);
            runService.appendEvent(
                    userId,
                    run.runId(),
                    "EVAL_CASE_ATTACHED",
                    objectMapper.writeValueAsString(evalService.attachment(userId, caseId, null))
            );
            executionService.submitEphemeral(userId, run.runId(), sessionId, evalCase.prompt());
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(run);
        } catch (AiEvalService.EvalCaseNotFoundException e) {
            return ResponseEntity.notFound().build();
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", "无法创建评测 Run"));
        }
    }

    @GetMapping("/{caseId}/runs/{runId}")
    public ResponseEntity<?> evaluate(
            @PathVariable String caseId,
            @PathVariable String runId
    ) {
        try {
            return ResponseEntity.ok(evalService.evaluate(getUserId(), caseId, runId));
        } catch (AiEvalService.EvalCaseNotFoundException | AiRunService.RunNotFoundException e) {
            return ResponseEntity.notFound().build();
        }
    }

    @PostMapping("/batches")
    public ResponseEntity<?> createBatch(@RequestBody(required = false) CreateBatchRequest request) {
        try {
            List<String> caseIds = request == null ? List.of() : request.caseIds();
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(batchService.create(getUserId(), caseIds));
        } catch (AiEvalService.EvalCaseNotFoundException e) {
            return ResponseEntity.badRequest().body(Map.of("error", "包含未知评测用例"));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/batches")
    public ResponseEntity<?> listBatches() {
        return ResponseEntity.ok(batchService.list(getUserId()));
    }

    @GetMapping("/batches/{batchId}")
    public ResponseEntity<?> getBatch(@PathVariable String batchId) {
        try {
            return ResponseEntity.ok(batchService.refresh(getUserId(), batchId));
        } catch (AiEvalBatchService.BatchNotFoundException e) {
            return ResponseEntity.notFound().build();
        }
    }

    @GetMapping("/batches/{baselineId}/compare/{candidateId}")
    public ResponseEntity<?> compareBatches(
            @PathVariable String baselineId,
            @PathVariable String candidateId
    ) {
        try {
            return ResponseEntity.ok(batchService.compare(getUserId(), baselineId, candidateId));
        } catch (AiEvalBatchService.BatchNotFoundException e) {
            return ResponseEntity.notFound().build();
        }
    }

    private long getUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return (Long) auth.getPrincipal();
    }

    public record CreateBatchRequest(List<String> caseIds) { }
}
