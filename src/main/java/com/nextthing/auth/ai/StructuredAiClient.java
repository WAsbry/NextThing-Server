package com.nextthing.auth.ai;

public interface StructuredAiClient {
    Completion completeJson(String systemInstruction, String userMessage);

    record Completion(String text, long promptTokens, long completionTokens, long totalTokens) {}
}
