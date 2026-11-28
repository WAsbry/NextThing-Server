package com.nextthing.auth.repository;

import com.nextthing.auth.entity.KnowledgeChunkRecord;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface KnowledgeChunkRecordRepository extends JpaRepository<KnowledgeChunkRecord, Long> {
    List<KnowledgeChunkRecord> findBySourceIdOrderByChunkIndexAsc(Long sourceId);

    @Modifying
    @Query("DELETE FROM KnowledgeChunkRecord c WHERE c.sourceId = :sourceId")
    int deleteBySourceId(@Param("sourceId") Long sourceId);
}
