package com.example.Credit.management.DTO;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record TenantRegistrationRejectionRequest(

        @NotBlank
        @Size(max = 500)
        String reason

) {}
