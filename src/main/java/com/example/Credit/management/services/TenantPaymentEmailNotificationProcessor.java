
package com.example.Credit.management.services;

import com.example.Credit.management.Model.TenantPaymentEmailNotification;
import com.example.Credit.management.Model.TenantPaymentEmailNotification.NotificationStatus;
import com.example.Credit.management.Model.TenantRentPayment;
import com.example.Credit.management.Repository.TenantPaymentEmailNotificationRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class TenantPaymentEmailNotificationProcessor {

    private static final Logger logger =
            LoggerFactory.getLogger(TenantPaymentEmailNotificationProcessor.class);

    private final TenantPaymentEmailNotificationRepository notificationRepository;
    private final TenantPaymentReceiptEmailService receiptEmailService;
    private final TransactionTemplate transactionTemplate;

    public TenantPaymentEmailNotificationProcessor(
            TenantPaymentEmailNotificationRepository notificationRepository,
            TenantPaymentReceiptEmailService receiptEmailService,
            PlatformTransactionManager transactionManager
    ) {
        this.notificationRepository = notificationRepository;
        this.receiptEmailService = receiptEmailService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /**
     * Automatically processes pending rent-payment receipt emails.
     *
     * The notification is first claimed in a short database transaction.
     * The actual email request is then sent outside that transaction.
     */
    @Scheduled(
            fixedDelayString =
                    "${credicore.payment-receipts.processing-delay-ms:30000}"
    )
    public void processPendingReceipts() {

        List<Long> notificationIds = transactionTemplate.execute(status -> {

            LocalDateTime now = LocalDateTime.now();

            List<NotificationStatus> eligibleStatuses = List.of(
                    NotificationStatus.PENDING,
                    NotificationStatus.FAILED,
                    NotificationStatus.PROCESSING
            );

            List<TenantPaymentEmailNotification> notifications =
                    notificationRepository.findDueForUpdate(
                            eligibleStatuses,
                            now,
                            PageRequest.of(0, 50)
                    );

            for (TenantPaymentEmailNotification notification : notifications) {

                notification.setStatus(NotificationStatus.PROCESSING);

                notification.setAttemptCount(
                        notification.getAttemptCount() + 1
                );

                notification.setLastAttemptAt(now);

                // If processing stops unexpectedly, this notification
                // becomes eligible for recovery after 10 minutes.
                notification.setNextAttemptAt(now.plusMinutes(10));

            }

            notificationRepository.saveAll(notifications);

            return notifications.stream()
                    .map(TenantPaymentEmailNotification::getId)
                    .toList();
        });

        if (notificationIds == null || notificationIds.isEmpty()) {
            return;
        }

        for (Long notificationId : notificationIds) {
            processSingleNotification(notificationId);
        }
    }


    private void processSingleNotification(Long notificationId) {

        TenantPaymentEmailNotification notification;

        try {

            notification = transactionTemplate.execute(status ->
                    notificationRepository
                            .findWithPaymentDetails(notificationId)
                            .orElse(null)
            );

            if (notification == null) {
                logger.warn(
                        "Receipt notification {} could not be found.",
                        notificationId
                );
                return;
            }

            TenantRentPayment payment = notification.getPayment();

            if (payment.getStatus() != TenantRentPayment.PaymentStatus.POSTED) {

                markAsCancelled(
                        notificationId,
                        "Receipt cancelled because the associated payment is not POSTED."
                );

                logger.info(
                        "Receipt notification {} cancelled because payment {} is not POSTED.",
                        notificationId,
                        payment.getId()
                );

                return;
            }

        } catch (Exception exception) {

            recordProcessingFailure(notificationId, exception);
            return;
        }

        // Send the email outside the database transaction.
        try {

            receiptEmailService.sendPaymentReceipt(notification.getPayment());

        } catch (Exception exception) {

            recordProcessingFailure(notificationId, exception);
            return;
        }

        // Resend has accepted the email. Do not mark it FAILED
        // merely because the subsequent database update fails.
        try {

            markAsSent(notificationId);

            logger.info(
                    "Rent payment receipt email accepted for notification {}.",
                    notificationId
            );

        } catch (Exception exception) {

            logger.error(
                    "Email was submitted for notification {}, but its SENT status could not be saved. " +
                            "The notification will remain eligible for recovery.",
                    notificationId,
                    exception
            );
        }
    }

    private void recordProcessingFailure(
            Long notificationId,
            Exception exception
    ) {

        String errorMessage = exception.getMessage();

        if (errorMessage == null || errorMessage.isBlank()) {
            errorMessage = exception.getClass().getSimpleName();
        }

        try {

            markAsFailed(
                    notificationId,
                    errorMessage,
                    false
            );

        } catch (Exception persistenceException) {

            logger.error(
                    "Could not record failure for receipt notification {}. " +
                            "The notification may be recovered by the processing timeout.",
                    notificationId,
                    persistenceException
            );
        }

        logger.error(
                "Failed to process rent payment receipt notification {}.",
                notificationId,
                exception
        );
    }



    private void markAsCancelled(
            Long notificationId,
            String reason
    ) {

        transactionTemplate.executeWithoutResult(status -> {

            notificationRepository.findById(notificationId)
                    .ifPresent(notification -> {

                        notification.setStatus(NotificationStatus.CANCELLED);
                        notification.setLastError(truncateError(reason));
                        notification.setNextAttemptAt(null);

                        notificationRepository.save(notification);
                    });
        });
    }

    /**
     * Marks a successfully submitted email as SENT.
     */
    private void markAsSent(Long notificationId) {

        transactionTemplate.executeWithoutResult(status -> {

            notificationRepository.findById(notificationId)
                    .ifPresent(notification -> {

                        notification.setStatus(NotificationStatus.SENT);
                        notification.setSentAt(LocalDateTime.now());
                        notification.setLastError(null);
                        notification.setNextAttemptAt(null);

                        notificationRepository.save(notification);
                    });
        });
    }

    /**
     * Records a failure and schedules the next attempt.
     *
     * Permanent failures, such as a reversed payment, are not retried.
     */
    private void markAsFailed(
            Long notificationId,
            String errorMessage,
            boolean permanentFailure
    ) {

        transactionTemplate.executeWithoutResult(status -> {

            notificationRepository.findById(notificationId)
                    .ifPresent(notification -> {

                        notification.setStatus(NotificationStatus.FAILED);

                        notification.setLastError(
                                truncateError(errorMessage)
                        );

                        if (permanentFailure) {

                            notification.setNextAttemptAt(null);

                        } else {

                            long retryMinutes = calculateRetryDelay(
                                    notification.getAttemptCount()
                            );

                            notification.setNextAttemptAt(
                                    LocalDateTime.now().plusMinutes(retryMinutes)
                            );
                        }

                        notificationRepository.save(notification);
                    });
        });
    }

    /**
     * Exponential-style retry schedule:
     * Attempt 1: 1 minute
     * Attempt 2: 5 minutes
     * Attempt 3: 15 minutes
     * Attempt 4: 60 minutes
     * Subsequent attempts: 6 hours
     */
    private long calculateRetryDelay(int attemptCount) {

        return switch (attemptCount) {
            case 1 -> 1;
            case 2 -> 5;
            case 3 -> 15;
            case 4 -> 60;
            default -> 360;
        };
    }

    /**
     * Keeps the error within the database column length.
     */
    private String truncateError(String errorMessage) {

        if (errorMessage == null || errorMessage.isBlank()) {
            return "Unknown receipt email processing error.";
        }

        int maximumLength = 1900;

        if (errorMessage.length() > maximumLength) {
            return errorMessage.substring(0, maximumLength);
        }

        return errorMessage;
    }
}
