package com.example.Credit.management.DTO;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record TenantInvitationRequest(

        @NotBlank
        @Size(min = 5, max = 160)
        String tenantName,

        @Email
        @Size(max = 160)
        String email,

        @Pattern(
                regexp = "^(?:\\+254|254|0)?[17][0-9]{8}$",
                message = "Enter a valid Kenyan phone number"
        )
        String phoneNumber,

        @NotBlank
        String channel

) {}