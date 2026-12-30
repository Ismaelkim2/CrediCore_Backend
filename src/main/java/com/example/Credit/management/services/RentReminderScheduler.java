
package com.example.Credit.management.services;

import com.example.Credit.management.Model.TenantReminder;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class RentReminderScheduler {

    private static final Logger log =
            LoggerFactory.getLogger(RentReminderScheduler.class);

    private final AutomaticRentReminderService automaticReminderService;

    @Value("${tenant.reminders.automation.enabled:false}")
    private boolean automationEnabled;

    @Value("${tenant.reminders.automation.actor:}")
    private String automationActor;

    public RentReminderScheduler(
            AutomaticRentReminderService automaticReminderService
    ) {
        this.automaticReminderService = automaticReminderService;
    }

    /**
     * Generates automatic rent reminders every day at 08:00 Nairobi time.
     */
    @Scheduled(
            cron = "${tenant.reminders.automation.cron:0 0 8 * * *}",
            zone = "Africa/Nairobi"
    )
    public void generateDailyRentReminders() {

        if (!automationEnabled) {
            log.debug("Automatic rent reminders are disabled.");
            return;
        }

        if (automationActor == null || automationActor.isBlank()) {
            log.error(
                    "Automatic rent reminders are enabled, but no automation actor is configured."
            );
            return;
        }

        log.info("Starting automatic rent reminder generation.");

        generateCategory("DUE_SOON", 7);
        generateCategory("DUE_TODAY", 7);
        generateCategory("OVERDUE", 7);

        log.info("Automatic rent reminder generation completed.");
    }

    /**
     * Generates both in-app and email reminders for eligible rent charges.
     */
    private void generateCategory(
            String category,
            int daysAhead
    ) {

        generate(
                category,
                daysAhead,
                TenantReminder.ReminderChannel.IN_APP
        );

        generate(
                category,
                daysAhead,
                TenantReminder.ReminderChannel.EMAIL
        );
    }

    /**
     * Generates reminders for one explicitly selected channel.
     */
    private void generate(
            String category,
            int daysAhead,
            TenantReminder.ReminderChannel channel
    ) {

        try {

            int created = automaticReminderService.generate(
                    automationActor.trim(),
                    category,
                    daysAhead,
                    channel
            );

            log.info(
                    "Automatic rent reminders generated. category={}, channel={}, created={}",
                    category,
                    channel,
                    created
            );

        } catch (Exception exception) {

            log.error(
                    "Automatic rent reminder generation failed. category={}, channel={}",
                    category,
                    channel,
                    exception
            );
        }
    }
}
