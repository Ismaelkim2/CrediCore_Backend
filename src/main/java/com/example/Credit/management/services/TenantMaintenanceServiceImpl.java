package com.example.Credit.management.services;

import com.example.Credit.management.DTO.*;
import com.example.Credit.management.Model.*;
import com.example.Credit.management.Repository.*;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Service
@Transactional
public class TenantMaintenanceServiceImpl
        implements TenantMaintenanceService {

    private final TenantMaintenanceRequestRepository maintenanceRepository;
    private final TenantPreventiveMaintenanceRepository preventiveRepository;

    private final TenantPropertyRepository propertyRepository;
    private final TenantUnitRepository unitRepository;
    private final TenantResidentRepository residentRepository;
    private final TenantLeaseRepository leaseRepository;
    private final UserRepository userRepository;
    private final TenantReminderRepository reminderRepository;

    public TenantMaintenanceServiceImpl(
            TenantMaintenanceRequestRepository maintenanceRepository,
            TenantPreventiveMaintenanceRepository preventiveRepository,
            TenantPropertyRepository propertyRepository,
            TenantUnitRepository unitRepository,
            TenantResidentRepository residentRepository,
            TenantLeaseRepository leaseRepository,
            UserRepository userRepository, TenantReminderRepository reminderRepository) {

        this.maintenanceRepository = maintenanceRepository;
        this.preventiveRepository = preventiveRepository;
        this.propertyRepository = propertyRepository;
        this.unitRepository = unitRepository;
        this.residentRepository = residentRepository;
        this.leaseRepository = leaseRepository;
        this.userRepository = userRepository;
        this.reminderRepository = reminderRepository;
    }

    // =========================================================
    // AUTHENTICATED OWNER
    // =========================================================

    private User getOwner(String email) {

        if (email == null || email.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authenticated user email is missing."
            );
        }

        return userRepository.findByEmail(email.trim())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Authenticated account was not found."
                ));
    }

    // =========================================================
    // OWNERSHIP VALIDATION
    // =========================================================

    private TenantProperty getOwnedProperty(
            Long propertyId,
            Long ownerId) {

        if (propertyId == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Please select a property."
            );
        }

        return propertyRepository
                .findByIdAndOwner_Id(propertyId, ownerId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Property was not found in your portfolio."
                ));
    }

    private TenantUnit getOwnedUnit(
            Long unitId,
            TenantProperty property) {

        if (unitId == null) {
            return null;
        }

        return unitRepository
                .findByIdAndProperty_Id(unitId, property.getId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "The selected unit does not belong to this property."
                ));
    }

    private TenantResident getOwnedTenant(
            Long tenantId,
            Long ownerId) {

        if (tenantId == null) {
            return null;
        }

        return residentRepository
                .findByIdAndOwner_Id(tenantId, ownerId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Tenant was not found in your portfolio."
                ));
    }

    private void validateTenantAssignment(
            TenantResident tenant,
            TenantProperty property,
            TenantUnit unit,
            Long ownerId) {

        if (tenant == null) {
            return;
        }

        boolean hasActiveLease;

        if (unit != null) {
            hasActiveLease =
                    leaseRepository.existsByTenant_IdAndUnit_IdAndOwner_IdAndStatus(
                            tenant.getId(),
                            unit.getId(),
                            ownerId,
                            TenantLease.LeaseStatus.ACTIVE
                    );
        } else {
            hasActiveLease =
                    leaseRepository.existsByTenant_IdAndUnit_Property_IdAndOwner_IdAndStatus(
                            tenant.getId(),
                            property.getId(),
                            ownerId,
                            TenantLease.LeaseStatus.ACTIVE
                    );
        }

        if (!hasActiveLease) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "The selected tenant does not have an active lease for the selected location."
            );
        }
    }

    // =========================================================
    // MAINTENANCE REQUESTS
    // =========================================================

    @Override
    @Transactional(readOnly = true)
    public List<TenantMaintenanceResponseDTO> getAllRequests(
            String email) {

        User owner = getOwner(email);

        return maintenanceRepository
                .findByOwner_IdOrderByCreatedAtDesc(owner.getId())
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public TenantMaintenanceResponseDTO getRequest(
            Long id,
            String email) {

        User owner = getOwner(email);

        return toResponse(findOwnedRequest(id, owner.getId()));
    }

    @Override
    public TenantMaintenanceResponseDTO createRequest(
            TenantMaintenanceRequestDTO request,
            String email) {

        User owner = getOwner(email);
        validateRequest(request);

        TenantProperty property =
                getOwnedProperty(request.propertyId(), owner.getId());

        TenantUnit unit =
                getOwnedUnit(request.unitId(), property);

        TenantResident tenant =
                getOwnedTenant(request.tenantId(), owner.getId());

        validateTenantAssignment(
                tenant,
                property,
                unit,
                owner.getId()
        );

        TenantMaintenanceRequest entity =
                new TenantMaintenanceRequest();

        entity.setOwner(owner);
        entity.setProperty(property);
        entity.setUnit(unit);
        entity.setTenant(tenant);

        applyRequestData(entity, request, true);

        return toResponse(
                maintenanceRepository.save(entity)
        );
    }

    @Override
    public TenantMaintenanceResponseDTO updateRequest(
            Long id,
            TenantMaintenanceRequestDTO request,
            String email) {

        User owner = getOwner(email);
        validateRequest(request);

        TenantMaintenanceRequest entity =
                findOwnedRequest(id, owner.getId());

        if (entity.getStatus() == TenantMaintenanceRequest.MaintenanceStatus.CANCELLED) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "A cancelled maintenance request cannot be edited."
            );
        }

        if (entity.getStatus() == TenantMaintenanceRequest.MaintenanceStatus.COMPLETED) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "A completed maintenance request cannot be edited."
            );
        }

        TenantProperty property =
                getOwnedProperty(request.propertyId(), owner.getId());

        TenantUnit unit =
                getOwnedUnit(request.unitId(), property);

        TenantResident tenant =
                getOwnedTenant(request.tenantId(), owner.getId());

        validateTenantAssignment(
                tenant,
                property,
                unit,
                owner.getId()
        );

        entity.setProperty(property);
        entity.setUnit(unit);
        entity.setTenant(tenant);

        applyRequestData(entity, request, false);

        return toResponse(
                maintenanceRepository.save(entity)
        );
    }

    @Override
    public TenantMaintenanceResponseDTO updateRequestStatus(
            Long id,
            String status,
            String email) {

        User owner = getOwner(email);

        TenantMaintenanceRequest entity =
                findOwnedRequest(id, owner.getId());

        if (status == null || status.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Maintenance status is required."
            );
        }

        TenantMaintenanceRequest.MaintenanceStatus newStatus;

        try {
            newStatus =
                    TenantMaintenanceRequest.MaintenanceStatus.valueOf(
                            status.trim().toUpperCase()
                    );
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid maintenance status."
            );
        }

        if (entity.getStatus() == TenantMaintenanceRequest.MaintenanceStatus.CANCELLED ||
                entity.getStatus() == TenantMaintenanceRequest.MaintenanceStatus.COMPLETED) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "This maintenance request is already closed."
            );
        }

        entity.setStatus(newStatus);

        return toResponse(
                maintenanceRepository.save(entity)
        );
    }

    @Override
    public void deleteRequest(Long id, String email) {

        User owner = getOwner(email);

        TenantMaintenanceRequest entity =
                findOwnedRequest(id, owner.getId());

        if (entity.getStatus() == TenantMaintenanceRequest.MaintenanceStatus.IN_PROGRESS) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "An in-progress request cannot be deleted. Change its status first."
            );
        }

        maintenanceRepository.delete(entity);
    }

    // =========================================================
    // MAINTENANCE STATISTICS
    // =========================================================

    @Override
    @Transactional(readOnly = true)
    public TenantMaintenanceStatisticsDTO getStatistics(
            String email) {

        User owner = getOwner(email);

        List<TenantMaintenanceRequest> requests =
                maintenanceRepository
                        .findByOwner_IdOrderByCreatedAtDesc(owner.getId());

        long total = requests.size();

        long pending = requests.stream()
                .filter(r ->
                        r.getStatus() == TenantMaintenanceRequest.MaintenanceStatus.REPORTED ||
                                r.getStatus() == TenantMaintenanceRequest.MaintenanceStatus.PENDING
                ).count();

        long assigned = requests.stream()
                .filter(r ->
                        r.getStatus() == TenantMaintenanceRequest.MaintenanceStatus.ASSIGNED
                ).count();

        long inProgress = requests.stream()
                .filter(r ->
                        r.getStatus() == TenantMaintenanceRequest.MaintenanceStatus.IN_PROGRESS
                ).count();

        long overdue = requests.stream()
                .filter(r ->
                        r.getDueDate() != null &&
                                r.getDueDate().isBefore(LocalDate.now()) &&
                                r.getStatus() != TenantMaintenanceRequest.MaintenanceStatus.COMPLETED &&
                                r.getStatus() != TenantMaintenanceRequest.MaintenanceStatus.CANCELLED
                ).count();

        long completed = requests.stream()
                .filter(r ->
                        r.getStatus() == TenantMaintenanceRequest.MaintenanceStatus.COMPLETED
                ).count();

        long cancelled = requests.stream()
                .filter(r ->
                        r.getStatus() == TenantMaintenanceRequest.MaintenanceStatus.CANCELLED
                ).count();

        BigDecimal estimatedCost = requests.stream()
                .map(r -> safeAmount(r.getEstimatedCost()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal actualCost = requests.stream()
                .map(r -> safeAmount(r.getActualCost()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        return new TenantMaintenanceStatisticsDTO(
                total,
                pending,
                assigned,
                inProgress,
                overdue,
                completed,
                cancelled,
                estimatedCost,
                actualCost
        );
    }

    // =========================================================
    // PREVENTIVE MAINTENANCE
    // =========================================================

    @Override
    @Transactional(readOnly = true)
    public List<TenantPreventiveMaintenanceDTO> getPreventiveTasks(
            String email) {

        User owner = getOwner(email);

        return preventiveRepository
                .findByOwner_IdOrderByNextDueAsc(owner.getId())
                .stream()
                .map(this::toPreventiveResponse)
                .toList();
    }

    @Override
    public TenantPreventiveMaintenanceDTO createPreventiveTask(
            TenantPreventiveMaintenanceDTO request,
            String email) {

        User owner = getOwner(email);
        validatePreventiveRequest(request);

        TenantProperty property =
                getOwnedProperty(request.propertyId(), owner.getId());

        TenantUnit unit =
                getOwnedUnit(request.unitId(), property);

        TenantPreventiveMaintenanceTask entity =
                new TenantPreventiveMaintenanceTask();

        entity.setOwner(owner);
        entity.setProperty(property);
        entity.setUnit(unit);

        applyPreventiveData(entity, request);

        entity = preventiveRepository.save(entity);

        // Automatically create its reminder.
        synchronisePreventiveReminder(entity, owner);

        return toPreventiveResponse(entity);
    }

    @Override
    public TenantPreventiveMaintenanceDTO updatePreventiveTask(
            Long id,
            TenantPreventiveMaintenanceDTO request,
            String email) {

        User owner = getOwner(email);
        validatePreventiveRequest(request);

        TenantPreventiveMaintenanceTask entity =
                findOwnedPreventiveTask(id, owner.getId());

        TenantProperty property =
                getOwnedProperty(request.propertyId(), owner.getId());

        TenantUnit unit =
                getOwnedUnit(request.unitId(), property);

        entity.setProperty(property);
        entity.setUnit(unit);

        applyPreventiveData(entity, request);

        entity = preventiveRepository.save(entity);

        // Update the existing linked reminder.
        synchronisePreventiveReminder(entity, owner);

        return toPreventiveResponse(entity);
    }

    @Override
    public void deletePreventiveTask(Long id, String email) {

        User owner = getOwner(email);

        TenantPreventiveMaintenanceTask entity =
                findOwnedPreventiveTask(id, owner.getId());

        // Cancel the linked reminder before deleting the task.
        cancelPreventiveReminder(entity.getId());

        preventiveRepository.delete(entity);
    }

    // =========================================================
    // VALIDATION
    // =========================================================

    private void validateRequest(TenantMaintenanceRequestDTO request) {

        if (request == null ||
                request.title() == null ||
                request.title().isBlank()) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Maintenance title is required."
            );
        }

        if (request.title().trim().length() > 150) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Maintenance title cannot exceed 150 characters."
            );
        }

        if (request.category() == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Maintenance category is required."
            );
        }

        if (request.priority() == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Maintenance priority is required."
            );
        }

        if (request.dueDate() != null &&
                request.reportedDate() != null &&
                request.dueDate().isBefore(request.reportedDate())) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "The due date cannot be earlier than the reported date."
            );
        }

        validateAmount(request.estimatedCost(), "Estimated cost");
        validateAmount(request.actualCost(), "Actual cost");
    }

    private void validatePreventiveRequest(
            TenantPreventiveMaintenanceDTO request) {

        if (request == null ||
                request.title() == null ||
                request.title().isBlank()) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Preventive maintenance title is required."
            );
        }

        if (request.category() == null ||
                request.frequency() == null ||
                request.frequency().isBlank() ||
                request.nextDue() == null) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Category, frequency and next due date are required."
            );
        }
    }

    private void validateAmount(BigDecimal amount, String field) {

        if (amount != null && amount.compareTo(BigDecimal.ZERO) < 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    field + " cannot be negative."
            );
        }
    }

    private BigDecimal safeAmount(BigDecimal amount) {
        return amount == null ? BigDecimal.ZERO : amount;
    }

    // =========================================================
    // ENTITY MAPPING
    // =========================================================

    private void applyRequestData(
            TenantMaintenanceRequest entity,
            TenantMaintenanceRequestDTO request,
            boolean creating) {

        entity.setTitle(request.title().trim());
        entity.setDescription(request.description());
        entity.setCategory(request.category());
        entity.setPriority(request.priority());

        if (request.status() != null) {
            entity.setStatus(request.status());
        } else if (creating) {
            entity.setStatus(
                    TenantMaintenanceRequest.MaintenanceStatus.REPORTED
            );
        }

        entity.setReportedDate(
                request.reportedDate() != null
                        ? request.reportedDate()
                        : LocalDate.now()
        );

        entity.setDueDate(request.dueDate());
        entity.setAssignedTo(request.assignedTo());
        entity.setEstimatedCost(safeAmount(request.estimatedCost()));
        entity.setActualCost(safeAmount(request.actualCost()));
        entity.setNotes(request.notes());
    }

    private TenantMaintenanceResponseDTO toResponse(
            TenantMaintenanceRequest entity) {

        TenantProperty property = entity.getProperty();
        TenantUnit unit = entity.getUnit();
        TenantResident tenant = entity.getTenant();

        return new TenantMaintenanceResponseDTO(
                entity.getId(),
                entity.getReference(),
                entity.getTitle(),
                entity.getDescription(),

                property.getId(),
                property.getName(),

                unit != null ? unit.getId() : null,
                unit != null ? unit.getUnitNumber() : null,

                tenant != null ? tenant.getId() : null,
                tenant != null ? tenant.getFullName() : null,

                entity.getCategory(),
                entity.getPriority(),
                entity.getStatus(),

                entity.getReportedDate(),
                entity.getDueDate(),
                entity.getAssignedTo(),

                safeAmount(entity.getEstimatedCost()),
                safeAmount(entity.getActualCost()),

                entity.getNotes(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }

    private void applyPreventiveData(
            TenantPreventiveMaintenanceTask entity,
            TenantPreventiveMaintenanceDTO request) {

        entity.setTitle(request.title().trim());
        entity.setDescription(request.description());
        entity.setCategory(request.category());
        entity.setFrequency(request.frequency().trim());
        entity.setNextDue(request.nextDue());
        entity.setLastCompleted(request.lastCompleted());
        entity.setAssignedTo(request.assignedTo());
        entity.setNotes(request.notes());

        TenantPreventiveMaintenanceTask.TaskStatus status =
                request.status();

        if (status == null ||
                status == TenantPreventiveMaintenanceTask.TaskStatus.DUE ||
                status == TenantPreventiveMaintenanceTask.TaskStatus.OVERDUE) {

            status = request.nextDue().isBefore(LocalDate.now())
                    ? TenantPreventiveMaintenanceTask.TaskStatus.OVERDUE
                    : request.nextDue().isEqual(LocalDate.now())
                    ? TenantPreventiveMaintenanceTask.TaskStatus.DUE
                    : TenantPreventiveMaintenanceTask.TaskStatus.SCHEDULED;
        }

        entity.setStatus(status);
    }

    private TenantPreventiveMaintenanceDTO toPreventiveResponse(
            TenantPreventiveMaintenanceTask entity) {

        TenantProperty property = entity.getProperty();
        TenantUnit unit = entity.getUnit();

        LocalDate nextDue = entity.getNextDue();

        TenantPreventiveMaintenanceTask.TaskStatus status =
                entity.getStatus();

        if (status != TenantPreventiveMaintenanceTask.TaskStatus.COMPLETED
                && status != TenantPreventiveMaintenanceTask.TaskStatus.INACTIVE
                && nextDue != null) {

            status = nextDue.isBefore(LocalDate.now())
                    ? TenantPreventiveMaintenanceTask.TaskStatus.OVERDUE
                    : nextDue.isEqual(LocalDate.now())
                    ? TenantPreventiveMaintenanceTask.TaskStatus.DUE
                    : TenantPreventiveMaintenanceTask.TaskStatus.SCHEDULED;
        }

        return new TenantPreventiveMaintenanceDTO(
                entity.getId(),
                entity.getTitle(),
                entity.getDescription(),

                property != null ? property.getId() : null,
                property != null ? property.getName() : null,

                unit != null ? unit.getId() : null,
                unit != null ? unit.getUnitNumber() : null,

                entity.getCategory(),
                entity.getFrequency(),
                nextDue,
                entity.getLastCompleted(),
                entity.getAssignedTo(),

                status,
                entity.getNotes(),

                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }

    // =========================================================
    // OWNER-SCOPED ENTITY RETRIEVAL
    // =========================================================

    private TenantMaintenanceRequest findOwnedRequest(
            Long id,
            Long ownerId) {

        return maintenanceRepository
                .findByIdAndOwner_Id(id, ownerId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Maintenance request was not found."
                ));
    }

    private TenantPreventiveMaintenanceTask findOwnedPreventiveTask(
            Long id,
            Long ownerId) {

        return preventiveRepository
                .findByIdAndOwner_Id(id, ownerId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Preventive maintenance task was not found."
                ));
    }


    // =========================================================
// PREVENTIVE MAINTENANCE → REMINDER SYNCHRONISATION
// =========================================================

    private void synchronisePreventiveReminder(
            TenantPreventiveMaintenanceTask task,
            User owner) {

        if (task == null || task.getId() == null) {
            return;
        }

        TenantReminder reminder = reminderRepository
                .findFirstByMaintenanceTaskIdOrderByCreatedAtDesc(
                        task.getId()
                )
                .orElseGet(TenantReminder::new);

        boolean creating = reminder.getId() == null;

        boolean dateChanged = !creating
                && reminder.getDueDate() != null
                && !reminder.getDueDate().equals(task.getNextDue());

        TenantPreventiveMaintenanceTask.TaskStatus taskStatus =
                task.getStatus();

        // Completed and inactive tasks must not have active reminders.
        if (taskStatus ==
                TenantPreventiveMaintenanceTask.TaskStatus.COMPLETED
                || taskStatus ==
                TenantPreventiveMaintenanceTask.TaskStatus.INACTIVE) {

            cancelPreventiveReminder(reminder);
            return;
        }

        // Link the reminder to its originating preventive task.
        reminder.setMaintenanceTaskId(task.getId());

        // Property and unit references.
        reminder.setPropertyId(task.getProperty().getId());

        reminder.setUnitId(
                task.getUnit() != null
                        ? task.getUnit().getId()
                        : null
        );

        // Preventive maintenance reminder details.
        reminder.setTitle(
                "Preventive Maintenance: " + task.getTitle()
        );

        reminder.setMessage(buildPreventiveReminderMessage(task));

        reminder.setType(
                TenantReminder.ReminderType.MAINTENANCE
        );

        reminder.setChannel(
                TenantReminder.ReminderChannel.IN_APP
        );

        reminder.setDueDate(task.getNextDue());

        // Schedule the reminder for 9:00 AM on the due date.
        reminder.setScheduledAt(
                task.getNextDue().atTime(9, 0)
        );

        reminder.setAssignedTo(task.getAssignedTo());

        reminder.setCreatedBy(
                creating
                        ? owner.getEmail()
                        : reminder.getCreatedBy()
        );

        // Stable key prevents duplicate reminders for the same task.
        reminder.setIdempotencyKey(
                "PREVENTIVE_MAINTENANCE:"
                        + owner.getId()
                        + ":"
                        + task.getId()
        );

        // Reactivate a cancelled reminder or reset it when
        // the maintenance due date has changed.
        if (creating || dateChanged
                || reminder.getStatus() ==
                TenantReminder.ReminderStatus.CANCELLED
                || reminder.getStatus() ==
                TenantReminder.ReminderStatus.FOLLOWED_UP) {

            reminder.setStatus(
                    TenantReminder.ReminderStatus.PENDING
            );

            reminder.setCancelledAt(null);
            reminder.setLastError(null);
            reminder.setAttemptCount(0);
            reminder.setLastAttemptAt(null);
            reminder.setNextAttemptAt(null);
        }

        reminderRepository.save(reminder);
    }


// =========================================================
// PREVENTIVE REMINDER MESSAGE
// =========================================================

    private String buildPreventiveReminderMessage(
            TenantPreventiveMaintenanceTask task) {

        StringBuilder message = new StringBuilder();

        message.append("Scheduled preventive maintenance is due.");

        message.append("\nTask: ")
                .append(task.getTitle());

        message.append("\nProperty: ")
                .append(task.getProperty().getName());

        if (task.getUnit() != null) {
            message.append("\nUnit: ")
                    .append(task.getUnit().getUnitNumber());
        }

        message.append("\nCategory: ")
                .append(task.getCategory());

        message.append("\nFrequency: ")
                .append(task.getFrequency());

        message.append("\nDue date: ")
                .append(task.getNextDue());

        if (task.getAssignedTo() != null
                && !task.getAssignedTo().isBlank()) {

            message.append("\nAssigned to: ")
                    .append(task.getAssignedTo());
        }

        return message.toString();
    }


// =========================================================
// CANCEL PREVENTIVE REMINDER
// =========================================================

    private void cancelPreventiveReminder(
            TenantReminder reminder) {

        if (reminder == null || reminder.getId() == null) {
            return;
        }

        if (reminder.getStatus() ==
                TenantReminder.ReminderStatus.CANCELLED) {
            return;
        }

        reminder.setStatus(
                TenantReminder.ReminderStatus.CANCELLED
        );

        reminder.setCancelledAt(
                java.time.LocalDateTime.now()
        );

        reminderRepository.save(reminder);
    }


// =========================================================
// CANCEL REMINDER BY PREVENTIVE TASK
// =========================================================

    private void cancelPreventiveReminder(
            Long maintenanceTaskId) {

        if (maintenanceTaskId == null) {
            return;
        }

        reminderRepository
                .findFirstByMaintenanceTaskIdOrderByCreatedAtDesc(
                        maintenanceTaskId
                )
                .ifPresent(this::cancelPreventiveReminder);
    }

    @Override
    @Transactional(readOnly = true)
    public TenantPreventiveMaintenanceDTO getPreventiveTask(
            Long id,
            String email) {

        User owner = getOwner(email);

        TenantPreventiveMaintenanceTask task =
                findOwnedPreventiveTask(id, owner.getId());

        return toPreventiveResponse(task);
    }
}