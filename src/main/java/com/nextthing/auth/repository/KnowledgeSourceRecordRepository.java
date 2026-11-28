package com.nextthing.auth.repository;

import com.nextthing.auth.entity.KnowledgeSourceRecord;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface KnowledgeSourceRecordRepository extends JpaRepository<KnowledgeSourceRecord, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM KnowledgeSourceRecord s WHERE s.sourceId = :sourceId")
    Optional<KnowledgeSourceRecord> findByIdForUpdate(@Param("sourceId") Long sourceId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM KnowledgeSourceRecord s WHERE s.userId = :userId AND s.sourceType = :type AND s.referenceId = :referenceId")
    Optional<KnowledgeSourceRecord> findForUpdate(
            @Param("userId") Long userId,
            @Param("type") String type,
            @Param("referenceId") String referenceId
    );

    List<KnowledgeSourceRecord> findByUserIdAndSourceIdGreaterThanAndDeletedFalseOrderBySourceIdAsc(
            Long userId, Long after, Pageable pageable
    );

    List<KnowledgeSourceRecord> findByUserIdAndSourceTypeAndSourceIdGreaterThanAndDeletedFalseOrderBySourceIdAsc(
            Long userId, String sourceType, Long after, Pageable pageable
    );
}
