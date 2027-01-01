package com.example.Credit.management.DTO;

import com.example.Credit.management.Model.TenantPortfolioImport;
import java.time.LocalDateTime;

public record TenantPortfolioImportResponse(
    Long id,
    String originalFilename,
    TenantPortfolioImport.FileType fileType,
    TenantPortfolioImport.ImportStatus status,
    Integer totalRows,
    Integer validRows,
    Integer warningRows,
    Integer errorRows,
    String headersJson,
    String mappingJson,
    String errorMessage,
    LocalDateTime createdAt,
    LocalDateTime approvedAt,
    LocalDateTime completedAt
 ) {}