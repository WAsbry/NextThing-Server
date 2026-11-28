package com.nextthing.auth.knowledge;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class KnowledgeChunkerTest {
    private final KnowledgeChunker chunker = new KnowledgeChunker();

    @Test
    void splitsLongChineseTextAtSemanticBoundariesWithStableOverlapAndHashes() {
        String paragraph = "这是一个用于验证中文知识分块的句子。".repeat(80);

        var first = chunker.split(paragraph);
        var second = chunker.split(paragraph);

        assertTrue(first.size() > 1);
        assertEquals(first, second);
        assertEquals(0, first.get(0).index());
        assertTrue(first.stream().allMatch(chunk -> chunk.content().length() <= KnowledgeChunker.MAX_CHARS));
        assertTrue(first.stream().allMatch(chunk -> chunk.contentHash().matches("[0-9a-f]{64}")));
        for (int index = 1; index < first.size(); index++) {
            String previous = first.get(index - 1).content();
            String current = first.get(index).content();
            String overlapProbe = previous.substring(Math.max(0, previous.length() - 20));
            assertTrue(current.contains(overlapProbe));
        }
    }

    @Test
    void blankContentProducesNoChunks() {
        assertTrue(chunker.split(" \n ").isEmpty());
        assertTrue(chunker.split(null).isEmpty());
    }
}
