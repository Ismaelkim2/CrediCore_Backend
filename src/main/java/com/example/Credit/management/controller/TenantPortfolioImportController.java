package com.example.Credit.management.controller;

import com.example.Credit.management.DTO.*;
import com.example.Credit.management.services.TenantPortfolioImportService;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/tenant/portfolio-imports")
public class TenantPortfolioImportController {
    private final TenantPortfolioImportService importService;

    public TenantPortfolioImportController(TenantPortfolioImportService importService) {
        this.importService = importService;
    }

    @PutMapping("/{id}/mapping")
    public TenantPortfolioImportResponse updateMapping(Authentication authentication, @PathVariable Long id, @jakarta.validation.Valid @RequestBody TenantPortfolioImportMappingRequest request) {
        return importService.updateMapping(authentication.getName(), id, request.mapping());
    }
    @GetMapping
    public java.util.List<TenantPortfolioImportResponse> list(Authentication authentication) {
        return importService.list(authentication.getName());
    }

    
    @GetMapping("/{id}")
    public TenantPortfolioImportResponse get(Authentication authentication, @PathVariable Long id) {
        return importService.get(authentication.getName(), id);
    }

    
    @GetMapping("/{id}/rows")
    public java.util.List<com.example.Credit.management.DTO.TenantPortfolioImportRowResponse> getRows(Authentication authentication, @PathVariable Long id) {
        return importService.getRows(authentication.getName(), id);
    }
    @PutMapping("/{id}/rows/{rowId}/decision")
    public TenantPortfolioImportRowResponse updateRowDecision(Authentication authentication, @PathVariable Long id, @PathVariable Long rowId, @jakarta.validation.Valid @RequestBody TenantPortfolioImportRowDecisionRequest request) {
        return importService.updateRowDecision(authentication.getName(), id, rowId, request);
    }

    @PutMapping("/{id}/rows/{rowId}/data")
    public TenantPortfolioImportRowResponse updateRowData(
            Authentication authentication,
            @PathVariable Long id,
            @PathVariable Long rowId,
            @jakarta.validation.Valid @RequestBody TenantPortfolioImportRowDataRequest request) {

        return importService.updateRowData(
                authentication.getName(),
                id,
                rowId,
                request
        );
    }

    @PostMapping("/{id}/approve")
    public TenantPortfolioImportResponse approve(Authentication authentication, @PathVariable Long id) {
        return importService.approve(authentication.getName(), id);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public TenantPortfolioImportResponse upload(Authentication authentication, @RequestPart("file") MultipartFile file) {
        return importService.upload(authentication.getName(), file);
    }



}