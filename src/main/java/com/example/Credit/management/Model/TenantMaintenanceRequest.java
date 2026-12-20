package com.example.Credit.management.Model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(
        name = "tenant_maintenance_requests",
        indexes = {
                @Index(name = "idx_tenant_maintenance_owner", columnList = "owner_id"),
                @Index(name = "idx_tenant_maintenance_property", columnList = "property_id"),
                @Index(name = "idx_tenant_maintenance_unit", columnList = "unit_id"),
                @Index(name = "idx_tenant_maintenance_tenant", columnList = "tenant_id"),
                @Index(name = "idx_tenant_maintenance_status", columnList = "status"),
                @Index(name = "idx_tenant_maintenance_due", columnList = "due_date")
        },
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_tenant_maintenance_reference",
                        columnNames = {"owner_id", "reference"}
                )
        }
)
public class TenantMaintenanceRequest {

    public enum MaintenanceStatus {
        REPORTED,
        PENDING,
        ASSIGNED,
        IN_PROGRESS,
        ON_HOLD,
        COMPLETED,
        CANCELLED
    }

    public enum MaintenancePriority {
        LOW,
        MEDIUM,
        HIGH,
        EMERGENCY
    }

    public enum MaintenanceCategory {
        PLUMBING,
        ELECTRICAL,
        STRUCTURAL,
        SECURITY,
        CLEANING,
        APPLIANCE,
        HVAC,
        OTHER
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 40)
    private String reference;

    @Column(nullable = false, length = 150)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private MaintenanceCategory category;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private MaintenancePriority priority = MaintenancePriority.MEDIUM;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private MaintenanceStatus status = MaintenanceStatus.REPORTED;

    @Column(name = "reported_date", nullable = false)
    private LocalDate reportedDate;

    @Column(name = "due_date")
    private LocalDate dueDate;

    @Column(name = "assigned_to", length = 150)
    private String assignedTo;

    @Column(name = "estimated_cost", precision = 14, scale = 2)
    private BigDecimal estimatedCost = BigDecimal.ZERO;

    @Column(name = "actual_cost", precision = 14, scale = 2)
    private BigDecimal actualCost = BigDecimal.ZERO;

    @Column(columnDefinition = "TEXT")
    private String notes;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "property_id", nullable = false)
    private TenantProperty property;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "unit_id")
    private TenantUnit unit;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "tenant_id")
    private TenantResident tenant;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_id", nullable = false)
    private User owner;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;

        if (reportedDate == null) {
            reportedDate = LocalDate.now();
        }

        if (reference == null || reference.isBlank()) {
            reference = "MNT-" +
                    UUID.randomUUID().toString()
                            .substring(0, 8)
                            .toUpperCase();
        }

        if (estimatedCost == null) estimatedCost = BigDecimal.ZERO;
        if (actualCost == null) actualCost = BigDecimal.ZERO;
        if (status == null) status = MaintenanceStatus.REPORTED;
        if (priority == null) priority = MaintenancePriority.MEDIUM;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public String getReference() { return reference; }
    public void setReference(String reference) { this.reference = reference; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public MaintenanceCategory getCategory() { return category; }
    public void setCategory(MaintenanceCategory category) { this.category = category; }

    public MaintenancePriority getPriority() { return priority; }
    public void setPriority(MaintenancePriority priority) { this.priority = priority; }

    public MaintenanceStatus getStatus() { return status; }
    public void setStatus(MaintenanceStatus status) { this.status = status; }

    public LocalDate getReportedDate() { return reportedDate; }
    public void setReportedDate(LocalDate reportedDate) { this.reportedDate = reportedDate; }

    public LocalDate getDueDate() { return dueDate; }
    public void setDueDate(LocalDate dueDate) { this.dueDate = dueDate; }

    public String getAssignedTo() { return assignedTo; }
    public void setAssignedTo(String assignedTo) { this.assignedTo = assignedTo; }

    public BigDecimal getEstimatedCost() { return estimatedCost; }
    public void setEstimatedCost(BigDecimal estimatedCost) { this.estimatedCost = estimatedCost; }

    public BigDecimal getActualCost() { return actualCost; }
    public void setActualCost(BigDecimal actualCost) { this.actualCost = actualCost; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    public TenantProperty getProperty() { return property; }
    public void setProperty(TenantProperty property) { this.property = property; }

    public TenantUnit getUnit() { return unit; }
    public void setUnit(TenantUnit unit) { this.unit = unit; }

    public TenantResident getTenant() { return tenant; }
    public void setTenant(TenantResident tenant) { this.tenant = tenant; }

    public User getOwner() { return owner; }
    public void setOwner(User owner) { this.owner = owner; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
}