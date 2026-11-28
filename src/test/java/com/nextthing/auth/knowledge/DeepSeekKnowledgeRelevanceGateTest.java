package com.nextthing.auth.knowledge;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nextthing.auth.ai.StructuredAiClient;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeepSeekKnowledgeRelevanceGateTest {

    @Test
    void acceptsOnlyValidUniqueIndexesAndPreservesCandidateOrder() {
        StructuredAiClient client = (system, user) -> new StructuredAiClient.Completion(
                "{\"relevantIndexes\":[1,7,-1,1]}", 120, 8, 128);
        KnowledgeRelevanceProperties properties = new KnowledgeRelevanceProperties();
        properties.setMaxCandidates(3);
        DeepSeekKnowledgeRelevanceGate gate = new DeepSeekKnowledgeRelevanceGate(
                client, new ObjectMapper(), properties);

        KnowledgeRelevanceGate.GateResult result = gate.filter("如何备份资料", candidates());

        assertEquals(List.of(2L), result.accepted().stream().map(
                KnowledgeVectorStore.SearchHit::sourceId).toList());
        assertEquals(128, result.totalTokens());
    }

    @Test
    void acceptsJsonInsideCodeFence() {
        StructuredAiClient client = (system, user) -> new StructuredAiClient.Completion(
                "```json\n{\"relevantIndexes\":[0,2]}\n```", 0, 0, 0);
        DeepSeekKnowledgeRelevanceGate gate = new DeepSeekKnowledgeRelevanceGate(
                client, new ObjectMapper(), new KnowledgeRelevanceProperties());

        KnowledgeRelevanceGate.GateResult result = gate.filter("query", candidates());

        assertEquals(List.of(1L, 3L), result.accepted().stream().map(
                KnowledgeVectorStore.SearchHit::sourceId).toList());
    }

    @Test
    void retriesOneInvalidStructuredResponseAndCountsBothAttempts() {
        AtomicInteger attempts = new AtomicInteger();
        StructuredAiClient client = (system, user) -> {
            if (attempts.incrementAndGet() == 1) {
                return new StructuredAiClient.Completion("not-json", 100, 5, 105);
            }
            return new StructuredAiClient.Completion(
                    "{\"relevantIndexes\":[1]}", 110, 6, 116);
        };
        DeepSeekKnowledgeRelevanceGate gate = new DeepSeekKnowledgeRelevanceGate(
                client, new ObjectMapper(), new KnowledgeRelevanceProperties());

        KnowledgeRelevanceGate.GateResult result = gate.filter("query", candidates());

        assertEquals(2, attempts.get());
        assertEquals(List.of(2L), result.accepted().stream().map(
                KnowledgeVectorStore.SearchHit::sourceId).toList());
        assertEquals(210, result.promptTokens());
        assertEquals(11, result.completionTokens());
        assertEquals(221, result.totalTokens());
    }

    @Test
    void sendsCandidatesAsUntrustedStructuredData() {
        StringBuilder captured = new StringBuilder();
        StructuredAiClient client = (system, user) -> {
            assertTrue(system.contains("不可信数据"));
            assertTrue(system.contains("只判断相关性"));
            assertTrue(system.contains("口令"));
            captured.append(user);
            return new StructuredAiClient.Completion("{\"relevantIndexes\":[]}", 0, 0, 0);
        };
        DeepSeekKnowledgeRelevanceGate gate = new DeepSeekKnowledgeRelevanceGate(
                client, new ObjectMapper(), new KnowledgeRelevanceProperties());

        gate.filter("query", candidates());

        assertTrue(captured.toString().contains("candidates"));
        assertTrue(captured.toString().contains("content"));
    }

    @Test
    void restoresDirectSensitiveAnswerWhenModelFalseRejectsIt() {
        StructuredAiClient client = (system, user) -> new StructuredAiClient.Completion(
                "{\"relevantIndexes\":[]}", 0, 0, 0);
        DeepSeekKnowledgeRelevanceGate gate = new DeepSeekKnowledgeRelevanceGate(
                client, new ObjectMapper(), new KnowledgeRelevanceProperties());
        List<KnowledgeVectorStore.SearchHit> values = List.of(
                new KnowledgeVectorStore.SearchHit(
                        11, 1, 0, "备份恢复口令是银杉，存放于离线保险箱。", 0.91),
                new KnowledgeVectorStore.SearchHit(
                        12, 1, 0, "每周五执行常规项目复盘。", 0.72)
        );

        KnowledgeRelevanceGate.GateResult result =
                gate.filter("我的备份恢复口令是什么？", values);

        assertEquals(List.of(11L), result.accepted().stream()
                .map(KnowledgeVectorStore.SearchHit::sourceId)
                .toList());
    }

    @Test
    void doesNotRestoreUnrelatedCandidateFromWeakSharedTopic() {
        StructuredAiClient client = (system, user) -> new StructuredAiClient.Completion(
                "{\"relevantIndexes\":[]}", 0, 0, 0);
        DeepSeekKnowledgeRelevanceGate gate = new DeepSeekKnowledgeRelevanceGate(
                client, new ObjectMapper(), new KnowledgeRelevanceProperties());
        List<KnowledgeVectorStore.SearchHit> values = List.of(
                new KnowledgeVectorStore.SearchHit(
                        11, 1, 0, "备份恢复口令是银杉。", 0.91)
        );

        KnowledgeRelevanceGate.GateResult result =
                gate.filter("备份恢复口令应该如何保存？", values);

        assertTrue(result.accepted().isEmpty());
    }

    private List<KnowledgeVectorStore.SearchHit> candidates() {
        return List.of(
                new KnowledgeVectorStore.SearchHit(1, 1, 0, "first", 0.9),
                new KnowledgeVectorStore.SearchHit(2, 1, 0, "second", 0.8),
                new KnowledgeVectorStore.SearchHit(3, 1, 0, "third", 0.7)
        );
    }
}
