
package com.example.Credit.management.services;

import com.example.Credit.management.Model.TenantRentPayment;

import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

@Service
public class TenantPaymentReceiptEmailService {

    private final SendGridEmailService emailService;

    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern(
                    "dd MMMM yyyy, hh:mm a",
                    Locale.ENGLISH
            );

    public TenantPaymentReceiptEmailService(
            SendGridEmailService emailService
    ) {
        this.emailService = emailService;
    }

    /**
     * Generates and sends a premium HTML receipt
     * for a successfully recorded rent payment.
     */
    public void sendPaymentReceipt(TenantRentPayment payment)
            throws Exception {

        if (payment == null) {
            throw new IllegalArgumentException(
                    "Payment information is required."
            );
        }

        if (payment.getStatus()
                != TenantRentPayment.PaymentStatus.POSTED) {

            throw new IllegalStateException(
                    "A receipt can only be sent for a posted payment."
            );
        }

        if (payment.getAmount() == null
                || payment.getAmount().compareTo(BigDecimal.ZERO) <= 0) {

            throw new IllegalStateException(
                    "A receipt cannot be generated for an invalid payment amount."
            );
        }

        if (payment.getLease() == null
                || payment.getLease().getTenant() == null) {

            throw new IllegalStateException(
                    "Tenant information could not be found for this payment."
            );
        }

        String tenantEmail = StringUtils.trimWhitespace(
                payment.getLease().getTenant().getEmail()
        );

        if (!StringUtils.hasText(tenantEmail)) {
            throw new IllegalStateException(
                    "The tenant does not have a registered email address."
            );
        }

        String tenantName =
                safeValue(
                        payment.getLease().getTenant().getFullName(),
                        "Valued Tenant"
                );

        String propertyName = "Property";

        String unitNumber = "Not specified";

        if (payment.getLease().getUnit() != null) {

            unitNumber = safeValue(
                    payment.getLease().getUnit().getUnitNumber(),
                    "Not specified"
            );

            if (payment.getLease().getUnit().getProperty() != null) {

                propertyName = safeValue(
                        payment.getLease()
                                .getUnit()
                                .getProperty()
                                .getName(),
                        "Property"
                );
            }
        }

        String paymentReference = safeValue(
                payment.getPaymentReference(),
                "Not specified"
        );

        String paymentMethod = payment.getPaymentMethod() != null
                ? payment.getPaymentMethod().name().replace("_", " ")
                : "Not specified";

        String paymentDate = payment.getReceivedAt() != null
                ? payment.getReceivedAt().format(DATE_FORMAT)
                : LocalDateTime.now().format(DATE_FORMAT);

        BigDecimal amount = payment.getAmount() != null
                ? payment.getAmount()
                : BigDecimal.ZERO;

        String formattedAmount = formatCurrency(amount);

        String subject =
                "Rent Payment Receipt - " + paymentReference;

        String html = buildReceiptHtml(
                tenantName,
                propertyName,
                unitNumber,
                paymentReference,
                paymentMethod,
                paymentDate,
                formattedAmount
        );

        String plainText = buildPlainTextReceipt(
                tenantName,
                propertyName,
                unitNumber,
                paymentReference,
                paymentMethod,
                paymentDate,
                formattedAmount
        );

        emailService.sendHtmlTransactionalEmail(
                tenantEmail,
                subject,
                plainText,
                html
        );
    }

    private String buildReceiptHtml(
            String tenantName,
            String propertyName,
            String unitNumber,
            String paymentReference,
            String paymentMethod,
            String paymentDate,
            String formattedAmount
    ) {

        return """
                <!DOCTYPE html>
                <html lang="en">
                <head>
                    <meta charset="UTF-8">
                    <meta name="viewport"
                          content="width=device-width, initial-scale=1.0">
                    <title>Rent Payment Receipt</title>
                </head>

                <body style="
                    margin:0;
                    padding:30px 12px;
                    background-color:#f3f6fb;
                    font-family:Arial,Helvetica,sans-serif;
                    color:#172b4d;
                ">

                <table role="presentation"
                       width="100%"
                       cellspacing="0"
                       cellpadding="0"
                       border="0">

                    <tr>
                        <td align="center">

                            <table role="presentation"
                                   width="100%"
                                   cellspacing="0"
                                   cellpadding="0"
                                   border="0"
                                   style="
                                       max-width:620px;
                                       background:#ffffff;
                                       border:1px solid #e4eaf2;
                                       border-radius:12px;
                                       overflow:hidden;
                                   ">

                                <tr>
                                    <td style="
                                        background:#123c70;
                                        padding:30px 32px;
                                        color:#ffffff;
                                    ">

                                        <div style="
                                            font-size:23px;
                                            font-weight:700;
                                            letter-spacing:0.4px;
                                        ">
                                            CrediCore
                                        </div>

                                        <div style="
                                            margin-top:5px;
                                            font-size:12px;
                                            color:#d9e7ff;
                                            letter-spacing:1px;
                                            text-transform:uppercase;
                                        ">
                                            PropertyHub
                                        </div>

                                        <div style="
                                            margin-top:25px;
                                            font-size:22px;
                                            font-weight:700;
                                        ">
                                            Rent Payment Receipt
                                        </div>

                                        <div style="
                                            margin-top:7px;
                                            font-size:13px;
                                            color:#e0eaff;
                                        ">
                                            Official confirmation of your payment
                                        </div>

                                    </td>
                                </tr>

                                <tr>
                                    <td style="padding:30px 32px 20px;">

                                        <p style="
                                            margin:0 0 10px;
                                            font-size:15px;
                                            line-height:1.6;
                                        ">
                                            Hello <strong>%s</strong>,
                                        </p>

                                        <p style="
                                            margin:0;
                                            color:#64748b;
                                            font-size:14px;
                                            line-height:1.7;
                                        ">
                                            We are pleased to confirm that
                                            your rent payment has been
                                            successfully recorded.
                                            Please keep this receipt
                                            for your records.
                                        </p>

                                    </td>
                                </tr>

                                <tr>
                                    <td style="padding:5px 32px 25px;">

                                        <table role="presentation"
                                               width="100%%"
                                               cellspacing="0"
                                               cellpadding="0"
                                               border="0"
                                               style="
                                                   background:#f3f7fd;
                                                   border:1px solid #dce7f5;
                                                   border-radius:9px;
                                               ">

                                            <tr>
                                                <td style="
                                                    padding:22px;
                                                    text-align:center;
                                                ">

                                                    <div style="
                                                        font-size:12px;
                                                        color:#64748b;
                                                        text-transform:uppercase;
                                                        letter-spacing:1px;
                                                    ">
                                                        Amount Received
                                                    </div>

                                                    <div style="
                                                        margin-top:9px;
                                                        font-size:32px;
                                                        font-weight:700;
                                                        color:#123c70;
                                                    ">
                                                        %s
                                                    </div>

                                                    <div style="
                                                        margin-top:9px;
                                                        font-size:12px;
                                                        color:#16804a;
                                                        font-weight:700;
                                                    ">
                                                        PAYMENT SUCCESSFUL
                                                    </div>

                                                </td>
                                            </tr>

                                        </table>

                                    </td>
                                </tr>

                                <tr>
                                    <td style="padding:0 32px 28px;">

                                        <div style="
                                            font-size:15px;
                                            font-weight:700;
                                            color:#172b4d;
                                            margin-bottom:15px;
                                        ">
                                            Payment Details
                                        </div>

                                        <table role="presentation"
                                               width="100%%"
                                               cellspacing="0"
                                               cellpadding="0"
                                               border="0"
                                               style="
                                                   border-collapse:collapse;
                                                   font-size:13px;
                                               ">

                                            <tr>
                                                <td style="
                                                    padding:12px 0;
                                                    color:#64748b;
                                                    border-bottom:1px solid #edf1f6;
                                                ">
                                                    Payment Reference
                                                </td>

                                                <td style="
                                                    padding:12px 0;
                                                    text-align:right;
                                                    font-weight:700;
                                                    color:#172b4d;
                                                    border-bottom:1px solid #edf1f6;
                                                ">
                                                    %s
                                                </td>
                                            </tr>

                                            <tr>
                                                <td style="
                                                    padding:12px 0;
                                                    color:#64748b;
                                                    border-bottom:1px solid #edf1f6;
                                                ">
                                                    Payment Method
                                                </td>

                                                <td style="
                                                    padding:12px 0;
                                                    text-align:right;
                                                    font-weight:600;
                                                    border-bottom:1px solid #edf1f6;
                                                ">
                                                    %s
                                                </td>
                                            </tr>

                                            <tr>
                                                <td style="
                                                    padding:12px 0;
                                                    color:#64748b;
                                                    border-bottom:1px solid #edf1f6;
                                                ">
                                                    Date Received
                                                </td>

                                                <td style="
                                                    padding:12px 0;
                                                    text-align:right;
                                                    font-weight:600;
                                                    border-bottom:1px solid #edf1f6;
                                                ">
                                                    %s
                                                </td>
                                            </tr>

                                            <tr>
                                                <td style="
                                                    padding:12px 0;
                                                    color:#64748b;
                                                    border-bottom:1px solid #edf1f6;
                                                ">
                                                    Property
                                                </td>

                                                <td style="
                                                    padding:12px 0;
                                                    text-align:right;
                                                    font-weight:600;
                                                    border-bottom:1px solid #edf1f6;
                                                ">
                                                    %s
                                                </td>
                                            </tr>

                                            <tr>
                                                <td style="
                                                    padding:12px 0;
                                                    color:#64748b;
                                                ">
                                                    Unit
                                                </td>

                                                <td style="
                                                    padding:12px 0;
                                                    text-align:right;
                                                    font-weight:600;
                                                ">
                                                    %s
                                                </td>
                                            </tr>

                                        </table>

                                    </td>
                                </tr>

                                <tr>
                                    <td style="
                                        padding:20px 32px;
                                        background:#f8fafc;
                                        border-top:1px solid #e8edf4;
                                    ">

                                        <p style="
                                            margin:0;
                                            color:#64748b;
                                            font-size:12px;
                                            line-height:1.7;
                                        ">
                                            This is an automatically generated
                                            payment receipt from CrediCore
                                            PropertyHub. If you believe this
                                            payment information is incorrect,
                                            please contact your property
                                            manager.
                                        </p>

                                        <p style="
                                            margin:15px 0 0;
                                            color:#123c70;
                                            font-size:12px;
                                            font-weight:700;
                                        ">
                                            CrediCore Technologies
                                        </p>

                                        <p style="
                                            margin:5px 0 0;
                                            color:#94a3b8;
                                            font-size:11px;
                                        ">
                                            Intelligent Property Management
                                        </p>

                                    </td>
                                </tr>

                            </table>

                        </td>
                    </tr>

                </table>

                </body>
                </html>
                """.formatted(
                escapeHtml(tenantName),
                escapeHtml(formattedAmount),
                escapeHtml(paymentReference),
                escapeHtml(paymentMethod),
                escapeHtml(paymentDate),
                escapeHtml(propertyName),
                escapeHtml(unitNumber)
        );
    }

    private String buildPlainTextReceipt(
            String tenantName,
            String propertyName,
            String unitNumber,
            String paymentReference,
            String paymentMethod,
            String paymentDate,
            String formattedAmount
    ) {

        return """
                CREDICORE PROPERTYHUB
                RENT PAYMENT RECEIPT

                Hello %s,

                Your rent payment has been successfully recorded.

                AMOUNT RECEIVED: %s

                PAYMENT DETAILS
                ------------------------------
                Payment Reference: %s
                Payment Method: %s
                Date Received: %s
                Property: %s
                Unit: %s

                Please keep this receipt for your records.

                CrediCore Technologies
                Intelligent Property Management
                """.formatted(
                tenantName,
                formattedAmount,
                paymentReference,
                paymentMethod,
                paymentDate,
                propertyName,
                unitNumber
        );
    }

    private String formatCurrency(BigDecimal amount) {

        NumberFormat formatter =
                NumberFormat.getNumberInstance(Locale.US);

        formatter.setMinimumFractionDigits(2);
        formatter.setMaximumFractionDigits(2);

        return "KES " + formatter.format(amount);
    }

    private String safeValue(String value, String fallback) {

        return StringUtils.hasText(value)
                ? value.trim()
                : fallback;
    }

    private String escapeHtml(String value) {

        if (value == null) {
            return "";
        }

        return value
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
