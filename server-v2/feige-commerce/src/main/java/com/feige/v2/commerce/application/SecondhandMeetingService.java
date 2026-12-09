package com.feige.v2.commerce.application;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandMeetingPolicy;
import com.feige.v2.commerce.domain.trade.SecondhandMeetingPolicy.Selection;
import com.feige.v2.commerce.domain.trade.SecondhandMeetingPolicy.Snapshot;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.SecondhandMeetingRepository;
import com.feige.v2.commerce.port.SecondhandMeetingRepository.AvailabilityCandidate;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

public final class SecondhandMeetingService {
    private final SecondhandMeetingRepository meetings;
    private final SecondhandOrderRepository orders;
    private final TimeProvider time;
    private final NotificationPort notifications;
    private final UnitOfWork transactions;

    public SecondhandMeetingService(SecondhandMeetingRepository meetings, SecondhandOrderRepository orders,
            TimeProvider time, NotificationPort notifications, UnitOfWork transactions) {
        this.meetings = meetings;
        this.orders = orders;
        this.time = time;
        this.notifications = notifications;
        this.transactions = transactions;
    }

    public SecondhandMeetingPolicy policy(ActiveTenant operator) {
        return current(operator.tenantId(), false);
    }

    public SecondhandMeetingPolicy savePolicy(ActiveTenant operator, long expectedVersion, boolean enabled,
            String timeZone, List<SecondhandMeetingPolicy.Place> places, boolean privateReschedulingAllowed) {
        Invariant.check(operator.role().schoolAdministrator(), ErrorCode.ACCESS_DENIED, "只有校级管理员可设置面交点");
        var policy = new SecondhandMeetingPolicy(expectedVersion + 1, enabled, timeZone, places,
                privateReschedulingAllowed);
        Invariant.check(meetings.savePolicy(operator.tenantId(), policy, operator.actorId(), time.now()),
                ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "面交点设置已更新，请刷新后重试");
        return policy;
    }

    public PublicDirectory directory(ActiveTenant actor) {
        var policy = current(actor.tenantId(), false);
        return new PublicDirectory(policy.version(), policy.timeZone(), policy.publicPlaces().stream()
                .map(place -> new PublicPlace(place.code(), place.campus(), place.name(), place.location())).toList());
    }

    public AvailableSlots slots(ActiveTenant actor, String placeCode) {
        var policy = current(actor.tenantId(), false);
        return new AvailableSlots(policy.version(), policy.slots(placeCode, time.now()));
    }

    public Snapshot prepare(long tenantId, SecondhandListing listing, Selection selection) {
        Invariant.check(listing.tenantId() == tenantId && listing.tradeMode() == SecondhandListing.TradeMode.F2F,
                ErrorCode.CONFLICT, "只有面交商品可以预约校园公共地点");
        var policy = current(tenantId, true);
        var place = policy.requireBookable(selection, time.now());
        return new Snapshot(place.code(), place.campus(), place.name(), place.location(), policy.timeZone(),
                selection.at(), policy.version());
    }

    public SecondhandMeetingPolicy currentPolicy(long tenantId, boolean forShare) {
        return current(tenantId, forShare);
    }

    /** Called in the same work unit as order creation, while the school policy read lock remains held. */
    public void attach(SecondhandOrder order, Snapshot snapshot) {
        meetings.attach(order.tenantId(), order.orderId(), snapshot);
    }

    public Optional<MeetingView> orderMeeting(ActiveTenant actor, PublicId orderId) {
        var order = orders.findByIdInTenant(orderId, actor.tenantId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("二手订单不存在"));
        Invariant.check(order.buyerId().equals(actor.actorId()) || order.sellerId().equals(actor.actorId()),
                ErrorCode.ACCESS_DENIED, "只有订单双方可以查看预约");
        return meetings.find(actor.tenantId(), orderId).map(snapshot -> new MeetingView(snapshot,
                snapshot.placeCode() == null ? snapshot.at().isAfter(time.now())
                        : current(actor.tenantId(), false).stillAvailable(snapshot)));
    }

    public List<AvailabilityCandidate> pendingAvailability(int limit) {
        return meetings.pendingAvailability(time.now(), limit);
    }

    public void reviewAvailability(AvailabilityCandidate candidate) {
        transactions.inTransaction(() -> {
            long tenantId = candidate.tenantId();
            PublicId orderId = candidate.orderId();
            var order = orders.findByIdInTenantForUpdate(orderId, tenantId)
                    .filter(value -> !value.orderState().terminal()).orElse(null);
            if (order == null) return null;
            var policy = current(tenantId, true);
            var availability = meetings.availability(tenantId, orderId).orElse(null);
            var now = time.now();
            if (availability == null || availability.meeting().placeCode() == null
                    || !availability.meeting().at().isAfter(now)
                    || Long.valueOf(policy.version()).equals(availability.checkedPolicyVersion())) return null;
            boolean unavailable = !policy.stillAvailable(availability.meeting());
            if (unavailable && !availability.noticeSent()) {
                for (PublicId participant : List.of(order.buyerId(), order.sellerId())) {
                    notifications.notify(new NotificationPort.Notice(tenantId, participant,
                            SecondhandNotificationKeys.MEETING_UNAVAILABLE, orderId,
                            Map.of("orderNo", order.orderNo()), now)
                            .withDedupeDiscriminator("policy-" + policy.version()));
                }
            }
            meetings.recordAvailability(tenantId, orderId, policy.version(), unavailable);
            return null;
        });
    }

    private SecondhandMeetingPolicy current(long tenantId, boolean forShare) {
        return meetings.policy(tenantId, forShare).orElseGet(SecondhandMeetingPolicy::disabled);
    }

    public record PublicPlace(String code, String campus, String name, String location) { }
    public record PublicDirectory(long policyVersion, String timeZone, List<PublicPlace> places) {
        public PublicDirectory {
            places = List.copyOf(places);
        }
    }

    public record AvailableSlots(long policyVersion, List<SecondhandMeetingPolicy.Slot> slots) {
        public AvailableSlots {
            slots = List.copyOf(slots);
        }
    }
    public record MeetingView(Snapshot meeting, boolean available) { }
}
