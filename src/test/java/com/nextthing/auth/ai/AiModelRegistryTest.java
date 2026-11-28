package com.nextthing.auth.ai;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AiModelRegistryTest {

    @Test
    void usesFlashModelForEveryCapabilityByDefault() {
        AiProperties properties = new AiProperties();
        AiModelRegistry registry = new AiModelRegistry(properties);

        for (AiModelCapability capability : AiModelCapability.values()) {
            assertEquals("deepseek-v4-flash", registry.modelFor(capability));
        }
    }

    @Test
    void supportsCapabilitySpecificOverrides() {
        AiProperties properties = new AiProperties();
        properties.getModels().setReasoning("deepseek-v4-pro");
        AiModelRegistry registry = new AiModelRegistry(properties);

        assertEquals("deepseek-v4-pro", registry.modelFor(AiModelCapability.REASONING));
        assertEquals("deepseek-v4-flash", registry.modelFor(AiModelCapability.TOOL_CALLING));
    }
}
