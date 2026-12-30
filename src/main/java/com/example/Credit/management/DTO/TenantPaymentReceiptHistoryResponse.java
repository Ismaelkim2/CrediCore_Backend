package com.example.Credit.management.DTO;

import com.example.Credit.management.Model.TenantPaymentEmailNotification;
import com.example.Credit.management.Model.TenantRentPayment;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record TenantPaymentReceiptHistoryResponse(
        Long notificationId,
        Long paymentId,
        String paymentReference,
        String tenantName,
        String recipientEmail,
        String propertyName,
        String unitNumber,
        BigDecimal amount,
        TenantRentPayment.PaymentMethod paymentMethod,
        TenantRentPayment.PaymentStatus paymentStatus,
        TenantPaymentEmailNotification.NotificationStatus receiptStatus,
        Integer attemptCount,
        LocalDateTime createdAt,
        LocalDateTime lastAttemptAt,
        LocalDateTime sentAt,
        LocalDateTime nextAttemptAt,
        String lastError
) {}