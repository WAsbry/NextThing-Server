package com.nextthing.auth.task;

import java.util.List;
import java.util.Locale;

public enum TaskStatus {
    PENDING,
    COMPLETED,
    DELAYED,
    OVERDUE,
    CANCELLED;

    private static final List<String> COMPLETED_STORAGE_VALUES = List.of("COMPLETED", "DONE");

    public static TaskStatus fromWireValue(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("task status must not be blank");
        }
        return switch (value.trim().toUpperCase(Locale.ROOT)) {
            case "TODO", "IN_PROGRESS" -> PENDING;
            case "DONE" -> COMPLETED;
            case "PENDING" -> PENDING;
            case "COMPLETED" -> COMPLETED;
            case "DELAYED" -> DELAYED;
            case "OVERDUE" -> OVERDUE;
            case "CANCELLED" -> CANCELLED;
            default -> throw new IllegalArgumentException("unsupported task status: " + value);
        };
    }

    public static TaskStatus fromWireValueOrDefault(String value, TaskStatus defaultStatus) {
        return value == null || value.isBlank() ? defaultStatus : fromWireValue(value);
    }

    public static String normalize(String value) {
        return fromWireValue(value).name();
    }

    public static boolean matches(String storedValue, TaskStatus expected) {
        return fromWireValueOrDefault(storedValue, PENDING) == expected;
    }

    public static boolean isCompleted(String value) {
        return matches(value, COMPLETED);
    }

    public static boolean isActionable(String value) {
        TaskStatus status = fromWireValueOrDefault(value, PENDING);
        return status == PENDING || status == DELAYED || status == OVERDUE;
    }

    public static List<String> completedStorageValues() {
        return COMPLETED_STORAGE_VALUES;
    }
}
