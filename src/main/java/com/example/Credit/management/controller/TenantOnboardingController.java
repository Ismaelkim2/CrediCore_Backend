
package com.example.Credit.management.controller;

import com.example.Credit.management.DTO.*;
import com.example.Credit.management.services.TenantOnboardingService;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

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
    // PUBLIC: REGISTER TENANT - JSON
    // Preserves compatibility with existing clients.
    // =========================================================

    @PostMapping(
            value = "/register",
            consumes = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<TenantResidentResponse> registerTenantJson(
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
    // PUBLIC: REGISTER TENANT - MULTIPART
    // Supports optional profile photograph.
    // =========================================================

    @PostMapping(
            value = "/register",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE
    )
    public ResponseEntity<TenantResidentResponse> registerTenantWithImage(
            @RequestParam String token,

            @Valid @RequestPart("request")
            TenantResidentRequest request,

            @RequestPart(value = "image", required = false)
            MultipartFile image
    ) {

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(onboardingService.registerTenant(
                        token,
                        request,
                        image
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
// AGENT: RESEND EXISTING INVITATION
// Sends the same invitation link again.
// =========================================================

    @PostMapping("/invitations/{invitationId}/resend")
    public ResponseEntity<TenantInvitationResponse> resendInvitation(
            @PathVariable Long invitationId,
            Principal principal
    ) {

        return ResponseEntity.ok(
                onboardingService.resendInvitation(
                        invitationId,
                        principal.getName()
                )
        );
    }


// =========================================================
// AGENT: REGENERATE INVITATION
// Invalidates the old token and creates a fresh link.
// =========================================================

    @PostMapping("/invitations/{invitationId}/regenerate")
    public ResponseEntity<TenantInvitationResponse> regenerateInvitation(
            @PathVariable Long invitationId,
            Principal principal
    ) {

        return ResponseEntity.ok(
                onboardingService.regenerateInvitation(
                        invitationId,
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
