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

    public TenantMaintenanceServiceImpl(
            TenantMaintenanceRequestRepository maintenanceRepository,
            TenantPreventiveMaintenanceRepository preventiveRepository,
            TenantPropertyRepository propertyRepository,
            TenantUnitRepository unitRepository,
            TenantResidentRepository residentRepository,
            TenantLeaseRepository leaseRepository,
            UserRepository userRepository) {

        this.maintenanceRepository = maintenanceRepository;
        this.preventiveRepository = preventiveRepository;
        this.propertyRepository = propertyRepository;
        this.unitRepository = unitRepository;
        this.residentRepository = residentRepository;
        this.leaseRepository = leaseRepository;
        this.userRepository = userRepository;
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

        return toPreventiveResponse(
                preventiveRepository.save(entity)
        );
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

        return toPreventiveResponse(
                preventiveRepository.save(entity)
        );
    }

    @Override
    public void deletePreventiveTask(Long id, String email) {

        User owner = getOwner(email);

        TenantPreventiveMaintenanceTask entity =
                findOwnedPreventiveTask(id, owner.getId());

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

        TenantPreventiveMaintenanceTask.TaskStatus status =
                entity.getStatus();

        if (status != TenantPreventiveMaintenanceTask.TaskStatus.COMPLETED &&
                status != TenantPreventiveMaintenanceTask.TaskStatus.INACTIVE) {

            status = entity.getNextDue().isBefore(LocalDate.now())
                    ? TenantPreventiveMaintenanceTask.TaskStatus.OVERDUE
                    : entity.getNextDue().isEqual(LocalDate.now())
                    ? TenantPreventiveMaintenanceTask.TaskStatus.DUE
                    : TenantPreventiveMaintenanceTask.TaskStatus.SCHEDULED;
        }

        return new TenantPreventiveMaintenanceDTO(
                entity.getId(),
                entity.getTitle(),
                entity.getDescription(),

                property.getId(),
                property.getName(),

                unit != null ? unit.getId() : null,
                unit != null ? unit.getUnitNumber() : null,

                entity.getCategory(),
                entity.getFrequency(),
                entity.getNextDue(),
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
}