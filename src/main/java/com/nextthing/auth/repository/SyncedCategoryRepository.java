package com.nextthing.auth.repository;

import com.nextthing.auth.entity.SyncedCategory;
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
public interface SyncedCategoryRepository extends JpaRepository<SyncedCategory, String> {

    List<SyncedCategory> findByUserIdAndUpdatedAtGreaterThanEqual(Long userId, Long timestamp);

    List<SyncedCategory> findByUserId(Long userId);

    List<SyncedCategory> findByUserIdAndDeletedFalse(Long userId);

    Optional<SyncedCategory> findByIdAndUserId(String id, Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM SyncedCategory c WHERE c.id = :id")
    Optional<SyncedCategory> findByIdForUpdate(@Param("id") String id);

    @Modifying
    @Query("UPDATE SyncedCategory c SET c.deleted = true, c.updatedAt = :timestamp WHERE c.id = :id AND c.userId = :userId")
    void softDelete(String id, Long userId, Long timestamp);
}
