
package com.example.Credit.management.Repository;

import com.example.Credit.management.Model.TenantReminder;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface TenantReminderRepository
        extends JpaRepository<TenantReminder, Long>,
        TenantReminderReportRepositoryCustom {

    // =====================================================
    // BASIC REMINDER LOOKUPS
    // =====================================================

    Optional<TenantReminder> findByIdAndCreatedBy(
            Long id,
            String createdBy
    );

    boolean existsByIdempotencyKey(String idempotencyKey);

    Optional<TenantReminder> findByIdempotencyKey(String idempotencyKey);

    Page<TenantReminder> findByCreatedByOrderByCreatedAtDesc(
            String createdBy,
            Pageable pageable
    );

    List<TenantReminder> findByCreatedByAndDueDateBetweenOrderByDueDateAscScheduledAtAsc(
            String createdBy,
            LocalDate from,
            LocalDate to
    );

    Page<TenantReminder> findAllByOrderByCreatedAtDesc(
            Pageable pageable
    );

    List<TenantReminder> findByTypeAndDueDateBetweenOrderByDueDateAscScheduledAtAsc(
            TenantReminder.ReminderType type,
            LocalDate from,
            LocalDate to
    );

    // =====================================================
    // READY REMINDERS FOR DELIVERY
    // =====================================================

    @Query("""
        SELECT r FROM TenantReminder r
        WHERE r.type <> :excludedType
          AND r.status IN :statuses
          AND (r.scheduledAt IS NULL OR r.scheduledAt <= :now)
          AND (r.nextAttemptAt IS NULL OR r.nextAttemptAt <= :now)
        ORDER BY r.createdAt ASC
        """)
    List<TenantReminder> findReadyForProcessing(
            @Param("statuses") List<TenantReminder.ReminderStatus> statuses,
            @Param("now") LocalDateTime now,
            @Param("excludedType") TenantReminder.ReminderType excludedType,
            Pageable pageable
    );

    // =====================================================
    // REMINDER COUNTS
    // =====================================================

    @Query("""
        SELECT COUNT(r) FROM TenantReminder r
        WHERE r.createdBy = :actor
          AND r.status = :status
        """)
    long countByCreatorAndStatus(
            @Param("actor") String actor,
            @Param("status") TenantReminder.ReminderStatus status
    );

    // =====================================================
    // ATOMIC DELIVERY CLAIM
    // =====================================================

    /**
     * Atomically claims a reminder for one delivery worker.
     *
     * The conditional update prevents two workers from
     * successfully claiming the same eligible reminder.
     *
     * The version is incremented explicitly because JPQL
     * bulk updates bypass automatic @Version handling.
     */
    @Modifying(
            clearAutomatically = true,
            flushAutomatically = true
    )
    @Transactional
    @Query("""
        UPDATE TenantReminder r
        SET r.status = :processingStatus,
            r.lastAttemptAt = :now,
            r.attemptCount = r.attemptCount + 1,
            r.lastError = null,
            r.updatedAt = :now,
            r.version = r.version + 1
        WHERE r.id = :reminderId
          AND r.status IN :eligibleStatuses
          AND (r.scheduledAt IS NULL OR r.scheduledAt <= :now)
          AND (r.nextAttemptAt IS NULL OR r.nextAttemptAt <= :now)
          AND r.attemptCount < :maxAttempts
        """)
    int claimReminder(
            @Param("reminderId") Long reminderId,
            @Param("eligibleStatuses")
            List<TenantReminder.ReminderStatus> eligibleStatuses,
            @Param("processingStatus")
            TenantReminder.ReminderStatus processingStatus,
            @Param("now") LocalDateTime now,
            @Param("maxAttempts") int maxAttempts
    );

    // =====================================================
    // RECOVER ABANDONED REMINDERS THAT CAN STILL BE RETRIED
    // =====================================================

    /**
     * Returns interrupted deliveries to FAILED status.
     * They become eligible for another attempt immediately.
     */
    @Modifying(
            clearAutomatically = true,
            flushAutomatically = true
    )
    @Transactional
    @Query("""
        UPDATE TenantReminder r
        SET r.status = :failedStatus,
            r.nextAttemptAt = :now,
            r.lastError = 'Previous delivery attempt was interrupted.',
            r.updatedAt = :now,
            r.version = r.version + 1
        WHERE r.status = :processingStatus
          AND r.lastAttemptAt IS NOT NULL
          AND r.lastAttemptAt < :cutoff
          AND r.attemptCount < :maxAttempts
        """)
    int recoverRetryableAbandonedReminders(
            @Param("processingStatus")
            TenantReminder.ReminderStatus processingStatus,
            @Param("failedStatus")
            TenantReminder.ReminderStatus failedStatus,
            @Param("cutoff") LocalDateTime cutoff,
            @Param("now") LocalDateTime now,
            @Param("maxAttempts") int maxAttempts
    );

    // =====================================================
    // RECOVER ABANDONED REMINDERS WITH EXHAUSTED RETRIES
    // =====================================================

    /**
     * Marks interrupted deliveries with exhausted attempts
     * as FAILED and prevents further automatic retries.
     */
    @Modifying(
            clearAutomatically = true,
            flushAutomatically = true
    )
    @Transactional
    @Query("""
        UPDATE TenantReminder r
        SET r.status = :failedStatus,
            r.nextAttemptAt = null,
            r.lastError = 'Previous delivery attempt was interrupted. Maximum attempts reached.',
            r.updatedAt = :now,
            r.version = r.version + 1
        WHERE r.status = :processingStatus
          AND r.lastAttemptAt IS NOT NULL
          AND r.lastAttemptAt < :cutoff
          AND r.attemptCount >= :maxAttempts
        """)
    int recoverExhaustedAbandonedReminders(
            @Param("processingStatus")
            TenantReminder.ReminderStatus processingStatus,
            @Param("failedStatus")
            TenantReminder.ReminderStatus failedStatus,
            @Param("cutoff") LocalDateTime cutoff,
            @Param("now") LocalDateTime now,
            @Param("maxAttempts") int maxAttempts
    );

    // =====================================================
    // MAINTENANCE REMINDER LOOKUPS
    // =====================================================

    Optional<TenantReminder> findFirstByMaintenanceTaskIdAndStatusNotOrderByCreatedAtDesc(
            Long maintenanceTaskId,
            TenantReminder.ReminderStatus status
    );

    List<TenantReminder> findByMaintenanceTaskIdOrderByDueDateAsc(
            Long maintenanceTaskId
    );

    Optional<TenantReminder> findByMaintenanceTaskIdAndDueDate(
            Long maintenanceTaskId,
            LocalDate dueDate
    );

    boolean existsByMaintenanceTaskIdAndDueDateAndStatusNot(
            Long maintenanceTaskId,
            LocalDate dueDate,
            TenantReminder.ReminderStatus status
    );

    Optional<TenantReminder> findFirstByMaintenanceTaskIdOrderByCreatedAtDesc(
            Long maintenanceTaskId
    );

    // =====================================================
    // DELIVERY REPORT QUERIES
    // =====================================================

    /*
     * Implemented by TenantReminderReportRepositoryCustomImpl.
     *
     * Dynamic Criteria predicates avoid nullable JPQL
     * parameters that PostgreSQL cannot reliably type
     * when their values are null.
     */
}
