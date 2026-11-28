package com.nextthing.auth.controller;

import com.nextthing.auth.dto.AuthDtos;
import com.nextthing.auth.service.SyncService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/sync")
public class SyncController {

    private final SyncService syncService;

    public SyncController(SyncService syncService) {
        this.syncService = syncService;
    }

    private Long getUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return (Long) auth.getPrincipal();
    }

    @PostMapping("/tasks")
    public ResponseEntity<Map<String, Object>> syncTasks(@RequestBody Map<String, Object> request) {
        Long userId = getUserId();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> tasks = (List<Map<String, Object>>) request.getOrDefault("tasks", List.of());
        Long lastSyncTimestamp = toLong(request.get("lastSyncTimestamp"));
        return ResponseEntity.ok(syncService.syncTasks(userId, tasks, lastSyncTimestamp));
    }

    @GetMapping("/tasks")
    public ResponseEntity<Map<String, Object>> fetchTaskUpdates(
            @RequestParam(required = false) Long lastSyncTimestamp) {
        Long userId = getUserId();
        return ResponseEntity.ok(syncService.fetchTaskUpdates(userId, lastSyncTimestamp));
    }

    @PostMapping("/tasks/upload")
    public ResponseEntity<Map<String, Object>> uploadTasks(@RequestBody Map<String, Object> request) {
        Long userId = getUserId();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> tasks = (List<Map<String, Object>>) request.getOrDefault("tasks", List.of());
        Long lastSyncTimestamp = toLong(request.get("lastSyncTimestamp"));
        return ResponseEntity.ok(syncService.syncTasks(userId, tasks, lastSyncTimestamp));
    }

    @PostMapping("/categories")
    public ResponseEntity<Map<String, Object>> syncCategories(@RequestBody Map<String, Object> request) {
        Long userId = getUserId();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> categories = (List<Map<String, Object>>) request.getOrDefault("categories", List.of());
        Long lastSyncTimestamp = toLong(request.get("lastSyncTimestamp"));
        return ResponseEntity.ok(syncService.syncCategories(userId, categories, lastSyncTimestamp));
    }

    @GetMapping("/categories")
    public ResponseEntity<Map<String, Object>> fetchCategoryUpdates(
            @RequestParam(required = false) Long lastSyncTimestamp) {
        Long userId = getUserId();
        return ResponseEntity.ok(syncService.fetchCategoryUpdates(userId, lastSyncTimestamp));
    }

    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> getSyncStatus(
            @RequestParam(required = false) Long lastSyncTimestamp) {
        Long userId = getUserId();
        return ResponseEntity.ok(syncService.getSyncStatus(userId, lastSyncTimestamp));
    }

    @PostMapping("/conflicts/resolve/server")
    public ResponseEntity<Map<String, Object>> resolveConflictUseServer(
            @RequestParam String taskId) {
        Long userId = getUserId();
        return ResponseEntity.ok(syncService.resolveConflictUseServer(userId, taskId));
    }

    @PostMapping("/conflicts/resolve/local")
    public ResponseEntity<Map<String, Object>> resolveConflictUseLocal(
            @RequestParam String taskId,
            @RequestBody Map<String, Object> localTask) {
        Long userId = getUserId();
        return ResponseEntity.ok(syncService.resolveConflictUseLocal(userId, taskId, localTask));
    }

    @GetMapping("/full")
    public ResponseEntity<Map<String, Object>> fullSync() {
        Long userId = getUserId();
        return ResponseEntity.ok(syncService.fullSync(userId));
    }

    private Long toLong(Object val) {
        if (val instanceof Number) return ((Number) val).longValue();
        return null;
    }
}
