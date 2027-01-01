package com.example.Credit.management.DTO;

import jakarta.validation.constraints.NotEmpty;
import java.util.Map;

public record TenantPortfolioImportMappingRequest(
    @NotEmpty(message = "At least one column mapping is required.")
    Map<String, String> mapping
 ) {}