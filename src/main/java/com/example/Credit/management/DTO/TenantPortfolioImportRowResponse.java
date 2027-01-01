package com.example.Credit.management.DTO;

import com.example.Credit.management.Model.TenantPortfolioImportRow;

public record TenantPortfolioImportRowResponse(
    Long id,
    Integer rowNumber,
    String rawDataJson,
    String normalizedDataJson,
    TenantPortfolioImportRow.RowStatus status,
    TenantPortfolioImportRow.RowDecision decision,
    String issuesJson,
    Long matchedPropertyId,
    Long matchedUnitId,
    Long matchedResidentId,
    Long matchedLeaseId,
    Long createdPropertyId,
    Long createdUnitId,
    Long createdResidentId,
    Long createdLeaseId
) {}
