package com.nextthing.auth.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

@RestController
@RequestMapping("/api/ai/runs")
public class AiRunController {

    private final AiRunService runService;
    private final AiRunExecutionService executionService;
    private final AiRunSseService sseService;
    private final ObjectMapper objectMapper;

    public AiRunController(
            AiRunService runService,
            AiRunExecutionService executionService,
            AiRunSseService sseService,
            ObjectMapper objectMapper
    ) {
        this.runService = runService;
        this.executionService = executionService;
        this.sseService = sseService;
        this.objectMapper = objectMapper;
    }

    @PostMapping
    public ResponseEntity<?> createRun(@RequestBody CreateRunRequest request) {
        if (request == null || request.message() == null || request.message().isBlank()) {
            return ResponseEntity.badRequest().body(new ErrorResponse("message 不能为空"));
        }
        if (request.message().length() > AiSafetyLimits.MAX_USER_MESSAGE_CHARS) {
            return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                    .body(new ErrorResponse("message 过长"));
        }

        try {
            String sessionId = SessionManager.normalizeClientSessionId(request.sessionId());
            String requestJson = objectMapper.writeValueAsString(new StoredRunRequest(request.message()));
            AiRunService.RunView run = runService.createRun(getUserId(), sessionId, requestJson);
            executionService.submit(getUserId(), run.runId(), sessionId, request.message());
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(run);
        } catch (java.util.concurrent.RejectedExecutionException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(new ErrorResponse("AI 执行队列已满，请稍后重试"));
        } catch (IllegalArgumentException | JsonProcessingException e) {
            return ResponseEntity.badRequest().body(new ErrorResponse(e.getMessage()));
        }
    }

    @GetMapping("/{runId}")
    public ResponseEntity<?> getRun(@PathVariable String runId) {
        try {
            return ResponseEntity.ok(runService.getRun(getUserId(), runId));
        } catch (AiRunService.RunNotFoundException e) {
            return ResponseEntity.notFound().build();
        }
    }

    @GetMapping("/{runId}/events")
    public ResponseEntity<?> listEvents(
            @PathVariable String runId,
            @RequestParam(defaultValue = "0") long after,
            @RequestParam(defaultValue = "100") int limit
    ) {
        try {
            List<AiRunService.RunEventView> events = runService.listEvents(
                    getUserId(), runId, after, limit
            );
            return ResponseEntity.ok(events);
        } catch (AiRunService.RunNotFoundException e) {
            return ResponseEntity.notFound().build();
        }
    }

    @GetMapping(path = "/{runId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(
            @PathVariable String runId,
            @RequestParam(defaultValue = "0") long after,
            @RequestHeader(value = "Last-Event-ID", required = false) String lastEventId,
            HttpServletResponse response
    ) {
        long cursor;
        try {
            cursor = lastEventId == null || lastEventId.isBlank()
                    ? Math.max(0, after)
                    : Math.max(0, Long.parseLong(lastEventId));
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Last-Event-ID 必须是数字");
        }
        try {
            response.setHeader("X-Accel-Buffering", "no");
            response.setHeader("Cache-Control", "no-cache, no-transform");
            return sseService.stream(getUserId(), runId, cursor);
        } catch (AiRunService.RunNotFoundException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    private long getUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return (Long) auth.getPrincipal();
    }

    public record CreateRunRequest(String sessionId, String message) { }
    private record StoredRunRequest(String message) { }
    public record ErrorResponse(String error) { }
}
