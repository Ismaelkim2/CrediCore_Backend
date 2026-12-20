package com.example.Credit.management.DTO;

import com.example.Credit.management.Model.TenantMaintenanceRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

public record TenantMaintenanceResponseDTO(
        Long id,
        String reference,
        String title,
        String description,

        Long propertyId,
        String property,

        Long unitId,
        String unit,

        Long tenantId,
        String tenant,

        TenantMaintenanceRequest.MaintenanceCategory category,
        TenantMaintenanceRequest.MaintenancePriority priority,
        TenantMaintenanceRequest.MaintenanceStatus status,

        LocalDate reportedDate,
        LocalDate dueDate,
        String assignedTo,

        BigDecimal estimatedCost,
        BigDecimal actualCost,

        String notes,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {}