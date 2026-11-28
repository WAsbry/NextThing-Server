package com.nextthing.auth.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiRunControllerTest {

    private AiRunService service;
    private AiRunExecutionService executionService;
    private AiRunSseService sseService;
    private AiRunController controller;

    @BeforeEach
    void setUp() {
        service = mock(AiRunService.class);
        executionService = mock(AiRunExecutionService.class);
        sseService = mock(AiRunSseService.class);
        controller = new AiRunController(service, executionService, sseService, new ObjectMapper());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(7L, null, List.of())
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void createsQueuedRunForAuthenticatedUser() {
        AiRunService.RunView view = new AiRunService.RunView(
                "run-1", "assistant-main", AiRunService.RunStatus.QUEUED,
                null, "trace-1", null, null, null, 0, 0,
                1L, null, null, 1L
        );
        when(service.createRun(eq(7L), eq("assistant-main"), anyString())).thenReturn(view);

        ResponseEntity<?> response = controller.createRun(
                new AiRunController.CreateRunRequest("assistant-main", "hello")
        );

        assertEquals(HttpStatus.ACCEPTED, response.getStatusCode());
        assertEquals(view, response.getBody());
        verify(service).createRun(eq(7L), eq("assistant-main"), anyString());
        verify(executionService).submit(7L, "run-1", "assistant-main", "hello");
    }

    @Test
    void hidesMissingOrForeignRunAsNotFound() {
        when(service.getRun(7L, "run-2")).thenThrow(new AiRunService.RunNotFoundException());

        ResponseEntity<?> response = controller.getRun("run-2");

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
    }

    @Test
    void resumesStreamFromLastEventId() {
        org.springframework.web.servlet.mvc.method.annotation.SseEmitter emitter =
                new org.springframework.web.servlet.mvc.method.annotation.SseEmitter();
        when(sseService.stream(7L, "run-3", 12L)).thenReturn(emitter);

        var response = new org.springframework.mock.web.MockHttpServletResponse();
        assertEquals(emitter, controller.stream("run-3", 3L, "12", response));
        assertEquals("no", response.getHeader("X-Accel-Buffering"));
        verify(sseService).stream(7L, "run-3", 12L);
    }
}
