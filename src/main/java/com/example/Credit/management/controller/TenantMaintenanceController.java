package com.example.Credit.management.controller;

import com.example.Credit.management.DTO.*;
import com.example.Credit.management.services.TenantMaintenanceService;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/tenant/maintenance")
@CrossOrigin
public class TenantMaintenanceController {

    private final TenantMaintenanceService maintenanceService;

    public TenantMaintenanceController(
            TenantMaintenanceService maintenanceService) {
        this.maintenanceService = maintenanceService;
    }

    private String authenticatedEmail(Principal principal) {

        if (principal == null ||
                principal.getName() == null ||
                principal.getName().isBlank()) {

            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication is required."
            );
        }

        return principal.getName();
    }

    // =========================================================
    // MAINTENANCE REQUESTS
    // =========================================================

    @GetMapping("/requests")
    public ResponseEntity<List<TenantMaintenanceResponseDTO>> getRequests(
            Principal principal) {

        return ResponseEntity.ok(
                maintenanceService.getAllRequests(
                        authenticatedEmail(principal)
                )
        );
    }

    @GetMapping("/requests/{id}")
    public ResponseEntity<TenantMaintenanceResponseDTO> getRequest(
            @PathVariable Long id,
            Principal principal) {

        return ResponseEntity.ok(
                maintenanceService.getRequest(
                        id,
                        authenticatedEmail(principal)
                )
        );
    }

    @PostMapping("/requests")
    public ResponseEntity<TenantMaintenanceResponseDTO> createRequest(
            @RequestBody TenantMaintenanceRequestDTO request,
            Principal principal) {

        return ResponseEntity.status(HttpStatus.CREATED).body(
                maintenanceService.createRequest(
                        request,
                        authenticatedEmail(principal)
                )
        );
    }

    @PutMapping("/requests/{id}")
    public ResponseEntity<TenantMaintenanceResponseDTO> updateRequest(
            @PathVariable Long id,
            @RequestBody TenantMaintenanceRequestDTO request,
            Principal principal) {

        return ResponseEntity.ok(
                maintenanceService.updateRequest(
                        id,
                        request,
                        authenticatedEmail(principal)
                )
        );
    }

    @PatchMapping("/requests/{id}/status")
    public ResponseEntity<TenantMaintenanceResponseDTO> updateStatus(
            @PathVariable Long id,
            @RequestBody Map<String, String> body,
            Principal principal) {

        return ResponseEntity.ok(
                maintenanceService.updateRequestStatus(
                        id,
                        body.get("status"),
                        authenticatedEmail(principal)
                )
        );
    }

    @DeleteMapping("/requests/{id}")
    public ResponseEntity<Void> deleteRequest(
            @PathVariable Long id,
            Principal principal) {

        maintenanceService.deleteRequest(
                id,
                authenticatedEmail(principal)
        );

        return ResponseEntity.noContent().build();
    }

    // =========================================================
    // STATISTICS
    // =========================================================

    @GetMapping("/statistics")
    public ResponseEntity<TenantMaintenanceStatisticsDTO> getStatistics(
            Principal principal) {

        return ResponseEntity.ok(
                maintenanceService.getStatistics(
                        authenticatedEmail(principal)
                )
        );
    }

    // =========================================================
    // PREVENTIVE MAINTENANCE
    // =========================================================

    @GetMapping("/preventive")
    public ResponseEntity<List<TenantPreventiveMaintenanceDTO>> getPreventiveTasks(
            Principal principal) {

        return ResponseEntity.ok(
                maintenanceService.getPreventiveTasks(
                        authenticatedEmail(principal)
                )
        );
    }

    @GetMapping("/preventive/{id}")
    public ResponseEntity<TenantPreventiveMaintenanceDTO> getPreventiveTask(
            @PathVariable Long id,
            Principal principal) {

        return ResponseEntity.ok(
                maintenanceService.getPreventiveTask(
                        id,
                        authenticatedEmail(principal)
                )
        );
    }


    @PostMapping("/preventive")
    public ResponseEntity<TenantPreventiveMaintenanceDTO> createPreventiveTask(
            @RequestBody TenantPreventiveMaintenanceDTO request,
            Principal principal) {

        return ResponseEntity.status(HttpStatus.CREATED).body(
                maintenanceService.createPreventiveTask(
                        request,
                        authenticatedEmail(principal)
                )
        );
    }

    @PutMapping("/preventive/{id}")
    public ResponseEntity<TenantPreventiveMaintenanceDTO> updatePreventiveTask(
            @PathVariable Long id,
            @RequestBody TenantPreventiveMaintenanceDTO request,
            Principal principal) {

        return ResponseEntity.ok(
                maintenanceService.updatePreventiveTask(
                        id,
                        request,
                        authenticatedEmail(principal)
                )
        );
    }

    @DeleteMapping("/preventive/{id}")
    public ResponseEntity<Void> deletePreventiveTask(
            @PathVariable Long id,
            Principal principal) {

        maintenanceService.deletePreventiveTask(
                id,
                authenticatedEmail(principal)
        );

        return ResponseEntity.noContent().build();
    }
}