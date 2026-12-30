
package com.example.Credit.management.Repository;

import com.example.Credit.management.Model.TenantPaymentEmailNotification;
import com.example.Credit.management.Model.TenantPaymentEmailNotification.NotificationStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;

public interface TenantPaymentEmailNotificationRepository
        extends JpaRepository<TenantPaymentEmailNotification, Long> {

    boolean existsByPayment_Id(Long paymentId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        select n
        from TenantPaymentEmailNotification n
        where n.status in :statuses
          and n.nextAttemptAt <= :currentTime
        order by n.createdAt asc
        """)
    List<TenantPaymentEmailNotification> findDueForUpdate(
            @Param("statuses") Collection<NotificationStatus> statuses,
            @Param("currentTime") LocalDateTime currentTime,
            Pageable pageable
    );

    @Query("""
        select n
        from TenantPaymentEmailNotification n
        join fetch n.payment p
        join fetch p.lease l
        join fetch l.tenant t
        left join fetch l.unit u
        left join fetch u.property
        where n.id = :notificationId
        """)
    Optional<TenantPaymentEmailNotification> findWithPaymentDetails(
            @Param("notificationId") Long notificationId
    );

    Optional<TenantPaymentEmailNotification> findByPayment_Id(Long paymentId);

    long countByStatus(NotificationStatus status);

    @Query(
            value = """
        SELECT n
        FROM TenantPaymentEmailNotification n
        JOIN FETCH n.payment p
        JOIN FETCH p.lease l
        JOIN FETCH l.tenant t
        LEFT JOIN FETCH l.unit u
        LEFT JOIN FETCH u.property pr
        WHERE p.owner.id = :ownerId
          AND (:status IS NULL OR n.status = :status)
          AND (:tenantId IS NULL OR t.id = :tenantId)
          AND (:paymentReference IS NULL
               OR LOWER(p.paymentReference)
                  LIKE LOWER(CONCAT('%', :paymentReference, '%')))
          AND (:fromDate IS NULL OR n.createdAt >= :fromDate)
          AND (:toDate IS NULL OR n.createdAt < :toDate)
        ORDER BY n.createdAt DESC
        """,
            countQuery = """
        SELECT COUNT(n)
        FROM TenantPaymentEmailNotification n
        JOIN n.payment p
        JOIN p.lease l
        JOIN l.tenant t
        WHERE p.owner.id = :ownerId
          AND (:status IS NULL OR n.status = :status)
          AND (:tenantId IS NULL OR t.id = :tenantId)
          AND (:paymentReference IS NULL
               OR LOWER(p.paymentReference)
                  LIKE LOWER(CONCAT('%', :paymentReference, '%')))
          AND (:fromDate IS NULL OR n.createdAt >= :fromDate)
          AND (:toDate IS NULL OR n.createdAt < :toDate)
        """
    )
    Page<TenantPaymentEmailNotification> findReceiptHistory(
            @Param("ownerId") Long ownerId,
            @Param("status") TenantPaymentEmailNotification.NotificationStatus status,
            @Param("tenantId") Long tenantId,
            @Param("paymentReference") String paymentReference,
            @Param("fromDate") LocalDateTime fromDate,
            @Param("toDate") LocalDateTime toDate,
            Pageable pageable
    );

}
