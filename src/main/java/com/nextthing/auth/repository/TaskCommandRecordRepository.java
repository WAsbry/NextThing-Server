package com.nextthing.auth.repository;

import com.nextthing.auth.entity.TaskCommandRecord;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface TaskCommandRecordRepository extends JpaRepository<TaskCommandRecord, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM TaskCommandRecord c WHERE c.id = :id AND c.userId = :userId")
    Optional<TaskCommandRecord> findByIdAndUserIdForUpdate(
            @Param("id") String id,
            @Param("userId") Long userId
    );

    Optional<TaskCommandRecord> findByIdAndUserId(String id, Long userId);
}
