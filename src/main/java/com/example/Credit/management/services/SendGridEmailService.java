
package com.example.Credit.management.services;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class SendGridEmailService {

    private static final String RESEND_API_URL =
            "https://api.resend.com/emails";

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    @Value("${resend.api.key:${RESEND_API_KEY:}}")
    private String resendApiKey;

    @Value("${resend.from.email:${RESEND_FROM_EMAIL:}}")
    private String fromEmail;

    @Value("${resend.reply.to:${RESEND_REPLY_TO:}}")
    private String replyToEmail;

    public SendGridEmailService(ObjectMapper objectMapper) {

        this.objectMapper = objectMapper;

        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();
    }

    // ============================================================
    // GENERIC TRANSACTIONAL EMAIL
    // ============================================================

    public void sendTransactionalEmail(
            String toEmail,
            String subject,
            String body
    ) throws IOException {

        validateEmailInputs(toEmail, subject, body);

        sendEmail(
                toEmail.trim(),
                subject.trim(),
                body
        );
    }

    // ============================================================
    // HTML TRANSACTIONAL EMAIL
    // Used by premium rent-payment receipts and future
    // branded notification workflows.
    // ============================================================

    public void sendHtmlTransactionalEmail(
            String toEmail,
            String subject,
            String plainText,
            String html
    ) throws IOException {

        validateEmailInputs(toEmail, subject, plainText);

        if (html == null || html.isBlank()) {
            throw new IllegalArgumentException(
                    "HTML email content is required."
            );
        }

        sendEmail(
                toEmail.trim(),
                subject.trim(),
                plainText,
                html
        );
    }

    // ============================================================
    // OTP EMAIL
    // ============================================================

    public void sendOtpEmail(
            String toEmail,
            String otp
    ) throws IOException {

        if (toEmail == null || toEmail.isBlank()) {
            throw new IllegalArgumentException(
                    "Recipient email is required."
            );
        }

        if (otp == null || otp.isBlank()) {
            throw new IllegalArgumentException(
                    "OTP is required."
            );
        }

        if (!isEmailConfigured()) {
            System.out.println(
                    "CrediCore OTP email skipped: Resend is not configured."
            );
            return;
        }

        String body =
                "Hello,\n\n"
                        + "Your CrediCore verification code is: "
                        + otp
                        + "\n\nThis code is valid for 5 minutes.\n\n"
                        + "If you did not request this code, "
                        + "please ignore this email.\n\n"
                        + "Regards,\n"
                        + "CrediCore";

        sendEmail(
                toEmail.trim(),
                "CrediCore - OTP Verification",
                body
        );
    }

    // ============================================================
    // STAFF INVITATION EMAIL
    // ============================================================

    public void sendStaffInvitationEmail(
            String toEmail,
            String name,
            String invitationUrl
    ) throws IOException {

        if (toEmail == null || toEmail.isBlank()) {
            throw new IllegalArgumentException(
                    "Staff email address is required."
            );
        }

        if (invitationUrl == null || invitationUrl.isBlank()) {
            throw new IllegalArgumentException(
                    "Invitation link is required."
            );
        }

        if (!isEmailConfigured()) {
            throw new IllegalStateException(
                    "Staff invitation email could not be sent. "
                            + "Resend is not configured. "
                            + "You can still share the invitation link manually."
            );
        }

        String staffName =
                name == null || name.isBlank()
                        ? "Staff Member"
                        : name.trim();

        String message =
                "Hello " + staffName + ",\n\n"
                        + "You have been invited to join CrediCore "
                        + "as a staff member.\n\n"
                        + "To complete your registration and set your password, "
                        + "open the invitation link below:\n\n"
                        + invitationUrl + "\n\n"
                        + "This invitation link expires after 24 hours "
                        + "and can only be used once.\n\n"
                        + "Your account will remain pending until an administrator "
                        + "approves it.\n\n"
                        + "If you were not expecting this invitation, "
                        + "please contact your system administrator.\n\n"
                        + "Regards,\n"
                        + "CrediCore Administration";

        sendEmail(
                toEmail.trim(),
                "CrediCore - Staff Registration Invitation",
                message
        );
    }

    // ============================================================
    // TENANT INVITATION EMAIL
    // ============================================================

    public void sendTenantInvitationEmail(
            String toEmail,
            String tenantName,
            String invitationUrl
    ) {

        if (toEmail == null || toEmail.isBlank()) {
            throw new IllegalArgumentException(
                    "Tenant email is required."
            );
        }

        if (invitationUrl == null
                || !invitationUrl.startsWith("https://")) {

            throw new IllegalArgumentException(
                    "A valid HTTPS invitation URL is required."
            );
        }

        if (!isEmailConfigured()) {
            throw new IllegalStateException(
                    "Resend email service is not configured."
            );
        }

        String recipientName =
                tenantName == null || tenantName.isBlank()
                        ? "Tenant"
                        : tenantName.trim();

        String subject = "Complete Your Tenant Registration";

        String body =
                "Hello " + recipientName + ",\n\n"
                        + "You have been invited to register as a tenant "
                        + "on the CrediCore Property Management Platform.\n\n"
                        + "Please complete your tenant registration "
                        + "using this secure link:\n\n"
                        + invitationUrl + "\n\n"
                        + "This invitation expires after 48 hours "
                        + "and can only be used once.\n\n"
                        + "After submitting your details, your tenant agent "
                        + "will review and approve your registration.\n\n"
                        + "If you were not expecting this invitation, "
                        + "please ignore this email.\n\n"
                        + "Regards,\n"
                        + "CrediCore Property Management";

        try {

            sendEmail(
                    toEmail.trim(),
                    subject,
                    body
            );

        } catch (IOException ex) {

            throw new IllegalStateException(
                    "Tenant invitation email could not be sent: "
                            + ex.getMessage(),
                    ex
            );
        }
    }

    // ============================================================
    // TENANT MESSAGE EMAIL
    // ============================================================

    public void sendTenantMessageEmail(
            String toEmail,
            String tenantName,
            String senderName,
            String subject,
            String message
    ) throws IOException {

        if (toEmail == null || toEmail.isBlank()) {
            throw new IllegalArgumentException(
                    "The tenant does not have a registered email address."
            );
        }

        if (!isEmailConfigured()) {
            throw new IllegalStateException(
                    "Email service is not configured. "
                            + "Please configure RESEND_API_KEY and RESEND_FROM_EMAIL."
            );
        }

        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException(
                    "Email subject is required."
            );
        }

        if (message == null || message.isBlank()) {
            throw new IllegalArgumentException(
                    "Email message is required."
            );
        }

        String recipientName =
                tenantName == null || tenantName.isBlank()
                        ? "Tenant"
                        : tenantName.trim();

        String sender =
                senderName == null || senderName.isBlank()
                        ? "Property Management"
                        : senderName.trim();

        String body =
                "Hello " + recipientName + ",\n\n"
                        + message.trim()
                        + "\n\nRegards,\n"
                        + sender
                        + "\nCrediCore Property Management";

        sendEmail(
                toEmail.trim(),
                subject.trim(),
                body
        );
    }

    // ============================================================
    // CENTRAL RESEND EMAIL SENDER
    // Supports both plain-text and HTML emails.
    // ============================================================

    private void sendEmail(
            String toEmail,
            String subject,
            String text
    ) throws IOException {

        sendEmail(
                toEmail,
                subject,
                text,
                null
        );
    }

    private void sendEmail(
            String toEmail,
            String subject,
            String text,
            String html
    ) throws IOException {

        if (!isEmailConfigured()) {
            throw new IllegalStateException(
                    "Resend email service is not configured. "
                            + "Check RESEND_API_KEY and RESEND_FROM_EMAIL."
            );
        }

        try {

            Map<String, Object> payload = new LinkedHashMap<>();

            payload.put("from", fromEmail.trim());
            payload.put("to", new String[]{toEmail});
            payload.put("subject", subject);

            // Plain-text content is retained for email clients
            // that do not support HTML rendering.
            payload.put("text", text);

            // Add HTML only when an HTML email is requested.
            if (html != null && !html.isBlank()) {
                payload.put("html", html);
            }

            if (replyToEmail != null && !replyToEmail.isBlank()) {
                payload.put("reply_to", replyToEmail.trim());
            }

            String requestBody =
                    objectMapper.writeValueAsString(payload);

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(RESEND_API_URL))
                    .timeout(Duration.ofSeconds(30))
                    .header(
                            "Authorization",
                            "Bearer " + resendApiKey.trim()
                    )
                    .header(
                            "Content-Type",
                            "application/json"
                    )
                    .header(
                            "Accept",
                            "application/json"
                    )
                    .POST(
                            HttpRequest.BodyPublishers.ofString(
                                    requestBody,
                                    StandardCharsets.UTF_8
                            )
                    )
                    .build();

            System.out.println(
                    "CrediCore: Sending email through Resend."
            );

            HttpResponse<String> response =
                    httpClient.send(
                            request,
                            HttpResponse.BodyHandlers.ofString()
                    );

            int statusCode = response.statusCode();

            System.out.println(
                    "CrediCore Resend HTTP status: " + statusCode
            );

            if (statusCode < 200 || statusCode >= 300) {

                String errorBody = response.body();

                System.err.println(
                        "CrediCore Resend rejected the email: "
                                + errorBody
                );

                throw new IOException(
                        "Resend rejected the email. HTTP "
                                + statusCode
                                + ": "
                                + errorBody
                );
            }

            System.out.println(
                    "CrediCore: Resend accepted the email."
            );

        } catch (InterruptedException ex) {

            Thread.currentThread().interrupt();

            throw new IOException(
                    "Email sending was interrupted.",
                    ex
            );

        } catch (IOException ex) {

            System.err.println(
                    "CrediCore Resend IOException: "
                            + ex.getMessage()
            );

            throw ex;
        }
    }

    // ============================================================
    // COMMON EMAIL VALIDATION
    // ============================================================

    private void validateEmailInputs(
            String toEmail,
            String subject,
            String body
    ) {

        if (toEmail == null || toEmail.isBlank()) {
            throw new IllegalArgumentException(
                    "Recipient email address is required."
            );
        }

        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException(
                    "Email subject is required."
            );
        }

        if (body == null || body.isBlank()) {
            throw new IllegalArgumentException(
                    "Email message is required."
            );
        }
    }

    // ============================================================
    // RESEND CONFIGURATION CHECK
    // ============================================================

    public boolean isEmailConfigured() {

        String apiKey =
                resendApiKey == null
                        ? ""
                        : resendApiKey.trim();

        String sender =
                fromEmail == null
                        ? ""
                        : fromEmail.trim();

        return apiKey.startsWith("re_")
                && !sender.isBlank();
    }

    // ============================================================
    // STARTUP CONFIGURATION DIAGNOSTICS
    // Never print the API key itself.
    // ============================================================

    @PostConstruct
    public void diagnoseResendConfiguration() {

        String key =
                resendApiKey == null
                        ? ""
                        : resendApiKey.trim();

        String sender =
                fromEmail == null
                        ? ""
                        : fromEmail.trim();

        System.out.println(
                "========== RESEND CONFIGURATION =========="
        );

        System.out.println(
                "Resend API key present: " + !key.isBlank()
        );

        System.out.println(
                "Resend API key format valid: "
                        + key.startsWith("re_")
        );

        System.out.println(
                "Sender email configured: " + !sender.isBlank()
        );

        System.out.println(
                "Reply-to configured: "
                        + (replyToEmail != null
                        && !replyToEmail.isBlank())
        );

        System.out.println(
                "Email service ready: " + isEmailConfigured()
        );

        System.out.println(
                "==========================================="
        );
    }

    // ============================================================
    // LEGACY METHOD NAME RETAINED FOR COMPATIBILITY
    // Checks configuration only; does not send a test email.
    // ============================================================

    @Deprecated
    public void testSendGridAuthentication() throws IOException {

        if (!isEmailConfigured()) {
            throw new IllegalStateException(
                    "Resend configuration is incomplete. "
                            + "Check RESEND_API_KEY and RESEND_FROM_EMAIL."
            );
        }

        System.out.println(
                "Resend configuration is present. "
                        + "Use an actual email test to verify API authentication."
        );
    }
}
