package com.nextthing.auth.repository;

import com.nextthing.auth.entity.TaskReflectionRecord;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface TaskReflectionRecordRepository extends JpaRepository<TaskReflectionRecord, Long> {
    Optional<TaskReflectionRecord> findByUserIdAndIdempotencyKey(Long userId, String idempotencyKey);
    List<TaskReflectionRecord> findByUserIdAndReflectionIdGreaterThanOrderByReflectionIdAsc(
            Long userId, Long after, Pageable pageable
    );
    List<TaskReflectionRecord> findByUserIdAndTaskIdAndReflectionIdGreaterThanOrderByReflectionIdAsc(
            Long userId, String taskId, Long after, Pageable pageable
    );
}
