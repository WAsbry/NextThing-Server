package com.nextthing.auth.repository;

import com.nextthing.auth.entity.KnowledgeIndexOutboxRecord;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface KnowledgeIndexOutboxRecordRepository extends JpaRepository<KnowledgeIndexOutboxRecord, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT o FROM KnowledgeIndexOutboxRecord o
            WHERE o.status IN ('PENDING', 'PROCESSING') AND o.availableAt <= :now
            ORDER BY o.outboxId ASC
            """)
    List<KnowledgeIndexOutboxRecord> findReadyForUpdate(@Param("now") Long now, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM KnowledgeIndexOutboxRecord o WHERE o.outboxId = :outboxId")
    Optional<KnowledgeIndexOutboxRecord> findByIdForUpdate(@Param("outboxId") Long outboxId);
}
