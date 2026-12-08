package com.feige.v2.bootstrap.event;

import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.operation.AgreementPublicationScheduleService;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/** 到期协议发布的薄调度器；事务、版本核对和多副本裁决由服务及存储完成。 */
public final class AgreementScheduledPublishWorker {
    private static final Logger LOG = LoggerFactory.getLogger(AgreementScheduledPublishWorker.class);
    private final AgreementPublicationScheduleService schedules;
    private final TimeProvider time;

    public AgreementScheduledPublishWorker(AgreementPublicationScheduleService schedules, TimeProvider time) {
        this.schedules = Objects.requireNonNull(schedules, "schedules");
        this.time = Objects.requireNonNull(time, "time");
    }

    @Scheduled(fixedDelayString = "${feige.v2.platform.agreement-schedule.poll-interval:60s}")
    public void activateDue() {
        int applied = schedules.activateDue(time.now());
        if (applied > 0) LOG.info("协议预约发布完成 count={}", applied);
    }
}
