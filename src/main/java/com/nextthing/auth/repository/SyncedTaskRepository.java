package com.nextthing.auth.repository;

import com.nextthing.auth.entity.SyncedTask;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import jakarta.persistence.LockModeType;

@Repository
public interface SyncedTaskRepository extends JpaRepository<SyncedTask, String> {

    long countByUserIdAndDeletedFalse(Long userId);

    List<SyncedTask> findByUserIdAndUpdatedAtGreaterThanEqual(Long userId, Long timestamp);

    List<SyncedTask> findByUserIdAndDeletedFalse(Long userId);

    Optional<SyncedTask> findByIdAndUserId(String id, Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM SyncedTask t WHERE t.id = :id AND t.userId = :userId")
    Optional<SyncedTask> findByIdAndUserIdForUpdate(
            @Param("id") String id,
            @Param("userId") Long userId
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM SyncedTask t WHERE t.id = :id")
    Optional<SyncedTask> findByIdForUpdate(@Param("id") String id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT t FROM SyncedTask t
            WHERE t.userId = :userId
              AND t.templateTaskId = :templateTaskId
              AND t.instanceDate = :instanceDate
            """)
    Optional<SyncedTask> findRecurringInstanceForUpdate(
            @Param("userId") Long userId,
            @Param("templateTaskId") String templateTaskId,
            @Param("instanceDate") Long instanceDate
    );

    @Modifying
    @Query("UPDATE SyncedTask t SET t.deleted = true, t.updatedAt = :timestamp WHERE t.id = :id AND t.userId = :userId")
    void softDelete(String id, Long userId, Long timestamp);

    @Query("SELECT COUNT(t) FROM SyncedTask t WHERE t.userId = :userId AND t.updatedAt > :timestamp")
    int countServerUpdates(Long userId, Long timestamp);

    // Phase 3: 分析类查询

    List<SyncedTask> findByUserIdAndCompletedAtBetweenAndDeletedFalse(Long userId, Long start, Long end);

    List<SyncedTask> findByUserIdAndStatusInAndCompletedAtGreaterThanEqualAndDeletedFalse(Long userId, List<String> statuses, Long after);

    @Query("SELECT t FROM SyncedTask t WHERE t.userId = :userId AND t.dueDate < :before " +
            "AND (t.status IS NULL OR t.status NOT IN ('COMPLETED', 'CANCELLED', 'DONE')) AND t.deleted = false")
    List<SyncedTask> findOverdueTasks(@Param("userId") Long userId, @Param("before") Long before);

    List<SyncedTask> findByUserIdAndStatusInAndEstimatedDurationNotNullAndDeletedFalse(Long userId, List<String> statuses);
}
