package com.nextthing.auth.controller;

import com.nextthing.auth.knowledge.TaskReflectionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/task-reflections")
public class TaskReflectionController {
    private final TaskReflectionService reflectionService;

    public TaskReflectionController(TaskReflectionService reflectionService) {
        this.reflectionService = reflectionService;
    }

    @PostMapping
    public ResponseEntity<TaskReflectionService.ReflectionView> create(@Valid @RequestBody CreateReflectionRequest request) {
        return ResponseEntity.ok(reflectionService.create(userId(), new TaskReflectionService.CreateReflectionCommand(
                request.taskId(), request.type(), request.content(), request.idempotencyKey())));
    }

    @GetMapping
    public ResponseEntity<List<TaskReflectionService.ReflectionView>> list(
            @RequestParam(required = false) String taskId,
            @RequestParam(defaultValue = "0") long after,
            @RequestParam(defaultValue = "100") int limit) {
        return ResponseEntity.ok(reflectionService.list(userId(), taskId, after, limit));
    }

    private long userId() {
        return (Long) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
    }

    public record CreateReflectionRequest(
            @NotBlank @Size(max = 100) String taskId,
            @NotBlank @Size(max = 32) String type,
            @NotBlank @Size(max = 10_000) String content,
            @NotBlank @Size(max = 100) String idempotencyKey
    ) { }
}
