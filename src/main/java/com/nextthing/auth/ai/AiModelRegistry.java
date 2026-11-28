package com.nextthing.auth.ai;

import org.springframework.stereotype.Component;

@Component
public class AiModelRegistry {

    private final AiProperties properties;

    public AiModelRegistry(AiProperties properties) {
        this.properties = properties;
    }

    public String modelFor(AiModelCapability capability) {
        AiProperties.Models models = properties.getModels();
        String override = switch (capability) {
            case TEXT -> models.getText();
            case STRUCTURED_OUTPUT -> models.getStructuredOutput();
            case TOOL_CALLING -> models.getToolCalling();
            case REASONING -> models.getReasoning();
        };
        return hasText(override) ? override.trim() : defaultModel();
    }

    private String defaultModel() {
        String model = properties.getDeepseek().getModel();
        if (!hasText(model)) {
            throw new IllegalStateException("ai.deepseek.model must not be blank");
        }
        return model.trim();
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
