package com.example.Credit.management.DTO;

import java.time.LocalDateTime;

public record TenantInvitationValidationResponse(
        boolean valid,
        String tenantName,
        LocalDateTime expiresAt,
        String message
) {}