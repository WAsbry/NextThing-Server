package com.nextthing.auth.knowledge;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

@Component
public class KnowledgeChunker {
    static final int MAX_CHARS = 800;
    static final int OVERLAP_CHARS = 120;
    private static final int BOUNDARY_WINDOW = 180;

    public List<ChunkDraft> split(String rawContent) {
        String content = normalize(rawContent);
        if (content.isBlank()) return List.of();

        List<ChunkDraft> chunks = new ArrayList<>();
        int start = 0;
        while (start < content.length()) {
            int hardEnd = Math.min(content.length(), start + MAX_CHARS);
            int end = hardEnd == content.length() ? hardEnd : findBoundary(content, start, hardEnd);
            if (end <= start) end = hardEnd;

            String text = content.substring(start, end).trim();
            if (!text.isBlank()) chunks.add(new ChunkDraft(chunks.size(), text, sha256(text)));
            if (end >= content.length()) break;

            int next = Math.max(start + 1, end - OVERLAP_CHARS);
            while (next < end && Character.isWhitespace(content.charAt(next))) next++;
            start = next;
        }
        return List.copyOf(chunks);
    }

    private int findBoundary(String content, int start, int hardEnd) {
        int floor = Math.max(start + 1, hardEnd - BOUNDARY_WINDOW);
        for (int i = hardEnd - 1; i >= floor; i--) {
            char value = content.charAt(i);
            if (value == '\n' || value == '。' || value == '！' || value == '？'
                    || value == '!' || value == '?' || value == '；' || value == ';') {
                return i + 1;
            }
        }
        return hardEnd;
    }

    private String normalize(String value) {
        if (value == null) return "";
        return value.replace("\r\n", "\n").replace('\r', '\n').trim();
    }

    private String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    public record ChunkDraft(int index, String content, String contentHash) { }
}
