package com.example.Credit.management.Model;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(
        name = "tenant_preventive_maintenance_tasks",
        indexes = {
                @Index(name = "idx_tenant_preventive_owner", columnList = "owner_id"),
                @Index(name = "idx_tenant_preventive_property", columnList = "property_id"),
                @Index(name = "idx_tenant_preventive_due", columnList = "next_due")
        }
)
public class TenantPreventiveMaintenanceTask {

    public enum TaskStatus {
        SCHEDULED,
        DUE,
        OVERDUE,
        COMPLETED,
        INACTIVE
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 150)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private TenantMaintenanceRequest.MaintenanceCategory category;

    @Column(nullable = false, length = 50)
    private String frequency;

    @Column(name = "next_due", nullable = false)
    private LocalDate nextDue;

    @Column(name = "last_completed")
    private LocalDate lastCompleted;

    @Column(name = "assigned_to", length = 150)
    private String assignedTo;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private TaskStatus status = TaskStatus.SCHEDULED;

    @Column(columnDefinition = "TEXT")
    private String notes;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "property_id", nullable = false)
    private TenantProperty property;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "unit_id")
    private TenantUnit unit;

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

        if (status == null) {
            status = TaskStatus.SCHEDULED;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public Long getId() { return id; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public TenantMaintenanceRequest.MaintenanceCategory getCategory() { return category; }
    public void setCategory(TenantMaintenanceRequest.MaintenanceCategory category) { this.category = category; }

    public String getFrequency() { return frequency; }
    public void setFrequency(String frequency) { this.frequency = frequency; }

    public LocalDate getNextDue() { return nextDue; }
    public void setNextDue(LocalDate nextDue) { this.nextDue = nextDue; }

    public LocalDate getLastCompleted() { return lastCompleted; }
    public void setLastCompleted(LocalDate lastCompleted) { this.lastCompleted = lastCompleted; }

    public String getAssignedTo() { return assignedTo; }
    public void setAssignedTo(String assignedTo) { this.assignedTo = assignedTo; }

    public TaskStatus getStatus() { return status; }
    public void setStatus(TaskStatus status) { this.status = status; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    public TenantProperty getProperty() { return property; }
    public void setProperty(TenantProperty property) { this.property = property; }

    public TenantUnit getUnit() { return unit; }
    public void setUnit(TenantUnit unit) { this.unit = unit; }

    public User getOwner() { return owner; }
    public void setOwner(User owner) { this.owner = owner; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
}