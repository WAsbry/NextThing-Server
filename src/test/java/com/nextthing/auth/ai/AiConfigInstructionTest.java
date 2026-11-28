package com.nextthing.auth.ai;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class AiConfigInstructionTest {

    @Test
    void requiresEveryExactConfirmationToUseServerSideIdempotency() {
        String instruction = AiConfig.buildSystemInstruction();

        assertTrue(instruction.contains("包括重复确认"));
        assertTrue(instruction.contains("由服务端判断首次提交或幂等重放"));
        assertTrue(instruction.contains("不得只根据会话记忆自行判断"));
    }

    @Test
    void doesNotRefuseAuthenticatedEvidenceBecauseOfSensitiveWordingAlone() {
        String instruction = AiConfig.buildSystemInstruction();

        assertTrue(instruction.contains("authenticated user"));
        assertTrue(instruction.contains("recovery code"));
        assertTrue(instruction.contains("Do not refuse, hide, or question"));
    }
}
