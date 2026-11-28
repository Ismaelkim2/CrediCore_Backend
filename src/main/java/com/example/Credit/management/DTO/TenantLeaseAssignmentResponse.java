package com.example.Credit.management.DTO;
import com.example.Credit.management.Model.TenantLease;

import java.math.BigDecimal;
import java.time.LocalDate;

public record TenantLeaseAssignmentResponse(
        Long leaseId,
        String leaseCode,

        Long propertyId,
        String propertyCode,
        String propertyName,

        Long unitId,
        String unitNumber,
        String floor,
        String unitType,

        LocalDate startDate,
        LocalDate endDate,

        BigDecimal monthlyRent,
        BigDecimal depositAmount,

        TenantLease.LeaseStatus leaseStatus
) {}