package com.example.Credit.management.Model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@Entity
@Table(
        name = "tenant_portfolio_imports",
        indexes = {
                @Index(name = "idx_tenant_portfolio_import_owner", columnList = "owner_id"),
                @Index(name = "idx_tenant_portfolio_import_status", columnList = "status"),
                @Index(name = "idx_tenant_portfolio_import_created", columnList = "created_at")
        }
)
@Getter
@Setter
@NoArgsConstructor
public class TenantPortfolioImport {

    public enum ImportStatus {
        UPLOADED,
        PROCESSING,
        READY_FOR_REVIEW,
        APPROVED,
        COMPLETED,
        FAILED,
        CANCELLED
    }

    public enum FileType {
        XLSX,
        CSV
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_id", nullable = false)
    private User owner;

    @Column(name = "original_filename", nullable = false, length = 255)
    private String originalFilename;

    @Enumerated(EnumType.STRING)
    @Column(name = "file_type", nullable = false, length = 10)
    private FileType fileType;

    @Column(name = "file_sha256", nullable = false, length = 64)
    private String fileSha256;

    @Column(name = "file_size_bytes", nullable = false)
    private Long fileSizeBytes;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private ImportStatus status = ImportStatus.UPLOADED;

    @Column(name = "headers_json", columnDefinition = "TEXT")
    private String headersJson;

    @Column(name = "mapping_json", columnDefinition = "TEXT")
    private String mappingJson;

    @Column(name = "total_rows", nullable = false)
    private Integer totalRows = 0;

    @Column(name = "valid_rows", nullable = false)
    private Integer validRows = 0;

    @Column(name = "warning_rows", nullable = false)
    private Integer warningRows = 0;

    @Column(name = "error_rows", nullable = false)
    private Integer errorRows = 0;

    @Column(name = "created_properties", nullable = false)
    private Integer createdProperties = 0;

    @Column(name = "created_units", nullable = false)
    private Integer createdUnits = 0;

    @Column(name = "created_residents", nullable = false)
    private Integer createdResidents = 0;

    @Column(name = "created_leases", nullable = false)
    private Integer createdLeases = 0;

    @Column(name = "error_message", columnDefinition = "TEXT")
    private String errorMessage;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Column(name = "approved_at")
    private LocalDateTime approvedAt;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
        if (status == null) {
            status = ImportStatus.UPLOADED;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
