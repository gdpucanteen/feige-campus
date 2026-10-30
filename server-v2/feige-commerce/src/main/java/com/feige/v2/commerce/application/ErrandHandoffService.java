package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.errand.RiderServiceDay;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.support.StateMove;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.port.AuditTrailPort;
import com.feige.v2.commerce.port.ErrandHandoffRepository;
import com.feige.v2.commerce.port.ErrandHandoffRepository.HandoffRow;
import com.feige.v2.commerce.port.ErrandHandoffRepository.HandoffStatus;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.RiderEligibilityPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 骑手中转交接（6.1）：原骑手发起 → 承接骑手确认（同工作单元完成订单换人）→ 原骑手失权。
 *
 * <p>不变量：
 * <ul>
 *   <li>只有订单<b>当前骑手本人</b>可以发起；目标不能是自己、也不能是发布者（与接单同一条
 *       反作弊不变量：交接链同样不能制造"发布者 = 履约人"）；</li>
 *   <li>同单同发起骑手同时只有一条 OPEN（{@code uk_handoff_open} 兜底 + 先查后插）：
 *       对同一目标重复发起幂等返回既有行，改目标必须先撤回；</li>
 *   <li>只有<b>被指定的承接骑手本人</b>可以确认；确认走 CAS（发起撤回与承接确认并发时单胜），
 *       并在同一事务内调 {@link ErrandOrder#transferTo} 完成换人——落败方的 CAS 在订单侧
 *       也会因版本变化失败，不会出现"行已 CONFIRMED 而订单还是旧骑手"的半程事实；</li>
 *   <li>发起人撤回是唯一取消路径；终态行不可再推进。</li>
 * </ul>
 *
 * <p>换人的聚合落账按 {@code transferTo} 的授权口径由系统执行者代行（双方已确认的行事实就是
 * 凭证），审计 reason 记录承接人；旧骑手失权由"订单 rider_id 不再是该行的 from_rider"自然成立。
 */
public class ErrandHandoffService {

    static final String ACTION_HANDOFF_OFFER = "errand.handoff.offer";
    static final String ACTION_HANDOFF_CONFIRM = "errand.handoff.confirm";
    static final String ACTION_HANDOFF_CANCEL = "errand.handoff.cancel";

    private final ErrandHandoffRepository handoffs;
    private final ErrandOrderRepository orders;
    private final AuditTrailPort audit;
    private final PublicId systemOperatorId;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;
    private final RiderEligibilityPort riderEligibility;
    private final ErrandLocationService locations;

    public ErrandHandoffService(ErrandHandoffRepository handoffs, ErrandOrderRepository orders,
                                AuditTrailPort audit, PublicId systemOperatorId, TimeProvider time,
                                UnitOfWork unitOfWork, RiderEligibilityPort riderEligibility,
                                ErrandLocationService locations) {
        this.handoffs = Objects.requireNonNull(handoffs, "handoffs");
        this.orders = Objects.requireNonNull(orders, "orders");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.systemOperatorId = Objects.requireNonNull(systemOperatorId, "systemOperatorId");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.riderEligibility = Objects.requireNonNull(riderEligibility, "riderEligibility");
        this.locations = Objects.requireNonNull(locations, "locations");
    }

    /** 确认结果：CONFIRMED 行与换人后的订单（同一工作单元）。 */
    public record Confirmation(HandoffRow handoff, ErrandOrder order) {
    }

    /**
     * 发起交接：只有当前骑手本人；目标不能是自己/发布者；同单同发起人只一条 OPEN
     * （对同一目标重复发起幂等返回既有行）。
     */
    public HandoffRow offer(long tenantId, PublicId orderId, PublicId fromRider, PublicId toRider,
                            PublicId evidenceMediaId, String traceId) {
        Objects.requireNonNull(fromRider, "fromRider");
        Objects.requireNonNull(toRider, "toRider");
        return unitOfWork.inTransaction(() -> {
            ErrandOrder order = load(tenantId, orderId);
            Invariant.check(order.riderId() != null && order.riderId().equals(fromRider),
                    ErrorCode.ACCESS_DENIED, "只有订单当前骑手可以发起中转交接");
            Invariant.check(order.orderState() == ErrandOrderState.ACCEPTED
                            || order.orderState() == ErrandOrderState.PICKED_UP,
                    ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                    "只有已接单/已取货的订单可以发起中转交接（当前 " + order.orderState() + "）");
            Invariant.check(!toRider.equals(fromRider), ErrorCode.VALIDATION_FAILED, "不能把订单交接给自己");
            Invariant.check(!toRider.equals(order.publisherId()), ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE,
                    "不能把订单交接给发布者本人");
            Optional<HandoffRow> existing = handoffs.findOpenByOrderAndRider(tenantId, orderId, fromRider);
            if (existing.isPresent()) {
                // 幂等键查询在前：对同一目标重复发起原样返回；改目标必须先撤回（改派不是覆盖）。
                Invariant.check(existing.get().toRider().equals(toRider), ErrorCode.CONFLICT,
                        "已有一条进行中的交接（先撤回后再改派他人）");
                return existing.get();
            }
            Instant now = time.now();
            HandoffRow row = new HandoffRow(PublicId.random(), tenantId, orderId, fromRider, toRider,
                    order.orderState().name(), evidenceMediaId, now, null, HandoffStatus.OFFERED,
                    fromRider, now, now, 1L);
            if (!handoffs.insert(row)) {
                // 并发同 from 发起输家：唯一键已裁决，改读既有行——语义与先到者一致。
                return handoffs.findOpenByOrderAndRider(tenantId, orderId, fromRider)
                        .orElseThrow(() -> ErrorCode.CONFLICT.of("交接写入冲突且既有行不可见: " + orderId));
            }
            audit.record(StateMove.of(ACTION_HANDOFF_OFFER, order, order,
                    riderSupervision(fromRider, "发起中转交接", now), traceId));
            return row;
        });
    }

    /**
     * 承接确认：只有该行 to_rider 本人；CAS 置 CONFIRMED 后同一工作单元内完成订单换人。
     * 确认前复核"发起时的骑手仍是当前骑手"——发起与确认之间订单可能已被并发转移/取消。
     */
    public Confirmation confirm(long tenantId, PublicId orderId, PublicId confirmer, String traceId) {
        Objects.requireNonNull(confirmer, "confirmer");
        return unitOfWork.inTransaction(() -> {
            ErrandOrder order = load(tenantId, orderId);
            HandoffRow open = handoffs.findOpenByOrder(tenantId, orderId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("该订单没有进行中的交接: " + orderId));
            Invariant.check(open.toRider().equals(confirmer), ErrorCode.ACCESS_DENIED,
                    "只有被指定的承接骑手可以确认交接");
            Invariant.check(order.riderId() != null && order.riderId().equals(open.fromRider()),
                    ErrorCode.TRADE_STATE_TRANSITION_DENIED, "发起交接的骑手已不是订单当前骑手，交接失效");
            // 承接资质复核（D-B12-001）：交接是接单的后门，必须与 accept 同门槛——等级/校园/
            // 账号可用性/服务窗用同一评估器复核承接骑手。资格凭证时间窗由聚合 accept 同款规则约束。
            Instant now = time.now();
            // 当日接单量必须取<b>事实</b>而不是传 0：传 0 等于"换人不占当日配额"，
            // 骑手把当日配额接满后仍能通过承接他人交接无限增加手上单量，把"每日 N 单"整段绕过（ER-5）。
            // 统计口径与 accept 同源（{@code RiderServiceDay} 半开窗口 + 按 accepted_at 事实计），
            // 此时订单的 rider_id 仍是 from_rider，所以数到的正是承接骑手自己当日的单量。
            RiderServiceDay day = RiderServiceDay.containing(now);
            int acceptedToday = orders.countAcceptedBetween(tenantId, open.toRider(), day.from(), day.to());
            RiderEligibility eligibility = riderEligibility.evaluate(new RiderEligibilityPort.Request(
                    open.toRider(), order.orderId(), order.campusId(), order.tenantId(),
                    order.requiredRiderTier(), order.distanceMeters(), order.serviceWindowStart(),
                    order.serviceWindowEnd(), now, acceptedToday));
            Invariant.check(eligibility.riderId().equals(open.toRider())
                    && eligibility.orderId().equals(order.orderId()) && eligibility.tenantId() == tenantId
                    && eligibility.campusId().equals(order.campusId())
                    && !eligibility.evaluatedAt().isBefore(order.paidAt())
                    && !eligibility.evaluatedAt().isAfter(now),
                    ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE, "承接资质核验凭证与本次交接不一致");
            Invariant.check(eligibility.eligible(), ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE,
                    "承接骑手资质复核不通过：" + eligibility.describe());
            HandoffRow confirmed = new HandoffRow(open.id(), tenantId, orderId, open.fromRider(), open.toRider(),
                    open.stage(), open.evidenceMediaId(), open.fromConfirmedAt(), now, HandoffStatus.CONFIRMED,
                    open.createdBy(), open.createdAt(), now, open.rowVersion() + 1);
            Invariant.check(handoffs.compareAndSet(confirmed, open.rowVersion()), ErrorCode.CONFLICT,
                    "交接已被并发处理（确认/撤回单胜）");
            // 行事实齐备（双方确认）→ 聚合落子：按 transferTo 的授权口径由系统执行者代行，
            // 承接人身份写进审计 reason；两步在同一事务，崩溃即整体回滚。
            Supervision system = Supervision.bySystem(systemOperatorId,
                    "骑手中转交接确认（承接人 " + confirmer.value() + "）", confirmed.id().value(), now);
            ErrandOrder transferred = order.transferTo(confirmed.toRider(), system, order.orderState(),
                    order.version());
            if (!orders.compareAndSet(transferred, order.orderState(), order.version())) {
                ErrandOrder current = load(tenantId, orderId);
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("交接确认时订单已被并发修改: "
                        + current.orderState() + "/v" + current.version());
            }
            // 订单换人成功后同事务把定位轨迹改挂到承接骑手：否则 errand_location_track.rider_id
            // 还在旧骑手名下，新骑手上报会被"轨迹不属于当前骑手"拒掉（403）。行不存在即无事发生。
            locations.transferRider(tenantId, orderId, confirmed.toRider());
            audit.record(StateMove.of(ACTION_HANDOFF_CONFIRM, order, transferred, system, traceId));
            return new Confirmation(confirmed, transferred);
        });
    }

    /** 发起人撤回：OPEN→CANCELLED，CAS 保证与承接确认并发时单胜。 */
    public HandoffRow cancel(long tenantId, PublicId orderId, PublicId fromRider, String traceId) {
        Objects.requireNonNull(fromRider, "fromRider");
        return unitOfWork.inTransaction(() -> {
            ErrandOrder order = load(tenantId, orderId);
            HandoffRow open = handoffs.findOpenByOrderAndRider(tenantId, orderId, fromRider)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("该订单没有由你发起的进行中交接: " + orderId));
            Instant now = time.now();
            HandoffRow cancelled = new HandoffRow(open.id(), tenantId, orderId, open.fromRider(), open.toRider(),
                    open.stage(), open.evidenceMediaId(), open.fromConfirmedAt(), null, HandoffStatus.CANCELLED,
                    open.createdBy(), open.createdAt(), now, open.rowVersion() + 1);
            Invariant.check(handoffs.compareAndSet(cancelled, open.rowVersion()), ErrorCode.CONFLICT,
                    "交接已被并发处理（确认/撤回单胜）");
            audit.record(StateMove.of(ACTION_HANDOFF_CANCEL, order, order,
                    riderSupervision(fromRider, "撤回中转交接", now), traceId));
            return cancelled;
        });
    }

    // ------------------------------------------------------------------ 读用例

    /** 订单当前进行中的交接（参与方查看）；没有 OPEN 行即 empty（交付层翻译成 404）。 */
    public Optional<HandoffRow> openFor(long tenantId, PublicId orderId) {
        return handoffs.findOpenByOrder(tenantId, orderId);
    }

    /**
     * 参与方读取订单当前进行中的交接：发布者/当前骑手/<b>被指定的承接人</b>（他还没接单，
     * 不在订单参与方之列，但必须能看到自己被指派的事实）；管理员亦可。非参与方 403，
     * 不存在的订单与没有 OPEN 行都是 404。
     */
    public HandoffRow openForParticipant(long tenantId, PublicId orderId,
                                         com.feige.v2.contracts.tenant.ActiveTenant viewer) {
        Objects.requireNonNull(viewer, "viewer");
        ErrandOrder order = load(tenantId, orderId);
        HandoffRow open = handoffs.findOpenByOrder(tenantId, orderId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("该订单没有进行中的交接: " + orderId));
        boolean participant = order.publisherId().equals(viewer.actorId())
                || (order.riderId() != null && order.riderId().equals(viewer.actorId()))
                || open.toRider().equals(viewer.actorId());
        Invariant.check(participant || viewer.role().administrative(), ErrorCode.ACCESS_DENIED,
                "只有订单参与方（含被指定的承接骑手）可以读取该交接");
        return open;
    }

    /** 交接流水：按状态收窄（null = 全部），发起时间升序 keyset 翻页。 */
    public CursorPage<HandoffRow> list(long tenantId, HandoffStatus status, String cursor, int limit) {
        return handoffs.page(tenantId, status, cursor, limit);
    }

    /**
     * 给我的交接要约（发现入口）：当前账号作为承接人、仍 OFFERED 的记录。
     * 承接人尚未接单、不在订单参与方之列，缺了这条读路径 App 里就永远看不到别人转来的单。
     */
    public List<HandoffRow> incoming(long tenantId, PublicId toRider) {
        return handoffs.findIncoming(tenantId, toRider);
    }

    // ------------------------------------------------------------------ 内部

    /**
     * 骑手侧当事人监督：交接的发起/撤回都以骑手本人身份留痕（骑手是学生身份的履约方，
     * 当事人动作不需要审批引用）。
     */
    private static Supervision riderSupervision(PublicId riderId, String reason, Instant at) {
        return Supervision.byParty(riderId, com.feige.v2.contracts.tenant.ActorRole.STUDENT, reason, at);
    }

    private ErrandOrder load(long tenantId, PublicId orderId) {
        return orders.findByIdInTenant(orderId, tenantId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("跑腿订单不存在: " + orderId));
    }
}
