package com.nextthing.auth.knowledge;

import com.nextthing.auth.entity.SyncedTask;
import com.nextthing.auth.repository.KnowledgeIndexOutboxRecordRepository;
import com.nextthing.auth.repository.KnowledgeChunkRecordRepository;
import com.nextthing.auth.repository.KnowledgeSourceRecordRepository;
import com.nextthing.auth.repository.SyncedTaskRepository;
import com.nextthing.auth.repository.TaskReflectionRecordRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:knowledge-data-test;MODE=MySQL;NON_KEYWORDS=USER;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({KnowledgeSourceService.class, TaskReflectionService.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class KnowledgeDataJpaIntegrationTest {

    @Autowired private TaskReflectionService reflectionService;
    @Autowired private KnowledgeSourceService sourceService;
    @Autowired private SyncedTaskRepository taskRepository;
    @Autowired private TaskReflectionRecordRepository reflectionRepository;
    @Autowired private KnowledgeSourceRecordRepository sourceRepository;
    @Autowired private KnowledgeIndexOutboxRecordRepository outboxRepository;
    @Autowired private KnowledgeChunkRecordRepository chunkRepository;

    @BeforeEach
    void resetDatabase() {
        chunkRepository.deleteAll();
        outboxRepository.deleteAll();
        sourceRepository.deleteAll();
        reflectionRepository.deleteAll();
        taskRepository.deleteAll();
    }

    @Test
    void reflectionCreatesOneVersionedKnowledgeSourceAndOutboxMessage() {
        taskRepository.save(task("task-reflection", 11L));
        var command = new TaskReflectionService.CreateReflectionCommand(
                "task-reflection", "DELAY_REASON", "低估了接口联调时间", "reflection-request-1"
        );

        var first = reflectionService.create(11L, command);
        var replay = reflectionService.create(11L, command);

        assertFalse(first.idempotentReplay());
        assertTrue(replay.idempotentReplay());
        assertEquals(first.reflectionId(), replay.reflectionId());
        assertEquals(1, reflectionRepository.count());
        assertEquals(1, sourceRepository.count());
        assertEquals(1, outboxRepository.count());

        var source = sourceRepository.findAll().get(0);
        assertEquals("TASK_REFLECTION", source.getSourceType());
        assertEquals("低估了接口联调时间", source.getContent());
        assertEquals(1L, source.getSourceVersion());
        var outbox = outboxRepository.findAll().get(0);
        assertEquals("UPSERT", outbox.getOperation());
        assertEquals("PENDING", outbox.getStatus());
        assertEquals(source.getSourceId(), outbox.getSourceId());

        assertEquals(1, sourceService.list(11L, "TASK_REFLECTION", 0, 100).size());
        assertTrue(sourceService.list(12L, null, 0, 100).isEmpty());
        assertTrue(reflectionService.list(12L, null, 0, 100).isEmpty());
    }

    @Test
    void reflectionRejectsTaskOwnedByAnotherUser() {
        taskRepository.save(task("private-task", 21L));
        var command = new TaskReflectionService.CreateReflectionCommand(
                "private-task", "GENERAL_REVIEW", "不应跨用户写入", "cross-user-request"
        );

        assertThrows(ResponseStatusException.class, () -> reflectionService.create(22L, command));
        assertEquals(0, reflectionRepository.count());
        assertEquals(0, sourceRepository.count());
        assertEquals(0, outboxRepository.count());
    }

    private SyncedTask task(String id, long userId) {
        SyncedTask task = new SyncedTask();
        task.setId(id);
        task.setUserId(userId);
        task.setTitle("服务端 AI 复盘");
        task.setDescription("梳理数据事件层");
        task.setCategoryId("work");
        task.setStatus("PENDING");
        task.setCreatedAt(1L);
        task.setUpdatedAt(1L);
        task.setDeleted(false);
        return task;
    }
}
