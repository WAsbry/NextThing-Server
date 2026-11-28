package com.nextthing.auth.controller;

import com.nextthing.auth.knowledge.KnowledgeVectorStore;
import com.nextthing.auth.knowledge.KnowledgeRetrievalService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/knowledge-search")
public class KnowledgeSearchController {
    private final KnowledgeVectorStore vectorStore;
    private final KnowledgeRetrievalService retrievalService;

    public KnowledgeSearchController(
            KnowledgeVectorStore vectorStore,
            KnowledgeRetrievalService retrievalService
    ) {
        this.vectorStore = vectorStore;
        this.retrievalService = retrievalService;
    }

    @GetMapping
    public ResponseEntity<List<KnowledgeVectorStore.SearchHit>> search(
            @RequestParam String query,
            @RequestParam(defaultValue = "5") int limit
    ) {
        long userId = (Long) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        return ResponseEntity.ok(vectorStore.search(userId, query, limit));
    }

    @GetMapping("/gated")
    public ResponseEntity<KnowledgeRetrievalService.RetrievalResult> gatedSearch(
            @RequestParam String query,
            @RequestParam(defaultValue = "3") int limit
    ) {
        long userId = (Long) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        return ResponseEntity.ok(retrievalService.retrieve(userId, query, limit));
    }
}
