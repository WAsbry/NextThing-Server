package com.nextthing.auth.repository;

import com.nextthing.auth.entity.AiEvalBatchRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AiEvalBatchRecordRepository extends JpaRepository<AiEvalBatchRecord, String> {
    Optional<AiEvalBatchRecord> findByIdAndUserId(String id, String userId);
    List<AiEvalBatchRecord> findTop20ByUserIdOrderByCreatedAtDesc(String userId);
}
