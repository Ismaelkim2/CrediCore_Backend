
package com.example.Credit.management.DTO;

import com.example.Credit.management.Model.TenantReminder;
import com.example.Credit.management.Model.TenantResident;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

public record TenantReminderDeliveryReportResponse(

        Long id,
        Long tenantId,
        String tenantName,
        String recipientEmail,
        String recipientPhone,

        Long propertyId,
        Long unitId,

        String title,
        String message,

        TenantReminder.ReminderType type,
        TenantReminder.ReminderStatus status,
        TenantReminder.ReminderChannel channel,

        LocalDate dueDate,
        BigDecimal amount,

        LocalDateTime scheduledAt,
        int attemptCount,
        LocalDateTime lastAttemptAt,
        LocalDateTime nextAttemptAt,

        String lastError,

        String createdBy,
        String assignedTo,

        LocalDateTime createdAt,
        LocalDateTime updatedAt

) {

    public static TenantReminderDeliveryReportResponse from(
            TenantReminder reminder,
            TenantResident tenant
    ) {

        return new TenantReminderDeliveryReportResponse(
                reminder.getId(),
                reminder.getTenantId(),

                tenant != null ? tenant.getFullName() : null,
                tenant != null ? tenant.getEmail() : null,
                tenant != null ? tenant.getPhoneNumber() : null,

                reminder.getPropertyId(),
                reminder.getUnitId(),

                reminder.getTitle(),
                reminder.getMessage(),

                reminder.getType(),
                reminder.getStatus(),
                reminder.getChannel(),

                reminder.getDueDate(),
                reminder.getAmount(),

                reminder.getScheduledAt(),
                reminder.getAttemptCount(),
                reminder.getLastAttemptAt(),
                reminder.getNextAttemptAt(),

                reminder.getLastError(),

                reminder.getCreatedBy(),
                reminder.getAssignedTo(),

                reminder.getCreatedAt(),
                reminder.getUpdatedAt()
        );
    }
}
