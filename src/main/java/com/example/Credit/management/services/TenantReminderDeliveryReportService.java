
package com.example.Credit.management.services;

import com.example.Credit.management.DTO.TenantReminderDeliveryReportResponse;
import com.example.Credit.management.Model.Role;
import com.example.Credit.management.Model.TenantReminder;
import com.example.Credit.management.Model.TenantResident;
import com.example.Credit.management.Model.User;
import com.example.Credit.management.Repository.TenantReminderRepository;
import com.example.Credit.management.Repository.TenantResidentRepository;
import com.example.Credit.management.Repository.UserRepository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class TenantReminderDeliveryReportService {

    private final TenantReminderRepository reminderRepository;
    private final TenantResidentRepository tenantRepository;
    private final UserRepository userRepository;

    public TenantReminderDeliveryReportService(
            TenantReminderRepository reminderRepository,
            TenantResidentRepository tenantRepository,
            UserRepository userRepository
    ) {
        this.reminderRepository = reminderRepository;
        this.tenantRepository = tenantRepository;
        this.userRepository = userRepository;
    }

    // =====================================================
    // REPORT SUMMARY RESPONSE
    // =====================================================

    public record DeliveryReportSummary(
            long total,
            long pending,
            long scheduled,
            long processing,
            long sent,
            long delivered,
            long failed,
            long cancelled,
            long followedUp
    ) {}

    // =====================================================
    // AUTHENTICATED ACTOR
    // =====================================================

    private User requireActor(String actor) {

        if (actor == null || actor.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication required."
            );
        }

        return userRepository.findByEmail(actor.trim())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Authenticated user not found."
                ));
    }

    private boolean isAdmin(User user) {
        return user.getRole() == Role.ADMIN;
    }

    private void requireAuthorized(User user) {

        if (user.getRole() != Role.ADMIN
                && user.getRole() != Role.TENANT_AGENT) {

            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "You are not authorized to view tenant delivery reports."
            );
        }
    }

    // =====================================================
    // PAGINATED DELIVERY REPORT
    // =====================================================

    public Page<TenantReminderDeliveryReportResponse> getReports(
            String actor,
            TenantReminder.ReminderStatus status,
            TenantReminder.ReminderChannel channel,
            TenantReminder.ReminderType type,
            Long tenantId,
            LocalDateTime fromDate,
            LocalDateTime toDate,
            int page,
            int size
    ) {

        User currentUser = requireActor(actor);
        requireAuthorized(currentUser);

        validateFilters(tenantId, fromDate, toDate);

        /*
         * Administrators can view all delivery reports.
         *
         * Tenant agents can only view reminders belonging
         * to residents whose owner is their authenticated
         * user account.
         *
         * This includes automatically generated reminders,
         * regardless of the scheduler's createdBy email.
         */
        Long ownerId = isAdmin(currentUser)
                ? null
                : currentUser.getId();

        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);

        Pageable pageable = PageRequest.of(
                safePage,
                safeSize,
                Sort.by(
                        Sort.Direction.DESC,
                        "createdAt"
                )
        );

        Page<TenantReminder> reminders =
                reminderRepository.searchDeliveryReportsDynamic(
                        ownerId,
                        status,
                        channel,
                        type,
                        tenantId,
                        fromDate,
                        toDate,
                        pageable
                );

        if (reminders.isEmpty()) {
            return new PageImpl<>(
                    List.of(),
                    pageable,
                    reminders.getTotalElements()
            );
        }

        // =================================================
        // FETCH TENANTS IN ONE DATABASE OPERATION
        // =================================================

        List<Long> tenantIds = reminders.getContent()
                .stream()
                .map(TenantReminder::getTenantId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        Map<Long, TenantResident> tenants =
                tenantRepository.findAllById(tenantIds)
                        .stream()
                        .collect(Collectors.toMap(
                                TenantResident::getId,
                                Function.identity(),
                                (first, second) -> first
                        ));

        // =================================================
        // MAP REPORT RESPONSES
        // =================================================

        List<TenantReminderDeliveryReportResponse> reportRows =
                reminders.getContent()
                        .stream()
                        .map(reminder ->
                                TenantReminderDeliveryReportResponse.from(
                                        reminder,
                                        tenants.get(reminder.getTenantId())
                                )
                        )
                        .toList();

        return new PageImpl<>(
                reportRows,
                pageable,
                reminders.getTotalElements()
        );
    }

    // =====================================================
    // DELIVERY REPORT DASHBOARD SUMMARY
    // =====================================================

    public DeliveryReportSummary getSummary(
            String actor,
            Long tenantId,
            LocalDateTime fromDate,
            LocalDateTime toDate
    ) {

        User currentUser = requireActor(actor);
        requireAuthorized(currentUser);

        validateFilters(tenantId, fromDate, toDate);

        /*
         * Use exactly the same ownership scope as the
         * paginated report.
         */
        Long ownerId = isAdmin(currentUser)
                ? null
                : currentUser.getId();

        long total =
                reminderRepository.countDeliveryReportsDynamic(
                        ownerId,
                        fromDate,
                        toDate,
                        tenantId
                );

        return new DeliveryReportSummary(
                total,

                count(
                        ownerId,
                        fromDate,
                        toDate,
                        tenantId,
                        TenantReminder.ReminderStatus.PENDING
                ),

                count(
                        ownerId,
                        fromDate,
                        toDate,
                        tenantId,
                        TenantReminder.ReminderStatus.SCHEDULED
                ),

                count(
                        ownerId,
                        fromDate,
                        toDate,
                        tenantId,
                        TenantReminder.ReminderStatus.PROCESSING
                ),

                count(
                        ownerId,
                        fromDate,
                        toDate,
                        tenantId,
                        TenantReminder.ReminderStatus.SENT
                ),

                count(
                        ownerId,
                        fromDate,
                        toDate,
                        tenantId,
                        TenantReminder.ReminderStatus.DELIVERED
                ),

                count(
                        ownerId,
                        fromDate,
                        toDate,
                        tenantId,
                        TenantReminder.ReminderStatus.FAILED
                ),

                count(
                        ownerId,
                        fromDate,
                        toDate,
                        tenantId,
                        TenantReminder.ReminderStatus.CANCELLED
                ),

                count(
                        ownerId,
                        fromDate,
                        toDate,
                        tenantId,
                        TenantReminder.ReminderStatus.FOLLOWED_UP
                )
        );
    }

    // =====================================================
    // COUNT BY STATUS
    // =====================================================

    private long count(
            Long ownerId,
            LocalDateTime fromDate,
            LocalDateTime toDate,
            Long tenantId,
            TenantReminder.ReminderStatus status
    ) {

        return reminderRepository.countDeliveryReportsByStatusDynamic(
                ownerId,
                fromDate,
                toDate,
                tenantId,
                status
        );
    }

    // =====================================================
    // VALIDATE REPORT FILTERS
    // =====================================================

    private void validateFilters(
            Long tenantId,
            LocalDateTime fromDate,
            LocalDateTime toDate
    ) {

        if (tenantId != null && tenantId <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid tenant ID."
            );
        }

        if (fromDate != null
                && toDate != null
                && fromDate.isAfter(toDate)) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Report start date cannot be after the end date."
            );
        }
    }
}