package com.example.Credit.management.DTO;

import com.example.Credit.management.Model.TenantPortfolioImportRow;
import jakarta.validation.constraints.NotNull;

public record TenantPortfolioImportRowDecisionRequest(
        @NotNull TenantPortfolioImportRow.RowDecision decision,
        Long matchedPropertyId,
        Long matchedUnitId,
        Long matchedResidentId
 ) {}