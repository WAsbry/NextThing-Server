package com.nextthing.auth.controller;

import com.nextthing.auth.knowledge.KnowledgeSourceService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/knowledge-sources")
public class KnowledgeSourceController {
    private final KnowledgeSourceService sourceService;

    public KnowledgeSourceController(KnowledgeSourceService sourceService) {
        this.sourceService = sourceService;
    }

    @GetMapping
    public ResponseEntity<List<KnowledgeSourceService.KnowledgeSourceView>> list(
            @RequestParam(required = false) String type,
            @RequestParam(defaultValue = "0") long after,
            @RequestParam(defaultValue = "100") int limit) {
        long userId = (Long) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        return ResponseEntity.ok(sourceService.list(userId, type, after, limit));
    }
}
