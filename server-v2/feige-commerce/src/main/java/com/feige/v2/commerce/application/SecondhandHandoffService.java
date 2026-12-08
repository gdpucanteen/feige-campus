package com.feige.v2.commerce.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.regex.Pattern;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.support.StateMove;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.domain.trade.TradeShippingState;
import com.feige.v2.commerce.port.AuditTrailPort;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.SecondhandHandoffRepository;
import com.feige.v2.commerce.port.SecondhandHandoffRepository.Entry;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/** Records optional in-person verification independently of order receipt, settlement and disputes. */
public final class SecondhandHandoffService {
    public static final String VERIFIED_ACTION = "verify-handoff";
    private static final Duration CODE_TTL = Duration.ofMinutes(10);
    private static final Duration REISSUE_COOLDOWN = Duration.ofSeconds(30);
    private static final int MAX_ATTEMPTS = 5;
    private static final Pattern CODE_PATTERN = Pattern.compile("[0-9]{8}");

    private final SecondhandOrderRepository orders;
    private final SecondhandHandoffRepository handoffs;
    private final CodeCipher cipher;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;
    private final AuditTrailPort audit;
    private final Policy policy;
    private final IdempotentCommandRepository idempotency;
    private final SecureRandom random = new SecureRandom();

    public SecondhandHandoffService(SecondhandOrderRepository orders, SecondhandHandoffRepository handoffs,
            CodeCipher cipher, TimeProvider time, UnitOfWork unitOfWork, AuditTrailPort audit, Policy policy,
            IdempotentCommandRepository idempotency) {
        this.orders = orders;
        this.handoffs = handoffs;
        this.cipher = cipher;
        this.time = time;
        this.unitOfWork = unitOfWork;
        this.audit = audit;
        this.policy = policy;
        this.idempotency = idempotency;
    }

    public View status(ActiveTenant actor, PublicId orderId) {
        var order = orders.findByIdInTenant(orderId, actor.tenantId())
                .orElseThrow(SecondhandHandoffService::notFound);
        boolean buyer = order.buyerId().equals(actor.actorId());
        Invariant.check(buyer || order.sellerId().equals(actor.actorId()), ErrorCode.ACCESS_DENIED,
                "只有订单双方可以查看面交核验");
        var entry = handoffs.find(order.tenantId(), orderId).orElse(null);
        long revision = availableRevision(order, entry, false);
        return view(order, entry, revision, buyer, now());
    }

    public View issue(ActiveTenant buyer, PublicId orderId, long expectedVersion, boolean inspectionAccepted,
            IdempotencyKey key) {
        Invariant.check(inspectionAccepted, ErrorCode.VALIDATION_FAILED, "请在现场验货后确认生成交接码");
        return change(buyer, orderId, new Change(expectedVersion, key, "secondhand.handoff.issue", true, null),
                (order, current, revision) -> {
            Instant now = now();
            Invariant.check(current == null || !now.isBefore(current.issuedAt().plus(REISSUE_COOLDOWN)),
                    ErrorCode.RATE_LIMITED, "请稍等后重新生成交接码");
            String previousCode = current == null ? null : decode(order, current);
            String code;
            do {
                code = Integer.toString(10_000_000 + random.nextInt(90_000_000));
            } while (code.equals(previousCode));
            return new Entry(expectedVersion + 1, order.version(), revision, cipher.encrypt(code, aad(order)),
                    0, now, now.plus(CODE_TTL), null, null);
        });
    }

    public View revoke(ActiveTenant buyer, PublicId orderId, long expectedVersion, IdempotencyKey key) {
        return change(buyer, orderId, new Change(expectedVersion, key, "secondhand.handoff.revoke", true, null),
                (order, current, revision) -> {
            Invariant.check(current != null && current.revokedAt() == null, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                    "当前没有可作废的交接码");
            return new Entry(current.version() + 1, current.orderVersion(), current.policyRevision(),
                    current.codeCiphertext(), current.attempts(), current.issuedAt(), current.expiresAt(), now(), null);
        });
    }

    public View verify(ActiveTenant seller, PublicId orderId, long expectedVersion, String candidate,
            IdempotencyKey key) {
        Invariant.check(candidate != null && CODE_PATTERN.matcher(candidate).matches(), ErrorCode.VALIDATION_FAILED,
                "交接码须为八位数字");
        var change = new Change(expectedVersion, key, "secondhand.handoff.verify", false,
                cipher.codeFingerprint(seller.tenantId() + ":" + orderId.value() + ":" + expectedVersion + ":" + candidate));
        return change(seller, orderId, change, (order, current, revision) -> {
            Instant now = now();
            Invariant.check(statusOf(order, current, revision, now) == Status.ACTIVE,
                    ErrorCode.TRADE_STATE_TRANSITION_DENIED, "交接码不可核验，请让买家重新生成");
            byte[] expected = decode(order, current).getBytes(StandardCharsets.US_ASCII);
            boolean matches = MessageDigest.isEqual(expected, candidate.getBytes(StandardCharsets.US_ASCII));
            return new Entry(current.version() + 1, current.orderVersion(), current.policyRevision(),
                    matches ? null : current.codeCiphertext(), matches ? current.attempts() : current.attempts() + 1,
                    current.issuedAt(), current.expiresAt(), null, matches ? now : null);
        });
    }

    private View change(ActiveTenant actor, PublicId orderId, Change change, Operation operation) {
        return unitOfWork.inTransaction(() -> {
            var order = orders.findByIdInTenantForUpdate(orderId, actor.tenantId())
                    .orElseThrow(SecondhandHandoffService::notFound);
            PublicId requiredParty = change.buyer() ? order.buyerId() : order.sellerId();
            Invariant.check(requiredParty.equals(actor.actorId()), ErrorCode.ACCESS_DENIED,
                    change.buyer() ? "只有买家可以生成或作废交接码" : "只有卖家可以核验交接码");
            String scopedKey = change.key().scopedTo(actor.actorId(), change.action());
            String fingerprint = RequestFingerprint.of(order.tenantId(), orderId, change.expectedVersion(),
                    change.protectedCode());
            var current = handoffs.find(order.tenantId(), orderId).orElse(null);
            long revision = availableRevision(order, current, true);
            var replay = idempotency.lookup(scopedKey);
            if (replay.isPresent()) {
                RequestFingerprint.requireSame(replay.get(), fingerprint);
                Invariant.check(replay.get().completed() && current != null
                                && current.version() == change.expectedVersion() + 1,
                        ErrorCode.CONFLICT, "交接码已有新状态，请刷新查看");
                return view(order, current, revision, change.buyer(), now());
            }
            Invariant.check(change.expectedVersion() == (current == null ? 0 : current.version()), ErrorCode.CONFLICT,
                    "交接码状态已变化，请刷新后重试");
            Invariant.check(current == null || current.verifiedAt() == null, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                    "本单已完成交接核验");
            Invariant.check(revision > 0, ErrorCode.TRADE_STATE_TRANSITION_DENIED, "当前订单不可面交核验");
            Entry next = operation.apply(order, current, revision);
            var claim = new IdempotentCommandRepository.Claim(scopedKey, actor.actorId(), order.tenantId(),
                    change.action(), orderId, now(), null, fingerprint);
            Invariant.check(idempotency.tryClaim(claim), ErrorCode.CONFLICT, "面交核验请求正在处理，请刷新查看");
            handoffs.save(order.tenantId(), orderId, next, change.expectedVersion());
            if (next.verifiedAt() != null) audit.record(verifiedMove(order, actor, next.verifiedAt()));
            idempotency.complete(scopedKey, orderId, now());
            return view(order, next, revision, change.buyer(), now());
        });
    }

    private long availableRevision(SecondhandOrder order, Entry entry, boolean forWrite) {
        return (entry != null && entry.verifiedAt() != null) || !eligible(order)
                ? 0L : policy.allowedRevision(order, forWrite);
    }

    private static StateMove verifiedMove(SecondhandOrder order, ActiveTenant seller, Instant at) {
        String orderState = order.orderState().name();
        String payment = order.paymentState().name();
        String shipping = order.shippingState().name();
        String escrow = order.escrowState().name();
        String settlement = order.settlementState().name();
        return new StateMove(SecondhandOrder.AGGREGATE_TYPE, order.orderId(), order.tenantId(), VERIFIED_ACTION,
                orderState, orderState, payment, payment, shipping, shipping, escrow, escrow, settlement, settlement,
                seller.actorId(), seller.role(), "线下面交交接码核验通过", null, at, order.version(), null);
    }

    private View view(SecondhandOrder order, Entry entry, long revision, boolean buyer, Instant now) {
        Status status = statusOf(order, entry, revision, now);
        if (entry == null) return new View(status, 0, null, null, null, 0);
        return new View(status, entry.version(), buyer && status == Status.ACTIVE ? decode(order, entry) : null,
                status == Status.ACTIVE ? entry.expiresAt() : null, entry.verifiedAt(),
                status == Status.ACTIVE ? MAX_ATTEMPTS - entry.attempts() : 0);
    }

    private static Status statusOf(SecondhandOrder order, Entry entry, long revision, Instant now) {
        if (entry != null && entry.verifiedAt() != null) return Status.VERIFIED;
        if (revision == 0 || !eligible(order)) return Status.UNAVAILABLE;
        if (entry == null) return Status.NOT_ISSUED;
        if (entry.revokedAt() != null || entry.orderVersion() != order.version()
                || entry.policyRevision() != revision) return Status.REVOKED;
        if (!now.isBefore(entry.expiresAt())) return Status.EXPIRED;
        if (entry.attempts() >= MAX_ATTEMPTS) return Status.LOCKED;
        return Status.ACTIVE;
    }

    private String decode(SecondhandOrder order, Entry entry) {
        return cipher.decrypt(entry.codeCiphertext(), aad(order));
    }

    private static String aad(SecondhandOrder order) {
        return "secondhand-handoff:" + order.tenantId() + ":" + order.orderId().value();
    }

    private static boolean eligible(SecondhandOrder order) {
        return ("IN_PERSON".equals(order.carrierCode()) || "CAMPUS_PICKUP".equals(order.carrierCode()))
                && order.orderState() == TradeOrderState.SHIPPED
                && order.shippingState() == TradeShippingState.SHIPPED
                && order.pendingRefundTicket() == null
                && order.pendingRefundAmount() == null
                && !order.hasUnexecutedArbitration();
    }

    private Instant now() {
        return time.now().truncatedTo(ChronoUnit.MICROS);
    }

    private static V2Exception notFound() {
        return ErrorCode.RESOURCE_NOT_FOUND.of("二手订单不存在");
    }

    public enum Status { UNAVAILABLE, NOT_ISSUED, ACTIVE, EXPIRED, LOCKED, REVOKED, VERIFIED }

    public record View(Status status, long version, String code, Instant expiresAt, Instant verifiedAt,
                       int remainingAttempts) {
        @Override
        public String toString() {
            return "HandoffView[status=" + status + ", version=" + version + "]";
        }
    }

    public interface CodeCipher {
        byte[] encrypt(String plain, String aad);
        String decrypt(byte[] ciphertext, String aad);
        String codeFingerprint(String scopedCode);
    }

    @FunctionalInterface
    public interface Policy {
        /** Zero means disabled or inapplicable. A write checks the policy under a shared database lock. */
        long allowedRevision(SecondhandOrder order, boolean forWrite);
    }

    @FunctionalInterface
    private interface Operation {
        Entry apply(SecondhandOrder order, Entry current, long revision);
    }

    private record Change(long expectedVersion, IdempotencyKey key, String action, boolean buyer,
                          String protectedCode) { }
}
