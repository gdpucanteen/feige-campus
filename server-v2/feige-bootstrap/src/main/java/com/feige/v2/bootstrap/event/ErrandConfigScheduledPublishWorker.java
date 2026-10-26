package com.feige.v2.bootstrap.event;

import java.util.Objects;

import com.feige.v2.commerce.application.ErrandFulfillmentConfigService;
import com.feige.v2.kernel.time.TimeProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 跑腿履约配置「定时生效」切换循环（V98）：轮询 effective_at 已到的 SCHEDULED 行，
 * 逐行原子推进为 PUBLISHED（当前 PUBLISHED 同事务退位）。
 *
 * <p>与 {@link CommerceTimeoutDispatcher} 同款刻意薄壳：条件复核、CAS、事务与审计全在
 * {@link ErrandFulfillmentConfigService#activateDueConfigs}，这里不复制任何一条规则。
 * 单行失败（并发立即发布接管本行）在服务层按"条件已不满足"干净跳过，不拖累同批其它行。
 * 多副本重复扫描由 CAS 裁决——落败方事务回滚，不会双切换。
 */
public final class ErrandConfigScheduledPublishWorker {

    private static final Logger log = LoggerFactory.getLogger(ErrandConfigScheduledPublishWorker.class);

    private final ErrandFulfillmentConfigService configs;
    private final TimeProvider time;

    public ErrandConfigScheduledPublishWorker(ErrandFulfillmentConfigService configs, TimeProvider time) {
        this.configs = Objects.requireNonNull(configs, "configs");
        this.time = Objects.requireNonNull(time, "time");
    }

    /** 到期切换单轮（{@code feige.v2.commerce.config-schedule.poll-interval}，默认 60s）。 */
    @Scheduled(fixedDelayString = "${feige.v2.commerce.config-schedule.poll-interval:60s}")
    public void activateDue() {
        int switched = configs.activateDueConfigs(time.now());
        if (switched > 0) {
            log.info("跑腿配置定时生效完成 switched={}", switched);
        }
    }
}
