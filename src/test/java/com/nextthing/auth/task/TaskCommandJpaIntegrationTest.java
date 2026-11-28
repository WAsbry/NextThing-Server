package com.nextthing.auth.task;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nextthing.auth.entity.SyncedCategory;
import com.nextthing.auth.entity.SyncedTask;
import com.nextthing.auth.entity.TaskCommandRecord;
import com.nextthing.auth.repository.SyncedCategoryRepository;
import com.nextthing.auth.repository.SyncedTaskRepository;
import com.nextthing.auth.repository.TaskCommandRecordRepository;
import com.nextthing.auth.repository.TaskEventRecordRepository;
import com.nextthing.auth.repository.KnowledgeIndexOutboxRecordRepository;
import com.nextthing.auth.repository.KnowledgeSourceRecordRepository;
import com.nextthing.auth.knowledge.KnowledgeSourceService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:task-command-test;MODE=MySQL;NON_KEYWORDS=USER;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({TaskCommandService.class, TaskEventService.class, KnowledgeSourceService.class,
        TaskCommandJpaIntegrationTest.TestConfig.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class TaskCommandJpaIntegrationTest {

    @Autowired
    private TaskCommandService commandService;

    @Autowired
    private SyncedTaskRepository taskRepository;

    @Autowired
    private SyncedCategoryRepository categoryRepository;

    @Autowired
    private TaskCommandRecordRepository commandRepository;

    @Autowired
    private TaskEventRecordRepository eventRepository;

    @Autowired
    private TaskEventService taskEventService;

    @Autowired
    private KnowledgeSourceRecordRepository knowledgeSourceRepository;

    @Autowired
    private KnowledgeIndexOutboxRecordRepository outboxRepository;

    @BeforeEach
    void resetDatabase() {
        eventRepository.deleteAll();
        outboxRepository.deleteAll();
        knowledgeSourceRepository.deleteAll();
        commandRepository.deleteAll();
        taskRepository.deleteAll();
        categoryRepository.deleteAll();
    }

    @Test
    void persistedPreviewCommitsExactlyOnce() {
        categoryRepository.save(category());

        TaskCommandService.CommandPreview preview = commandService.previewCreate(
                7L,
                "preview-invocation",
                new TaskCommandService.CreateTaskCommand(
                        "Database-backed command", null, "category-work", null, false, "AI"
                )
        );

        assertEquals(0, taskRepository.count());
        assertEquals(1, commandRepository.count());

        TaskCommandService.CommandCommitResult first = commandService.confirm(
                7L,
                preview.confirmationToken(),
                preview.idempotencyKey(),
                "确认 " + preview.confirmationCode(),
                "confirm-invocation"
        );
        TaskCommandService.CommandCommitResult replay = commandService.confirm(
                7L,
                preview.confirmationToken(),
                preview.idempotencyKey(),
                "确认 " + preview.confirmationCode(),
                "retry-invocation"
        );

        assertTrue(first.success());
        assertFalse(first.idempotentReplay());
        assertTrue(replay.success());
        assertTrue(replay.idempotentReplay());
        assertEquals(first.taskId(), replay.taskId());
        assertEquals(1, taskRepository.count());
        assertEquals(1, eventRepository.count());

        var event = eventRepository.findAll().get(0);
        assertEquals("TASK_CREATED", event.getEventType());
        assertEquals("AI", event.getSource());
        assertEquals(first.taskId(), event.getTaskId());

        TaskCommandRecord record = commandRepository.findById(preview.confirmationToken()).orElseThrow();
        assertEquals("COMMITTED", record.getStatus());
        assertEquals(first.taskId(), record.getResultTaskId());
    }

    @Test
    void syncWritesProduceOrderedUserScopedEvents() {
        categoryRepository.save(category("category-events-8", 8L));
        categoryRepository.save(category("category-events-9", 9L));

        commandService.applySyncTask(8L, syncTask(
                "task-events-8", "Event source", "category-events-8", "PENDING", 100L
        ), null, 1_000L);
        commandService.applySyncTask(8L, syncTask(
                "task-events-8", "Event source", "category-events-8", "COMPLETED", 2_000L
        ), 1_000L, 2_001L);
        commandService.applySyncTask(9L, syncTask(
                "task-events-9", "Other user", "category-events-9", "PENDING", 100L
        ), null, 1_000L);

        var userEvents = taskEventService.list(8L, null, 0L, 100);
        assertEquals(2, userEvents.size());
        assertEquals("TASK_CREATED", userEvents.get(0).type());
        assertEquals("TASK_COMPLETED", userEvents.get(1).type());
        assertEquals("SYNC", userEvents.get(1).source());
        assertEquals("PENDING", userEvents.get(1).before().get("status"));
        assertEquals("COMPLETED", userEvents.get(1).after().get("status"));

        var afterFirst = taskEventService.list(8L, null, userEvents.get(0).eventId(), 100);
        assertEquals(1, afterFirst.size());
        assertEquals(userEvents.get(1).eventId(), afterFirst.get(0).eventId());
        assertTrue(taskEventService.list(8L, "task-events-9", 0L, 100).isEmpty());
        var sources = knowledgeSourceRepository.findAll().stream()
                .filter(source -> source.getUserId() == 8L)
                .toList();
        assertEquals(1, sources.size());
        assertEquals("TASK_DESCRIPTION", sources.get(0).getSourceType());
        assertEquals("event test", sources.get(0).getContent());
        assertEquals(1L, sources.get(0).getSourceVersion());
        assertEquals(2, outboxRepository.count());
    }

    @Test
    void databaseRejectsDuplicateRecurringInstanceForSameUser() {
        taskRepository.saveAndFlush(recurringTask("recurring-a", 7L, "template-1", 1_801_440_000_000L));

        assertThrows(
                DataIntegrityViolationException.class,
                () -> taskRepository.saveAndFlush(
                        recurringTask("recurring-b", 7L, "template-1", 1_801_440_000_000L)
                )
        );
    }

    private Map<String, Object> syncTask(
            String id, String title, String categoryId, String status, long updatedAt
    ) {
        return Map.of(
                "id", id,
                "title", title,
                "description", "event test",
                "categoryId", categoryId,
                "status", status,
                "createdAt", 10L,
                "updatedAt", updatedAt,
                "deleted", false
        );
    }

    private SyncedCategory category() {
        return category("category-work", 7L);
    }

    private SyncedCategory category(String id, long userId) {
        SyncedCategory category = new SyncedCategory();
        category.setId(id);
        category.setUserId(userId);
        category.setName("Work");
        category.setType(0);
        category.setIcon("briefcase");
        category.setColorHex("#42A5F5");
        category.setSortOrder(0);
        category.setCreatedAt(1L);
        category.setUpdatedAt(1L);
        category.setIsEnabled(true);
        category.setDeleted(false);
        return category;
    }

    private SyncedTask recurringTask(String id, long userId, String templateTaskId, long instanceDate) {
        SyncedTask task = new SyncedTask();
        task.setId(id);
        task.setUserId(userId);
        task.setTitle("Recurring instance");
        task.setStatus("PENDING");
        task.setCreatedAt(1L);
        task.setUpdatedAt(1L);
        task.setTemplateTaskId(templateTaskId);
        task.setInstanceDate(instanceDate);
        task.setDeleted(false);
        return task;
    }

    @TestConfiguration
    static class TestConfig {
        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }
    }
}
