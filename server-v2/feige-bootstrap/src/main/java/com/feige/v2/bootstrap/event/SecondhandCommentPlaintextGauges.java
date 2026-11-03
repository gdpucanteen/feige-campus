package com.feige.v2.bootstrap.event;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

import com.feige.v2.commerce.port.SecondhandTransactionRatingRepository;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 存量明文评价积压 Gauge（OBSERVABILITY.md §3.3.1，台账 O-04 第③件）：
 * 「仍有 N 行明文」此前只存在于 V110 迁移注释的声称里，没有任何读数与告警面——
 * 跑完与卡死在日志之外的表现完全相同，而「存量明文已清完」是一个合规声称。
 *
 * <p>与 {@link EventBacklogGauges}/{@link CommerceAnomalyGauges} 同一套桥接纪律：
 * Gauge 绑定定时刷新的 {@link AtomicLong} 快照容器；拉取失败保留上次快照并 ERROR
 * （显示旧值比读数消失更利于告警连续性）。
 *
 * <p>口径：整表跨租户（第 3 节命名规则，tenantId 不进 label）；<b>含已记入跳过表的行</b>——
 * 跳过不是清完，那些行仍是明文，回填停不下来也不算收敛。启动后第一轮刷新前读 0，
 * 含义是"还没测过"而不是"没有明文"。指标名与消费告警
 * {@code V2SecondhandCommentPlaintextRemaining} 即契约，改动必须同步 OBSERVABILITY.md 与
 * {@code docker-v2/monitoring/rules/v2-alerts.yml}。
 */
public final class SecondhandCommentPlaintextGauges {

    private static final Logger log = LoggerFactory.getLogger(SecondhandCommentPlaintextGauges.class);

    private final SecondhandTransactionRatingRepository ratings;
    private final MeterRegistry registry;
    private final AtomicLong plaintextBacklog = new AtomicLong();

    public SecondhandCommentPlaintextGauges(SecondhandTransactionRatingRepository ratings,
                                            MeterRegistry registry) {
        this.ratings = Objects.requireNonNull(ratings, "ratings");
        this.registry = Objects.requireNonNull(registry, "registry");
        Gauge.builder("feige_v2_secondhand_comment_plaintext_backlog", plaintextBacklog,
                        AtomicLong::doubleValue)
                .description("仍有明文正文的历史评价行数（V110 中间态；含已记入重加密跳过表的行——"
                        + "跳过不是清完）。消费告警 V2SecondhandCommentPlaintextRemaining")
                .register(registry);
    }

    /** 由调度器周期调用；拉取失败保留上次快照（同 EventBacklogGauges 纪律）。 */
    public void refresh() {
        try {
            plaintextBacklog.set(ratings.pendingCommentEncryptionCount());
        } catch (RuntimeException ex) {
            log.error("存量明文评价积压探针失败，保留上次快照", ex);
        }
    }

    /** 当前快照（单测用：断言 Gauge 绑的是这个容器、失败时没被动过）。 */
    long plaintextBacklogSnapshot() {
        return plaintextBacklog.get();
    }
}
