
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
     *
     * Retryable reminders receive nextAttemptAt = now.
     * Exhausted reminders receive nextAttemptAt = null.
     *
     * Separate typed database updates avoid PostgreSQL JPQL CASE
     * expression type-inference problems.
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
                        "Recovered {} abandoned tenant reminders. Retryable={}, exhausted={}.",
                        totalRecovered,
                        retryableCount,
                        exhaustedCount
                );
            }

        } catch (Exception ex) {
            log.error(
                    "Unable to recover abandoned tenant reminders.",
                    ex
            );
        }
    }

    /**
     * Claims and processes one reminder.
     *
     * EMAIL and SMS success = SENT.
     * IN_APP success = DELIVERED.
     * Any delivery exception = FAILED.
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
                    "Tenant reminder id={} was not claimed; it may already be processing, unavailable, or exhausted.",
                    reminderId
            );
            return null;
        }

        TenantReminder reminder = reminderRepository
                .findById(reminderId)
                .orElse(null);

        if (reminder == null) {
            log.error(
                    "Claimed tenant reminder id={} could not be reloaded.",
                    reminderId
            );
            return null;
        }

        try {

            deliverReminder(reminder, deliveryProvider);

            TenantReminder.ReminderStatus successStatus =
                    reminder.getChannel()
                            == TenantReminder.ReminderChannel.IN_APP
                            ? TenantReminder.ReminderStatus.DELIVERED
                            : TenantReminder.ReminderStatus.SENT;

            reminder.setStatus(successStatus);
            reminder.setLastError(null);
            reminder.setNextAttemptAt(null);

            log.info(
                    "Tenant reminder delivery completed. id={}, channel={}, status={}, attempt={}",
                    reminderId,
                    reminder.getChannel(),
                    successStatus,
                    reminder.getAttemptCount()
            );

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

                log.error(
                        "Tenant reminder delivery exhausted all attempts. id={}, channel={}, attempt={}",
                        reminderId,
                        reminder.getChannel(),
                        attempts,
                        ex
                );

            } else {

                long retryDelayMinutes = Math.min(
                        360,
                        1L << Math.min(attempts, 8)
                );

                reminder.setNextAttemptAt(
                        LocalDateTime.now().plusMinutes(retryDelayMinutes)
                );

                log.warn(
                        "Tenant reminder delivery failed. id={}, channel={}, attempt={}, nextRetryMinutes={}",
                        reminderId,
                        reminder.getChannel(),
                        attempts,
                        retryDelayMinutes,
                        ex
                );
            }
        }

        return reminderRepository.save(reminder);
    }

    /**
     * Dispatches reminders using their explicitly selected channel.
     *
     * There is no automatic fallback from EMAIL or SMS to IN_APP.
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

                // Resend only. No SMS or in-app fallback.
                sendEmailReminder(reminder);
                break;

            case SMS:

                // Twilio only.
                if (deliveryProvider == null) {
                    throw new IllegalStateException(
                            "No SMS reminder delivery provider is configured."
                    );
                }

                deliveryProvider.send(reminder);
                break;

            case IN_APP:

                // The reminder is already persisted in tenant_reminders.
                // The CrediCore reminder centre displays this record.
                log.info(
                        "In-app tenant reminder available in reminder centre. "
                                + "Reminder ID: {}, Tenant ID: {}",
                        reminder.getId(),
                        reminder.getTenantId()
                );
                break;

            default:

                throw new IllegalStateException(
                        "Unsupported reminder channel: "
                                + reminder.getChannel()
                );
        }
    }

    /**
     * Sends a tenant reminder through the configured email service.
     */
    private void sendEmailReminder(
            TenantReminder reminder
    ) throws Exception {

        if (reminder.getTenantId() == null) {
            throw new IllegalStateException(
                    "Cannot send tenant reminder email: tenant ID is missing."
            );
        }

        TenantResident tenant = tenantResidentRepository
                .findById(reminder.getTenantId())
                .orElseThrow(() -> new IllegalStateException(
                        "Tenant not found for reminder ID "
                                + reminder.getId()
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
                "Tenant reminder email submitted. reminderId={}, tenantId={}, recipient={}",
                reminder.getId(),
                reminder.getTenantId(),
                recipientEmail.trim()
        );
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
