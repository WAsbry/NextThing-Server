package com.nextthing.auth.repository;

import com.nextthing.auth.entity.AiRunEventRecord;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AiRunEventRecordRepository extends JpaRepository<AiRunEventRecord, String> {

    List<AiRunEventRecord> findByRun_IdAndEventSequenceGreaterThanOrderByEventSequenceAsc(
            String runId,
            Long afterSequence,
            Pageable pageable
    );

    Optional<AiRunEventRecord> findTopByRun_IdOrderByEventSequenceDesc(String runId);
}
