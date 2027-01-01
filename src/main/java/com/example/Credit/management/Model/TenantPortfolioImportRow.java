package com.example.Credit.management.Model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import java.time.LocalDateTime;

@Entity
@Table(name = "tenant_portfolio_import_rows", uniqueConstraints = @UniqueConstraint(name = "uk_tenant_portfolio_import_row", columnNames = {"import_id", "row_number"}), indexes = {@Index(name = "idx_tenant_import_row_status", columnList = "status"), @Index(name = "idx_tenant_import_row_import", columnList = "import_id")})
@Getter
@Setter
@NoArgsConstructor
public class TenantPortfolioImportRow {
    public enum RowStatus { PENDING, VALID, WARNING, ERROR, APPROVED, SKIPPED, COMMITTED }
    public enum RowDecision { CREATE, MERGE, SKIP, REVIEW }
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "import_id", nullable = false)
    private TenantPortfolioImport portfolioImport;
    @Column(name = "row_number", nullable = false)
    private Integer rowNumber;
    @Column(name = "raw_data_json", columnDefinition = "TEXT")
    private String rawDataJson;
    @Column(name = "normalized_data_json", columnDefinition = "TEXT")
    private String normalizedDataJson;
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    private RowStatus status = RowStatus.PENDING;
    @Enumerated(EnumType.STRING)
    @Column(name = "row_decision", length = 20, nullable = false)
    private RowDecision rowDecision = RowDecision.REVIEW;
    @Column(name = "issues_json", columnDefinition = "TEXT")
    private String issuesJson;
    @Column(name = "matched_property_id")
    private Long matchedPropertyId;
    @Column(name = "matched_unit_id")
    private Long matchedUnitId;
    @Column(name = "matched_resident_id")
    private Long matchedResidentId;
    @Column(name = "matched_lease_id")
    private Long matchedLeaseId;
    @Column(name = "created_property_id")
    private Long createdPropertyId;
    @Column(name = "created_unit_id")
    private Long createdUnitId;
    @Column(name = "created_resident_id")
    private Long createdResidentId;
    @Column(name = "created_lease_id")
    private Long createdLeaseId;
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) createdAt = now;
        updatedAt = now;
        if (status == null) status = RowStatus.PENDING;
        if (rowDecision == null) rowDecision = RowDecision.REVIEW;
    }
    @PreUpdate
    protected void onUpdate() { updatedAt = LocalDateTime.now(); }
}
