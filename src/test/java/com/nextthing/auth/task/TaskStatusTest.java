package com.nextthing.auth.task;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TaskStatusTest {

    @Test
    void acceptsAndroidContractValues() {
        for (TaskStatus status : TaskStatus.values()) {
            assertEquals(status, TaskStatus.fromWireValue(status.name()));
        }
    }

    @Test
    void normalizesLegacyAiValues() {
        assertEquals(TaskStatus.PENDING, TaskStatus.fromWireValue("TODO"));
        assertEquals(TaskStatus.PENDING, TaskStatus.fromWireValue("IN_PROGRESS"));
        assertEquals(TaskStatus.COMPLETED, TaskStatus.fromWireValue("DONE"));
    }

    @Test
    void distinguishesActionableAndTerminalStates() {
        assertTrue(TaskStatus.isActionable("PENDING"));
        assertTrue(TaskStatus.isActionable("DELAYED"));
        assertTrue(TaskStatus.isActionable("OVERDUE"));
        assertFalse(TaskStatus.isActionable("COMPLETED"));
        assertFalse(TaskStatus.isActionable("CANCELLED"));
    }
}
