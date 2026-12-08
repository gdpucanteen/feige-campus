package com.feige.v2.commerce.application;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.ErrandOrderRepository.UrgeFacts;
import com.feige.v2.commerce.port.ErrandUrgeReceiptRepository;
import com.feige.v2.commerce.port.ErrandUrgeReceiptRepository.Receipt;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 跑腿催单（P1，对标美团催单的校园口径）：发单人对履约中（ACCEPTED/PICKED_UP）订单催骑手加快。
 *
 * <p>规则：
 * <ul>
 *   <li>只有发单人可催；骑手已接单且订单履约中才可催；</li>
 *   <li>冷却窗（本校配置 urgeCooldownMinutes，0 = 禁用催单）由仓储 CAS 原子裁决——
 *       并发催单只有一个赢家，冷却中 409（CONFLICT：稍后再试）；</li>
 *   <li>每单次数上限（本校配置 urgeMaxPerOrder，0 = 不限，V147）：达到上限 409。冷却窗 CAS 让同一窗口内
 *       只有一个赢家，所以"读次数再判"不会被并发催单穿透；</li>
 *   <li>触达：首次催单发站内通知（errand.order.urged，通知器按 模板键+订单 去重——每单每骑手至多
 *       一条，后续催单靠订单行内"已催 N 次"标记传达，不做通知轰炸）；通知是尽力而为旁路，
 *       失败不回滚催单事实。</li>
 * </ul>
 */
public class ErrandUrgeService {

    /** 催单通知模板键（platform 上下文渲染，dedupe = 每单每骑手一条）。 */
    public static final String URGE_TEMPLATE_KEY = "errand.order.urged";

    /** 催单结果视图。 */
    public record UrgeResult(int urgeCount, Instant urgedAt, Instant cooldownUntil) {
    }

    private final ErrandOrderRepository orders;
    private final ErrandFulfillmentConfigService configs;
    private final NotificationPort notifier;
    private final TimeProvider time;
    private final ErrandUrgeReceiptRepository receipts;
    private final UnitOfWork unitOfWork;

    public ErrandUrgeService(ErrandOrderRepository orders, ErrandFulfillmentConfigService configs,
                             NotificationPort notifier, TimeProvider time,
                             ErrandUrgeReceiptRepository receipts, UnitOfWork unitOfWork) {
        this.orders = Objects.requireNonNull(orders, "orders");
        this.configs = Objects.requireNonNull(configs, "configs");
        this.notifier = Objects.requireNonNull(notifier, "notifier");
        this.time = Objects.requireNonNull(time, "time");
        this.receipts = Objects.requireNonNull(receipts, "receipts");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    public UrgeResult urge(ActiveTenant actor, PublicId orderId, IdempotencyKey idempotencyKey) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        return unitOfWork.inTransaction(() -> urgeInTransaction(actor, orderId, idempotencyKey));
    }

    private UrgeResult urgeInTransaction(ActiveTenant actor, PublicId orderId,
                                         IdempotencyKey idempotencyKey) {
        String keyHash = RequestFingerprint.of(actor.tenantId(), actor.actorId(), URGE_TEMPLATE_KEY,
                idempotencyKey.value());
        String fingerprint = RequestFingerprint.of(actor.tenantId(), actor.actorId(), orderId);
        var existing = receipts.find(actor.tenantId(), actor.actorId(), keyHash);
        if (existing.isPresent()) return replay(existing.get(), fingerprint);

        UrgeFacts facts = orders.findUrgeFacts(actor.tenantId(), orderId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("订单不存在: " + orderId));
        if (actor.tenantId() != facts.tenantId()) {
            throw ErrorCode.TENANT_MISMATCH.of("订单不在当前学校租户内");
        }
        if (!facts.requesterId().equals(actor.actorId())) {
            throw ErrorCode.ACCESS_DENIED.of("只有发单人可以催单");
        }
        if (facts.riderId() == null || !facts.inFulfillment()) {
            throw ErrorCode.CONFLICT.of("订单当前不在履约中，无法催单");
        }
        // 冷却窗来自本校发布配置（0 = 禁用催单）；策略参数禁止硬编码
        Integer cooldown = configs.publishedUrgeCooldown(actor.tenantId())
                .orElseThrow(() -> ErrorCode.CAPABILITY_NOT_CONFIGURED.of("本校尚未发布跑腿履约策略"));
        if (cooldown <= 0) {
            throw ErrorCode.CONFLICT.of("本校已禁用催单");
        }
        int urgeLimit = configs.operationsOf(actor.tenantId()).urgeMaxPerOrder();
        if (urgeLimit > 0 && facts.urgeCount() >= urgeLimit) {
            throw ErrorCode.CONFLICT.of("本单催单次数已达上限（" + urgeLimit + " 次）");
        }
        // MySQL DATETIME(6) stores microseconds; normalize before returning the first receipt too,
        // so a database replay is byte-for-byte equivalent to the original HTTP result.
        Instant now = time.now().truncatedTo(ChronoUnit.MICROS);
        Instant cooldownUntil = now.plus(Duration.ofMinutes(cooldown));
        Receipt receipt = new Receipt(actor.tenantId(), actor.actorId(), keyHash, orderId, fingerprint,
                facts.urgeCount() + 1, now, cooldownUntil);
        if (!receipts.insert(receipt)) {
            Receipt concurrent = receipts.findCurrent(actor.tenantId(), actor.actorId(), keyHash)
                    .orElseThrow(() -> ErrorCode.CONFLICT.of("催单幂等回执暂不可用，请使用原键重试"));
            return replay(concurrent, fingerprint);
        }
        boolean urged = orders.casUrge(actor.tenantId(), orderId,
                List.of("ACCEPTED", "PICKED_UP"), now, Duration.ofMinutes(cooldown));
        if (!urged) {
            // 冷却窗是订单行内业务状态（last_urge_at），不是网关限流——用 409 而非 429，
            // 避免被限流声明覆盖测试当成网关档位。
            throw ErrorCode.CONFLICT.of("催单太频繁，请稍后再试");
        }
        // 首次催单触达站内信；通知器按 模板键+订单 去重，后续催单只推进计数与时间戳
        notifier.notify(new NotificationPort.Notice(actor.tenantId(), facts.riderId(),
                URGE_TEMPLATE_KEY, orderId, Map.of("urgeCount", String.valueOf(facts.urgeCount() + 1)), now));
        return result(receipt);
    }

    private static UrgeResult replay(Receipt receipt, String fingerprint) {
        if (!receipt.requestFingerprint().equals(fingerprint)) {
            throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("催单幂等键被不同订单复用");
        }
        return result(receipt);
    }

    private static UrgeResult result(Receipt receipt) {
        return new UrgeResult(receipt.urgeCount(), receipt.urgedAt(), receipt.cooldownUntil());
    }
}
