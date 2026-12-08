package com.feige.v2.bootstrap.event;

import com.feige.v2.bootstrap.notification.SecondhandCampaignReminderService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/** Periodically drains leased campaign-start outbox and recipient dispatch rows. */
public final class SecondhandCampaignReminderWorker {
    private static final Logger log = LoggerFactory.getLogger(SecondhandCampaignReminderWorker.class);
    private static final int BATCH_SIZE = 100;

    private final SecondhandCampaignReminderService reminders;

    public SecondhandCampaignReminderWorker(SecondhandCampaignReminderService reminders) {
        this.reminders = reminders;
    }

    @Scheduled(fixedDelayString = "${feige.v2.commerce.campaign-reminder.interval-ms:15000}",
            initialDelayString = "${feige.v2.commerce.campaign-reminder.initial-delay-ms:30000}")
    public void dispatch() {
        try {
            reminders.dispatchDue(BATCH_SIZE);
        } catch (RuntimeException failure) {
            log.error("secondhand campaign reminder dispatch failed", failure);
        }
    }
}
