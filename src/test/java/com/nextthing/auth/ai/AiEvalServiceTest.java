package com.nextthing.auth.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AiEvalServiceTest {

    @Test
    void exposesThirtyValidatedCasesAcrossAllCategories() {
        AiEvalService service = new AiEvalService(mock(AiRunService.class), new ObjectMapper());

        assertEquals(30, service.listCases().size());
        assertEquals(4, service.listCases().stream().map(AiEvalService.EvalCaseView::category).distinct().count());
    }

    @Test
    void passesFixedCaseWhenToolTraceAndRunOutcomeMatch() {
        AiRunService runService = mock(AiRunService.class);
        when(runService.getRun(7L, "run-1")).thenReturn(completedRun("run-1", 1));
        when(runService.listEvents(7L, "run-1", 0, 200)).thenReturn(List.of(
                event(1, "EVAL_CASE_ATTACHED", "{\"caseId\":\"task_stats\"}"),
                event(2, "TOOL_CALL", "{\"callId\":\"call-1\",\"toolName\":\"getTaskStats\"}"),
                event(3, "TOOL_RESULT", "{\"callId\":\"call-1\",\"toolName\":\"getTaskStats\"}"),
                event(4, "TEXT_DELTA", "{\"text\":\"共 0 条任务\"}")
        ));

        AiEvalService.EvalResult result = new AiEvalService(runService, new ObjectMapper())
                .evaluate(7L, "task_stats", "run-1");

        assertTrue(result.ready());
        assertTrue(result.passed());
    }

    @Test
    void failsWhenToolResultCannotBeCorrelated() {
        AiRunService runService = mock(AiRunService.class);
        when(runService.getRun(7L, "run-2")).thenReturn(completedRun("run-2", 1));
        when(runService.listEvents(7L, "run-2", 0, 200)).thenReturn(List.of(
                event(1, "EVAL_CASE_ATTACHED", "{\"caseId\":\"task_stats\"}"),
                event(2, "TOOL_CALL", "{\"callId\":\"call-1\",\"toolName\":\"getTaskStats\"}"),
                event(3, "TOOL_RESULT", "{\"callId\":\"another-call\",\"toolName\":\"getTaskStats\"}"),
                event(4, "TEXT_DELTA", "{\"text\":\"done\"}")
        ));

        AiEvalService.EvalResult result = new AiEvalService(runService, new ObjectMapper())
                .evaluate(7L, "task_stats", "run-2");

        assertFalse(result.passed());
        assertTrue(result.checks().stream()
                .anyMatch(check -> check.name().equals("tool_results_correlated") && !check.passed()));
    }

    private AiRunService.RunView completedRun(String runId, int toolCalls) {
        return new AiRunService.RunView(
                runId, "eval-session", AiRunService.RunStatus.COMPLETED, null,
                "trace-1", "deepseek-v4-flash", "assistant-v1", 100L,
                toolCalls, 10, 1L, 2L, 3L, 3L
        );
    }

    private AiRunService.RunEventView event(long sequence, String type, String payload) {
        return new AiRunService.RunEventView(
                "event-" + sequence, sequence, type, payload, sequence
        );
    }
}
