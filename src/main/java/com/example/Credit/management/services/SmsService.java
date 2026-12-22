package com.example.Credit.management.services;

import com.twilio.rest.api.v2010.account.Message;
import com.twilio.type.PhoneNumber;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class SmsService {

    @Value("${twilio.phone.number}")
    private String twilioNumber;

    /**
     * Normalize Kenyan phone numbers to +254 format.
     *
     * IMPORTANT:
     * This method is allowed to throw internally, but sendSms()
     * catches the exception so SMS problems NEVER block loan processing.
     */
    private String normalizePhone(String phone) {

        if (phone == null || phone.trim().isEmpty()) {
            throw new IllegalArgumentException("Phone number is empty");
        }

        // Remove spaces, dashes, brackets, and other non-numeric characters
        phone = phone.replaceAll("[^0-9]", "");

        // 0712345678 -> +254712345678
        if (phone.startsWith("0")) {
            return "+254" + phone.substring(1);
        }

        // 712345678 -> +254712345678
        if (phone.startsWith("7")) {
            return "+254" + phone;
        }

        // 254712345678 -> +254712345678
        if (phone.startsWith("254")) {
            return "+" + phone;
        }

        throw new IllegalArgumentException(
                "Invalid Kenyan phone number: " + phone
        );
    }

    /**
     * Sends an SMS notification.
     *
     * IMPORTANT:
     * SMS is a notification only.
     *
     * A failed SMS MUST NOT:
     * - cancel a loan application
     * - rollback a loan
     * - return HTTP 500
     * - prevent the success report from displaying
     * - prevent receipt generation
     */
    public void sendSms(String phone, String messageText) {

        try {

            // Validate recipient
            String formattedPhone = normalizePhone(phone);

            // Validate Twilio sender
            if (twilioNumber == null || twilioNumber.trim().isEmpty()) {

                System.err.println("==========================================");
                System.err.println("CREDITBANK — SMS DELIVERY FAILED");
                System.err.println("Recipient: " + formattedPhone);
                System.err.println("Reason: Twilio phone number is not configured");
                System.err.println("Loan/application processing will CONTINUE.");
                System.err.println("==========================================");

                return;
            }

            // Send SMS through Twilio
            Message message = Message.creator(
                    new PhoneNumber(formattedPhone),
                    new PhoneNumber(twilioNumber),
                    messageText
            ).create();

            System.out.println("==========================================");
            System.out.println("CREDITBANK — SMS SENT SUCCESSFULLY");
            System.out.println("Recipient: " + formattedPhone);
            System.out.println("SID: " + message.getSid());
            System.out.println("==========================================");

        } catch (Exception e) {

            /*
             * =========================================================
             * CRITICAL:
             *
             * DO NOT THROW THE EXCEPTION.
             *
             * SMS is only a notification. It must never determine
             * whether the loan application succeeds or fails.
             * =========================================================
             */

            System.err.println("==========================================");
            System.err.println("CREDITBANK — SMS DELIVERY FAILED");
            System.err.println("Recipient: " + phone);
            System.err.println("Reason: " + e.getMessage());
            System.err.println("Loan/application processing will CONTINUE.");
            System.err.println("==========================================");

            // IMPORTANT:
            // No throw here.
            //
            // The loan processing method will continue normally.
        }
    }

    /**
     * Sends a tenant onboarding invitation.
     *
     * Unlike ordinary notifications, invitation delivery must report
     * whether Twilio accepted the message so the caller can record
     * delivery status and offer manual sharing when necessary.
     *
     * @return Twilio message SID when accepted by Twilio.
     * @throws IllegalStateException when delivery cannot be initiated.
     */
    public String sendTenantInvitationSms(
            String phone,
            String tenantName,
            String invitationUrl
    ) {

        String formattedPhone = normalizePhone(phone);

        if (twilioNumber == null || twilioNumber.trim().isEmpty()) {
            throw new IllegalStateException(
                    "Twilio sender number is not configured."
            );
        }

        if (tenantName == null || tenantName.isBlank()) {
            throw new IllegalArgumentException(
                    "Tenant name is required."
            );
        }

        if (invitationUrl == null ||
                !invitationUrl.startsWith("https://")) {
            throw new IllegalArgumentException(
                    "A valid HTTPS invitation URL is required."
            );
        }

        String messageText =
                "Hello " + tenantName.trim() + ",\n\n" +
                        "You have been invited to register as a tenant. " +
                        "Please complete your registration using the secure link below:\n\n" +
                        invitationUrl + "\n\n" +
                        "This invitation is time-limited and can only be used once.\n\n" +
                        "If you did not expect this invitation, please ignore this message.";

        try {

            Message message = Message.creator(
                    new PhoneNumber(formattedPhone),
                    new PhoneNumber(twilioNumber),
                    messageText
            ).create();

            if (message.getSid() == null ||
                    message.getSid().isBlank()) {
                throw new IllegalStateException(
                        "Twilio did not return a message reference."
                );
            }

            return message.getSid();

        } catch (Exception ex) {

            throw new IllegalStateException(
                    "Tenant invitation SMS delivery failed: " +
                            ex.getMessage(),
                    ex
            );
        }
    }


    // =========================================================
// SEND TENANT COMMUNICATION SMS WITH DELIVERY RECEIPT
// =========================================================

    public String sendTenantMessageSms(
            String phone,
            String messageText
    ) {

        if (phone == null || phone.isBlank()) {
            throw new IllegalArgumentException(
                    "Tenant phone number is required."
            );
        }

        if (messageText == null || messageText.isBlank()) {
            throw new IllegalArgumentException(
                    "SMS message is required."
            );
        }

        if (messageText.trim().length() > 1600) {
            throw new IllegalArgumentException(
                    "SMS message cannot exceed 1600 characters."
            );
        }

        if (twilioNumber == null || twilioNumber.isBlank()) {
            throw new IllegalStateException(
                    "Twilio sender number is not configured."
            );
        }

        String normalizedPhone = normalizePhone(phone);

        try {

            Message sentMessage = Message.creator(
                    new PhoneNumber(normalizedPhone),
                    new PhoneNumber(twilioNumber),
                    messageText.trim()
            ).create();

            if (sentMessage.getSid() == null
                    || sentMessage.getSid().isBlank()) {

                throw new IllegalStateException(
                        "Twilio did not return a message reference."
                );
            }

            return sentMessage.getSid();

        } catch (Exception ex) {

            throw new IllegalStateException(
                    "Twilio could not submit the tenant SMS: "
                            + ex.getMessage(),
                    ex
            );
        }
    }

}