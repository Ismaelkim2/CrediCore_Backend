package com.example.Credit.management.DTO;

import java.time.LocalDateTime;

public record AdminUserResponse(
        Long id,
        String nationalId,
        String name,
        String email,
        String phoneNumber,
        String role,
        String status,
        String userImageUrl,
        Boolean registrationCompleted,
        LocalDateTime registrationCompletedAt,
        LocalDateTime lastLoginAt,
        Long daysSinceLastLogin
) {}