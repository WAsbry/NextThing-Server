package com.nextthing.auth.repository;

import com.nextthing.auth.entity.AiEvalBatchItemRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AiEvalBatchItemRecordRepository extends JpaRepository<AiEvalBatchItemRecord, String> {
    List<AiEvalBatchItemRecord> findByBatch_IdOrderByCaseId(String batchId);
}
