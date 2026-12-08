package com.feige.v2.bootstrap.event;

import java.util.Objects;

import com.feige.v2.commerce.application.ErrandLocationService;
import com.feige.v2.commerce.application.ErrandHandoffService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 定位轨迹扫尾调度循环：骑手失联标 STALE + 保留期到期坐标匿名化。
 *
 * <p>{@link ErrandLocationService} 里两条扫尾用例（{@code markStaleSweep}/{@code anonymizeExpired}）
 * 与 {@code errand_location_track} 的跨租户扫描谓词（{@code findStaleBefore}/{@code findExpiredBefore}）
 * 早已就位，但一直没有生产调度器——骑手失联无人标 STALE、到期坐标（承诺保留 1–30 天）永不清除。
 * 本类与 {@link CommerceTimeoutDispatcher}/{@link SecondhandQuotaGuardWorker} 同款薄壳：
 * 谓词、CAS 与保留期规则全在服务与仓储里，这里只负责按节拍调用。
 *
 * <p>纪律与超时分发器一致：单条/单轮失败降级为 ERROR 日志后继续，下一轮按同一谓词重扫；
 * {@code fixedDelay} 保证同进程内上一轮完成才开始下一轮，多副本并发由版本 CAS 裁决。
 */
public final class ErrandLocationSweepWorker {

    private static final Logger log = LoggerFactory.getLogger(ErrandLocationSweepWorker.class);

    private final ErrandLocationService locationService;
    private final ErrandHandoffService handoffService;

    public ErrandLocationSweepWorker(ErrandLocationService locationService) {
        this(locationService, null);
    }

    public ErrandLocationSweepWorker(ErrandLocationService locationService, ErrandHandoffService handoffService) {
        this.locationService = Objects.requireNonNull(locationService, "locationService");
        this.handoffService = handoffService;
    }

    @Scheduled(fixedDelayString = "${feige.v2.commerce.location-sweep.interval-ms:60000}",
            initialDelayString = "${feige.v2.commerce.location-sweep.initial-delay-ms:120000}")
    public void sweep() {
        sweepQuietly("stale-mark", locationService::markStaleSweep);
        sweepQuietly("retention-anonymize", locationService::anonymizeExpired);
        if (handoffService != null) {
            sweepQuietly("handoff-retention-anonymize", handoffService::anonymizeExpiredLocationCoordinates);
        }
    }

    /** 一条扫尾失败不拖累另一条：降级为 ERROR 日志，下一轮重扫。 */
    private void sweepQuietly(String kind, Runnable sweep) {
        try {
            sweep.run();
        } catch (RuntimeException ex) {
            log.error("定位扫尾中断 kind={}：下一轮按同一谓词重扫", kind, ex);
        }
    }
}
