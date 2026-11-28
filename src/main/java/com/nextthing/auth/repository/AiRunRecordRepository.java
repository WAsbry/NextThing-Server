package com.nextthing.auth.repository;

import com.nextthing.auth.entity.AiRunRecord;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface AiRunRecordRepository extends JpaRepository<AiRunRecord, String> {

    Optional<AiRunRecord> findByIdAndUserId(String id, String userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM AiRunRecord r WHERE r.id = :id AND r.userId = :userId")
    Optional<AiRunRecord> findForUpdate(
            @Param("id") String id,
            @Param("userId") String userId
    );
}
