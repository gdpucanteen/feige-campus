package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.commerce.port.SecondhandCreditRepository;
import com.feige.v2.commerce.port.SecondhandCreditRepository.Event;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 二手信用分用例（执行文档 §1.5/§4.5）：交易事件驱动、消费至少一次但处理幂等。
 *
 * <p>规则版本 1 的口径（后台后续可配置化，此处为文档建议维度的起点）：
 * <ul>
 *   <li>{@code TRADE_COMPLETED} 订单完成：买卖双方各 +2（履约与沟通的正向事实）；</li>
 *   <li>{@code ARBITRATION_LOSS} 仲裁败诉方：−10（纠纷责任事实）；</li>
 * </ul>
 * 分值在 [0,100] 内收敛；低分只触发限制/复核（由读方决策），不因单条事件直接封禁。
 * 事件落库按 {@code (tenant, dedupeKey)} 唯一，事件重放不会重复计分。
 */
public class SecondhandCreditApplicationService {

    /** 当前规则版本：换口径必须换版本号，历史事件按落库时的版本解释。 */
    public static final int RULE_VERSION = 1;

    /** 计分 CAS 的有界重试次数；耗尽必须抛错回滚，绝不能留下已完成事件。 */
    private static final int MAX_SCORE_ATTEMPTS = 3;

    private final SecondhandCreditRepository credits;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;
    private SecondhandSettingsApplicationService settings;

    public void setSettings(SecondhandSettingsApplicationService settings) {
        this.settings = settings;
    }

    private com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings.CreditRewards rewards(long tenantId) {
        return settings == null ? com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings.CreditRewards.defaults()
                : settings.find(tenantId).map(SecondhandSettingsApplicationService.Saved::settings)
                        .orElse(com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings.defaults())
                        .operational().creditRewards();
    }

    public SecondhandCreditApplicationService(SecondhandCreditRepository credits, TimeProvider time,
                                              UnitOfWork unitOfWork) {
        this.credits = Objects.requireNonNull(credits, "credits");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    /** 契约 {@code GET /api/v2/secondhand/credit-score}：无事件 = 数据不足，不把初始分当满分信用展示。 */
    public CreditScoreView scoreOf(ActiveTenant actor) {
        Objects.requireNonNull(actor, "actor");
        SecondhandCreditRepository.Score score = credits.find(actor.tenantId(), actor.actorId())
                .orElseGet(() -> SecondhandCreditRepository.Score.initial(actor.actorId()));
        long events = credits.countEvents(actor.tenantId(), actor.actorId());
        return new CreditScoreView(actor.actorId(), score.score(), events > 0, score.updatedAt().toEpochMilli() == 0
                ? null : score.updatedAt());
    }

    /** 订单完成：买卖双方各 +2。幂等键由订单号派生，同一订单重复完成事件只计一次。 */
    public void onTradeCompleted(long tenantId, PublicId orderId, PublicId buyerId, PublicId sellerId,
                                 Instant occurredAt) {
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(buyerId, "buyerId");
        Objects.requireNonNull(sellerId, "sellerId");
        var rewards = rewards(tenantId);
        apply(new SecondhandCreditRepository.Event(PublicId.random(), tenantId, buyerId, rewards.completedDelta(), "TRADE_COMPLETED",
                "SECONDHAND_ORDER", orderId.value(), dedupeKey(tenantId, "buyer", orderId), rewards.ruleVersion(),
                occurredAt));
        apply(new SecondhandCreditRepository.Event(PublicId.random(), tenantId, sellerId, rewards.completedDelta(), "TRADE_COMPLETED",
                "SECONDHAND_ORDER", orderId.value(), dedupeKey(tenantId, "seller", orderId), rewards.ruleVersion(),
                occurredAt));
    }

    /** 仲裁败诉：−10。 */
    public void onArbitrationLoss(long tenantId, PublicId orderId, PublicId loserId, Instant occurredAt) {
        Objects.requireNonNull(loserId, "loserId");
        var rewards = rewards(tenantId);
        apply(new SecondhandCreditRepository.Event(PublicId.random(), tenantId, loserId, rewards.arbitrationLossDelta(), "ARBITRATION_LOSS",
                "SECONDHAND_ORDER", orderId.value(), dedupeKey(tenantId, "arbitration", orderId), rewards.ruleVersion(),
                occurredAt));
    }

    // ------------------------------------------------------------------ 内部

    private void apply(SecondhandCreditRepository.Event event) {
        // 买家、卖家是两条独立事件事务：买家已提交而卖家失败时，重投只补卖家，不双计买家。
        // 若调用方已有事务（如仲裁裁决），UnitOfWork 加入外层，裁决与扣分仍同提交同回滚。
        unitOfWork.inTransaction(() -> {
            var pending = credits.begin(event);
            if (pending.isEmpty()) {
                return null;
            }
            Event fact = pending.get();
            for (int attempt = 0; attempt < MAX_SCORE_ATTEMPTS; attempt++) {
                SecondhandCreditRepository.Score current = credits.findForUpdate(fact.tenantId(), fact.userId())
                        .orElseGet(() -> SecondhandCreditRepository.Score.initial(fact.userId()));
                int next = Math.max(0, Math.min(100, current.score() + fact.delta()));
                if (next == current.score()) {
                    complete(fact);
                    return null;
                }
                if (credits.updateScore(fact.tenantId(), fact.userId(), current.version(), next, fact.occurredAt())) {
                    complete(fact);
                    return null;
                }
            }
            throw new IllegalStateException("信用分 CAS 连续 " + MAX_SCORE_ATTEMPTS + " 次失败，事件保持待应用并回滚");
        });
    }

    private void complete(SecondhandCreditRepository.Event event) {
        if (!credits.markApplied(event.tenantId(), event.dedupeKey(), time.now())) {
            throw new IllegalStateException("信用事件未从待应用状态完成: " + event.dedupeKey());
        }
    }

    private static String dedupeKey(long tenantId, String role, PublicId orderId) {
        return "secondhand.completed:" + tenantId + ":" + role + ":" + orderId.value();
    }

    /** 契约 {@code SecondhandCreditScore} 的领域形状。 */
    public record CreditScoreView(PublicId userId, int score, boolean sufficientData, Instant updatedAt) {

        public CreditScoreView {
            Objects.requireNonNull(userId, "userId");
            Objects.requireNonNull(sufficientData, "sufficientData");
        }
    }
}
