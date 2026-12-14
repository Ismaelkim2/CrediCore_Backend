
package com.example.Credit.management.services;

import com.sendgrid.*;
import com.sendgrid.helpers.mail.Mail;
import com.sendgrid.helpers.mail.objects.Content;
import com.sendgrid.helpers.mail.objects.Email;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;

@Service
public class SendGridEmailService {

    @Value("${sendgrid.api.key:}")
    private String sendGridApiKey;

    private static final String FROM_EMAIL = "ismaelkim2@gmail.com";

    /*
     * EXISTING OTP EMAIL
     * Preserves the existing optional OTP email behaviour.
     */
    public void sendOtpEmail(String toEmail, String otp) throws IOException {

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
                    "SendGrid disabled: API key not configured."
            );
            return;
        }

        Email from = new Email(FROM_EMAIL);
        Email to = new Email(toEmail.trim());

        Content content = new Content(
                "text/plain",
                "Your Credit Management OTP code is: "
                        + otp
                        + "\n\nThis code is valid for 5 minutes."
        );

        Mail mail = new Mail(
                from,
                "Credit Management - OTP Verification",
                to,
                content
        );

        sendEmail(mail);
    }

    /*
     * STAFF INVITATION EMAIL
     *
     * Unlike OTP delivery, this method reports missing
     * SendGrid configuration so the administrator knows
     * that email delivery was not attempted.
     *
     * The invitation remains valid even if email fails.
     */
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
                            + "SendGrid API key is not configured. "
                            + "You can still share the invitation link manually."
            );
        }

        String staffName = (
                name == null || name.isBlank()
                        ? "Staff Member"
                        : name.trim()
        );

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

        Email from = new Email(FROM_EMAIL);
        Email to = new Email(toEmail.trim());

        Content content = new Content(
                "text/plain",
                message
        );

        Mail mail = new Mail(
                from,
                "CrediCore - Staff Registration Invitation",
                to,
                content
        );

        sendEmail(mail);
    }


    private void sendEmail(Mail mail) throws IOException {

        String apiKey = sendGridApiKey == null
                ? ""
                : sendGridApiKey.trim();

        if (apiKey.isBlank()) {
            throw new IllegalStateException(
                    "SendGrid API key is missing."
            );
        }

        System.out.println(
                "CrediCore: Starting SendGrid request."
        );

        SendGrid sendGrid = new SendGrid(apiKey);

        Request request = new Request();
        request.setMethod(Method.POST);
        request.setEndpoint("mail/send");
        request.setBody(mail.build());

        try {
            Response response = sendGrid.api(request);

            if (response == null) {
                throw new IOException(
                        "SendGrid returned a null response."
                );
            }

            System.out.println(
                    "CrediCore SendGrid HTTP status: "
                            + response.getStatusCode()
            );

            System.out.println(
                    "CrediCore SendGrid response: "
                            + response.getBody()
            );

            if (response.getStatusCode() < 200
                    || response.getStatusCode() >= 300) {

                throw new IOException(
                        "SendGrid rejected the email. HTTP "
                                + response.getStatusCode()
                                + ": "
                                + response.getBody()
                );
            }

            System.out.println(
                    "CrediCore: SendGrid accepted the email."
            );

        } catch (IOException ex) {

            System.err.println(
                    "CrediCore SendGrid IOException: "
                            + ex.getMessage()
            );

            throw ex;
        }
    }


    /*
     * CHECK SENDGRID CONFIGURATION
     */
    public boolean isEmailConfigured() {

        return sendGridApiKey != null
                && !sendGridApiKey.trim().isBlank()
                && sendGridApiKey.trim().startsWith("SG.");
    }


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

        if (invitationUrl == null ||
                !invitationUrl.startsWith("https://")) {
            throw new IllegalArgumentException(
                    "A valid HTTPS invitation URL is required."
            );
        }

        if (!isEmailConfigured()) {
            throw new IllegalStateException(
                    "SendGrid is not configured."
            );
        }

        String subject = "Complete Your Tenant Registration";

        String body =
                "Hello " + tenantName + ",\n\n" +
                        "You have been invited to register as a tenant " +
                        "on the CrediCore Property Management Platform.\n\n" +
                        "Please complete your tenant registration using this secure link:\n\n" +
                        invitationUrl + "\n\n" +
                        "This invitation expires after 48 hours and can only be used once.\n\n" +
                        "After submitting your details, your tenant agent will review " +
                        "and approve your registration.\n\n" +
                        "If you were not expecting this invitation, please ignore this email.\n\n" +
                        "Regards,\n" +
                        "CrediCore Property Management";

        Mail mail = new Mail(
                new Email(FROM_EMAIL),
                subject,
                new Email(toEmail),
                new Content("text/plain", body)
        );

        try {
            sendEmail(mail);
        } catch (Exception ex) {
            throw new IllegalStateException(
                    "Tenant invitation email could not be sent.",
                    ex
            );
        }
    }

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
                    "Email service is not configured. Please configure SENDGRID_API_KEY."
            );
        }

        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("Email subject is required.");
        }

        if (message == null || message.isBlank()) {
            throw new IllegalArgumentException("Email message is required.");
        }

        String recipientName = tenantName == null || tenantName.isBlank()
                ? "Tenant"
                : tenantName.trim();

        String sender = senderName == null || senderName.isBlank()
                ? "Property Management"
                : senderName.trim();

        String body =
                "Hello " + recipientName + ",\n\n"
                        + message.trim()
                        + "\n\nRegards,\n"
                        + sender
                        + "\nCrediCore Property Management";

        Mail mail = new Mail(
                new Email(FROM_EMAIL),
                subject.trim(),
                new Email(toEmail.trim()),
                new Content("text/plain", body)
        );

        sendEmail(mail);
    }



    @PostConstruct
    public void diagnoseSendGridConfiguration() {

        String renderKey = System.getenv("SENDGRID_API_KEY");

        String configuredKey = sendGridApiKey == null
                ? ""
                : sendGridApiKey.trim();

        String environmentKey = renderKey == null
                ? ""
                : renderKey.trim();

        System.out.println("========== SENDGRID CONFIGURATION ==========");
        System.out.println("Environment variable present: "
                + !environmentKey.isBlank());

        System.out.println("Spring property present: "
                + !configuredKey.isBlank());

        System.out.println("Environment key length: "
                + environmentKey.length());

        System.out.println("Spring property key length: "
                + configuredKey.length());

        System.out.println("Spring property matches environment: "
                + configuredKey.equals(environmentKey));

        System.out.println("============================================");
    }


    public void testSendGridAuthentication() throws IOException {

        String apiKey = sendGridApiKey == null
                ? ""
                : sendGridApiKey.trim();

        if (apiKey.isBlank()) {
            throw new IllegalStateException("SendGrid key is empty");
        }

        SendGrid sendGrid = new SendGrid(apiKey);

        Request request = new Request();
        request.setMethod(Method.GET);
        request.setEndpoint("scopes");

        Response response = sendGrid.api(request);

        System.out.println("SENDGRID SCOPES TEST STATUS: "
                + response.getStatusCode());

        System.out.println("SENDGRID SCOPES TEST RESPONSE: "
                + response.getBody());
    }


}
