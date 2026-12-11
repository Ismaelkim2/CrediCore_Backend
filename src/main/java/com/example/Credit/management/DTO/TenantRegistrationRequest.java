package com.example.Credit.management.DTO;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record TenantRegistrationRequest(

        @NotBlank
        @Size(min = 5, max = 120)
        String fullName,

        @NotNull
        String identificationType,

        @NotBlank
        @Size(min = 5, max = 40)
        String identificationNumber,

        @NotBlank
        @Pattern(
                regexp = "^(?:\\+254|254|0)?[17][0-9]{8}$"
        )
        String phoneNumber,

        @Email
        @Size(max = 254)
        String email,

        @Size(max = 250)
        String address,

        @NotBlank
        @Size(min = 5, max = 160)
        String emergencyContactName,

        @NotBlank
        @Pattern(
                regexp = "^(?:\\+254|254|0)?[17][0-9]{8}$"
        )
        String emergencyContactPhone,

        @Size(max = 2000)
        String notes

) {}