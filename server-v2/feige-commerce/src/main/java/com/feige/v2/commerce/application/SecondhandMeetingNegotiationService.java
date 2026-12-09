package com.feige.v2.commerce.application;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.trade.SecondhandMeetingPolicy;
import com.feige.v2.commerce.domain.trade.SecondhandMeetingPolicy.Selection;
import com.feige.v2.commerce.domain.trade.SecondhandMeetingPolicy.Snapshot;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.SecondhandMeetingRepository;
import com.feige.v2.commerce.port.SecondhandMeetingRepository.NegotiationEvent;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/** Two-party meeting changes are proposals until the other order party explicitly accepts. */
public final class SecondhandMeetingNegotiationService {
    private static final String PROPOSE = "secondhand.meeting.propose";
    private static final String ACCEPT = "secondhand.meeting.accept";
    private static final String REJECT = "secondhand.meeting.reject";
    private static final String WITHDRAW = "secondhand.meeting.withdraw";
    private static final String EXPIRE = "secondhand.meeting.expire";
    private static final Duration MAX_SCHEDULE_WINDOW = Duration.ofDays(14);

    private final SecondhandMeetingRepository meetings;
    private final SecondhandOrderRepository orders;
    private final SecondhandMeetingService schedule;
    private final IntentCipher cipher;
    private final IdempotentCommandRepository idempotency;
    private final NotificationPort notifications;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;

    public SecondhandMeetingNegotiationService(SecondhandMeetingRepository meetings, SecondhandOrderRepository orders,
            SecondhandMeetingService schedule, IntentCipher cipher, IdempotentCommandRepository idempotency,
            NotificationPort notifications, TimeProvider time, UnitOfWork unitOfWork) {
        this.meetings = meetings;
        this.orders = orders;
        this.schedule = schedule;
        this.cipher = cipher;
        this.idempotency = idempotency;
        this.notifications = notifications;
        this.time = time;
        this.unitOfWork = unitOfWork;
    }

    public History history(ActiveTenant viewer, PublicId orderId) {
        SecondhandOrder order = partyOrder(viewer, orderId);
        Snapshot current = meetings.find(viewer.tenantId(), orderId)
                .orElseThrow(() -> ErrorCode.TRADE_STATE_TRANSITION_DENIED.of("本订单未预约公共面交点"));
        List<Change> events = meetings.negotiationHistory(viewer.tenantId(), orderId).stream()
                .map(event -> view(viewer.tenantId(), orderId, event)).toList();
        return new History(current, meetings.revision(viewer.tenantId(), orderId),
                schedule.orderMeeting(viewer, orderId).map(SecondhandMeetingService.MeetingView::available)
                        .orElse(false), negotiable(order), events,
                schedule.currentPolicy(order.tenantId(), false).privateReschedulingAllowed());
    }

    public History propose(ActiveTenant actor, PublicId orderId, long expectedRevision, Proposal proposal,
            IdempotencyKey key) {
        NegotiationResult result = unitOfWork.inTransaction(() -> {
            var fingerprint = RequestFingerprint.of(actor.tenantId(), orderId, expectedRevision, PROPOSE,
                    proposal.placeCode(), proposal.policyVersion(), proposal.privateCampus(), proposal.privateName(),
                    proposal.privateLocation(), proposal.privateTimeZone(), proposal.at());
            History replay = replay(actor, orderId, key, PROPOSE, fingerprint);
            if (replay != null) return new NegotiationResult(replay, false);
            SecondhandOrder order = lockedPartyOrder(actor, orderId);
            Snapshot current = current(order);
            long revision = meetings.revision(actor.tenantId(), orderId);
            Invariant.check(expectedRevision == revision, ErrorCode.CONFLICT, "面交预约已变更，请刷新后重试");
            var previous = meetings.latestNegotiation(actor.tenantId(), orderId);
            if (previous.isPresent() && "PENDING".equals(previous.get().status())) {
                Intent pendingIntent = decode(order, previous.get());
                if (isExpired(pendingIntent)) return expire(actor, order, revision, previous.get());
                Invariant.check(false, ErrorCode.CONFLICT, "已有待确认的改约建议，请先回复或撤回");
            }
            Intent intent = resolveProposal(order, proposal);
            return new NegotiationResult(execute(actor, order, current, revision, key, PROPOSE, intent, null,
                    fingerprint), false);
        });
        if (result.expired()) throw ErrorCode.CONFLICT.of("待确认的改约建议已过期，请刷新后重试");
        return result.history();
    }

    public History respond(ActiveTenant actor, PublicId orderId, long expectedRevision, Decision decision,
            IdempotencyKey key) {
        NegotiationResult result = unitOfWork.inTransaction(() -> {
            String action = switch (decision) {
                case ACCEPT -> ACCEPT;
                case REJECT -> REJECT;
                case WITHDRAW -> WITHDRAW;
            };
            History replay = replay(actor, orderId, key, action,
                    RequestFingerprint.of(actor.tenantId(), orderId, expectedRevision, action));
            if (replay != null) return new NegotiationResult(replay, false);
            SecondhandOrder order = lockedPartyOrder(actor, orderId);
            Snapshot current = current(order);
            long revision = meetings.revision(actor.tenantId(), orderId);
            Invariant.check(expectedRevision == revision, ErrorCode.CONFLICT, "面交预约已变更，请刷新后重试");
            var pending = meetings.latestNegotiation(actor.tenantId(), orderId)
                    .filter(event -> "PENDING".equals(event.status()))
                    .orElseThrow(() -> ErrorCode.TRADE_STATE_TRANSITION_DENIED.of("没有待确认的改约建议"));
            Intent intent = decode(order, pending);
            if (isExpired(intent)) return expire(actor, order, revision, pending);
            boolean proposer = pending.actorId().equals(actor.actorId());
            Invariant.check(decision == Decision.WITHDRAW ? proposer : !proposer, ErrorCode.ACCESS_DENIED,
                    decision == Decision.WITHDRAW ? "只有建议发起方可以撤回待确认的改约"
                            : "发起建议的一方不能代替对方确认");
            if (decision == Decision.ACCEPT) requireIntentStillBookable(order, intent);
            return new NegotiationResult(execute(actor, order, current, revision, key, action, intent, decision,
                    RequestFingerprint.of(actor.tenantId(), orderId, expectedRevision, action)), false);
        });
        if (result.expired()) throw ErrorCode.CONFLICT.of("待确认的改约建议已过期，请刷新后重试");
        return result.history();
    }

    private NegotiationResult expire(ActiveTenant actor, SecondhandOrder order, long revision,
            NegotiationEvent pending) {
        var expired = new NegotiationEvent(revision + 1, PublicId.random(), pending.actorId(), "EXPIRE", "EXPIRED",
                null, time.now());
        Invariant.check(meetings.advanceRevision(order.tenantId(), order.orderId(), revision, null),
                ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "面交预约已被其他操作更新");
        Invariant.check(meetings.appendNegotiation(order.tenantId(), order.orderId(), expired, revision + 1),
                ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "面交预约历史已被其他操作更新");
        var notice = new NotificationPort.Notice(order.tenantId(), order.buyerId(),
                com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys.MEETING_EXPIRED, order.orderId(),
                java.util.Map.of("orderNo", order.orderNo()), time.now());
        notifications.notify(notice);
        if (!order.buyerId().equals(order.sellerId())) {
            notifications.notify(new NotificationPort.Notice(order.tenantId(), order.sellerId(),
                    com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys.MEETING_EXPIRED, order.orderId(),
                    java.util.Map.of("orderNo", order.orderNo()), time.now()));
        }
        return new NegotiationResult(history(actor, order.orderId()), true);
    }

    private boolean isExpired(Intent intent) {
        return !intent.at().isAfter(time.now());
    }

    private History execute(ActiveTenant actor, SecondhandOrder order, Snapshot current, long revision,
            IdempotencyKey key, String action, Intent intent, Decision decision, String fingerprint) {
        PublicId operationId = PublicId.random();
        String scopedKey = key.scopedTo(actor.actorId(), action);
        var replay = idempotency.lookup(scopedKey);
        if (replay.isPresent()) {
            RequestFingerprint.requireSame(replay.get(), fingerprint);
            Invariant.check(replay.get().completed(), ErrorCode.CONFLICT, "改约操作仍在处理，请刷新状态");
            return history(actor, order.orderId());
        }
        Invariant.check(idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, actor.actorId(),
                order.tenantId(), action, operationId, time.now(), null, fingerprint)), ErrorCode.CONFLICT,
                "改约操作正在处理，请刷新状态");
        byte[] ciphertext = action.equals(PROPOSE) ? cipher.encrypt(intent, aad(order)) : null;
        String status = switch (action) {
            case PROPOSE -> "PENDING";
            case ACCEPT -> "ACCEPTED";
            case REJECT -> "REJECTED";
            case WITHDRAW -> "WITHDRAWN";
            default -> throw new IllegalArgumentException("Unsupported meeting negotiation action: " + action);
        };
        String eventAction = switch (action) {
            case PROPOSE -> "PROPOSE";
            case ACCEPT -> "ACCEPT";
            case REJECT -> "REJECT";
            case WITHDRAW -> "WITHDRAW";
            default -> throw new IllegalArgumentException("Unsupported meeting negotiation action: " + action);
        };
        if (action.equals(PROPOSE) && meetings.negotiationHistory(order.tenantId(), order.orderId()).isEmpty()) {
            var baseline = new NegotiationEvent(revision, PublicId.random(), order.buyerId(), "BASELINE", "ACCEPTED",
                    cipher.encrypt(intentOf(current), aad(order)), time.now());
            meetings.appendNegotiation(order.tenantId(), order.orderId(), baseline, revision);
        }
        var event = new NegotiationEvent(revision + 1, operationId, actor.actorId(), eventAction, status,
                ciphertext, time.now());
        Invariant.check(meetings.advanceRevision(order.tenantId(), order.orderId(), revision,
                        decision == Decision.ACCEPT ? snapshotFor(intent) : null),
                ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "面交预约已被其他操作更新");
        Invariant.check(meetings.appendNegotiation(order.tenantId(), order.orderId(), event, revision + 1),
                ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "面交预约历史已被其他操作更新");
        PublicId recipient = actor.actorId().equals(order.buyerId()) ? order.sellerId() : order.buyerId();
        String template = switch (action) {
            case PROPOSE -> "secondhand.meeting.proposed";
            case ACCEPT -> "secondhand.meeting.accepted";
            case REJECT -> "secondhand.meeting.rejected";
            case WITHDRAW -> "secondhand.meeting.withdrawn";
            default -> throw new IllegalArgumentException("Unsupported meeting negotiation action: " + action);
        };
        notifications.notify(new NotificationPort.Notice(order.tenantId(), recipient, template, order.orderId(),
                java.util.Map.of("orderNo", order.orderNo()), time.now()));
        idempotency.complete(scopedKey, operationId, time.now());
        return history(actor, order.orderId());
    }

    private History replay(ActiveTenant actor, PublicId orderId, IdempotencyKey key, String action,
            String fingerprint) {
        var claim = idempotency.lookup(key.scopedTo(actor.actorId(), action));
        if (claim.isEmpty()) return null;
        RequestFingerprint.requireSame(claim.get(), fingerprint);
        Invariant.check(claim.get().completed(), ErrorCode.CONFLICT, "改约操作仍在处理，请刷新状态");
        return history(actor, orderId);
    }

    private Intent resolveProposal(SecondhandOrder order, Proposal proposal) {
        Invariant.check(proposal.at().isAfter(time.now())
                        && !proposal.at().isAfter(time.now().plus(MAX_SCHEDULE_WINDOW)),
                ErrorCode.VALIDATION_FAILED, "新面交时段需在未来 14 天内");
        if (proposal.placeCode() != null) {
            var policy = schedule.currentPolicy(order.tenantId(), false);
            var place = policy.requireBookable(new Selection(proposal.placeCode(), proposal.policyVersion(),
                    proposal.at()), time.now());
            return new Intent(place.code(), place.campus(), place.name(), place.location(), policy.timeZone(),
                    proposal.at(), policy.version(), false);
        }
        requirePrivateReschedulingAllowed(order.tenantId());
        Invariant.check(proposal.privateCampus() != null && proposal.privateName() != null
                        && proposal.privateLocation() != null && proposal.privateCampus().length() <= 36
                        && proposal.privateName().length() <= 64 && proposal.privateLocation().length() <= 200
                        && proposal.privateTimeZone() != null && java.time.ZoneId.getAvailableZoneIds()
                                .contains(proposal.privateTimeZone()), ErrorCode.VALIDATION_FAILED,
                "请填写当事人可见的面交校区、地点和 IANA 时区");
        return new Intent(null, proposal.privateCampus().strip(), proposal.privateName().strip(),
                proposal.privateLocation().strip(), proposal.privateTimeZone(), proposal.at(), 0, true);
    }

    private void requireIntentStillBookable(SecondhandOrder order, Intent intent) {
        Invariant.check(intent.at().isAfter(time.now())
                        && !intent.at().isAfter(time.now().plus(MAX_SCHEDULE_WINDOW)),
                ErrorCode.CONFLICT, "建议时段已过期，请重新协商");
        if (intent.privateLocation()) {
            requirePrivateReschedulingAllowed(order.tenantId());
            return;
        }
        var policy = schedule.currentPolicy(order.tenantId(), true);
        var place = policy.requireBookable(new Selection(intent.placeCode(), intent.policyVersion(), intent.at()),
                time.now());
        Invariant.check(place.campus().equals(intent.campus()) && place.name().equals(intent.name())
                        && place.location().equals(intent.location()), ErrorCode.CONFLICT,
                "公共面交点信息已变化，请重新协商");
    }

    private void requirePrivateReschedulingAllowed(long tenantId) {
        Invariant.check(schedule.currentPolicy(tenantId, true).privateReschedulingAllowed(),
                ErrorCode.CONFLICT, "当前学校已关闭私人改约，请选择公共面交点");
    }

    private static Intent intentOf(Snapshot snapshot) {
        return new Intent(snapshot.placeCode(), snapshot.campus(), snapshot.placeName(), snapshot.location(),
                snapshot.timeZone(), snapshot.at(), snapshot.policyVersion(), false);
    }

    private Change view(long tenantId, PublicId orderId, NegotiationEvent event) {
        Intent intent = event.intentCiphertext() == null ? null
                : cipher.decrypt(event.intentCiphertext(), aad(tenantId, orderId));
        return new Change(event.version(), event.eventId(), event.actorId(), event.action(), event.status(),
                event.at(), intent);
    }

    private Intent decode(SecondhandOrder order, NegotiationEvent event) {
        return cipher.decrypt(event.intentCiphertext(), aad(order));
    }

    private SecondhandOrder lockedPartyOrder(ActiveTenant actor, PublicId orderId) {
        return unitReadForUpdate(actor, orderId);
    }

    private SecondhandOrder unitReadForUpdate(ActiveTenant actor, PublicId orderId) {
        return orders.findByIdInTenantForUpdate(orderId, actor.tenantId())
                .filter(order -> order.buyerId().equals(actor.actorId()) || order.sellerId().equals(actor.actorId()))
                .filter(this::negotiable)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("面交订单不存在或当前不可改约"));
    }

    private SecondhandOrder partyOrder(ActiveTenant actor, PublicId orderId) {
        return orders.findByIdInTenant(orderId, actor.tenantId())
                .filter(order -> order.buyerId().equals(actor.actorId()) || order.sellerId().equals(actor.actorId()))
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("面交订单不存在"));
    }

    private Snapshot current(SecondhandOrder order) {
        return meetings.find(order.tenantId(), order.orderId())
                .orElseThrow(() -> ErrorCode.TRADE_STATE_TRANSITION_DENIED.of("本订单未预约公共面交点"));
    }

    private boolean negotiable(SecondhandOrder order) {
        return ("IN_PERSON".equals(order.carrierCode()) || "CAMPUS_PICKUP".equals(order.carrierCode()))
                && order.pendingRefundAmount() == null && order.pendingRefundTicket() == null
                && !order.hasUnexecutedArbitration()
                && order.orderState() == com.feige.v2.commerce.domain.trade.TradeOrderState.SHIPPED;
    }

    private static String aad(SecondhandOrder order) {
        return aad(order.tenantId(), order.orderId());
    }

    private static String aad(long tenantId, PublicId orderId) {
        return "secondhand-meetup-negotiation:" + tenantId + ":" + orderId.value();
    }

    private static Snapshot snapshotFor(Intent intent) {
        return new Snapshot(intent.placeCode(), intent.campus(), intent.name(), intent.location(), intent.timeZone(),
                intent.at(), intent.policyVersion());
    }

    public enum Decision { ACCEPT, REJECT, WITHDRAW }

    private static com.feige.v2.kernel.error.V2Exception notFound() {
        return ErrorCode.RESOURCE_NOT_FOUND.of("面交订单不存在");
    }
    public record Proposal(long expectedRevision, String placeCode, long policyVersion, String privateCampus,
                          String privateName, String privateLocation, String privateTimeZone,
                          java.time.Instant at) { }
    public record Intent(String placeCode, String campus, String name, String location, String timeZone,
                         java.time.Instant at, long policyVersion, boolean privateLocation) { }
    public record Change(long version, PublicId eventId, PublicId actorId, String action, String status,
                         java.time.Instant at, Intent intent) { }
    public record History(Snapshot current, long revision, boolean available, boolean canReschedule, List<Change> events,
                          boolean privateReschedulingAllowed) {
        public History {
            events = List.copyOf(events);
        }
    }
    private record NegotiationResult(History history, boolean expired) { }
    public interface IntentCipher {
        byte[] encrypt(Intent intent, String aad);
        Intent decrypt(byte[] ciphertext, String aad);
    }
}
