package com.example.Credit.management.DTO;

import com.example.Credit.management.Model.TenantMaintenanceRequest;
import com.example.Credit.management.Model.TenantPreventiveMaintenanceTask;

import java.time.LocalDate;
import java.time.LocalDateTime;

public record TenantPreventiveMaintenanceDTO(
        Long id,
        String title,
        String description,

        Long propertyId,
        String property,

        Long unitId,
        String unit,

        TenantMaintenanceRequest.MaintenanceCategory category,
        String frequency,
        LocalDate nextDue,
        LocalDate lastCompleted,
        String assignedTo,

        TenantPreventiveMaintenanceTask.TaskStatus status,
        String notes,

        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {}