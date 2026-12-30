
package com.example.Credit.management.services;

import com.example.Credit.management.Model.ReminderAuditLog;
import com.example.Credit.management.Model.TenantReminder;
import com.example.Credit.management.Model.TenantResident;
import com.example.Credit.management.Repository.ReminderAuditLogRepository;
import com.example.Credit.management.Repository.TenantReminderRepository;
import com.example.Credit.management.Repository.TenantResidentRepository;

import jakarta.persistence.OptimisticLockException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

@Component
public class TenantReminderDeliveryWorker {

    private static final Logger log =
            LoggerFactory.getLogger(TenantReminderDeliveryWorker.class);

    private static final int BATCH_SIZE = 50;
    private static final int MAX_ATTEMPTS = 5;
    private static final String SYSTEM_ACTOR = "SYSTEM";

    private static final List<TenantReminder.ReminderStatus> ELIGIBLE_STATUSES =
            List.of(
                    TenantReminder.ReminderStatus.PENDING,
                    TenantReminder.ReminderStatus.SCHEDULED,
                    TenantReminder.ReminderStatus.FAILED
            );

    private final TenantReminderRepository reminderRepository;
    private final TenantResidentRepository tenantResidentRepository;
    private final ReminderAuditLogRepository auditRepository;
    private final SendGridEmailService emailService;
    private final ObjectProvider<ReminderDeliveryProvider> provider;

    @Value("${tenant.reminders.delivery.enabled:false}")
    private boolean deliveryEnabled;

    @Value("${tenant.reminders.delivery.processing-timeout-minutes:30}")
    private long processingTimeoutMinutes;

    public TenantReminderDeliveryWorker(
            TenantReminderRepository reminderRepository,
            TenantResidentRepository tenantResidentRepository,
            ReminderAuditLogRepository auditRepository,
            SendGridEmailService emailService,
            ObjectProvider<ReminderDeliveryProvider> provider
    ) {
        this.reminderRepository = reminderRepository;
        this.tenantResidentRepository = tenantResidentRepository;
        this.auditRepository = auditRepository;
        this.emailService = emailService;
        this.provider = provider;
    }

    @Scheduled(fixedDelayString = "${tenant.reminders.delivery.delay-ms:30000}")
    public void processReadyReminders() {

        if (!deliveryEnabled) {
            return;
        }

        recoverAbandonedReminders();

        ReminderDeliveryProvider deliveryProvider =
                provider.getIfAvailable();

        List<TenantReminder> readyReminders;

        try {
            readyReminders = reminderRepository.findReadyForProcessing(
                    ELIGIBLE_STATUSES,
                    LocalDateTime.now(),
                    TenantReminder.ReminderType.CALENDAR,
                    PageRequest.of(0, BATCH_SIZE)
            );

        } catch (Exception ex) {
            log.error("Unable to load ready tenant reminders.", ex);
            return;
        }

        if (readyReminders == null || readyReminders.isEmpty()) {
            return;
        }

        log.info(
                "Processing {} eligible tenant reminders.",
                readyReminders.size()
        );

        for (TenantReminder reminder : readyReminders) {

            try {
                processOne(reminder.getId(), deliveryProvider);

            } catch (Exception ex) {
                log.error(
                        "Unexpected error processing tenant reminder id={}",
                        reminder.getId(),
                        ex
                );
            }
        }
    }

    /**
     * Recovers reminders left in PROCESSING after interrupted delivery.
     */
    private void recoverAbandonedReminders() {

        LocalDateTime now = LocalDateTime.now();

        long timeoutMinutes = Math.max(
                10,
                Math.min(processingTimeoutMinutes, 1440)
        );

        LocalDateTime cutoff = now.minusMinutes(timeoutMinutes);

        try {

            int retryableCount =
                    reminderRepository.recoverRetryableAbandonedReminders(
                            TenantReminder.ReminderStatus.PROCESSING,
                            TenantReminder.ReminderStatus.FAILED,
                            cutoff,
                            now,
                            MAX_ATTEMPTS
                    );

            int exhaustedCount =
                    reminderRepository.recoverExhaustedAbandonedReminders(
                            TenantReminder.ReminderStatus.PROCESSING,
                            TenantReminder.ReminderStatus.FAILED,
                            cutoff,
                            now,
                            MAX_ATTEMPTS
                    );

            int totalRecovered = retryableCount + exhaustedCount;

            if (totalRecovered > 0) {
                log.warn(
                        "Recovered {} abandoned reminders. Retryable={}, exhausted={}.",
                        totalRecovered,
                        retryableCount,
                        exhaustedCount
                );
            }

        } catch (Exception ex) {
            log.error("Unable to recover abandoned tenant reminders.", ex);
        }
    }

    /**
     * Atomically claims and processes one reminder.
     *
     * EMAIL/SMS success = SENT.
     * IN_APP success = DELIVERED.
     * Failed delivery = FAILED.
     */
    public TenantReminder processOne(
            Long reminderId,
            ReminderDeliveryProvider deliveryProvider
    ) {

        if (reminderId == null) {
            return null;
        }

        LocalDateTime now = LocalDateTime.now();

        int claimed = reminderRepository.claimReminder(
                reminderId,
                ELIGIBLE_STATUSES,
                TenantReminder.ReminderStatus.PROCESSING,
                now,
                MAX_ATTEMPTS
        );

        if (claimed == 0) {
            log.debug(
                    "Reminder id={} was not claimed; it may already be processing, unavailable, or exhausted.",
                    reminderId
            );
            return null;
        }

        TenantReminder reminder = reminderRepository
                .findById(reminderId)
                .orElse(null);

        if (reminder == null) {
            log.error(
                    "Claimed reminder id={} could not be reloaded.",
                    reminderId
            );
            return null;
        }

        int attempt = reminder.getAttemptCount();

        audit(
                reminderId,
                "DELIVERY_STARTED",
                "Attempt " + attempt + " started. Channel: " + reminder.getChannel()
        );

        try {

            deliverReminder(reminder, deliveryProvider);

            TenantReminder.ReminderStatus successStatus =
                    reminder.getChannel() ==
                            TenantReminder.ReminderChannel.IN_APP
                            ? TenantReminder.ReminderStatus.DELIVERED
                            : TenantReminder.ReminderStatus.SENT;

            reminder.setStatus(successStatus);
            reminder.setLastError(null);
            reminder.setNextAttemptAt(null);

            TenantReminder saved = reminderRepository.saveAndFlush(reminder);

            audit(
                    reminderId,
                    successStatus == TenantReminder.ReminderStatus.DELIVERED
                            ? "IN_APP_DELIVERED"
                            : "DELIVERY_SENT",
                    "Delivery accepted successfully on attempt " + attempt
                            + ". Channel: " + reminder.getChannel()
            );

            log.info(
                    "Reminder delivery completed. id={}, channel={}, status={}, attempt={}",
                    reminderId,
                    reminder.getChannel(),
                    successStatus,
                    attempt
            );

            return saved;

        } catch (Exception ex) {

            int attempts = reminder.getAttemptCount();

            String errorMessage = truncate(
                    ex.getMessage() == null
                            ? ex.getClass().getSimpleName()
                            : ex.getMessage(),
                    1000
            );

            reminder.setStatus(TenantReminder.ReminderStatus.FAILED);
            reminder.setLastError(errorMessage);

            if (attempts >= MAX_ATTEMPTS) {

                reminder.setNextAttemptAt(null);

            } else {

                long retryDelayMinutes = Math.min(
                        360,
                        1L << Math.min(attempts, 8)
                );

                reminder.setNextAttemptAt(
                        LocalDateTime.now().plusMinutes(retryDelayMinutes)
                );
            }

            try {

                TenantReminder saved = reminderRepository.saveAndFlush(reminder);

                audit(
                        reminderId,
                        "DELIVERY_FAILED",
                        "Attempt " + attempts + " failed. Error: " + errorMessage
                );

                if (attempts >= MAX_ATTEMPTS) {

                    audit(
                            reminderId,
                            "DELIVERY_EXHAUSTED",
                            "All " + MAX_ATTEMPTS
                                    + " delivery attempts have been exhausted."
                    );

                    log.error(
                            "Reminder delivery exhausted. id={}, channel={}, attempts={}",
                            reminderId,
                            reminder.getChannel(),
                            attempts
                    );

                } else {

                    long retryMinutes = Math.min(
                            360,
                            1L << Math.min(attempts, 8)
                    );

                    audit(
                            reminderId,
                            "DELIVERY_RETRY_SCHEDULED",
                            "Next delivery attempt scheduled in "
                                    + retryMinutes + " minutes."
                    );

                    log.warn(
                            "Reminder delivery failed. id={}, channel={}, attempt={}, retryMinutes={}",
                            reminderId,
                            reminder.getChannel(),
                            attempts,
                            retryMinutes
                    );
                }

                return saved;

            } catch (
                    OptimisticLockException |
                    OptimisticLockingFailureException concurrencyException
            ) {

                log.warn(
                        "Reminder id={} changed while delivery was running. "
                                + "The worker will not overwrite the newer state.",
                        reminderId
                );

                audit(
                        reminderId,
                        "DELIVERY_STATE_CHANGED",
                        "Reminder state changed during delivery. Worker did not overwrite the newer state."
                );

                return reminderRepository.findById(reminderId).orElse(null);
            }
        }
    }

    /**
     * Dispatches through the explicitly selected channel.
     */
    private void deliverReminder(
            TenantReminder reminder,
            ReminderDeliveryProvider deliveryProvider
    ) throws Exception {

        if (reminder.getChannel() == null) {
            throw new IllegalStateException(
                    "Reminder delivery channel is missing."
            );
        }

        switch (reminder.getChannel()) {

            case EMAIL:
                sendEmailReminder(reminder);
                break;

            case SMS:

                if (deliveryProvider == null) {
                    throw new IllegalStateException(
                            "No SMS reminder delivery provider is configured."
                    );
                }

                deliveryProvider.send(reminder);
                break;

            case IN_APP:

                log.info(
                        "In-app reminder available in reminder centre. id={}, tenantId={}",
                        reminder.getId(),
                        reminder.getTenantId()
                );
                break;

            default:
                throw new IllegalStateException(
                        "Unsupported reminder channel: " + reminder.getChannel()
                );
        }
    }

    /**
     * Sends email through the configured Resend-backed email service.
     */
    private void sendEmailReminder(
            TenantReminder reminder
    ) throws Exception {

        if (reminder.getTenantId() == null) {
            throw new IllegalStateException(
                    "Cannot send reminder email: tenant ID is missing."
            );
        }

        TenantResident tenant = tenantResidentRepository
                .findById(reminder.getTenantId())
                .orElseThrow(() -> new IllegalStateException(
                        "Tenant not found for reminder id=" + reminder.getId()
                ));

        String recipientEmail = tenant.getEmail();

        if (recipientEmail == null || recipientEmail.isBlank()) {
            throw new IllegalStateException(
                    "Tenant does not have a registered email address."
            );
        }

        String subject = reminder.getTitle();

        if (subject == null || subject.isBlank()) {
            subject = "Tenant Reminder";
        }

        String message = reminder.getMessage();

        if (message == null || message.isBlank()) {
            throw new IllegalStateException(
                    "Tenant reminder email message is empty."
            );
        }

        emailService.sendTransactionalEmail(
                recipientEmail.trim(),
                subject.trim(),
                message.trim()
        );

        log.info(
                "Reminder email submitted. reminderId={}, tenantId={}, recipient={}",
                reminder.getId(),
                reminder.getTenantId(),
                maskEmail(recipientEmail)
        );
    }

    /**
     * Writes a system-generated audit event.
     */
    private void audit(
            Long reminderId,
            String action,
            String details
    ) {

        try {

            auditRepository.save(
                    new ReminderAuditLog(
                            reminderId,
                            action,
                            SYSTEM_ACTOR,
                            truncate(details, 1000)
                    )
            );

        } catch (Exception ex) {

            log.error(
                    "Unable to record reminder audit event. reminderId={}, action={}",
                    reminderId,
                    action,
                    ex
            );
        }
    }

    /**
     * Masks recipient email addresses in operational logs.
     */
    private String maskEmail(String email) {

        if (email == null || email.isBlank()) {
            return "[unavailable]";
        }

        String value = email.trim();
        int atIndex = value.indexOf('@');

        if (atIndex <= 0) {
            return "[masked]";
        }

        String localPart = value.substring(0, atIndex);
        String domain = value.substring(atIndex);

        return localPart.substring(0, 1) + "***" + domain;
    }

    private String truncate(
            String value,
            int maxLength
    ) {

        if (value == null) {
            return null;
        }

        if (value.length() <= maxLength) {
            return value;
        }

        return value.substring(0, maxLength);
    }
}
