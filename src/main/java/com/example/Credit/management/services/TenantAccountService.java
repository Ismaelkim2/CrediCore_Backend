
package com.example.Credit.management.services;

import com.example.Credit.management.DTO.TenantAccountSummaryResponse;
import com.example.Credit.management.DTO.TenantRentStatementResponse;
import com.example.Credit.management.Model.*;
import com.example.Credit.management.Repository.TenantLeaseRepository;
import com.example.Credit.management.Repository.TenantPaymentAllocationRepository;
import com.example.Credit.management.Repository.TenantRentChargeRepository;
import com.example.Credit.management.Repository.TenantRentPaymentRepository;
import com.example.Credit.management.Repository.UserRepository;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

@Service
@Transactional(readOnly = true)
public class TenantAccountService {

    private static final BigDecimal ZERO = BigDecimal.ZERO;

    private final TenantLeaseRepository leaseRepository;
    private final TenantRentChargeRepository chargeRepository;
    private final TenantRentPaymentRepository paymentRepository;
    private final TenantPaymentAllocationRepository allocationRepository;
    private final UserRepository userRepository;

    public TenantAccountService(
            TenantLeaseRepository leaseRepository,
            TenantRentChargeRepository chargeRepository,
            TenantRentPaymentRepository paymentRepository,
            TenantPaymentAllocationRepository allocationRepository,
            UserRepository userRepository
    ) {
        this.leaseRepository = leaseRepository;
        this.chargeRepository = chargeRepository;
        this.paymentRepository = paymentRepository;
        this.allocationRepository = allocationRepository;
        this.userRepository = userRepository;
    }

    // =========================================================
    // TENANT ACCOUNT REGISTER
    // =========================================================

    public List<TenantAccountSummaryResponse> getAccounts(String email) {

        User owner = getOwner(email);

        return leaseRepository
                .findByOwner_IdOrderByCreatedAtDesc(owner.getId())
                .stream()
                .map(lease -> buildSummary(lease, owner.getId()))
                .toList();
    }

    public TenantAccountSummaryResponse getAccount(
            Long leaseId,
            String email
    ) {

        User owner = getOwner(email);

        TenantLease lease = getOwnedLease(
                leaseId,
                owner.getId()
        );

        return buildSummary(lease, owner.getId());
    }


// =========================================================
// BUILD TENANT ACCOUNT SUMMARY
// =========================================================

    private TenantAccountSummaryResponse buildSummary(
            TenantLease lease,
            Long ownerId
    ) {

        List<TenantRentCharge> charges =
                chargeRepository
                        .findByOwner_IdAndLease_IdOrderByPeriodStartAsc(
                                ownerId,
                                lease.getId()
                        );

        List<TenantRentPayment> payments =
                paymentRepository
                        .findByOwner_IdAndLease_IdOrderByReceivedAtDesc(
                                ownerId,
                                lease.getId()
                        );

        // -----------------------------------------------------
        // TOTAL RENT CHARGED
        // -----------------------------------------------------

        BigDecimal totalCharges = charges.stream()
                .map(TenantRentCharge::getAmount)
                .filter(Objects::nonNull)
                .reduce(ZERO, BigDecimal::add);

        // -----------------------------------------------------
        // TOTAL OUTSTANDING
        // -----------------------------------------------------

        BigDecimal outstanding = charges.stream()
                .map(TenantRentCharge::getBalance)
                .filter(Objects::nonNull)
                .filter(balance -> balance.compareTo(ZERO) > 0)
                .reduce(ZERO, BigDecimal::add);

        LocalDate today = LocalDate.now();

        // -----------------------------------------------------
        // OVERDUE ARREARS
        // -----------------------------------------------------

        BigDecimal overdue = charges.stream()
                .filter(charge -> charge.getDueDate() != null)
                .filter(charge -> charge.getDueDate().isBefore(today))
                .map(TenantRentCharge::getBalance)
                .filter(Objects::nonNull)
                .filter(balance -> balance.compareTo(ZERO) > 0)
                .reduce(ZERO, BigDecimal::add);

        // -----------------------------------------------------
        // VALID POSTED PAYMENTS
        // -----------------------------------------------------

        BigDecimal validPayments = payments.stream()
                .filter(payment ->
                        payment.getStatus()
                                == TenantRentPayment.PaymentStatus.POSTED
                )
                .map(TenantRentPayment::getAmount)
                .filter(Objects::nonNull)
                .reduce(ZERO, BigDecimal::add);

        // -----------------------------------------------------
        // POSTED PAYMENT IDS
        // -----------------------------------------------------

        List<Long> postedPaymentIds = payments.stream()
                .filter(payment ->
                        payment.getStatus()
                                == TenantRentPayment.PaymentStatus.POSTED
                )
                .map(TenantRentPayment::getId)
                .filter(Objects::nonNull)
                .toList();

        // -----------------------------------------------------
        // PAYMENT ALLOCATIONS
        // -----------------------------------------------------

        List<TenantPaymentAllocation> allocations =
                postedPaymentIds.isEmpty()
                        ? List.of()
                        : allocationRepository
                        .findByPayment_Owner_IdAndPayment_Lease_IdOrderByIdAsc(
                                ownerId,
                                lease.getId()
                        )
                        .stream()
                        .filter(allocation ->
                                allocation.getPayment() != null
                                        && allocation.getPayment().getStatus()
                                        == TenantRentPayment.PaymentStatus.POSTED
                        )
                        .toList();

        BigDecimal allocatedPayments = ZERO;

        for (TenantPaymentAllocation allocation : allocations) {

            TenantRentCharge charge = allocation.getCharge();

            if (charge == null
                    || charge.getOwner() == null
                    || charge.getLease() == null
                    || !charge.getOwner().getId().equals(ownerId)
                    || !charge.getLease().getId().equals(lease.getId())) {

                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "A payment allocation has inconsistent ownership information."
                );
            }

            if (allocation.getAmount() != null) {
                allocatedPayments = allocatedPayments.add(
                        allocation.getAmount()
                );
            }
        }

        // -----------------------------------------------------
        // AVAILABLE CREDIT
        // -----------------------------------------------------

        BigDecimal credit = validPayments
                .subtract(allocatedPayments)
                .max(ZERO);

        // -----------------------------------------------------
        // NEXT RENT DUE DATE
        // -----------------------------------------------------

        LocalDate nextRentDueDate = calculateNextRentDueDate(
                lease,
                charges,
                credit
        );

        // -----------------------------------------------------
        // NET ACCOUNT POSITION
        // -----------------------------------------------------

        BigDecimal netPosition = totalCharges.subtract(validPayments);

        // -----------------------------------------------------
        // TENANT PROFILE DETAILS
        // -----------------------------------------------------

        TenantResident tenant = lease.getTenant();

        // Actual tenant resident database ID.
        // This is different from the lease ID.
        Long tenantId = tenant != null
                ? tenant.getId()
                : null;

        String tenantName = tenant != null
                ? tenant.getFullName()
                : "Unknown Tenant";

        String tenantImageUrl = tenant != null
                ? tenant.getImageUrl()
                : null;

        String tenantPhoneNumber = tenant != null
                ? tenant.getPhoneNumber()
                : null;

        String tenantEmail = tenant != null
                ? tenant.getEmail()
                : null;

        String tenantAddress = tenant != null
                ? tenant.getAddress()
                : null;

        String tenantIdentificationNumber = null;

        if (tenant != null) {

            String identificationType =
                    tenant.getIdentificationType() != null
                            ? tenant.getIdentificationType().name()
                            : null;

            String identificationNumber =
                    tenant.getIdentificationNumber();

            if (identificationType != null
                    && identificationNumber != null
                    && !identificationNumber.isBlank()) {

                tenantIdentificationNumber =
                        identificationType + " - " + identificationNumber;

            } else if (identificationNumber != null
                    && !identificationNumber.isBlank()) {

                tenantIdentificationNumber = identificationNumber;
            }
        }

        String tenantOccupation = null;

        String tenantEmergencyContactName = tenant != null
                ? tenant.getEmergencyContactName()
                : null;

        String tenantEmergencyContactPhone = tenant != null
                ? tenant.getEmergencyContactPhone()
                : null;

        // -----------------------------------------------------
        // PROPERTY AND UNIT DETAILS
        // -----------------------------------------------------

        String propertyName =
                lease.getUnit() != null
                        && lease.getUnit().getProperty() != null
                        ? lease.getUnit().getProperty().getName()
                        : "Property not specified";

        String unitName =
                lease.getUnit() != null
                        ? lease.getUnit().getUnitNumber()
                        : "Unit not specified";

        // -----------------------------------------------------
        // LEASE DETAILS
        // -----------------------------------------------------

        String leaseReference = lease.getLeaseCode();

        LocalDate leaseStartDate = lease.getStartDate();

        LocalDate leaseEndDate = lease.getEndDate();

        BigDecimal monthlyRent = lease.getMonthlyRent();

        BigDecimal securityDeposit = lease.getDepositAmount();

        Integer rentDueDay = lease.getRentDueDay();

        String leaseStatus = lease.getStatus() != null
                ? lease.getStatus().name()
                : null;

        // -----------------------------------------------------
        // RETURN ACCOUNT SUMMARY
        // -----------------------------------------------------

        return new TenantAccountSummaryResponse(

                // Account identification
                lease.getId(),
                tenantId,
                leaseReference,
                tenantName,
                tenantImageUrl,

                // Financial information
                totalCharges,
                validPayments,
                outstanding,
                overdue,
                credit,
                netPosition,
                nextRentDueDate,

                // Property information
                propertyName,
                unitName,

                // Tenant contact information
                tenantPhoneNumber,
                tenantEmail,
                tenantAddress,

                // Tenant registration information
                tenantIdentificationNumber,
                tenantOccupation,
                tenantEmergencyContactName,
                tenantEmergencyContactPhone,

                // Lease information
                leaseStartDate,
                leaseEndDate,
                monthlyRent,
                securityDeposit,
                rentDueDay,
                leaseStatus
        );
    }

    // =========================================================
    // TENANT RENT STATEMENT
    // =========================================================

    public TenantRentStatementResponse getStatement(
            Long leaseId,
            LocalDate from,
            LocalDate to,
            String email
    ) {

        if (from == null || to == null || from.isAfter(to)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "A valid statement date range is required."
            );
        }

        User owner = getOwner(email);

        TenantLease lease = getOwnedLease(
                leaseId,
                owner.getId()
        );

        List<TenantRentCharge> charges =
                chargeRepository
                        .findByOwner_IdAndLease_IdOrderByPeriodStartAsc(
                                owner.getId(),
                                leaseId
                        );

        List<TenantRentPayment> payments =
                paymentRepository
                        .findByOwner_IdAndLease_IdOrderByReceivedAtDesc(
                                owner.getId(),
                                leaseId
                        );

        List<TenantRentStatementResponse.Transaction> allTransactions =
                new ArrayList<>();

        // -----------------------------------------------------
        // RENT CHARGES
        // -----------------------------------------------------

        for (TenantRentCharge charge : charges) {

            LocalDate transactionDate = charge.getPeriodStart();

            allTransactions.add(
                    new TenantRentStatementResponse.Transaction(
                            transactionDate,
                            "RENT_CHARGE",
                            "CHARGE-" + charge.getId(),
                            "Rent charge for "
                                    + charge.getPeriodStart()
                                    + " to "
                                    + charge.getPeriodEnd(),
                            charge.getAmount(),
                            ZERO,
                            ZERO
                    )
            );
        }

        // -----------------------------------------------------
        // PAYMENTS AND REVERSALS
        // -----------------------------------------------------

        for (TenantRentPayment payment : payments) {

            if (payment.getReceivedAt() == null) {
                continue;
            }

            LocalDate receivedDate =
                    payment.getReceivedAt().toLocalDate();

            allTransactions.add(
                    new TenantRentStatementResponse.Transaction(
                            receivedDate,
                            "PAYMENT",
                            payment.getPaymentReference(),
                            "Rent payment received via "
                                    + payment.getPaymentMethod(),
                            ZERO,
                            payment.getAmount(),
                            ZERO
                    )
            );

            if (payment.getReversedAt() != null) {

                allTransactions.add(
                        new TenantRentStatementResponse.Transaction(
                                payment.getReversedAt().toLocalDate(),
                                "REVERSAL",
                                payment.getPaymentReference(),
                                "Payment reversal: "
                                        + (payment.getReversalReason() == null
                                        ? "No reason supplied"
                                        : payment.getReversalReason()),
                                payment.getAmount(),
                                ZERO,
                                ZERO
                        )
                );
            }
        }

        // -----------------------------------------------------
        // ORDER TRANSACTIONS
        // -----------------------------------------------------

        Comparator<TenantRentStatementResponse.Transaction> ordering =
                Comparator.comparing(
                        TenantRentStatementResponse.Transaction::date,
                        Comparator.nullsLast(Comparator.naturalOrder())
                ).thenComparing(
                        TenantRentStatementResponse.Transaction::type,
                        Comparator.nullsLast(Comparator.naturalOrder())
                ).thenComparing(
                        TenantRentStatementResponse.Transaction::reference,
                        Comparator.nullsLast(Comparator.naturalOrder())
                );

        allTransactions.sort(ordering);

        // -----------------------------------------------------
        // OPENING BALANCE
        // -----------------------------------------------------

        BigDecimal openingBalance = ZERO;

        for (TenantRentStatementResponse.Transaction transaction
                : allTransactions) {

            if (transaction.date() != null
                    && transaction.date().isBefore(from)) {

                openingBalance = openingBalance
                        .add(transaction.debit())
                        .subtract(transaction.credit());
            }
        }

        // -----------------------------------------------------
        // FILTER STATEMENT PERIOD
        // -----------------------------------------------------

        List<TenantRentStatementResponse.Transaction> periodTransactions =
                allTransactions.stream()
                        .filter(transaction -> transaction.date() != null)
                        .filter(transaction -> !transaction.date().isBefore(from))
                        .filter(transaction -> !transaction.date().isAfter(to))
                        .toList();

        BigDecimal runningBalance = openingBalance;
        BigDecimal totalStatementCharges = ZERO;
        BigDecimal totalPayments = ZERO;
        BigDecimal totalReversals = ZERO;

        List<TenantRentStatementResponse.Transaction> finalTransactions =
                new ArrayList<>();

        // -----------------------------------------------------
        // RUNNING BALANCE AND TOTALS
        // -----------------------------------------------------

        for (TenantRentStatementResponse.Transaction transaction
                : periodTransactions) {

            BigDecimal debit = transaction.debit() == null
                    ? ZERO
                    : transaction.debit();

            BigDecimal credit = transaction.credit() == null
                    ? ZERO
                    : transaction.credit();

            runningBalance = runningBalance
                    .add(debit)
                    .subtract(credit);

            if ("RENT_CHARGE".equals(transaction.type())) {

                totalStatementCharges =
                        totalStatementCharges.add(debit);

            } else if ("PAYMENT".equals(transaction.type())) {

                totalPayments = totalPayments.add(credit);

            } else if ("REVERSAL".equals(transaction.type())) {

                totalReversals = totalReversals.add(debit);
            }

            finalTransactions.add(
                    new TenantRentStatementResponse.Transaction(
                            transaction.date(),
                            transaction.type(),
                            transaction.reference(),
                            transaction.description(),
                            debit,
                            credit,
                            runningBalance
                    )
            );
        }

        // -----------------------------------------------------
        // RETURN STATEMENT
        // -----------------------------------------------------

        String tenantName = lease.getTenant() != null
                ? lease.getTenant().getFullName()
                : "Unknown Tenant";

        return new TenantRentStatementResponse(
                lease.getId(),
                lease.getLeaseCode(),
                tenantName,
                from,
                to,
                openingBalance,
                totalStatementCharges,
                totalPayments,
                totalReversals,
                runningBalance,
                finalTransactions
        );
    }

    // =========================================================
    // AUTHENTICATED OWNER
    // =========================================================

    private User getOwner(String email) {

        if (email == null || email.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authenticated user could not be identified."
            );
        }

        User user = userRepository.findByEmail(email.trim())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Authenticated user was not found."
                ));

        if (user.getRole() != Role.TENANT_AGENT
                && user.getRole() != Role.ADMIN) {

            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "You are not authorized to access rental management."
            );
        }

        return user;
    }

    // =========================================================
    // SECURITY: VERIFY LEASE OWNERSHIP
    // =========================================================

    private TenantLease getOwnedLease(
            Long leaseId,
            Long ownerId
    ) {

        return leaseRepository.findByIdAndOwner_Id(
                        leaseId,
                        ownerId
                )
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Lease not found or access denied."
                ));
    }

    // =========================================================
    // CALCULATE NEXT RENT DUE DATE
    // =========================================================

    private LocalDate calculateNextRentDueDate(
            TenantLease lease,
            List<TenantRentCharge> charges,
            BigDecimal availableCredit
    ) {

        if (lease == null
                || lease.getStartDate() == null
                || lease.getEndDate() == null
                || lease.getRentDueDay() == null
                || lease.getMonthlyRent() == null
                || lease.getMonthlyRent().compareTo(ZERO) <= 0
                || lease.getStatus() != TenantLease.LeaseStatus.ACTIVE) {

            return null;
        }

        BigDecimal credit = availableCredit == null
                ? ZERO
                : availableCredit.max(ZERO);

        List<TenantRentCharge> orderedCharges = charges.stream()
                .filter(charge -> charge.getDueDate() != null)
                .filter(charge -> charge.getPeriodStart() != null)
                .sorted(
                        Comparator.comparing(
                                TenantRentCharge::getPeriodStart
                        )
                )
                .toList();

        LocalDate latestPeriodStart = null;

        // -----------------------------------------------------
        // PROCESS EXISTING CHARGES IN CHRONOLOGICAL ORDER
        // -----------------------------------------------------

        for (TenantRentCharge charge : orderedCharges) {

            latestPeriodStart = charge.getPeriodStart();

            BigDecimal balance = charge.getBalance() == null
                    ? ZERO
                    : charge.getBalance().max(ZERO);

            if (balance.compareTo(ZERO) <= 0) {
                continue;
            }

            BigDecimal amountCovered = credit.min(balance);

            BigDecimal remainingBalance =
                    balance.subtract(amountCovered);

            credit = credit.subtract(amountCovered);

            if (remainingBalance.compareTo(ZERO) > 0) {
                return charge.getDueDate();
            }
        }

        // -----------------------------------------------------
        // DETERMINE NEXT MONTHLY BILLING PERIOD
        // -----------------------------------------------------

        YearMonth nextPeriod;

        if (latestPeriodStart != null) {

            nextPeriod = YearMonth
                    .from(latestPeriodStart)
                    .plusMonths(1);

        } else {

            YearMonth startMonth =
                    YearMonth.from(lease.getStartDate());

            YearMonth currentMonth = YearMonth.now();

            nextPeriod = currentMonth.isAfter(startMonth)
                    ? currentMonth
                    : startMonth;
        }

        YearMonth endMonth =
                YearMonth.from(lease.getEndDate());

        // -----------------------------------------------------
        // APPLY ADVANCE CREDIT TO FUTURE MONTHLY RENT
        // -----------------------------------------------------

        while (!nextPeriod.isAfter(endMonth)) {

            LocalDate periodStart = nextPeriod.atDay(1);

            if (periodStart.isBefore(lease.getStartDate())) {

                nextPeriod = nextPeriod.plusMonths(1);
                continue;
            }

            LocalDate dueDate = nextPeriod.atDay(
                    Math.min(
                            lease.getRentDueDay(),
                            nextPeriod.lengthOfMonth()
                    )
            );

            BigDecimal amountCovered =
                    credit.min(lease.getMonthlyRent());

            BigDecimal remainingRent =
                    lease.getMonthlyRent().subtract(amountCovered);

            credit = credit.subtract(amountCovered);

            if (remainingRent.compareTo(ZERO) > 0) {
                return dueDate;
            }

            nextPeriod = nextPeriod.plusMonths(1);
        }

        return null;
    }
}
