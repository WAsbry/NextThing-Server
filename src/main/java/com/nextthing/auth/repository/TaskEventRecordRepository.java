package com.nextthing.auth.repository;

import com.nextthing.auth.entity.TaskEventRecord;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TaskEventRecordRepository extends JpaRepository<TaskEventRecord, Long> {
    boolean existsByUserIdAndIdempotencyKey(Long userId, String idempotencyKey);

    List<TaskEventRecord> findByUserIdAndEventIdGreaterThanOrderByEventIdAsc(
            Long userId, Long afterEventId, Pageable pageable
    );

    List<TaskEventRecord> findByUserIdAndTaskIdAndEventIdGreaterThanOrderByEventIdAsc(
            Long userId, String taskId, Long afterEventId, Pageable pageable
    );
}
