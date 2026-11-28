package com.nextthing.auth.repository;

import com.nextthing.auth.entity.AiSessionRecord;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface AiSessionRecordRepository extends JpaRepository<AiSessionRecord, String> {

    Optional<AiSessionRecord> findByAppNameAndUserIdAndSessionId(
            String appName,
            String userId,
            String sessionId
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT s FROM AiSessionRecord s
            WHERE s.appName = :appName AND s.userId = :userId AND s.sessionId = :sessionId
            """)
    Optional<AiSessionRecord> findForUpdate(
            @Param("appName") String appName,
            @Param("userId") String userId,
            @Param("sessionId") String sessionId
    );

    List<AiSessionRecord> findByAppNameAndUserIdOrderByUpdatedAtDesc(
            String appName,
            String userId
    );
}
