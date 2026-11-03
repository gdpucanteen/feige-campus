package com.feige.v2.bootstrap.event;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

import com.feige.v2.identity.port.AccountAnonymizationPort;
import com.feige.v2.kernel.time.TimeProvider;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 注销账号「到期未匿名化」积压 Gauge（OBSERVABILITY.md §3.3，CP-03 收口面）：
 * 注销流程对用户报出了"数据保留至 X"，而兑现那一天的动作（匿名化 worker）在此前
 * 根本不存在——有了执行者之后，「承诺已兑现」仍必须可证伪：worker 停摆、跳过表堆积、
 * 扫描谓词写错，三者在日志之外的表现都是"读数不降"。
 *
 * <p>与 {@code SecondhandCommentPlaintextGauges}/{@link EventBacklogGauges} 同一套桥接纪律：
 * Gauge 绑定定时刷新的 {@link AtomicLong} 快照容器；拉取失败保留上次快照并 ERROR
 * （显示旧值比读数消失更利于告警连续性）。口径：整表跨租户（第 3 节命名规则，
 * tenantId 不进 label）；<b>含已记入跳过表的行</b>——跳过不是清完，那些账号的身份标识
 * 仍未抹除，「到期即匿名化」在 N&gt;0 时都不成立。启动后第一轮刷新前读 0，
 * 含义是"还没测过"而不是"没有积压"。指标名即契约，改动必须同步 OBSERVABILITY.md。
 */
public final class AccountAnonymizationGauges {

    private static final Logger log = LoggerFactory.getLogger(AccountAnonymizationGauges.class);

    private final AccountAnonymizationPort anonymization;
    private final TimeProvider time;
    private final MeterRegistry registry;
    private final AtomicLong backlog = new AtomicLong();

    public AccountAnonymizationGauges(AccountAnonymizationPort anonymization, TimeProvider time,
                                      MeterRegistry registry) {
        this.anonymization = Objects.requireNonNull(anonymization, "anonymization");
        this.time = Objects.requireNonNull(time, "time");
        this.registry = Objects.requireNonNull(registry, "registry");
        Gauge.builder("feige_v2_account_anonymization_backlog", backlog, AtomicLong::doubleValue)
                .description("保留期已到但身份层个人标识尚未匿名化的注销账号数（CP-03；"
                        + "含已记入 ACCOUNT_ANONYMIZE_SKIP 跳过表的账号——跳过不是清完）")
                .register(registry);
    }

    /** 由调度器周期调用；拉取失败保留上次快照（同 EventBacklogGauges 纪律）。 */
    public void refresh() {
        try {
            backlog.set(anonymization.dueBacklog(time.now()));
        } catch (RuntimeException ex) {
            log.error("注销账号匿名化积压探针失败，保留上次快照", ex);
        }
    }

    /** 当前快照（单测用：断言 Gauge 绑的是这个容器、失败时没被动过）。 */
    long backlogSnapshot() {
        return backlog.get();
    }
}
