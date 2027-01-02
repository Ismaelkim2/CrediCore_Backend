package com.example.Credit.management.DTO;

import jakarta.validation.constraints.NotNull;
import java.util.Map;

public record TenantPortfolioImportRowDataRequest(
        @NotNull(message = "Edited row data is required.")
        Map<String, String> data
) {}