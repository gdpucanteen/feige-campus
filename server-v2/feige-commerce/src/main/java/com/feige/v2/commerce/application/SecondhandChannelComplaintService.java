package com.feige.v2.commerce.application;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.Channel;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.ChannelStatus;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.ExternalKey;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.Handling;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.LinkedOrder;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.LocalStatus;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.Observation;
import com.feige.v2.commerce.domain.trade.SecondhandComplaintPolicy;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.SecondhandChannelComplaintRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

public class SecondhandChannelComplaintService {
    private static final String REGISTER = "secondhand.channel-complaint.register";
    private static final String UPDATE = "secondhand.channel-complaint.update";
    private final SecondhandChannelComplaintRepository entries;
    private final SecondhandOrderRepository orders;
    private final IdempotentCommandRepository claims;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;
    private final AssigneeEligibility assignees;

    public SecondhandChannelComplaintService(SecondhandChannelComplaintRepository entries,
            SecondhandOrderRepository orders, IdempotentCommandRepository claims,
            TimeProvider time, UnitOfWork unitOfWork, AssigneeEligibility assignees) {
        this.entries = Objects.requireNonNull(entries);
        this.orders = Objects.requireNonNull(orders);
        this.claims = Objects.requireNonNull(claims);
        this.time = Objects.requireNonNull(time);
        this.unitOfWork = Objects.requireNonNull(unitOfWork);
        this.assignees = Objects.requireNonNull(assignees);
    }

    @FunctionalInterface
    public interface AssigneeEligibility {
        boolean includes(long tenantId, PublicId accountId);
    }

    public record Receipt(SecondhandChannelComplaint entry, SecondhandChannelComplaint before, boolean applied) { }
    public record Verification(ChannelStatus status, String sourceRef) { }
    public record HandlingChange(PublicId assigneeId, Instant responseDueAt, boolean escalate) { }
    public record Change(long expectedVersion, LocalStatus localStatus, String orderNo,
                         Verification verification, String reason, HandlingChange handling) { }
    public record PolicyChange(Channel channel, String merchantRef, Boolean enabled, Integer responseMinutes,
                               PublicId escalationAssignee, long expectedVersion) { }

    public CursorPage<SecondhandChannelComplaint> page(ActiveTenant operator, LocalStatus status, Channel channel,
                                                       PublicId before, int limit, boolean overdueOnly) {
        Invariant.check(limit >= 1 && limit <= 100, ErrorCode.VALIDATION_FAILED, "分页尺寸必须为 1～100");
        return entries.page(operator.tenantId(), status, channel, before, limit, overdueOnly ? time.now() : null);
    }

    public SecondhandChannelComplaint get(ActiveTenant operator, PublicId id) {
        return entries.find(operator.tenantId(), id).orElseThrow(SecondhandChannelComplaintService::notFound);
    }

    public Receipt register(ActiveTenant operator, ExternalKey external, String reason, IdempotencyKey key) {
        String auditReason = auditReason(reason);
        var fingerprint = RequestFingerprint.of(operator.tenantId(), external, auditReason);
        return unitOfWork.inTransaction(() -> {
            var now = time.now().truncatedTo(ChronoUnit.MICROS);
            var policy = entries.effectivePolicy(operator.tenantId(), external.channel(), external.merchantRef())
                    .orElse(new SecondhandComplaintPolicy.Effective(false, null, null, null, null));
            var dueAt = policy.enabled() && policy.responseAfter() != null
                    ? now.plus(policy.responseAfter()).truncatedTo(ChronoUnit.MICROS) : null;
            var fresh = SecondhandChannelComplaint.open(PublicId.random(), operator, external, now, dueAt);
            var claim = newClaim(operator, key, REGISTER, fresh.id(), now, fingerprint);
            if (!claims.tryClaim(claim)) return replay(operator, claim);
            if (entries.insert(fresh)) {
                claims.complete(claim.scopedKey(), fresh.id(), now);
                return new Receipt(fresh, null, true);
            }
            var existing = entries.findByExternalForUpdate(operator.tenantId(), external)
                    .orElseThrow(() -> ErrorCode.CONFLICT.of("该渠道投诉无法登记，请核对渠道编号"));
            claims.complete(claim.scopedKey(), existing.id(), now);
            return new Receipt(existing, null, false);
        });
    }

    public SecondhandComplaintPolicy updatePolicy(ActiveTenant operator, PolicyChange change) {
        var scope = new SecondhandComplaintPolicy.Scope(change.channel(), change.merchantRef());
        var current = entries.policy(operator.tenantId(), scope);
        long version = current.map(SecondhandComplaintPolicy::version).orElse(0L);
        Invariant.check(version == change.expectedVersion(), ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                "投诉默认策略已更新，请刷新后重试");
        var next = new SecondhandComplaintPolicy(operator.tenantId(), change.channel(), change.merchantRef(),
                change.enabled(), change.responseMinutes(), change.escalationAssignee(), operator.actorId(), version + 1);
        Invariant.check(next.escalationAssignee() == null
                        || assignees.includes(operator.tenantId(), next.escalationAssignee()),
                ErrorCode.RESOURCE_NOT_FOUND, "当前学校没有可升级到的该成员");
        Invariant.check(entries.savePolicy(next, version, time.now()), ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                "投诉默认策略已更新，请刷新后重试");
        return next;
    }

    public SecondhandComplaintPolicy policy(ActiveTenant operator, SecondhandComplaintPolicy.Scope scope) {
        return entries.policy(operator.tenantId(), scope).orElseGet(() -> new SecondhandComplaintPolicy(
                operator.tenantId(), scope.channel(), scope.merchantRef(), false, null, null,
                operator.actorId(), 0L));
    }

    public SecondhandComplaintPolicy.Effective effectivePolicy(ActiveTenant operator, Channel channel,
                                                                 String merchantRef) {
        var merchant = entries.policy(operator.tenantId(), new SecondhandComplaintPolicy.Scope(channel, merchantRef));
        if (merchant.isPresent()) return resolve(merchant.get());
        var channelPolicy = entries.policy(operator.tenantId(), new SecondhandComplaintPolicy.Scope(channel, null));
        if (channelPolicy.isPresent()) return resolve(channelPolicy.get());
        return entries.policy(operator.tenantId(), new SecondhandComplaintPolicy.Scope(null, null))
                .map(SecondhandChannelComplaintService::resolve)
                .orElse(new SecondhandComplaintPolicy.Effective(false, null, null, null, null));
    }

    private static SecondhandComplaintPolicy.Effective resolve(SecondhandComplaintPolicy policy) {
        boolean enabled = Boolean.TRUE.equals(policy.enabled());
        return new SecondhandComplaintPolicy.Effective(enabled,
                enabled ? java.time.Duration.ofMinutes(policy.responseMinutes()) : null,
                enabled ? policy.escalationAssignee() : null, policy.channel(), policy.merchantRef());
    }

    public Receipt update(ActiveTenant operator, PublicId id, Change change, IdempotencyKey key) {
        Invariant.check(change.expectedVersion() > 0, ErrorCode.VALIDATION_FAILED, "投诉版本必须大于零");
        Invariant.requireNonNull(change.localStatus(), ErrorCode.VALIDATION_FAILED, "请选择本地处理状态");
        String reason = auditReason(change.reason());
        var handlingChange = change.handling();
        String requestedOrderNo = change.orderNo();
        boolean preserveOrder = handlingChange != null && requestedOrderNo == null;
        String orderNo = requestedOrderNo == null || (handlingChange != null && requestedOrderNo.isBlank())
                ? null : SecondhandChannelComplaint.reference(requestedOrderNo, "订单号");
        var originalFingerprint = RequestFingerprint.of(operator.tenantId(), id, change.expectedVersion(), change.localStatus(),
                orderNo, change.verification(), reason);
        var fingerprint = handlingChange == null ? originalFingerprint : RequestFingerprint.of(originalFingerprint,
                preserveOrder, handlingChange.assigneeId(), handlingChange.responseDueAt(), handlingChange.escalate());
        return unitOfWork.inTransaction(() -> {
            var now = time.now().truncatedTo(ChronoUnit.MICROS);
            var claim = newClaim(operator, key, UPDATE, id, now, fingerprint);
            if (!claims.tryClaim(claim)) return replay(operator, claim);
            var current = get(operator, id);
            if (current.version() != change.expectedVersion()) throw stale();
            var linked = preserveOrder ? current.linkedOrder() : linkedOrder(operator, orderNo);
            var verification = change.verification();
            var observation = verification == null ? current.observation()
                    : new Observation(verification.status(), verification.sourceRef(), now, operator.actorId());
            var handling = handling(operator, current, change.localStatus(), handlingChange, now);
            var next = current.update(operator, change.localStatus(), linked, observation, handling, now);
            if (!entries.compareAndSet(next, change.expectedVersion())) throw stale();
            claims.complete(claim.scopedKey(), next.id(), now);
            return new Receipt(next, current, true);
        });
    }

    private Handling handling(ActiveTenant operator, SecondhandChannelComplaint current, LocalStatus nextStatus,
                              HandlingChange change, Instant now) {
        var previous = current.handling();
        if (change == null) return previous;
        Invariant.check(current.localStatus() != LocalStatus.CLOSED && nextStatus != LocalStatus.CLOSED,
                ErrorCode.CONFLICT, "已结案投诉须先重新开启，才可更改受理安排");
        PublicId requestedAssignee = change.assigneeId();
        if (change.escalate() && requestedAssignee == null) {
            requestedAssignee = effectivePolicy(operator, current.external().channel(),
                    current.external().merchantRef()).escalationAssignee();
        }
        var recipient = Invariant.requireNonNull(requestedAssignee, ErrorCode.VALIDATION_FAILED,
                "请选择责任人或先配置默认升级人");
        var dueAt = Invariant.requireNonNull(change.responseDueAt(), ErrorCode.VALIDATION_FAILED, "请填写响应期限")
                .truncatedTo(ChronoUnit.MICROS);
        Invariant.check((previous != null && dueAt.equals(previous.responseDueAt()))
                        || (dueAt.isAfter(now) && dueAt.isBefore(Instant.parse("9999-12-31T00:00:00Z"))),
                ErrorCode.VALIDATION_FAILED, "新响应期限必须晚于当前时间且处于支持的日期范围");
        Invariant.check(assignees.includes(operator.tenantId(), recipient), ErrorCode.RESOURCE_NOT_FOUND,
                "当前学校没有可受理投诉的该成员");
        if (change.escalate()) {
            Invariant.check(previous != null && previous.assigneeId() != null && !recipient.equals(previous.assigneeId()), ErrorCode.CONFLICT,
                    "升级须已有责任人，并转交给另一位有权限的成员");
            return new Handling(recipient, dueAt, now, operator.actorId());
        }
        return new Handling(recipient, dueAt, previous == null ? null : previous.escalatedAt(),
                previous == null ? null : previous.escalatedBy());
    }

    private LinkedOrder linkedOrder(ActiveTenant operator, String orderNo) {
        if (orderNo == null) return null;
        var order = orders.findByOrderNo(operator.tenantId(), orderNo)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("当前学校没有该二手订单"));
        return new LinkedOrder(order.orderId(), order.orderNo());
    }

    private static IdempotentCommandRepository.Claim newClaim(ActiveTenant operator, IdempotencyKey key,
            String action, PublicId resultId, java.time.Instant now, String fingerprint) {
        Invariant.requireNonNull(key, ErrorCode.VALIDATION_FAILED, "投诉操作必须携带 Idempotency-Key");
        return new IdempotentCommandRepository.Claim(key.scopedTo(operator.actorId(), action), operator.actorId(),
                operator.tenantId(), action, resultId, now, null, fingerprint);
    }

    private Receipt replay(ActiveTenant operator, IdempotentCommandRepository.Claim retry) {
        var prior = claims.lookup(retry.scopedKey())
                .orElseThrow(() -> ErrorCode.CONFLICT.of("投诉操作仍在处理中，请使用原幂等键重试"));
        if (prior.tenantId() != operator.tenantId()) throw notFound();
        RequestFingerprint.requireSame(prior, retry.requestFingerprint());
        if (!prior.completed()) throw ErrorCode.CONFLICT.of("投诉操作仍在处理中，请使用原幂等键重试");
        return new Receipt(get(operator, prior.resultId()), null, false);
    }

    private static String auditReason(String reason) {
        String text = reason == null ? "" : reason.strip();
        Invariant.check(text.length() >= 4 && text.length() <= 200, ErrorCode.VALIDATION_FAILED,
                "投诉操作说明须为 4～200 字");
        return text;
    }

    private static com.feige.v2.kernel.error.V2Exception notFound() {
        return ErrorCode.RESOURCE_NOT_FOUND.of("当前学校没有该投诉记录");
    }

    private static com.feige.v2.kernel.error.V2Exception stale() {
        return ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("投诉记录已经更新，请刷新后重试");
    }
}
