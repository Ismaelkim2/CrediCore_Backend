
package com.example.Credit.management.controller;

import com.example.Credit.management.DTO.*;
import com.example.Credit.management.services.TenantOnboardingService;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.List;

@RestController
@RequestMapping("/api/tenant/onboarding")
public class TenantOnboardingController {

    private final TenantOnboardingService onboardingService;

    public TenantOnboardingController(
            TenantOnboardingService onboardingService
    ) {
        this.onboardingService = onboardingService;
    }

    // =========================================================
    // AGENT: CREATE INVITATION
    // =========================================================

    @PostMapping("/invitations")
    public ResponseEntity<TenantInvitationResponse> createInvitation(
            @Valid @RequestBody TenantInvitationRequest request,
            Principal principal
    ) {

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(onboardingService.createInvitation(
                        request,
                        principal.getName()
                ));
    }

    // =========================================================
    // AGENT: LIST INVITATIONS
    // =========================================================

    @GetMapping("/invitations")
    public ResponseEntity<List<TenantInvitationResponse>> getInvitations(
            Principal principal
    ) {

        return ResponseEntity.ok(
                onboardingService.getInvitations(
                        principal.getName()
                )
        );
    }

    // =========================================================
    // PUBLIC: VALIDATE INVITATION
    // =========================================================

    @GetMapping("/invitations/validate")
    public ResponseEntity<TenantInvitationValidationResponse>
    validateInvitation(
            @RequestParam String token
    ) {

        return ResponseEntity.ok(
                onboardingService.validateInvitation(token)
        );
    }

    // =========================================================
    // PUBLIC: REGISTER TENANT
    // =========================================================

    @PostMapping("/register")
    public ResponseEntity<TenantResidentResponse> registerTenant(
            @RequestParam String token,
            @Valid @RequestBody TenantResidentRequest request
    ) {

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(onboardingService.registerTenant(
                        token,
                        request
                ));
    }

    // =========================================================
    // AGENT: GET PENDING REGISTRATIONS
    // =========================================================

    @GetMapping("/pending")
    public ResponseEntity<List<TenantResidentResponse>>
    getPendingRegistrations(
            Principal principal
    ) {

        return ResponseEntity.ok(
                onboardingService.getPendingRegistrations(
                        principal.getName()
                )
        );
    }

    // =========================================================
    // AGENT: APPROVE REGISTRATION
    // =========================================================

    @PatchMapping("/{tenantId}/approve")
    public ResponseEntity<TenantResidentResponse> approveTenant(
            @PathVariable Long tenantId,
            Principal principal
    ) {

        return ResponseEntity.ok(
                onboardingService.approveTenant(
                        tenantId,
                        principal.getName()
                )
        );
    }

    // =========================================================
    // AGENT: REJECT REGISTRATION
    // =========================================================

    @PatchMapping("/{tenantId}/reject")
    public ResponseEntity<TenantResidentResponse> rejectTenant(
            @PathVariable Long tenantId,
            @Valid @RequestBody TenantRegistrationRejectionRequest request,
            Principal principal
    ) {

        return ResponseEntity.ok(
                onboardingService.rejectTenant(
                        tenantId,
                        request.reason(),
                        principal.getName()
                )
        );
    }

    // =========================================================
    // AGENT: REVOKE INVITATION
    // =========================================================

    @PatchMapping("/invitations/{invitationId}/revoke")
    public ResponseEntity<Void> revokeInvitation(
            @PathVariable Long invitationId,
            Principal principal
    ) {

        onboardingService.revokeInvitation(
                invitationId,
                principal.getName()
        );

        return ResponseEntity.noContent().build();
    }
}
