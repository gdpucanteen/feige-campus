package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.Objects;
import com.feige.v2.commerce.domain.policy.SecondhandPayoutHoldSettings;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.port.SecondhandPayoutHoldRepository;
import com.feige.v2.commerce.port.SecondhandPayoutHoldRepository.HoldRecord;
import com.feige.v2.commerce.port.SecondhandOrderOpenCasePort;
import com.feige.v2.commerce.port.SecondhandPayoutHoldSettingsRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 售后冻结：天数按租户配置算死，货款进核销表，到期由调度任务解冻。
 *
 * <p>关键约束（owner 2026-11-10）：
 * <ul>
 *   <li><b>天数不写死</b>：每次都读后台配置；运营改完只影响之后确认收货的单。</li>
 *   <li><b>入冻即定死</b>：{@code holdUntil} 在放款那一刻算好并落库，改配置不会把已冻的钱提前放出去。</li>
 *   <li><b>0 天 = 关闭</b>：运营把天数设成 0 时完全不记账，放款即时可提（保留旧行为）。</li>
 * </ul>
 */
public class SecondhandPayoutHoldService {

    private final SecondhandPayoutHoldSettingsRepository settings;
    private final SecondhandPayoutHoldRepository holds;
    private final SecondhandOrderOpenCasePort openCases;

    public SecondhandPayoutHoldService(SecondhandPayoutHoldSettingsRepository settings,
                                       SecondhandPayoutHoldRepository holds,
                                       SecondhandOrderOpenCasePort openCases) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.holds = Objects.requireNonNull(holds, "holds");
        this.openCases = Objects.requireNonNull(openCases, "openCases");
    }

    /** 运营是否真的配过（false = 当前显示的是代码里的默认 1 天）。 */
    public boolean configured(long tenantId) {
        return settings.find(tenantId).isPresent();
    }

    /** 当前生效的冻结配置；从未配置过返回默认（1 天）。 */
    public SecondhandPayoutHoldSettings settings(long tenantId) {
        return settings.find(tenantId).orElse(SecondhandPayoutHoldSettings.DEFAULTS);
    }

    /** 同一次仓储读取得到内容与版本；未配置版本为 0。 */
    public record Versioned(SecondhandPayoutHoldSettings settings, long version, boolean configured) { }

    public Versioned versioned(long tenantId) {
        return settings.findVersioned(tenantId)
                .map(row -> new Versioned(row.settings(), row.revision(), true))
                .orElseGet(() -> new Versioned(SecondhandPayoutHoldSettings.DEFAULTS, 0, false));
    }

    public SecondhandPayoutHoldSettings saveSettings(long tenantId, int holdDays, PublicId updatedBy, Instant at) {
        SecondhandPayoutHoldSettings next = SecondhandPayoutHoldSettings.of(holdDays);
        settings.save(tenantId, next, updatedBy, at);
        return next;
    }

    public SecondhandPayoutHoldSettings saveSettings(long tenantId, int holdDays, PublicId updatedBy,
                                                     Instant at, long expectedVersion) {
        SecondhandPayoutHoldSettings next = SecondhandPayoutHoldSettings.of(holdDays);
        if (!settings.saveVersioned(tenantId, next, updatedBy, at, expectedVersion)) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("售后冻结设置已被并发修改，请刷新后重试");
        }
        return next;
    }

    /**
     * 放款即冻结：按当前配置给这笔货款记一条核销。
     *
     * @return 解冻时刻；关闭冻结（0 天）时返回 {@code confirmedAt} 且不落库
     */
    public Instant hold(long tenantId, PublicId orderId, PublicId sellerId, PublicId walletAccountId,
                        Money payout, Instant confirmedAt) {
        Objects.requireNonNull(payout, "payout");
        Invariant.check(!payout.isNegative(), ErrorCode.VALIDATION_FAILED, "冻结金额不能为负：" + payout);
        SecondhandPayoutHoldSettings current = settings(tenantId);
        Instant until = current.holdUntil(confirmedAt);
        if (current.enabled() && payout.isPositive()) {
            holds.record(new HoldRecord(tenantId, orderId, sellerId, walletAccountId, payout, until, confirmedAt));
        }
        return until;
    }

    /**
     * 提现闸门用的"被冻结合计"。
     *
     * <p><b>不能按当前配置短路</b>：运营把天数改成 0（或改小）之后，之前已经冻着的货款必须继续按各自的
     * {@code holdUntil} 走完，否则一次配置变更就能把已冻的钱提前放给卖家——那等于平台自己把售后兜底拆了。
     * 冻结合计只认核销台账，不读配置。
     */
    public Money heldFor(long tenantId, PublicId walletAccountId) {
        return holds.heldFor(tenantId, walletAccountId);
    }

    /**
     * 这单放款时用的卖家收款账户 —— 也就是"放款之后售后退款该回冲的那个账户"。
     *
     * <p>空 = 这单没放过款，担保户里还有钱，退款仍从担保持有户出（旧口径）。
     * 有值 = 货款已经出过账，担保持有额已清零，再从那退必然余额不足。
     */
    public java.util.Optional<PublicId> releasedWalletOf(long tenantId, PublicId orderId) {
        return holds.find(tenantId, orderId).map(HoldRecord::walletAccountId);
    }

    /**
     * 售后窗口是否还开着（= 这单货款的冻结期还没走完）。
     *
     * <p>确认收货之后的仲裁立案只在窗口内受理：窗口长度就是运营在后台配置的冻结天数
     * （0 天 = 不冻结，也就没有售后窗口，收货后不再受理仲裁）。窗口结束后卖家已经可以提走这笔钱，
     * 平台再受理"退回货款"的裁决就只能自己垫。
     */
    public java.util.Map<PublicId, Instant> holdUntilOf(long tenantId, java.util.Collection<PublicId> orderIds) {
        return holds.holdUntilOf(tenantId, orderIds);
    }

    public boolean afterSaleOpen(long tenantId, PublicId orderId, Instant now) {
        return holds.find(tenantId, orderId)
                .map(record -> record.holdUntil().isAfter(now))
                .orElse(false);
    }

    /**
     * 到期解冻（调度任务入口），返回本次真正解冻的条数。
     *
     * <p><b>"天数"只是下限</b>（owner 口径：*"咱要等到这个订单完，彻底完结才行"*）：
     * 到点的单如果还有未裁决的仲裁案，这一轮跳过、继续冻着，等结案后的下一次调度立刻解冻。
     * 所以不能整表 UPDATE，必须逐笔判。
     */
    public int releaseDue(Instant now) {
        int released = 0;
        for (HoldRecord due : holds.dueOrders(now)) {
            if (!openCases.hasOpenCase(due.tenantId(), due.orderId())) {
                released += holds.releaseOne(due.tenantId(), due.orderId(), now);
            }
        }
        return released;
    }
}
