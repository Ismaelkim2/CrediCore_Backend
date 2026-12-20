package com.example.Credit.management.DTO;

import com.example.Credit.management.Model.TenantMaintenanceRequest;
import java.math.BigDecimal;
import java.time.LocalDate;

public record TenantMaintenanceRequestDTO(
        String title,
        String description,
        Long propertyId,
        Long unitId,
        Long tenantId,
        TenantMaintenanceRequest.MaintenanceCategory category,
        TenantMaintenanceRequest.MaintenancePriority priority,
        TenantMaintenanceRequest.MaintenanceStatus status,
        LocalDate reportedDate,
        LocalDate dueDate,
        String assignedTo,
        BigDecimal estimatedCost,
        BigDecimal actualCost,
        String notes
) {}