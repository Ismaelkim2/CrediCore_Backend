
package com.example.Credit.management.services;

import com.example.Credit.management.Model.TenantReminder;
import com.example.Credit.management.Model.TenantResident;
import com.example.Credit.management.Repository.TenantReminderRepository;
import com.example.Credit.management.Repository.TenantResidentRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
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

    private static final List<TenantReminder.ReminderStatus> ELIGIBLE_STATUSES =
            List.of(
                    TenantReminder.ReminderStatus.PENDING,
                    TenantReminder.ReminderStatus.SCHEDULED,
                    TenantReminder.ReminderStatus.FAILED
            );

    private final TenantReminderRepository reminderRepository;
    private final TenantResidentRepository tenantResidentRepository;
    private final SendGridEmailService emailService;
    private final ObjectProvider<ReminderDeliveryProvider> provider;

    @Value("${tenant.reminders.delivery.enabled:false}")
    private boolean deliveryEnabled;

    @Value("${tenant.reminders.delivery.processing-timeout-minutes:30}")
    private long processingTimeoutMinutes;

    public TenantReminderDeliveryWorker(
            TenantReminderRepository reminderRepository,
            TenantResidentRepository tenantResidentRepository,
            SendGridEmailService emailService,
            ObjectProvider<ReminderDeliveryProvider> provider
    ) {
        this.reminderRepository = reminderRepository;
        this.tenantResidentRepository = tenantResidentRepository;
        this.emailService = emailService;
        this.provider = provider;
    }

    /**
     * Automatically processes eligible tenant reminders.
     *
     * EMAIL reminders use the registered tenant email address.
     * SMS and IN_APP reminders use the configured delivery provider.
     */
    @Scheduled(
            fixedDelayString = "${tenant.reminders.delivery.delay-ms:30000}"
    )
    public void processReadyReminders() {

        if (!deliveryEnabled) {
            return;
        }

        recoverAbandonedReminders();

        ReminderDeliveryProvider deliveryProvider =
                provider.getIfAvailable();

        List<TenantReminder> ready;

        try {
            ready = reminderRepository.findReadyForProcessing(
                    ELIGIBLE_STATUSES,
                    LocalDateTime.now(),
                    TenantReminder.ReminderType.CALENDAR,
                    PageRequest.of(0, BATCH_SIZE)
            );

        } catch (Exception exception) {
            log.error("Unable to retrieve pending tenant reminders.", exception);
            return;
        }

        if (ready == null || ready.isEmpty()) {
            return;
        }

        log.info(
                "Processing {} eligible tenant reminders.",
                ready.size()
        );

        for (TenantReminder reminder : ready) {

            if (reminder == null || reminder.getId() == null) {
                continue;
            }

            try {
                processOne(reminder.getId(), deliveryProvider);

            } catch (Exception exception) {
                log.error(
                        "Unexpected error processing tenant reminder id={}",
                        reminder.getId(),
                        exception
                );
            }
        }
    }

    /**
     * Recovers reminders interrupted by an application crash
     * or unexpected worker shutdown.
     */
    private void recoverAbandonedReminders() {

        LocalDateTime now = LocalDateTime.now();

        long timeoutMinutes = Math.max(
                10,
                Math.min(processingTimeoutMinutes, 1440)
        );

        LocalDateTime cutoff = now.minusMinutes(timeoutMinutes);

        try {

            int recovered = reminderRepository.recoverAbandonedReminders(
                    TenantReminder.ReminderStatus.PROCESSING,
                    TenantReminder.ReminderStatus.FAILED,
                    cutoff,
                    now,
                    MAX_ATTEMPTS
            );

            if (recovered > 0) {
                log.warn(
                        "Recovered {} abandoned tenant reminders.",
                        recovered
                );
            }

        } catch (Exception exception) {

            log.error(
                    "Failed to recover abandoned tenant reminders.",
                    exception
            );
        }
    }

    /**
     * Atomically claims and processes one reminder.
     *
     * The external email/SMS provider call happens after the claim,
     * outside the database claim operation.
     */
    public void processOne(
            Long reminderId,
            ReminderDeliveryProvider deliveryProvider
    ) {

        if (reminderId == null) {
            return;
        }

        LocalDateTime now = LocalDateTime.now();

        int claimed = reminderRepository.claimReminder(
                reminderId,
                ELIGIBLE_STATUSES,
                TenantReminder.ReminderStatus.PROCESSING,
                now,
                MAX_ATTEMPTS
        );

        if (claimed != 1) {
            log.debug(
                    "Reminder was not claimed; it may already be processing or completed. id={}",
                    reminderId
            );
            return;
        }

        // Reload because JPQL bulk updates bypass the JPA persistence context.
        TenantReminder reminder = reminderRepository.findById(reminderId)
                .orElse(null);

        if (reminder == null) {
            log.error(
                    "Claimed reminder could not be reloaded. id={}",
                    reminderId
            );
            return;
        }

        try {

            deliverReminder(reminder, deliveryProvider);

            // Provider acceptance means SENT, not necessarily DELIVERED.
            reminder.setStatus(TenantReminder.ReminderStatus.SENT);
            reminder.setLastError(null);
            reminder.setNextAttemptAt(null);

            log.info(
                    "Tenant reminder successfully accepted for delivery. id={}, channel={}",
                    reminder.getId(),
                    reminder.getChannel()
            );

        } catch (Exception exception) {

            int attempts = reminder.getAttemptCount();

            reminder.setStatus(TenantReminder.ReminderStatus.FAILED);

            String errorMessage = exception.getMessage() == null
                    ? "Reminder delivery failed."
                    : exception.getMessage();

            reminder.setLastError(truncate(errorMessage, 1000));

            if (attempts >= MAX_ATTEMPTS) {

                reminder.setNextAttemptAt(null);

                log.error(
                        "Tenant reminder exhausted all delivery attempts. id={}, attempts={}",
                        reminder.getId(),
                        attempts
                );

            } else {

                long delayMinutes = Math.min(
                        360,
                        1L << Math.min(attempts, 8)
                );

                reminder.setNextAttemptAt(
                        LocalDateTime.now().plusMinutes(delayMinutes)
                );

                log.warn(
                        "Tenant reminder delivery failed. id={}, attempt={}, nextRetryMinutes={}",
                        reminder.getId(),
                        attempts,
                        delayMinutes
                );
            }

        }

        reminderRepository.save(reminder);
    }

    /**
     * Routes reminders to the correct delivery channel.
     */
    private void deliverReminder(
            TenantReminder reminder,
            ReminderDeliveryProvider deliveryProvider
    ) throws Exception {

        if (reminder.getChannel() == null) {
            throw new IllegalStateException(
                    "Reminder delivery channel has not been specified."
            );
        }

        switch (reminder.getChannel()) {

            case EMAIL:
                sendEmailReminder(reminder);
                break;

            case SMS:
            case IN_APP:

                if (deliveryProvider == null) {
                    throw new IllegalStateException(
                            "No SMS/IN_APP reminder delivery provider is configured."
                    );
                }

                deliveryProvider.send(reminder);
                break;

            default:
                throw new IllegalStateException(
                        "Unsupported reminder delivery channel: "
                                + reminder.getChannel()
                );
        }
    }

    /**
     * Resolves the tenant's registered email from the backend database
     * and sends the reminder through the existing Resend integration.
     *
     * The email address is never accepted from the frontend.
     */
    private void sendEmailReminder(TenantReminder reminder)
            throws Exception {

        if (reminder.getTenantId() == null) {
            throw new IllegalStateException(
                    "Cannot send email: reminder has no associated tenant."
            );
        }

        TenantResident tenant = tenantResidentRepository
                .findById(reminder.getTenantId())
                .orElseThrow(() -> new IllegalStateException(
                        "Cannot send email: tenant "
                                + reminder.getTenantId()
                                + " was not found."
                ));

        String recipientEmail = tenant.getEmail();

        if (recipientEmail == null || recipientEmail.isBlank()) {
            throw new IllegalStateException(
                    "Cannot send reminder: tenant "
                            + tenant.getFullName()
                            + " has no registered email address."
            );
        }

        String subject = reminder.getTitle();

        if (subject == null || subject.isBlank()) {
            subject = "Tenant Reminder";
        }

        String message = reminder.getMessage();

        if (message == null || message.isBlank()) {
            throw new IllegalStateException(
                    "Cannot send reminder: the reminder message is empty."
            );
        }

        log.info(
                "Sending tenant reminder email. reminderId={}, tenantId={}, recipient={}",
                reminder.getId(),
                tenant.getId(),
                recipientEmail
        );

        emailService.sendTransactionalEmail(
                recipientEmail.trim(),
                subject.trim(),
                message.trim()
        );

        log.info(
                "Tenant reminder email accepted by email provider. reminderId={}, tenantId={}",
                reminder.getId(),
                tenant.getId()
        );
    }

    /**
     * Prevents excessively long provider error messages from
     * exceeding the database column limit.
     */
    private String truncate(String value, int maxLength) {

        if (value == null || value.length() <= maxLength) {
            return value;
        }

        return value.substring(0, maxLength);
    }
}
