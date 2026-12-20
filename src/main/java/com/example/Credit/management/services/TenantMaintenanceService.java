package com.example.Credit.management.services;
import com.example.Credit.management.DTO.*;
import java.util.List;

public interface TenantMaintenanceService {

    List<TenantMaintenanceResponseDTO> getAllRequests(String email);

    TenantMaintenanceResponseDTO getRequest(Long id, String email);

    TenantMaintenanceResponseDTO createRequest(
            TenantMaintenanceRequestDTO request,
            String email
    );

    TenantMaintenanceResponseDTO updateRequest(
            Long id,
            TenantMaintenanceRequestDTO request,
            String email
    );

    TenantMaintenanceResponseDTO updateRequestStatus(
            Long id,
            String status,
            String email
    );

    void deleteRequest(Long id, String email);

    TenantMaintenanceStatisticsDTO getStatistics(String email);

    List<TenantPreventiveMaintenanceDTO> getPreventiveTasks(String email);

    TenantPreventiveMaintenanceDTO createPreventiveTask(
            TenantPreventiveMaintenanceDTO request,
            String email
    );

    TenantPreventiveMaintenanceDTO updatePreventiveTask(
            Long id,
            TenantPreventiveMaintenanceDTO request,
            String email
    );

    void deletePreventiveTask(Long id, String email);

    TenantPreventiveMaintenanceDTO getPreventiveTask(
            Long id,
            String email
    );
}