package com.example.Credit.management.DTO;
import com.example.Credit.management.Model.TenantInvitationStatus;
import com.example.Credit.management.Model.TenantOnboardingInvitation;

import java.time.LocalDateTime;

public record TenantInvitationResponse(

        Long id,
        String tenantName,
        String email,
        String phoneNumber,

        TenantOnboardingInvitation.DeliveryChannel channel,

        TenantOnboardingInvitation.DeliveryStatus deliveryStatus,

        TenantInvitationStatus status,

        String invitationUrl,

        LocalDateTime expiresAt,
        LocalDateTime createdAt,
        String deliveryError

) {}