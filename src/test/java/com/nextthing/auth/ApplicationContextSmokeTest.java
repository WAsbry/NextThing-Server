package com.nextthing.auth;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:context-smoke;MODE=MySQL;NON_KEYWORDS=USER;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "jwt.secret=application-context-smoke-test-secret-with-at-least-32-bytes",
        "ai.deepseek.api-key=context-smoke-test-key",
        "ai.deepseek.model=deepseek-v4-flash",
        "spring.task.scheduling.enabled=false"
})
class ApplicationContextSmokeTest {

    @Test
    void contextLoads() {
    }
}
