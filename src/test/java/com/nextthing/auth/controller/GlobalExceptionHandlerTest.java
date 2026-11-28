package com.nextthing.auth.controller;

import com.nextthing.auth.knowledge.KnowledgeVectorStoreException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GlobalExceptionHandlerTest {
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void preservesResponseStatusAndReason() {
        ResponseEntity<?> response = handler.handleResponseStatus(
                new ResponseStatusException(HttpStatus.NOT_FOUND, "任务不存在")
        );

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        assertEquals("任务不存在", response.getBody() == null
                ? null
                : ((com.nextthing.auth.dto.AuthDtos.ApiResponse<?>) response.getBody()).message());
    }

    @Test
    void mapsUnreadableRequestBodyToBadRequest() {
        ResponseEntity<?> response = handler.handleUnreadableMessage(
                new HttpMessageNotReadableException("invalid json")
        );

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals("请求体格式错误", response.getBody() == null
                ? null
                : ((com.nextthing.auth.dto.AuthDtos.ApiResponse<?>) response.getBody()).message());
    }

    @Test
    void mapsTransientVectorFailureToServiceUnavailable() {
        ResponseEntity<?> response = handler.handleKnowledgeVectorStore(
                new KnowledgeVectorStoreException(
                        KnowledgeVectorStoreException.Kind.TRANSIENT_UPSTREAM,
                        "search", 2, new RuntimeException("timeout"))
        );

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode());
        assertEquals("知识检索上游暂时不可用", response.getBody() == null
                ? null
                : ((com.nextthing.auth.dto.AuthDtos.ApiResponse<?>) response.getBody()).message());
    }

    @Test
    void mapsPermanentVectorFailureToSafeInternalError() {
        ResponseEntity<?> response = handler.handleKnowledgeVectorStore(
                new KnowledgeVectorStoreException(
                        KnowledgeVectorStoreException.Kind.PERMANENT_UPSTREAM,
                        "search", 1, new RuntimeException("schema details"))
        );

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertEquals("知识检索服务异常", response.getBody() == null
                ? null
                : ((com.nextthing.auth.dto.AuthDtos.ApiResponse<?>) response.getBody()).message());
    }
}
