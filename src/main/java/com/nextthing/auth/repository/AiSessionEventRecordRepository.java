package com.nextthing.auth.repository;

import com.nextthing.auth.entity.AiSessionEventRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface AiSessionEventRecordRepository extends JpaRepository<AiSessionEventRecord, String> {

    List<AiSessionEventRecord> findBySession_IdOrderByEventSequenceAsc(String sessionRowId);

    Optional<AiSessionEventRecord> findBySession_IdAndEventId(String sessionRowId, String eventId);

    Optional<AiSessionEventRecord> findTopBySession_IdOrderByEventSequenceDesc(String sessionRowId);

    void deleteBySession_Id(String sessionRowId);
}
