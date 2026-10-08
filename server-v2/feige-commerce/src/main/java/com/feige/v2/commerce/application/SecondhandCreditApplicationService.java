package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.commerce.port.SecondhandCreditRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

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

    /** 计分 CAS 的有界重读次数（D-B11-002）：预算耗尽放弃本增量，事件行仍留库可据事件表重算修复。 */
    private static final int MAX_SCORE_ATTEMPTS = 3;

    private final SecondhandCreditRepository credits;
    private final TimeProvider time;

    public SecondhandCreditApplicationService(SecondhandCreditRepository credits, TimeProvider time) {
        this.credits = Objects.requireNonNull(credits, "credits");
        this.time = Objects.requireNonNull(time, "time");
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
        apply(new SecondhandCreditRepository.Event(PublicId.random(), tenantId, buyerId, +2, "TRADE_COMPLETED",
                "SECONDHAND_ORDER", orderId.value(), dedupeKey(tenantId, "buyer", orderId), RULE_VERSION,
                occurredAt));
        apply(new SecondhandCreditRepository.Event(PublicId.random(), tenantId, sellerId, +2, "TRADE_COMPLETED",
                "SECONDHAND_ORDER", orderId.value(), dedupeKey(tenantId, "seller", orderId), RULE_VERSION,
                occurredAt));
    }

    /** 仲裁败诉：−10。 */
    public void onArbitrationLoss(long tenantId, PublicId orderId, PublicId loserId, Instant occurredAt) {
        Objects.requireNonNull(loserId, "loserId");
        apply(new SecondhandCreditRepository.Event(PublicId.random(), tenantId, loserId, -10, "ARBITRATION_LOSS",
                "SECONDHAND_ORDER", orderId.value(), dedupeKey(tenantId, "arbitration", orderId), RULE_VERSION,
                occurredAt));
    }

    // ------------------------------------------------------------------ 内部

    private void apply(SecondhandCreditRepository.Event event) {
        if (!credits.record(event)) {
            return;
        }
        // 并发计分（D-B11-002）：CAS 失败就静默丢弃会让该事件增量永久丢失——事件已按
        // dedupeKey 记账，不会再来第二次，旧注释"下一次事件追平"不成立（下次读的是已更新分）。
        // 分值是收敛量不抛错，但有界重读重算：clamp 保证无论重读到的基线是多少都落在 [0,100]。
        for (int attempt = 0; attempt < MAX_SCORE_ATTEMPTS; attempt++) {
            SecondhandCreditRepository.Score current = credits.find(event.tenantId(), event.userId())
                    .orElseGet(() -> SecondhandCreditRepository.Score.initial(event.userId()));
            int next = Math.max(0, Math.min(100, current.score() + event.delta()));
            if (next == current.score()) {
                return;
            }
            if (credits.updateScore(event.tenantId(), event.userId(), current.version(), next,
                    event.occurredAt())) {
                return;
            }
        }
        // 预算耗尽：放弃本增量（极小概率事件）。事件行已按 dedupeKey 留库含 delta，
        // 修复路径 = 据事件表重算分数；无日志依赖的领域模块不另留痕。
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
