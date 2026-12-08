package com.feige.v2.bootstrap.event;

import com.feige.v2.commerce.application.SecondhandMeetingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

public final class SecondhandMeetingAvailabilityWorker {
    private static final Logger LOG = LoggerFactory.getLogger(SecondhandMeetingAvailabilityWorker.class);

    private final SecondhandMeetingService meetings;

    public SecondhandMeetingAvailabilityWorker(SecondhandMeetingService meetings) {
        this.meetings = meetings;
    }

    @Scheduled(fixedDelayString = "${feige.v2.commerce.meeting-availability.interval-ms:5000}",
            initialDelayString = "${feige.v2.commerce.meeting-availability.interval-ms:5000}")
    public void dispatch() {
        for (var candidate : meetings.pendingAvailability(100)) {
            try {
                meetings.reviewAvailability(candidate);
            } catch (RuntimeException failure) {
                LOG.error("二手面交点可用性处理失败 school={} order={}", candidate.tenantId(), candidate.orderId(),
                        failure);
            }
        }
    }
}
