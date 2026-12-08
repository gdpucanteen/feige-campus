package com.feige.v2.commerce.application;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongPredicate;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.ErrandRiderInvite;
import com.feige.v2.commerce.domain.errand.ErrandRiderInviteEvent;
import com.feige.v2.commerce.port.DomainEventPublisher;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.ErrandRiderInviteRepository;
import com.feige.v2.commerce.port.ErrandRiderInviteEventRepository;
import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.commerce.port.RiderEligibilityPort.Candidates;
import com.feige.v2.commerce.port.RiderEligibilityPort.Candidate;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 定向邀约：后台把一张跑腿单点名请给某位骑手。
 *
 * <p>口径（owner 2026-11-11 拍板"指派骑手取定向邀约"）：
 * <ul>
 *   <li><b>不直接改订单</b>：接单仍是骑手自己的动作（同意定位 + 资质校验 + 并发裁决），
 *       本服务只写邀约行，因此接单状态机与资金路径完全不变。</li>
 *   <li><b>只在"可接单"态邀约</b>：订单已有骑手、或还没付款（没人能接）都拒绝，避免发出一条
 *       骑手点了也接不了的邀约——那种邀约比不发更伤骑手体验。</li>
 *   <li><b>重复邀约幂等</b>：同一单对同一骑手刷新有效期，并把他上次的"不接"作废。</li>
 *   <li><b>过期不写库</b>：到期由读时判定（见 {@link ErrandRiderInvite#expiredAt(Instant)}）。</li>
 * </ul>
 */
public class ErrandRiderInviteService {

    /** 邀约有效期：默认 2 小时，允许 5 分钟 ~ 24 小时（太短骑手看不到，太长会压着旧单）。 */
    private static final int DEFAULT_TTL_MINUTES = 120;
    private static final int MIN_TTL_MINUTES = 5;
    private static final int MAX_TTL_MINUTES = 24 * 60;
    /** 骑手待办一次最多给这么多条（列表页只做"待我回应"，不做全量账本）。 */
    private static final int INBOX_LIMIT = 50;

    private static final String ACTION_INVITE = "errand.riderInvite";
    private final IdempotentCommandRepository idempotency;
    private final ErrandOrderRepository orders;
    private final ErrandRiderInviteRepository invites;
    private final ErrandRiderInviteEventRepository inviteEvents;
    private final Candidates candidates;
    private final OrderNumberGenerator identifiers;
    private final TimeProvider time;
    private final DomainEventPublisher events;
    private final UnitOfWork unitOfWork;
    private volatile LongPredicate schoolAcceptEnabled = tenantId -> true;

    public ErrandRiderInviteService(ErrandOrderRepository orders,
                                    ErrandRiderInviteRepository invites,
                                    ErrandRiderInviteEventRepository inviteEvents,
                                    Candidates candidates,
                                    OrderNumberGenerator identifiers,
                                    TimeProvider time,
                                    DomainEventPublisher events,
                                    UnitOfWork unitOfWork, IdempotentCommandRepository idempotency) {
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.orders = Objects.requireNonNull(orders, "orders");
        this.invites = Objects.requireNonNull(invites, "invites");
        this.inviteEvents = Objects.requireNonNull(inviteEvents, "inviteEvents");
        this.candidates = Objects.requireNonNull(candidates, "candidates");
        this.identifiers = Objects.requireNonNull(identifiers, "identifiers");
        this.time = Objects.requireNonNull(time, "time");
        this.events = Objects.requireNonNull(events, "events");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    /** 注入本校接单开关；未装配时保留测试/旧装配默认，生产由学校策略仓储供给。 */
    public void setSchoolAcceptEnabled(LongPredicate enabled) {
        this.schoolAcceptEnabled = Objects.requireNonNull(enabled, "enabled");
    }

    /** 管理员发起（或重新发起）一次定向邀约。 */
    public ErrandRiderInvite invite(InviteCommand command) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> claimOrReplay(command));
    }

    private ErrandRiderInvite claimOrReplay(InviteCommand command) {
        PublicId actor = Objects.requireNonNull(command.invitedBy(), "invitedBy");
        String scopedKey = ACTION_INVITE + ":" + RequestFingerprint.of(command.tenantId(), actor,
                command.idempotencyKey().value());
        String fingerprint = RequestFingerprint.of(command.orderId(), command.riderId(),
                clampTtl(command.ttlMinutes()), command.reason());
        if (!idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, actor, command.tenantId(),
                ACTION_INVITE, command.orderId(), time.now(), null, fingerprint))) {
            var claim = idempotency.lookup(scopedKey).orElseThrow(() -> ErrorCode.CONFLICT.of("邀约幂等记录不存在"));
            RequestFingerprint.requireSame(claim, fingerprint);
            if (!claim.completed()) throw ErrorCode.CONFLICT.of("邀约尚未完成");
            return invites.find(command.tenantId(), claim.resultId())
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("邀约不存在"));
        }
        ErrandRiderInvite result = inviteInTransaction(command);
        idempotency.complete(scopedKey, result.inviteId(), time.now());
        return result;
    }

    private ErrandRiderInvite inviteInTransaction(InviteCommand command) {
        long tenantId = command.tenantId();
        if (!schoolAcceptEnabled.test(tenantId)) {
            throw ErrorCode.CONFLICT.of("本校已暂停新接单，暂不能发送新的骑手邀约");
        }
        PublicId orderId = Objects.requireNonNull(command.orderId(), "orderId");
        PublicId riderId = Objects.requireNonNull(command.riderId(), "riderId");
        PublicId invitedBy = Objects.requireNonNull(command.invitedBy(), "invitedBy");

        ErrandOrder order = orders.findByIdInTenantForUpdate(orderId, tenantId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("跑腿单不存在: " + orderId));
        Instant now = time.now();
        requireOpen(order, now);
        var found = candidates.find(order, now, null, riderId, null, 1);
        if (found.isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of("该账号不是本校已审核骑手，无法邀约");
        }
        Candidate checked = withPartyCheck(order, found.getFirst());
        if (!checked.invitable()) {
            throw ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE.of(checked.reason());
        }
        int ttlMinutes = clampTtl(command.ttlMinutes());
        Instant expiresAt = now.plus(Duration.ofMinutes(ttlMinutes));
        ErrandRiderInvite existing = invites.listByOrder(tenantId, orderId).stream()
                .filter(row -> row.riderId().equals(riderId))
                .findFirst()
                .orElse(null);
        if (existing != null && existing.state() == ErrandRiderInvite.State.PENDING && existing.expiredAt(now)) {
            // 重邀会刷新当前投影的 expires_at；先把旧轮次过期事实追加到不可变历史，
            // 否则若后台无人先打开邀约抽屉，旧轮次将永远失去推导 EXPIRED 的依据。
            Instant expiredAt = existing.expiresAt();
            appendEvent(existing, currentAttemptId(tenantId, existing.inviteId()),
                    ErrandRiderInviteEvent.Type.EXPIRED, null, expiredAt, expiredAt);
        }
        ErrandRiderInvite next = existing == null
                ? new ErrandRiderInvite(identifiers.nextPublicId(), tenantId, orderId, riderId,
                        ErrandRiderInvite.State.PENDING, expiresAt, invitedBy, now, now)
                : existing.reissuedAt(expiresAt, now);
        invites.upsert(next);
        PublicId attemptId = identifiers.nextPublicId();
        appendEvent(next, attemptId,
                existing == null ? ErrandRiderInviteEvent.Type.INVITED : ErrandRiderInviteEvent.Type.REINVITED,
                invitedBy, now, expiresAt);
        // 触达走事件出口（NT-03 单事件单出口）：邀约落库后才发布，通知链路由
        // TradeOrderNotificationHandler 消费，站内信（含 App 红点 WS 推送）与微信渠道共用这一份事实。
        // 事件失败不回滚邀约——骑手仍能在"定向邀约"待办里看到它，只少这一次提醒。
        Map<String, String> payload = Map.of(
                "orderId", orderId.value(),
                "riderId", riderId.value(),
                "inviteId", next.inviteId().value(),
                "orderNo", order.orderNo(),
                "ttlMinutes", String.valueOf(ttlMinutes));
        try {
            events.publish(DomainEventEnvelope.of(EventKind.ERRAND_RIDER_INVITED, identifiers.nextPublicId().value(),
                    next.inviteId().value(), tenantId, now, null, payload));
        } catch (RuntimeException publishFailure) {
            appendEvent(next, attemptId, ErrandRiderInviteEvent.Type.NOTIFICATION_PUBLISH_FAILED, invitedBy, now,
                    expiresAt);
            System.getLogger(ErrandRiderInviteService.class.getName()).log(System.Logger.Level.WARNING,
                    "定向邀约通知事件未能进入 Outbox，邀约仍保留。inviteId=" + next.inviteId().value()
                            + ", error=" + publishFailure.getClass().getSimpleName()
                            + ": " + publishFailure.getMessage());
            return next;
        }
        appendEvent(next, attemptId, ErrandRiderInviteEvent.Type.NOTIFICATION_QUEUED, invitedBy, now, expiresAt);
        return next;
    }

    /** 管理端：看这一单已经请过谁（含已拒绝、已过期，便于判断要不要换人）。 */
    public List<ErrandRiderInvite> listByOrder(long tenantId, PublicId orderId) {
        return invites.listByOrder(tenantId, orderId);
    }

    /** 只把仓储按当前时间及当前无骑手订单筛出的待处理邀约视为接邀约事实。 */
    public boolean hasActiveInvite(long tenantId, PublicId orderId, PublicId riderId) {
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(riderId, "riderId");
        return invites.hasActiveInvite(tenantId, orderId, riderId, time.now());
    }

    /** 后台邀约状态投影：把真实订单结果与服务端时钟合并，不把派生终态写回邀约投影表。 */
    public List<AdminInviteView> adminListByOrder(long tenantId, PublicId orderId) {
        return unitOfWork.inTransaction(() -> adminListByOrderInTransaction(tenantId, orderId));
    }

    private List<AdminInviteView> adminListByOrderInTransaction(long tenantId, PublicId orderId) {
        ErrandOrder order = orders.findByIdInTenant(Objects.requireNonNull(orderId, "orderId"), tenantId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("跑腿单不存在: " + orderId));
        Instant now = time.now();
        return invites.listByOrder(tenantId, orderId).stream()
                .map(invite -> {
                    appendDerivedTerminalEvent(invite, order, now);
                    return new AdminInviteView(invite, stateOf(invite, order, now), invite.expiredAt(now),
                            inviteEvents.listByInvite(tenantId, invite.inviteId()));
                })
                .toList();
    }

    private static AdminInviteState stateOf(ErrandRiderInvite invite, ErrandOrder order, Instant now) {
        if (invite.state() == ErrandRiderInvite.State.DECLINED) return AdminInviteState.DECLINED;
        if (order.riderId() != null) {
            return order.riderId().equals(invite.riderId()) ? AdminInviteState.ACCEPTED : AdminInviteState.TAKEN;
        }
        if (order.status().orderState() != ErrandOrderState.PAID) return AdminInviteState.ORDER_CLOSED;
        if (invite.expiredAt(now)) return AdminInviteState.EXPIRED;
        return AdminInviteState.PENDING;
    }

    public enum AdminInviteState { PENDING, DECLINED, EXPIRED, ACCEPTED, TAKEN, ORDER_CLOSED }

    public record CandidatePage(List<Candidate> items, String nextCursor) {
        public CandidatePage {
            items = List.copyOf(items);
        }
    }

    public CandidatePage candidates(long tenantId, PublicId orderId, String query, PublicId after, int limit) {
        if (limit < 1 || limit > 100 || (query != null && query.length() > 64)) {
            throw ErrorCode.VALIDATION_FAILED.of("候选分页参数无效");
        }
        var order = orders.findByIdInTenant(orderId, tenantId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("跑腿单不存在"));
        if (!schoolAcceptEnabled.test(tenantId)) {
            throw ErrorCode.CONFLICT.of("本校已暂停新接单");
        }
        Instant now = time.now();
        requireOpen(order, now);
        var rows = candidates.find(order, now, query == null ? null : query.strip(), null, after, limit + 1);
        var items = rows.stream().limit(limit).map(row -> withPartyCheck(order, row)).toList();
        return new CandidatePage(items, rows.size() > limit ? items.getLast().riderId() : null);
    }

    private static Candidate withPartyCheck(ErrandOrder order, Candidate row) {
        if (order.publisherId().value().equals(row.riderId()) || (order.source() != null
                && order.source().counterpartyId().value().equals(row.riderId()))) {
            return new Candidate(row.riderId(), row.displayName(), row.qualification(), false, "ORDER_PARTICIPANT");
        }
        return row;
    }

    private static void requireOpen(ErrandOrder order, Instant now) {
        // 只有"待接单"（PAID 且没有骑手）才值得邀约：其余状态骑手点进来也接不了
        if (order.riderId() != null || order.status().orderState() != ErrandOrderState.PAID) {
            throw ErrorCode.ERRAND_INVITE_NOT_ALLOWED.of(
                    "订单当前为 " + order.status().orderState() + "、" + (order.riderId() == null ? "尚无骑手" : "已有骑手")
                            + "，不能邀约");
        }
        if (order.serviceWindowEnd().isBefore(now)) {
            throw ErrorCode.ERRAND_INVITE_NOT_ALLOWED.of("订单服务时段已结束");
        }
    }

    public record AdminInviteView(ErrandRiderInvite invite, AdminInviteState state, boolean expired,
                                  List<ErrandRiderInviteEvent> events) {
        public AdminInviteView {
            events = List.copyOf(events);
        }
    }

    /** 骑手端：待我回应的邀约（订单还没被接走）。 */
    public List<ErrandRiderInviteRepository.InboxRow> inbox(long tenantId, PublicId riderId) {
        return invites.listPendingForRider(tenantId, riderId, time.now(), INBOX_LIMIT);
    }

    /**
     * 骑手点"这次不接"。
     *
     * <p>只改邀约状态，不动订单：订单继续留在接单广场，别的骑手（以及再次邀约）不受影响。
     * 已过期 / 已拒绝 / 别人已经接走的邀约一律 409，避免前端把过期按钮当成可用。
     */
    public ErrandRiderInvite decline(long tenantId, PublicId inviteId, PublicId riderId) {
        return unitOfWork.inTransaction(() -> declineInTransaction(tenantId, inviteId, riderId));
    }

    private ErrandRiderInvite declineInTransaction(long tenantId, PublicId inviteId, PublicId riderId) {
        ErrandRiderInvite invite = invites.find(tenantId, inviteId)
                .filter(row -> row.riderId().equals(riderId))
                .orElseThrow(() -> ErrorCode.ERRAND_INVITE_NOT_FOUND.of("邀约不存在或不属于你: " + inviteId));
        Instant now = time.now();
        if (!invite.actionableAt(now)) {
            throw ErrorCode.ERRAND_INVITE_CLOSED.of("邀约已过期或已结束，无法再回应");
        }
        ErrandOrder order = orders.findByIdInTenantForUpdate(invite.orderId(), tenantId).orElse(null);
        if (order == null || order.riderId() != null
                || order.status().orderState() != ErrandOrderState.PAID) {
            // 订单已经被接走或关闭：邀约不再有回应意义，不能把订单终态覆盖成“已拒绝”。
            throw ErrorCode.ERRAND_INVITE_CLOSED.of("订单已被接走或关闭，邀约已结束");
        }
        ErrandRiderInvite declined = invite.declinedAt(now);
        invites.upsert(declined);
        appendEvent(declined, currentAttemptId(tenantId, invite.inviteId()),
                ErrandRiderInviteEvent.Type.DECLINED, riderId, now, invite.expiresAt());
        return declined;
    }

    private void appendDerivedTerminalEvent(ErrandRiderInvite invite, ErrandOrder order, Instant now) {
        if (invite.state() == ErrandRiderInvite.State.DECLINED) return;
        ErrandRiderInviteEvent.Type type;
        PublicId actorId = null;
        Instant occurredAt;
        if (order.riderId() != null) {
            type = order.riderId().equals(invite.riderId())
                    ? ErrandRiderInviteEvent.Type.ACCEPTED : ErrandRiderInviteEvent.Type.TAKEN;
            actorId = order.riderId();
            occurredAt = order.acceptedAt() == null ? now : order.acceptedAt();
        } else if (order.status().orderState() != ErrandOrderState.PAID) {
            type = ErrandRiderInviteEvent.Type.ORDER_CLOSED;
            occurredAt = order.cancelledAt() == null ? now : order.cancelledAt();
        } else if (invite.expiredAt(now)) {
            type = ErrandRiderInviteEvent.Type.EXPIRED;
            occurredAt = invite.expiresAt();
        } else {
            return;
        }
        appendEvent(invite, currentAttemptId(invite.tenantId(), invite.inviteId()), type, actorId, occurredAt,
                invite.expiresAt());
    }

    private PublicId currentAttemptId(long tenantId, PublicId inviteId) {
        return inviteEvents.listByInvite(tenantId, inviteId).stream()
                .filter(event -> event.type() == ErrandRiderInviteEvent.Type.INVITED
                        || event.type() == ErrandRiderInviteEvent.Type.REINVITED)
                .reduce((first, second) -> second)
                .map(ErrandRiderInviteEvent::attemptId)
                // V175 旧数据只保留邀约投影行；回填迁移会建立首轮基线。该稳定回退也保护读路径，
                // 防止迁移漏行时后台无法回查已有邀约。
                .orElse(inviteId);
    }

    private void appendEvent(ErrandRiderInvite invite, PublicId attemptId, ErrandRiderInviteEvent.Type type,
                             PublicId actorId, Instant occurredAt, Instant expiresAt) {
        inviteEvents.append(new ErrandRiderInviteEvent(identifiers.nextPublicId(), attemptId, invite.tenantId(),
                invite.inviteId(), invite.orderId(), invite.riderId(), actorId, type, occurredAt, expiresAt));
    }

    private static int clampTtl(Integer requested) {
        if (requested == null) {
            return DEFAULT_TTL_MINUTES;
        }
        return Math.max(MIN_TTL_MINUTES, Math.min(MAX_TTL_MINUTES, requested));
    }

    /** 发起邀约的入参（tenantId 来自可信身份上下文，不从请求体取）。 */
    public record InviteCommand(long tenantId, PublicId orderId, PublicId riderId, PublicId invitedBy,
                                Integer ttlMinutes, IdempotencyKey idempotencyKey, String reason) {
    }
}
