package com.nextthing.auth.knowledge;

public class KnowledgeVectorStoreException extends RuntimeException {
    public enum Kind {
        TRANSIENT_UPSTREAM,
        PERMANENT_UPSTREAM,
        INVALID_RESPONSE,
        INTERRUPTED
    }

    private final Kind kind;
    private final String operation;
    private final int attempts;

    public KnowledgeVectorStoreException(
            Kind kind,
            String operation,
            int attempts,
            Throwable cause
    ) {
        super("Knowledge vector store operation failed: " + operation, cause);
        this.kind = kind;
        this.operation = operation;
        this.attempts = attempts;
    }

    public Kind kind() {
        return kind;
    }

    public String operation() {
        return operation;
    }

    public int attempts() {
        return attempts;
    }

    public boolean retryable() {
        return kind == Kind.TRANSIENT_UPSTREAM;
    }
}
