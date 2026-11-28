package com.nextthing.auth.ai;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecurityConfigurationTest {

    @Test
    void productionCredentialsHaveNoRunnableDefaults() throws IOException {
        try (InputStream input = getClass().getResourceAsStream("/application.yml")) {
            assertNotNull(input);
            String yaml = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(yaml.contains("password: ${DB_PASSWORD}"));
            assertTrue(yaml.contains("secret: ${JWT_SECRET}"));
            assertTrue(yaml.contains("api-key: ${DEEPSEEK_API_KEY:}"));
        }
    }
}
