package com.feige.v2.commerce.application;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongFunction;

import com.feige.v2.commerce.domain.errand.ErrandOperationSettings;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.ErrandReceiptCodeRepository;
import com.feige.v2.commerce.port.ReceiptCodeCodec;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 四位收货码服务：送达时生成、发布者查看/重生成、骑手核验、管理员重置。
 *
 * <p>安全口径：核验只对 BCrypt 摘要做 constant-time 比对；失败只返回剩余次数，
 * 不返回 hash、salt 或码片段；明文以字段级密文（AAD 绑订单）仅供发布者查看端点解密，
 * 骑手与管理员端点永不解密；错误达到快照上限即锁定（不可配置为无限次）。
 */
public class ErrandReceiptCodeService {

    static final String ACTION_SUBMIT_CODE = "errand.receipt-code.submit";
    static final String ACTION_REGENERATE = "errand.receipt-code.regenerate";

    private final ErrandOrderRepository orders;
    private final ErrandReceiptCodeRepository codes;
    private final ReceiptCodeCodec codec;
    private final com.feige.v2.commerce.port.IdempotentCommandRepository idempotency;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;
    private final SecureRandom random = new SecureRandom();
    private final DisplayCipher displayCipher;

    /**
     * 运营参数来源（V147，后置注入，与 metrics/slaTasks 同一口径）：缺省 = 内置缺省值，构造器签名不动、
     * 单测零感知；生产装配接配置中心，锁定时长与重生成冷却按本校发布配置即时生效。
     */
    private volatile LongFunction<ErrandOperationSettings> operations = tenantId -> ErrandOperationSettings.DEFAULTS;

    public ErrandReceiptCodeService(ErrandOrderRepository orders,
                                    ErrandReceiptCodeRepository codes,
                                    ReceiptCodeCodec codec,
                                    com.feige.v2.commerce.port.IdempotentCommandRepository idempotency,
                                    TimeProvider time,
                                    UnitOfWork unitOfWork,
                                    DisplayCipher displayCipher) {
        this.orders = Objects.requireNonNull(orders, "orders");
        this.codes = Objects.requireNonNull(codes, "codes");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.displayCipher = Objects.requireNonNull(displayCipher, "displayCipher");
    }

    /** 接入配置中心（V147）：装配根在 compose 之后调用。 */
    public void setOperations(LongFunction<ErrandOperationSettings> operations) {
        this.operations = Objects.requireNonNull(operations, "operations");
    }

    /** 核验结论：verified / locked(剩余等待) / invalid(剩余次数)。 */
    public record Verification(Outcome outcome, int remainingAttempts, Instant lockedUntil) {

        public enum Outcome {
            VERIFIED, INVALID, LOCKED, NOT_CONFIGURED
        }
    }

    /** 送达事务内调用：生成四位码（哈希 + 展示密文），同一订单已有码则幂等跳过。 */
    public void generateFor(ErrandOrder deliveredOrder) {
        if (codes.exists(deliveredOrder.tenantId(), deliveredOrder.orderId())) {
            return;
        }
        String plain = codec.generate();
        codes.insert(new ErrandReceiptCodeRepository.ReceiptCode(deliveredOrder.orderId(),
                deliveredOrder.tenantId(), codec.hash(plain), codec.saltVersion(),
                encryptForDisplay(deliveredOrder, plain), deliveredOrder.policy().receiptCodeMaxAttempts(),
                0, null, 0, null, time.now(), 1L));
    }

    /**
     * 发布者查看收货码：只有下单用户本人、订单处于待确认或完成未过窗口时可见；
     * 明文只出现在本方法返回值（进入发布者专用响应），绝不写日志/审计参数/通知。
     */
    public Optional<String> viewForPublisher(long tenantId, PublicId orderId, ActiveTenant viewer) {
        ErrandOrder order = orders.findByIdInTenant(orderId, tenantId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("跑腿订单不存在: " + orderId));
        Invariant.check(order.publisherId().equals(viewer.actorId()), ErrorCode.ACCESS_DENIED,
                "只有下单用户可以查看收货码");
        Invariant.check(order.orderState().awaitingConfirmation() || order.orderState().completed()
                        || order.orderState() == ErrandOrderState.DISPUTED
                        || order.orderState() == ErrandOrderState.POST_COMPLETION_DISPUTE,
                ErrorCode.ERRAND_RECEIPT_CODE_NOT_CONFIGURED, "订单尚未进入待确认阶段，暂无收货码");
        return codes.find(tenantId, orderId).flatMap(code -> decryptForDisplay(order, code));
    }

    /**
     * 用户重生成（冷却期内一次）：旧码作废、计数清零、返回新明文一次。
     * 重生成不改状态、不改完成事实；已完结订单不可重生成。
     *
     * <p>幂等接线（P3-35）：{@code scopedKey} 必须真的被消费——同键重放直接回放上次签发的那一个
     * 明文（从展示密文解出，不消耗新的冷却窗口），而不是静默再生成一次。
     */
    public String regenerateForPublisher(long tenantId, PublicId orderId, ActiveTenant viewer,
                                         IdempotencyKey idempotencyKey) {
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        return unitOfWork.inTransaction(() -> {
            ErrandOrder order = orders.findByIdInTenant(orderId, tenantId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("跑腿订单不存在: " + orderId));
            Invariant.check(order.publisherId().equals(viewer.actorId()), ErrorCode.ACCESS_DENIED,
                    "只有下单用户可以重生成收货码");
            Invariant.check(order.orderState().awaitingConfirmation(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                    "只有待确认中的订单可以重生成收货码");
            String scopedKey = idempotencyKey.scopedTo(viewer.actorId(), ACTION_REGENERATE);
            String fingerprint = RequestFingerprint.of(tenantId, orderId, viewer.actorId());
            Optional<com.feige.v2.commerce.port.IdempotentCommandRepository.Claim> seen = idempotency.lookup(scopedKey);
            if (seen.isPresent()) {
                Invariant.check(seen.get().completed(), ErrorCode.CONFLICT, "收货码重生成正在处理中，请稍后重试");
                RequestFingerprint.requireSame(seen.get(), fingerprint);
                return codes.find(tenantId, orderId)
                        .flatMap(code -> decryptForDisplay(order, code))
                        .orElseThrow(() -> ErrorCode.ERRAND_RECEIPT_CODE_NOT_CONFIGURED.of(
                                "收货码不可用，请联系客服"));
            }
            ErrandReceiptCodeRepository.ReceiptCode current = codes.find(tenantId, orderId)
                    .orElseThrow(() -> ErrorCode.ERRAND_RECEIPT_CODE_NOT_CONFIGURED.of("订单没有可重生成的收货码"));
            Instant now = time.now();
            Duration cooldown = Duration.ofSeconds(operations.apply(tenantId).receiptRegenerateCooldownSeconds());
            if (current.generatedAt() != null
                    && now.isBefore(current.generatedAt().plus(cooldown))) {
                throw ErrorCode.RATE_LIMITED.of("收货码重生成过于频繁，请稍后再试");
            }
            Invariant.check(idempotency.tryClaim(new com.feige.v2.commerce.port.IdempotentCommandRepository.Claim(
                            scopedKey, viewer.actorId(), tenantId, ACTION_REGENERATE, orderId, now, null,
                            fingerprint)),
                    ErrorCode.CONFLICT, "收货码重生成正在处理中，请稍后重试");
            String plain = codec.generate();
            Invariant.check(codes.reset(tenantId, orderId, codec.hash(plain), codec.saltVersion(),
                    encryptForDisplay(order, plain), order.policy().receiptCodeMaxAttempts(), now, current.version()),
                    ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "收货码已被并发修改，请重试");
            idempotency.complete(scopedKey, orderId, now);
            return plain;
        });
    }

    /**
     * 骑手提交收货码（只核验，不改订单状态——完成迁移由应用服务在同一事务内继续）。
     * 幂等键吸收重复提交；锁定期间直接拒绝；错误推进计数并按快照上限锁定。
     *
     * <p>幂等接线（P3-35）：本方法必须自己 {@code tryClaim}/{@code complete}，否则
     * {@code lookup} 永远为空——重放分支成死码、成功路径的 {@code complete} 退化为空操作。
     * 语义与 {@link ErrandEvidenceService#submitInTx} 一致：核验<b>开始前</b>先占键，
     * 只有成功才 {@code complete}；失败（错误码 / 锁定）留下未完成的占有，客户端换新键重试。
     */
    public Verification verify(long tenantId, PublicId orderId, String code, PublicId riderId,
                               IdempotencyKey idempotencyKey) {
        Invariant.check(ReceiptCodeCodec.isWellFormed(code), ErrorCode.ERRAND_RECEIPT_CODE_INVALID,
                "收货码必须是四位数字");
        ErrandOrder order = orders.findByIdInTenant(orderId, tenantId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("跑腿订单不存在: " + orderId));
        Invariant.check(order.riderId() != null && order.riderId().equals(riderId), ErrorCode.ACCESS_DENIED,
                "只有接单骑手可以提交收货码");
        Invariant.check(order.orderState().awaitingConfirmation(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "订单不在待确认阶段（未送达/已有异议/已完成）");
        String scopedKey = idempotencyKey.scopedTo(riderId, ACTION_SUBMIT_CODE);
        String fingerprint = RequestFingerprint.of(tenantId, orderId, riderId, code);
        Optional<com.feige.v2.commerce.port.IdempotentCommandRepository.Claim> seen = idempotency.lookup(scopedKey);
        if (seen.isPresent()) {
            // 同一幂等键重放：只有上一次已成功核验才回答 VERIFIED；上一次仍在处理中按并发冲突拒绝，
            // 上一次失败（错误码）的占有不算成功——客户端换新键重试。
            Invariant.check(seen.get().completed(), ErrorCode.CONFLICT, "收货码核验正在处理中，请稍后重试");
            RequestFingerprint.requireSame(seen.get(), fingerprint);
            return new Verification(Verification.Outcome.VERIFIED, -1, null);
        }
        Invariant.check(idempotency.tryClaim(new com.feige.v2.commerce.port.IdempotentCommandRepository.Claim(
                        scopedKey, riderId, tenantId, ACTION_SUBMIT_CODE, orderId, time.now(), null, fingerprint)),
                ErrorCode.CONFLICT, "收货码核验正在处理中，请稍后重试");
        ErrandReceiptCodeRepository.ReceiptCode rc = codes.find(tenantId, orderId)
                .orElseThrow(() -> ErrorCode.ERRAND_RECEIPT_CODE_NOT_CONFIGURED.of(
                        "该订单没有可核验的收货码（历史订单或生成失败），请走管理员救援"));
        Instant now = time.now();
        if (rc.lockedAt(now)) {
            return new Verification(Verification.Outcome.LOCKED, 0, rc.lockedUntil());
        }
        if (codec.matches(code, rc.hash())) {
            Invariant.check(codes.markVerified(tenantId, orderId, rc.attempts(), now, rc.version()),
                    ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "收货码已被并发修改，请重试");
            idempotency.complete(scopedKey, orderId, now);
            return new Verification(Verification.Outcome.VERIFIED, rc.remaining(), null);
        }
        int nextAttempts = rc.attempts() + 1;
        boolean lock = nextAttempts >= rc.maxAttempts();
        Instant lockedUntil = lock
                ? now.plus(Duration.ofMinutes(operations.apply(tenantId).receiptCodeLockMinutes())) : null;
        Invariant.check(codes.recordFailedAttempt(tenantId, orderId, rc.attempts(), now, lockedUntil,
                        rc.version()),
                ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "收货码已被并发修改，请重试");
        if (lock) {
            return new Verification(Verification.Outcome.LOCKED, 0, lockedUntil);
        }
        return new Verification(Verification.Outcome.INVALID, rc.maxAttempts() - nextAttempts, null);
    }

    /** 管理员重置：重新生成并只通过发布者端点可见；调用方负责 capability/审批/审计。 */
    public PublicId resetAndAudit(ActiveTenant admin, PublicId orderId,
            com.feige.v2.contracts.idempotency.IdempotencyKey key, String reason, String approval,
            java.util.function.Supplier<PublicId> recordAudit) {
        String action = "errand.admin.receipt.reset";
        String scoped = key.scopedTo(admin.actorId(), action);
        String fingerprint = RequestFingerprint.of(admin.tenantId(), orderId, reason, approval);
        return unitOfWork.inTransaction(() -> {
            var existing = idempotency.lookup(scoped);
            if (existing.isPresent()) {
                var claim = existing.get();
                Invariant.check(fingerprint.equals(claim.requestFingerprint()), ErrorCode.IDEMPOTENT_KEY_REUSED,
                        "重置请求与首次请求不一致");
                Invariant.check(claim.completed(), ErrorCode.CONFLICT, "重置正在处理");
                return claim.resultId();
            }
            var claim = new com.feige.v2.commerce.port.IdempotentCommandRepository.Claim(scoped,
                    admin.actorId(), admin.tenantId(), action, orderId, time.now(), null, fingerprint);
            Invariant.check(idempotency.tryClaim(claim), ErrorCode.CONFLICT, "重置正在处理，请用原键重试");
            adminReset(admin.tenantId(), orderId);
            PublicId auditId = recordAudit.get();
            idempotency.complete(scoped, auditId, time.now());
            return auditId;
        });
    }

    public void adminReset(long tenantId, PublicId orderId) {
        unitOfWork.inTransaction(() -> {
            ErrandOrder order = orders.findByIdInTenant(orderId, tenantId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("跑腿订单不存在: " + orderId));
            ErrandReceiptCodeRepository.ReceiptCode current = codes.find(tenantId, orderId)
                    .orElseThrow(() -> ErrorCode.ERRAND_RECEIPT_CODE_NOT_CONFIGURED.of("订单没有可重置的收货码"));
            String plain = codec.generate();
            Invariant.check(codes.reset(tenantId, orderId, codec.hash(plain), codec.saltVersion(),
                    encryptForDisplay(order, plain), order.policy().receiptCodeMaxAttempts(), time.now(), current.version()),
                    ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "收货码已被并发修改，请重试");
            return null;
        });
    }

    /**
     * 后台详情的收货码计数投影：只有尝试计数、上限、锁定时刻与重置次数——哈希、盐版本与展示密文
     * 在该返回类型上不存在，交付层想泄漏也拿不到。
     */
    public Optional<ReceiptStatus> statusForAdmin(long tenantId, PublicId orderId) {
        return codes.status(tenantId, orderId)
                .map(code -> new ReceiptStatus(code.attempts(), code.maxAttempts(), code.lockedUntil(),
                        code.resetCount()));
    }

    /** 收货码状态投影（不含任何机密材料）。 */
    public record ReceiptStatus(int attempts, int maxAttempts, Instant lockedUntil, int resetCount) {
    }

    // ------------------------------------------------------------------ 私有

    /** 展示密文加密入口（由基础设施注入的 AAD 规则在这里收口，保证与服务端解密一致）。 */
    public interface DisplayCipher {

        byte[] encrypt(PublicId orderId, String plain);

        Optional<String> decrypt(PublicId orderId, byte[] ciphertext);
    }

    private byte[] encryptForDisplay(ErrandOrder order, String plain) {
        return displayCipher.encrypt(order.orderId(), plain);
    }

    private Optional<String> decryptForDisplay(ErrandOrder order,
                                               ErrandReceiptCodeRepository.ReceiptCode code) {
        if (code.displayCiphertext() == null) {
            return Optional.empty();
        }
        return displayCipher.decrypt(order.orderId(), code.displayCiphertext());
    }
}
