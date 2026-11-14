package com.feige.v2.commerce.application;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.ErrandRiderInvite;
import com.feige.v2.commerce.port.DomainEventPublisher;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.ErrandRiderInviteRepository;
import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.commerce.port.RiderProfileRepository;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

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

    private final ErrandOrderRepository orders;
    private final ErrandRiderInviteRepository invites;
    private final RiderProfileRepository riderProfiles;
    private final OrderNumberGenerator identifiers;
    private final TimeProvider time;
    private final DomainEventPublisher events;

    public ErrandRiderInviteService(ErrandOrderRepository orders,
                                    ErrandRiderInviteRepository invites,
                                    RiderProfileRepository riderProfiles,
                                    OrderNumberGenerator identifiers,
                                    TimeProvider time,
                                    DomainEventPublisher events) {
        this.orders = Objects.requireNonNull(orders, "orders");
        this.invites = Objects.requireNonNull(invites, "invites");
        this.riderProfiles = Objects.requireNonNull(riderProfiles, "riderProfiles");
        this.identifiers = Objects.requireNonNull(identifiers, "identifiers");
        this.time = Objects.requireNonNull(time, "time");
        this.events = Objects.requireNonNull(events, "events");
    }

    /** 管理员发起（或重新发起）一次定向邀约。 */
    public ErrandRiderInvite invite(InviteCommand command) {
        Objects.requireNonNull(command, "command");
        long tenantId = command.tenantId();
        PublicId orderId = Objects.requireNonNull(command.orderId(), "orderId");
        PublicId riderId = Objects.requireNonNull(command.riderId(), "riderId");
        PublicId invitedBy = Objects.requireNonNull(command.invitedBy(), "invitedBy");

        ErrandOrder order = orders.findByIdInTenant(orderId, tenantId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("跑腿单不存在: " + orderId));
        // 只有"待接单"（PAID 且没有骑手）才值得邀约：其余状态骑手点进来也接不了
        if (order.riderId() != null || order.status().orderState() != ErrandOrderState.PAID) {
            throw ErrorCode.ERRAND_INVITE_NOT_ALLOWED.of(
                    "订单当前为 " + order.status().orderState() + "、" + (order.riderId() == null ? "尚无骑手" : "已有骑手")
                            + "，不能邀约");
        }
        if (riderProfiles.findByRider(tenantId, riderId).isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of("该账号不是本校骑手，无法邀约: " + riderId);
        }

        Instant now = time.now();
        int ttlMinutes = clampTtl(command.ttlMinutes());
        Instant expiresAt = now.plus(Duration.ofMinutes(ttlMinutes));
        ErrandRiderInvite existing = invites.listByOrder(tenantId, orderId).stream()
                .filter(row -> row.riderId().equals(riderId))
                .findFirst()
                .orElse(null);
        ErrandRiderInvite next = existing == null
                ? new ErrandRiderInvite(identifiers.nextPublicId(), tenantId, orderId, riderId,
                        ErrandRiderInvite.State.PENDING, expiresAt, invitedBy, now, now)
                : existing.reissuedAt(expiresAt, now);
        invites.upsert(next);
        // 触达走事件出口（NT-03 单事件单出口）：邀约落库后才发布，通知链路由
        // TradeOrderNotificationHandler 消费，站内信（含 App 红点 WS 推送）与微信渠道共用这一份事实。
        // 事件失败不回滚邀约——骑手仍能在"定向邀约"待办里看到它，只少这一次提醒。
        Map<String, String> payload = Map.of(
                "orderId", orderId.value(),
                "riderId", riderId.value(),
                "inviteId", next.inviteId().value(),
                "orderNo", order.orderNo(),
                "ttlMinutes", String.valueOf(ttlMinutes));
        events.publish(DomainEventEnvelope.of(EventKind.ERRAND_RIDER_INVITED, identifiers.nextPublicId().value(),
                next.inviteId().value(), tenantId, now, null, payload));
        return next;
    }

    /** 管理端：看这一单已经请过谁（含已拒绝、已过期，便于判断要不要换人）。 */
    public List<ErrandRiderInvite> listByOrder(long tenantId, PublicId orderId) {
        return invites.listByOrder(tenantId, orderId);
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
        ErrandRiderInvite invite = invites.find(tenantId, inviteId)
                .filter(row -> row.riderId().equals(riderId))
                .orElseThrow(() -> ErrorCode.ERRAND_INVITE_NOT_FOUND.of("邀约不存在或不属于你: " + inviteId));
        Instant now = time.now();
        if (!invite.actionableAt(now)) {
            throw ErrorCode.ERRAND_INVITE_CLOSED.of("邀约已过期或已结束，无法再回应");
        }
        ErrandOrder order = orders.findByIdInTenant(invite.orderId(), tenantId).orElse(null);
        if (order == null || order.riderId() != null) {
            // 订单已经被接走（可能正是他自己刚接了别处）：邀约不再有意义
            throw ErrorCode.ERRAND_INVITE_CLOSED.of("订单已有骑手，邀约已结束");
        }
        ErrandRiderInvite declined = invite.declinedAt(now);
        invites.upsert(declined);
        return declined;
    }

    private static int clampTtl(Integer requested) {
        if (requested == null) {
            return DEFAULT_TTL_MINUTES;
        }
        return Math.max(MIN_TTL_MINUTES, Math.min(MAX_TTL_MINUTES, requested));
    }

    /** 发起邀约的入参（tenantId 来自可信身份上下文，不从请求体取）。 */
    public record InviteCommand(long tenantId, PublicId orderId, PublicId riderId, PublicId invitedBy,
                                Integer ttlMinutes) {
    }
}
