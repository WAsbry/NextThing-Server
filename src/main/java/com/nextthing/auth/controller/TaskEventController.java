package com.nextthing.auth.controller;

import com.nextthing.auth.task.TaskEventService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/task-events")
public class TaskEventController {
    private final TaskEventService taskEventService;

    public TaskEventController(TaskEventService taskEventService) {
        this.taskEventService = taskEventService;
    }

    @GetMapping
    public ResponseEntity<List<TaskEventService.TaskEventView>> list(
            @RequestParam(required = false) String taskId,
            @RequestParam(defaultValue = "0") long after,
            @RequestParam(defaultValue = "100") int limit) {
        long userId = (Long) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        return ResponseEntity.ok(taskEventService.list(userId, taskId, after, limit));
    }
}
