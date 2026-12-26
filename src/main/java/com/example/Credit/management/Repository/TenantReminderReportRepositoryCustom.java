package com.example.Credit.management.Repository;

import com.example.Credit.management.Model.TenantReminder;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.time.LocalDateTime;

public interface TenantReminderReportRepositoryCustom {

    Page<TenantReminder> searchDeliveryReportsDynamic(
            String createdBy,
            TenantReminder.ReminderStatus status,
            TenantReminder.ReminderChannel channel,
            TenantReminder.ReminderType type,
            Long tenantId,
            LocalDateTime fromDate,
            LocalDateTime toDate,
            Pageable pageable
    );

    long countDeliveryReportsDynamic(
            String createdBy,
            LocalDateTime fromDate,
            LocalDateTime toDate,
            Long tenantId
    );

    long countDeliveryReportsByStatusDynamic(
            String createdBy,
            LocalDateTime fromDate,
            LocalDateTime toDate,
            Long tenantId,
            TenantReminder.ReminderStatus status
    );
}