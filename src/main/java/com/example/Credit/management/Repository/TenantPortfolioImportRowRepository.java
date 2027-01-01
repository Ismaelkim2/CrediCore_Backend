package com.example.Credit.management.Repository;

import com.example.Credit.management.Model.TenantPortfolioImportRow;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface TenantPortfolioImportRowRepository extends JpaRepository<TenantPortfolioImportRow, Long> {
    List<TenantPortfolioImportRow> findByPortfolioImport_IdOrderByRowNumberAsc(Long importId);
    long countByPortfolioImport_IdAndStatus(Long importId, TenantPortfolioImportRow.RowStatus status);
    void deleteByPortfolioImport_Id(Long importId);
}