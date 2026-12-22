
package com.example.Credit.management.DTO;

import java.math.BigDecimal;
import java.time.LocalDate;

public record TenantAccountSummaryResponse(

        Long leaseId,
        Long tenantId,
        String leaseReference,
        String tenantName,
        String tenantImageUrl,

        BigDecimal totalRentCharged,
        BigDecimal totalValidPayments,
        BigDecimal totalOutstanding,
        BigDecimal overdueArrears,
        BigDecimal availableCredit,
        BigDecimal netAccountPosition,
        LocalDate nextRentDueDate,

        String propertyName,
        String unitName,

        String tenantPhoneNumber,
        String tenantEmail,
        String tenantAddress,

        String tenantIdentificationNumber,
        String tenantOccupation,
        String tenantEmergencyContactName,
        String tenantEmergencyContactPhone,

        LocalDate leaseStartDate,
        LocalDate leaseEndDate,
        BigDecimal monthlyRent,
        BigDecimal securityDeposit,
        Integer rentDueDay,
        String leaseStatus

) {}
