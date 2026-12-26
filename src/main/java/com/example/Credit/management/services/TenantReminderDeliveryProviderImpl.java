
package com.example.Credit.management.services;

import com.example.Credit.management.Model.TenantReminder;
import com.example.Credit.management.Model.TenantResident;
import com.example.Credit.management.Repository.TenantResidentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class TenantReminderDeliveryProviderImpl
        implements ReminderDeliveryProvider {

    private final SmsService smsService;
    private final TenantResidentRepository tenantResidentRepository;

    @Override
    public void send(TenantReminder reminder) {

        if (reminder == null) {
            throw new IllegalArgumentException(
                    "Tenant reminder is required."
            );
        }

        if (reminder.getChannel() != TenantReminder.ReminderChannel.SMS) {
            throw new IllegalArgumentException(
                    "This provider only handles SMS reminders."
            );
        }

        if (reminder.getTenantId() == null) {
            throw new IllegalStateException(
                    "SMS reminder has no tenant ID."
            );
        }

        TenantResident tenant = tenantResidentRepository
                .findById(reminder.getTenantId())
                .orElseThrow(() -> new IllegalStateException(
                        "Tenant not found: " + reminder.getTenantId()
                ));

        if (tenant.getPhoneNumber() == null
                || tenant.getPhoneNumber().isBlank()) {
            throw new IllegalStateException(
                    "Tenant has no registered phone number."
            );
        }

        if (reminder.getMessage() == null
                || reminder.getMessage().isBlank()) {
            throw new IllegalStateException(
                    "Reminder message is empty."
            );
        }

        String message = reminder.getTitle() == null
                || reminder.getTitle().isBlank()
                ? reminder.getMessage().trim()
                : reminder.getTitle().trim()
                + "\n\n"
                + reminder.getMessage().trim();

        // This method throws when Twilio cannot accept the SMS.
        String messageSid = smsService.sendTenantMessageSms(
                tenant.getPhoneNumber(),
                message
        );

        log.info(
                "Tenant reminder SMS accepted by Twilio. "
                        + "Reminder ID: {}, Tenant ID: {}, SID: {}",
                reminder.getId(),
                tenant.getId(),
                messageSid
        );
    }
}
