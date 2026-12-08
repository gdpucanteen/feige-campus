package com.feige.v2.commerce;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.commerce.application.ErrandRiderInviteService;
import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.ErrandRiderInvite;
import com.feige.v2.commerce.domain.errand.RiderQualification;
import com.feige.v2.commerce.domain.errand.RiderSelfService;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.DomainEventPublisher;
import com.feige.v2.commerce.port.ErrandRiderInviteRepository;
import com.feige.v2.commerce.port.ErrandRiderInviteEventRepository;
import com.feige.v2.commerce.domain.errand.ErrandRiderInviteEvent;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 定向邀约服务级测试（V175 + 2026-11-11 触达改造）。
 *
 * <p>锁两件本轮改过、且最容易悄悄坏掉的事：
 * <ul>
 *   <li><b>通知走事件出口而不是直写通知行</b>：邀约落库后必须发
 *       {@code errand.riderInvited}，负载五个键与 {@code ttlMinutes} 的真实取值都要对得上
 *       （消费侧按这些键拼文案与去重键，少一个键就进死信）；</li>
 *   <li><b>先落库再发事件</b>：事件是旁路，不能出现"事件发了、邀约没写"的倒序。</li>
 * </ul>
 */
class ErrandRiderInviteServiceTest {

    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-11-11T09:00:00Z");
    private static final PublicId PUBLISHER = PublicId.parse("018f0000-0000-7000-8000-000000000001");
    private static final PublicId RIDER = PublicId.parse("018f0000-0000-7000-8000-000000000002");
    private static final PublicId ADMIN = PublicId.parse("018f0000-0000-7000-8000-000000000003");
    private static final PublicId CAMPUS = PublicId.parse("018f0000-0000-7000-8000-000000000004");
    private static final Money FEE = Money.ofCnyMinor(2_000L);
    private static final ErrandFulfillmentPolicy POLICY = new ErrandFulfillmentPolicy(4,
            new ErrandEvidencePolicy(ErrandEvidenceRequirement.OPTIONAL, 0, 0),
            new ErrandEvidencePolicy(ErrandEvidenceRequirement.OPTIONAL, 0, 0),
            30, 48, 5, 180, 7, false);

    private final CommerceFakes.ErrandOrders orders = new CommerceFakes.ErrandOrders();
    private final CommerceFakes.RiderProfiles riderProfiles = new CommerceFakes.RiderProfiles();
    private final InMemoryInvites invites = new InMemoryInvites();
    private final InMemoryInviteEvents inviteEvents = new InMemoryInviteEvents();
    private final RecordingEvents events = new RecordingEvents();
    private final CountingUnitOfWork unitOfWork = new CountingUnitOfWork();

    private ErrandRiderInviteService service() {
        // 订单号生成器 + 事件 ID 用号码器：这里给它固定序号，断言只关心"非空且互不相同"。
        return new ErrandRiderInviteService(orders, invites, inviteEvents,
                (order, now, q, id, cursor, limit) -> riderProfiles.findByRider(order.tenantId(), id).stream()
                        .map(profile -> new com.feige.v2.commerce.port.RiderEligibilityPort.Candidate(
                                id.value(), "测试骑手", "BASIC", true, null)).toList(), new SequencedIdentifiers(),
                TimeProvider.fixed(T0), events, unitOfWork, new CommerceFakes.Idempotency());
    }

    private ErrandRiderInviteService.InviteCommand keyed(ErrandOrder order, int ttl, String key) {
        return new ErrandRiderInviteService.InviteCommand(TENANT, order.orderId(), RIDER, ADMIN, ttl, IdempotencyKey.of(key), null);
    }

    @Test
    void lostResponseRetryDoesNotStartAnotherAttempt() {
        var order = paidOrder();
        riderProfiles.put(approvedRider());
        var service = service();
        var command = keyed(order, 120, "lost-response");
        var first = service.invite(command);
        var replay = service.invite(command);
        assertThat(invites.upserted).hasSize(1);
        assertThat(events.envelopes).hasSize(1);
        assertThat(replay).isEqualTo(first);
    }

    @Test
    void changedTtlWithSameKeyConflicts() {
        var order = paidOrder();
        riderProfiles.put(approvedRider());
        var service = service();
        service.invite(keyed(order, 120, "same-key"));
        assertThatThrownBy(() -> service.invite(keyed(order, 121, "same-key")))
                .isInstanceOfSatisfying(V2Exception.class, ex ->
                        assertThat(ex.errorCode()).isEqualTo(ErrorCode.IDEMPOTENT_KEY_REUSED));
    }

    @Test
    void activeInviteLookupFindsTargetBeyondInboxLimit() {
        var order = paidOrder();
        var rows = new ArrayList<ErrandRiderInvite>();
        for (int index = 0; index < 51; index++) {
            var orderId = PublicId.random();
            rows.add(new ErrandRiderInvite(PublicId.random(), TENANT, orderId, RIDER,
                    ErrandRiderInvite.State.PENDING, T0.plusSeconds(600), ADMIN, T0, T0));
        }
        invites.order = rows;
        var target = new ErrandRiderInvite(PublicId.random(), TENANT, order.orderId(), RIDER,
                ErrandRiderInvite.State.PENDING, T0.plusSeconds(600), ADMIN, T0, T0);
        invites.order.add(target);

        assertThat(service().hasActiveInvite(TENANT, order.orderId(), RIDER)).isTrue();
    }

    @Test
    void sameKeyIsScopedToTenantAndActorAndBindsTheWholeRequest() {
        var order = paidOrder();
        riderProfiles.put(approvedRider());
        var service = service();
        var key = IdempotencyKey.of("invite-scope");
        var original = new ErrandRiderInviteService.InviteCommand(TENANT, order.orderId(), RIDER, ADMIN, null, key, null);
        var first = service.invite(original);
        for (var changed : List.of(
                new ErrandRiderInviteService.InviteCommand(TENANT, PublicId.random(), RIDER, ADMIN, 120, key, null),
                new ErrandRiderInviteService.InviteCommand(TENANT, order.orderId(), PublicId.random(), ADMIN, 120, key, null),
                new ErrandRiderInviteService.InviteCommand(TENANT, order.orderId(), RIDER, ADMIN, 120, key, "other"))) {
            assertThatThrownBy(() -> service.invite(changed)).isInstanceOfSatisfying(V2Exception.class,
                    ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.IDEMPOTENT_KEY_REUSED));
        }
        assertThatThrownBy(() -> service.invite(new ErrandRiderInviteService.InviteCommand(TENANT + 1,
                order.orderId(), RIDER, ADMIN, 60, key, null))).isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.TENANT_MISMATCH));
        service.invite(new ErrandRiderInviteService.InviteCommand(TENANT, order.orderId(), RIDER,
                PublicId.random(), 60, key, null));
        service.setSchoolAcceptEnabled(tenant -> false);
        var replay = service.invite(new ErrandRiderInviteService.InviteCommand(TENANT, order.orderId(), RIDER,
                ADMIN, 120, key, null));
        assertThat(replay.inviteId()).isEqualTo(first.inviteId());
        assertThat(replay.expiresAt()).isEqualTo(T0.plusSeconds(3600));
        assertThat(events.envelopes).hasSize(2);
    }

    // ------------------------------------------------------------------ 触达

    @Test
    @DisplayName("邀约落库后才发 errand.riderInvited，负载五键齐全且 TTL 缺省 120")
    void invitePublishesEventAfterUpsertWithDefaultTtl() {
        ErrandOrder order = paidOrder();
        riderProfiles.put(approvedRider());
        invites.order = List.of(); // 空表：本次是首邀

        ErrandRiderInvite invite = service().invite(new ErrandRiderInviteService.InviteCommand(
                TENANT, order.orderId(), RIDER, ADMIN, null, IdempotencyKey.of("default-ttl"), null));

        // 先 upsert 后 publish：事件是旁路，不允许"事件发了邀约还没写"
        assertThat(invites.upserted).hasSize(1);
        assertThat(events.envelopes).hasSize(1);
        assertThat(invites.upserted.get(0).inviteId()).isEqualTo(invite.inviteId());

        DomainEventEnvelope<?> envelope = events.envelopes.get(0);
        assertThat(envelope.kind()).isEqualTo(EventKind.ERRAND_RIDER_INVITED);
        assertThat(envelope.aggregateType()).isEqualTo("errand_rider_invite");
        assertThat(envelope.aggregateId()).isEqualTo(invite.inviteId().value());
        assertThat(envelope.tenantId()).isEqualTo(TENANT);

        @SuppressWarnings("unchecked")
        Map<String, String> payload = (Map<String, String>) (Object) envelope.payload();
        assertThat(payload).containsOnlyKeys("orderId", "riderId", "inviteId", "orderNo", "ttlMinutes");
        assertThat(payload.get("orderId")).isEqualTo(order.orderId().value());
        assertThat(payload.get("riderId")).isEqualTo(RIDER.value());
        assertThat(payload.get("inviteId")).isEqualTo(invite.inviteId().value());
        assertThat(payload.get("orderNo")).isEqualTo(order.orderNo());
        assertThat(payload.get("ttlMinutes")).isEqualTo("120");

        assertThat(invite.expiresAt()).isEqualTo(T0.plus(Duration.ofMinutes(120)));
    }

    @Test
    @DisplayName("本校暂停新接单时不再发送会被骑手接单闸拒绝的定向邀约")
    void pausedSchoolDoesNotCreateNewRiderInvites() {
        ErrandOrder order = paidOrder();
        riderProfiles.put(approvedRider());
        ErrandRiderInviteService paused = service();
        paused.setSchoolAcceptEnabled(tenantId -> false);

        assertThatThrownBy(() -> paused.invite(new ErrandRiderInviteService.InviteCommand(
                TENANT, order.orderId(), RIDER, ADMIN, null, IdempotencyKey.of("paused-school"), null)))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(invites.upserted).isEmpty();
        assertThat(events.envelopes).isEmpty();
    }

    @Test
    @DisplayName("有效期按后台自选透传，并夹在 5 分钟 ~ 24 小时之间")
    void inviteClampsTtlAndPassesItToPayload() {
        ErrandOrder order = paidOrder();
        riderProfiles.put(approvedRider());
        invites.order = List.of();

        ErrandRiderInviteService svc = service();
        ErrandRiderInvite sixHours = svc.invite(new ErrandRiderInviteService.InviteCommand(
                TENANT, order.orderId(), RIDER, ADMIN, 360, IdempotencyKey.of("long-invite"), null));
        ErrandRiderInvite clamped = svc.invite(new ErrandRiderInviteService.InviteCommand(
                TENANT, order.orderId(), RIDER, ADMIN, 9_999, IdempotencyKey.of("clamped-invite"), null));

        Map<String, String> first = payloadOf(events.envelopes.get(0));
        Map<String, String> second = payloadOf(events.envelopes.get(1));
        assertThat(first.get("ttlMinutes")).isEqualTo("360");
        assertThat(second.get("ttlMinutes")).isEqualTo("1440");
        assertThat(sixHours.expiresAt()).isEqualTo(T0.plus(Duration.ofMinutes(360)));
        assertThat(clamped.expiresAt()).isEqualTo(T0.plus(Duration.ofMinutes(1440)));
        // 同一单同一骑手重复邀约只刷新同一行，不新增（唯一键 (tenant, order, rider)）
        assertThat(invites.rows).hasSize(1);
    }

    @Test
    @DisplayName("单里已有骑手：拒绝邀约且不发事件（骑手点进来也接不了的单不打扰他）")
    void inviteRejectedWhenOrderAlreadyHasRider() {
        ErrandOrder accepted = acceptedOrder();
        riderProfiles.put(approvedRider());

        assertThatThrownBy(() -> service().invite(new ErrandRiderInviteService.InviteCommand(
                TENANT, accepted.orderId(), RIDER, ADMIN, 60, IdempotencyKey.of("accepted-order"), null)))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ERRAND_INVITE_NOT_ALLOWED);

        assertThat(invites.upserted).isEmpty();
        assertThat(events.envelopes).isEmpty();
    }

    @Test
    @DisplayName("重新邀约把上次的『不接』作废：同一行回到 PENDING 并重新计有效期")
    void reinviteResetsDeclineOnSameRow() {
        ErrandOrder order = paidOrder();
        riderProfiles.put(approvedRider());
        invites.order = List.of();

        ErrandRiderInvite first = service().invite(new ErrandRiderInviteService.InviteCommand(
                TENANT, order.orderId(), RIDER, ADMIN, 60, IdempotencyKey.of("first-invite"), null));
        invites.rows.put(first.inviteId(), first.declinedAt(T0));
        invites.order = List.of(first.declinedAt(T0));

        ErrandRiderInvite again = service().invite(new ErrandRiderInviteService.InviteCommand(
                TENANT, order.orderId(), RIDER, ADMIN, 360, IdempotencyKey.of("next-invite"), null));

        assertThat(again.inviteId()).isEqualTo(first.inviteId());
        assertThat(again.state()).isEqualTo(ErrandRiderInvite.State.PENDING);
        assertThat(again.expiresAt()).isEqualTo(T0.plus(Duration.ofMinutes(360)));
        assertThat(invites.rows).hasSize(1);
    }

    @Test
    @DisplayName("每轮邀约与拒绝都追加到独立历史，重邀不覆盖首轮及提醒入队事实")
    void inviteRoundsAndDeclineAppendImmutableHistory() {
        ErrandOrder order = paidOrder();
        riderProfiles.put(approvedRider());
        invites.order = List.of();
        ErrandRiderInviteService service = service();

        ErrandRiderInvite first = service.invite(new ErrandRiderInviteService.InviteCommand(
                TENANT, order.orderId(), RIDER, ADMIN, 60, IdempotencyKey.of("before-decline"), null));
        assertThat(inviteEvents.listByInvite(TENANT, first.inviteId()))
                .extracting(ErrandRiderInviteEvent::type)
                .containsExactly(ErrandRiderInviteEvent.Type.INVITED,
                        ErrandRiderInviteEvent.Type.NOTIFICATION_QUEUED);

        ErrandRiderInvite again = service.invite(new ErrandRiderInviteService.InviteCommand(
                TENANT, order.orderId(), RIDER, ADMIN, 360, IdempotencyKey.of("after-decline"), null));
        assertThat(again.inviteId()).isEqualTo(first.inviteId());
        List<ErrandRiderInviteEvent> afterReinvite = inviteEvents.listByInvite(TENANT, first.inviteId());
        assertThat(afterReinvite)
                .extracting(ErrandRiderInviteEvent::type)
                .containsExactly(ErrandRiderInviteEvent.Type.INVITED,
                        ErrandRiderInviteEvent.Type.NOTIFICATION_QUEUED,
                        ErrandRiderInviteEvent.Type.REINVITED,
                        ErrandRiderInviteEvent.Type.NOTIFICATION_QUEUED);
        assertThat(afterReinvite.get(0).attemptId()).isNotEqualTo(afterReinvite.get(2).attemptId());

        service.decline(TENANT, first.inviteId(), RIDER);

        List<ErrandRiderInviteEvent> afterDecline = inviteEvents.listByInvite(TENANT, first.inviteId());
        assertThat(afterDecline).hasSize(5);
        assertThat(afterDecline.get(4).type()).isEqualTo(ErrandRiderInviteEvent.Type.DECLINED);
        assertThat(afterDecline.get(4).attemptId()).isEqualTo(afterReinvite.get(2).attemptId());
        assertThat(unitOfWork.transactions).isEqualTo(3);
        assertThat(orders.forUpdateLookups)
                .as("邀约和拒绝必须与骑手广场接单在同一订单行锁上排序")
                .isEqualTo(3);
    }

    @Test
    @DisplayName("重邀覆盖已过期轮次前先把旧轮次的过期事实写入历史")
    void reinviteRecordsExpiredPriorAttemptBeforeRefreshingProjection() {
        ErrandOrder order = paidOrder();
        riderProfiles.put(approvedRider());
        PublicId inviteId = PublicId.random();
        PublicId previousAttemptId = PublicId.random();
        Instant previousExpiry = T0.minusSeconds(60);
        ErrandRiderInvite expired = new ErrandRiderInvite(inviteId, TENANT, order.orderId(), RIDER,
                ErrandRiderInvite.State.PENDING, previousExpiry, ADMIN, T0.minus(Duration.ofHours(3)),
                T0.minus(Duration.ofHours(2)));
        invites.rows.put(inviteId, expired);
        invites.order = List.of(expired);
        inviteEvents.append(new ErrandRiderInviteEvent(PublicId.random(), previousAttemptId, TENANT, inviteId,
                order.orderId(), RIDER, ADMIN, ErrandRiderInviteEvent.Type.INVITED,
                previousExpiry.minus(Duration.ofHours(1)), previousExpiry));
        inviteEvents.append(new ErrandRiderInviteEvent(PublicId.random(), previousAttemptId, TENANT, inviteId,
                order.orderId(), RIDER, ADMIN, ErrandRiderInviteEvent.Type.NOTIFICATION_QUEUED,
                previousExpiry.minus(Duration.ofHours(1)), previousExpiry));

        service().invite(new ErrandRiderInviteService.InviteCommand(TENANT, order.orderId(), RIDER, ADMIN, 120, IdempotencyKey.of("initial-invite"), null));

        List<ErrandRiderInviteEvent> history = inviteEvents.listByInvite(TENANT, inviteId);
        assertThat(history).extracting(ErrandRiderInviteEvent::type).containsExactly(
                ErrandRiderInviteEvent.Type.INVITED,
                ErrandRiderInviteEvent.Type.NOTIFICATION_QUEUED,
                ErrandRiderInviteEvent.Type.EXPIRED,
                ErrandRiderInviteEvent.Type.REINVITED,
                ErrandRiderInviteEvent.Type.NOTIFICATION_QUEUED);
        assertThat(history.get(2).attemptId()).isEqualTo(previousAttemptId);
        assertThat(history.get(2).occurredAt()).isEqualTo(previousExpiry);
        assertThat(history.get(3).attemptId()).isNotEqualTo(previousAttemptId);
    }

    @Test
    @DisplayName("通知事件发布失败时邀约仍可用，并追加失败事实供后台排查")
    void notificationPublishFailureDoesNotUndoInvite() {
        ErrandOrder order = paidOrder();
        riderProfiles.put(approvedRider());
        invites.order = List.of();
        events.failOnPublish = true;

        assertThatNoException().isThrownBy(() -> service().invite(new ErrandRiderInviteService.InviteCommand(
                TENANT, order.orderId(), RIDER, ADMIN, 60, IdempotencyKey.of("failed-publish"), null)));

        assertThat(invites.rows).hasSize(1);
        ErrandRiderInvite invite = invites.rows.values().iterator().next();
        assertThat(inviteEvents.listByInvite(TENANT, invite.inviteId()))
                .extracting(ErrandRiderInviteEvent::type)
                .containsExactly(ErrandRiderInviteEvent.Type.INVITED,
                        ErrandRiderInviteEvent.Type.NOTIFICATION_PUBLISH_FAILED);
    }

    @Test
    @DisplayName("后台邀约列表从当前订单事实区分待回应、过期、拒绝、本人接走、他人接走和订单关闭")
    void adminInviteViewDerivesTerminalStatesFromOrderAndClock() {
        ErrandOrder pendingOrder = paidOrder();
        ErrandRiderInvite pending = inviteRow(pendingOrder, RIDER, ErrandRiderInvite.State.PENDING,
                T0.plusSeconds(60));
        ErrandRiderInvite expired = inviteRow(pendingOrder, PublicId.random(), ErrandRiderInvite.State.PENDING,
                T0);
        ErrandRiderInvite declined = inviteRow(pendingOrder, PublicId.random(), ErrandRiderInvite.State.DECLINED,
                T0.plusSeconds(60));
        invites.order = List.of(pending, expired, declined);

        List<ErrandRiderInviteService.AdminInviteView> pendingViews =
                service().adminListByOrder(TENANT, pendingOrder.orderId());
        assertThat(pendingViews)
                .extracting(row -> row.state().name())
                .containsExactlyInAnyOrder("PENDING", "EXPIRED", "DECLINED");
        assertThat(pendingViews.get(1).events()).extracting(ErrandRiderInviteEvent::type)
                .contains(ErrandRiderInviteEvent.Type.EXPIRED);
        assertThat(service().adminListByOrder(TENANT, pendingOrder.orderId()).get(1).events())
                .extracting(ErrandRiderInviteEvent::type)
                .containsExactly(ErrandRiderInviteEvent.Type.EXPIRED);

        ErrandOrder takenByInvitee = acceptedOrder(RIDER);
        invites.order = List.of(inviteRow(takenByInvitee, RIDER, ErrandRiderInvite.State.PENDING,
                        T0.plusSeconds(60)));
        var acceptedView = service().adminListByOrder(TENANT, takenByInvitee.orderId()).get(0);
        assertThat(acceptedView.state().name()).isEqualTo("ACCEPTED");
        assertThat(acceptedView.events()).extracting(ErrandRiderInviteEvent::type)
                .contains(ErrandRiderInviteEvent.Type.ACCEPTED);

        ErrandOrder takenByOther = acceptedOrder(PublicId.random());
        invites.order = List.of(inviteRow(takenByOther, RIDER, ErrandRiderInvite.State.PENDING,
                T0.plusSeconds(60)));
        var takenView = service().adminListByOrder(TENANT, takenByOther.orderId()).get(0);
        assertThat(takenView.state().name()).isEqualTo("TAKEN");
        assertThat(takenView.events()).extracting(ErrandRiderInviteEvent::type)
                .contains(ErrandRiderInviteEvent.Type.TAKEN);

        PublicId closedOrderId = PublicId.random();
        ErrandOrder unpaid = ErrandOrder.open(new ErrandOrder.NewErrandOrder(closedOrderId, TENANT,
                "E" + closedOrderId.value().substring(0, 13), PUBLISHER, CAMPUS, 1, 800,
                T0.minusSeconds(3_600), T0.plusSeconds(21_600), "一号宿舍楼", "图书馆", "CATERING", null, null,
                FEE, POLICY, T0));
        ErrandOrder closed = unpaid.expire(com.feige.v2.commerce.domain.errand.ErrandCloseKind.EXPIRED_NO_PAYMENT,
                null, Supervision.bySystem(PublicId.random(), "系统超时", "timeout-test", T0), ErrandOrderState.UNPAID,
                unpaid.version());
        orders.put(closed);
        invites.order = List.of(inviteRow(closed, RIDER, ErrandRiderInvite.State.PENDING, T0.plusSeconds(60)));
        var closedView = service().adminListByOrder(TENANT, closed.orderId()).get(0);
        assertThat(closedView.state().name()).isEqualTo("ORDER_CLOSED");
        assertThat(closedView.events()).extracting(ErrandRiderInviteEvent::type)
                .contains(ErrandRiderInviteEvent.Type.ORDER_CLOSED);
    }

    private static ErrandRiderInvite inviteRow(ErrandOrder order, PublicId riderId, ErrandRiderInvite.State state,
                                                Instant expiresAt) {
        return new ErrandRiderInvite(PublicId.random(), TENANT, order.orderId(), riderId, state, expiresAt, ADMIN,
                T0.minusSeconds(60), T0);
    }

    // ------------------------------------------------------------------ 拒绝分支

    @Test
    @DisplayName("骑手点『这次不接』：只改邀约状态，订单不受影响")
    void declineMarksInviteOnly() {
        ErrandOrder order = paidOrder();
        riderProfiles.put(approvedRider());
        invites.order = List.of();
        ErrandRiderInvite invite = service().invite(new ErrandRiderInviteService.InviteCommand(
                TENANT, order.orderId(), RIDER, ADMIN, 120, IdempotencyKey.of("pending-invite"), null));
        invites.rows.put(invite.inviteId(), invite);
        invites.order = List.of(invite);

        ErrandRiderInvite declined = service().decline(TENANT, invite.inviteId(), RIDER);

        assertThat(declined.state()).isEqualTo(ErrandRiderInvite.State.DECLINED);
        // 订单仍在 PAID 且无骑手：还在接单广场，别人也能接
        ErrandOrder after = orders.findById(order.orderId()).orElseThrow();
        assertThat(after.status().orderState()).isEqualTo(ErrandOrderState.PAID);
        assertThat(after.riderId()).isNull();
    }

    @Test
    @DisplayName("已过期的邀约不能再回应：409 而不是把过期按钮当可用")
    void declineExpiredInviteIsClosed() {
        ErrandOrder order = paidOrder();
        ErrandRiderInvite expired = new ErrandRiderInvite(PublicId.random(), TENANT, order.orderId(), RIDER,
                ErrandRiderInvite.State.PENDING, T0.minusSeconds(60), ADMIN, T0.minusSeconds(7_260),
                T0.minusSeconds(7_260));
        invites.rows.put(expired.inviteId(), expired);

        assertThatThrownBy(() -> service().decline(TENANT, expired.inviteId(), RIDER))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ERRAND_INVITE_CLOSED);
    }

    @Test
    @DisplayName("订单已被别人接走：邀约随之结束，回应给 409")
    void declineWhenOrderTakenIsClosed() {
        ErrandOrder accepted = acceptedOrder();
        ErrandRiderInvite invite = new ErrandRiderInvite(PublicId.random(), TENANT, accepted.orderId(), RIDER,
                ErrandRiderInvite.State.PENDING, T0.plusSeconds(3_600), ADMIN, T0, T0);
        invites.rows.put(invite.inviteId(), invite);

        assertThatThrownBy(() -> service().decline(TENANT, invite.inviteId(), RIDER))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ERRAND_INVITE_CLOSED);
    }

    @Test
    @DisplayName("订单已关闭时拒绝邀约不得覆盖为已拒绝或记错终态")
    void declineWhenOrderIsClosedLeavesInviteAndHistoryUntouched() {
        ErrandOrder paid = paidOrder();
        ErrandOrder closed = paid.expire(com.feige.v2.commerce.domain.errand.ErrandCloseKind.EXPIRED_NO_RIDER,
                PublicId.random(), Supervision.bySystem(PublicId.random(), "系统无人接单超时", "closed-invite-test", T0),
                ErrandOrderState.PAID, paid.version());
        orders.put(closed);
        ErrandRiderInvite invite = new ErrandRiderInvite(PublicId.random(), TENANT, paid.orderId(), RIDER,
                ErrandRiderInvite.State.PENDING, T0.plusSeconds(3_600), ADMIN, T0, T0);
        invites.rows.put(invite.inviteId(), invite);
        invites.order = List.of(invite);
        inviteEvents.append(new ErrandRiderInviteEvent(PublicId.random(), invite.inviteId(), TENANT,
                invite.inviteId(), invite.orderId(), RIDER, ADMIN, ErrandRiderInviteEvent.Type.INVITED,
                T0, invite.expiresAt()));

        assertThatThrownBy(() -> service().decline(TENANT, invite.inviteId(), RIDER))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ERRAND_INVITE_CLOSED);

        assertThat(invites.rows.get(invite.inviteId()).state()).isEqualTo(ErrandRiderInvite.State.PENDING);
        assertThat(invites.upserted).isEmpty();
        assertThat(inviteEvents.listByInvite(TENANT, invite.inviteId()))
                .extracting(ErrandRiderInviteEvent::type).containsExactly(ErrandRiderInviteEvent.Type.INVITED);
    }

    @Test
    @DisplayName("不是自己的邀约：404，不泄露『这单请过别人』")
    void declineSomeoneElsesInviteIsNotFound() {
        ErrandOrder order = paidOrder();
        ErrandRiderInvite invite = new ErrandRiderInvite(PublicId.random(), TENANT, order.orderId(),
                PublicId.random(), ErrandRiderInvite.State.PENDING, T0.plusSeconds(3_600), ADMIN, T0, T0);
        invites.rows.put(invite.inviteId(), invite);

        assertThatThrownBy(() -> service().decline(TENANT, invite.inviteId(), RIDER))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ERRAND_INVITE_NOT_FOUND);
    }

    // ------------------------------------------------------------------ 夹具

    @Test
    void publisherCannotBeInvitedEvenWhenApproved() {
        var order = paidOrder(RIDER);
        riderProfiles.put(approvedRider());
        assertThatThrownBy(() -> service().invite(new ErrandRiderInviteService.InviteCommand(
                TENANT, order.orderId(), RIDER, ADMIN, 120, IdempotencyKey.of("self-invite"), null)))
                .isInstanceOf(V2Exception.class);
        assertThat(invites.upserted).isEmpty();
        assertThat(events.envelopes).isEmpty();
    }

    private ErrandOrder paidOrder() {
        return paidOrder(PUBLISHER);
    }

    private ErrandOrder paidOrder(PublicId publisher) {
        return paidOrder(publisher, null);
    }

    @Test
    void sourceCounterpartyCannotBeInvited() {
        var order = paidOrder(PUBLISHER, new ErrandOrder.ErrandSource("SECONDHAND_ORDER", PublicId.random(), RIDER));
        riderProfiles.put(approvedRider());
        assertThatThrownBy(() -> service().invite(keyed(order, 120, "counterparty")))
                .isInstanceOfSatisfying(V2Exception.class, ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE));
        assertThat(invites.upserted).isEmpty();
        assertThat(events.envelopes).isEmpty();
    }

    private ErrandOrder paidOrder(PublicId publisher, ErrandOrder.ErrandSource source) {
        PublicId orderId = PublicId.random();
        ErrandOrder open = ErrandOrder.open(new ErrandOrder.NewErrandOrder(orderId, TENANT,
                "E" + orderId.value().substring(0, 13), publisher, CAMPUS, 1, 800,
                T0.minusSeconds(3_600), T0.plusSeconds(21_600), "一号宿舍楼", "图书馆",
                "CATERING", null, null, FEE, POLICY, T0, source));
        ErrandOrder paid = open.confirmPayment(new ErrandOrder.PaymentConfirmation(PublicId.random(), FEE,
                PublicId.random(), PublicId.random(), T0), systemSupervision(), ErrandOrderState.UNPAID, 1);
        orders.put(paid);
        return paid;
    }

    private ErrandOrder acceptedOrder() {
        return acceptedOrder(RIDER);
    }

    private ErrandOrder acceptedOrder(PublicId riderId) {
        ErrandOrder paid = paidOrder();
        ErrandOrder accepted = paid.accept(new ErrandOrder.RiderAcceptance(riderId, T0),
                new com.feige.v2.commerce.domain.errand.RiderEligibility(riderId, paid.orderId(), TENANT, CAMPUS,
                        3, 1, 800, 5_000, T0.minusSeconds(3_600), T0.plusSeconds(21_600), T0, T0,
                        com.feige.v2.commerce.domain.errand.RiderEligibility.Decision.ELIGIBLE, null),
                new ErrandOrder.LocationConsent(1, "rider-terms-2026-09", T0, 30.6586D, 104.0634D, 20, T0),
                Supervision.byParty(riderId, com.feige.v2.contracts.tenant.ActorRole.STUDENT, "骑手动作", T0),
                ErrandOrderState.PAID, 2);
        orders.put(accepted);
        return accepted;
    }

    private com.feige.v2.commerce.domain.errand.RiderProfile approvedRider() {
        RiderSelfService selfService = new RiderSelfService(RIDER, TENANT, List.of("东苑"),
                RiderSelfService.VehicleType.BICYCLE, false, null, T0.minusSeconds(60), 1);
        return new com.feige.v2.commerce.domain.errand.RiderProfile(selfService,
                new RiderQualification(RiderQualification.Level.BASIC, null, null, null, T0, PublicId.random(),
                        null));
    }

    private static Supervision systemSupervision() {
        return Supervision.byParty(PUBLISHER, com.feige.v2.contracts.tenant.ActorRole.STUDENT, "支付回执", T0);
    }

    private static Map<String, String> payloadOf(DomainEventEnvelope<?> envelope) {
        @SuppressWarnings("unchecked")
        Map<String, String> payload = (Map<String, String>) (Object) envelope.payload();
        return payload;
    }

    /** 内存邀约表：按唯一键 (order, rider) 覆盖，和生产 upsert 同语义。 */
    private static final class InMemoryInvites implements ErrandRiderInviteRepository {

        final Map<PublicId, ErrandRiderInvite> rows = new LinkedHashMap<>();
        final List<ErrandRiderInvite> upserted = new ArrayList<>();
        List<ErrandRiderInvite> order = new ArrayList<>();

        @Override
        public Optional<ErrandRiderInvite> find(long tenantId, PublicId inviteId) {
            return Optional.ofNullable(rows.get(inviteId)).filter(row -> row.tenantId() == tenantId);
        }

        @Override
        public List<ErrandRiderInvite> listByOrder(long tenantId, PublicId orderId) {
            return order.stream().filter(row -> row.tenantId() == tenantId && row.orderId().equals(orderId))
                    .toList();
        }

        @Override
        public List<InboxRow> listPendingForRider(long tenantId, PublicId riderId, Instant now, int limit) {
            return order.stream().filter(row -> row.tenantId() == tenantId && row.riderId().equals(riderId)
                    && row.state() == ErrandRiderInvite.State.PENDING && !row.expiredAt(now))
                    .limit(limit).map(row -> new InboxRow(row, "order", FEE, T0, T0.plusSeconds(600), "校门", 20))
                    .toList();
        }

        @Override
        public boolean hasActiveInvite(long tenantId, PublicId orderId, PublicId riderId, Instant now) {
            return order.stream().anyMatch(row -> row.tenantId() == tenantId && row.orderId().equals(orderId)
                    && row.riderId().equals(riderId) && row.state() == ErrandRiderInvite.State.PENDING
                    && !row.expiredAt(now));
        }

        @Override
        public void upsert(ErrandRiderInvite invite) {
            // 唯一键是 (order, rider)，不是 inviteId：重新邀约命中同一行
            rows.entrySet().removeIf(entry -> entry.getValue().orderId().equals(invite.orderId())
                    && entry.getValue().riderId().equals(invite.riderId()));
            rows.put(invite.inviteId(), invite);
            upserted.add(invite);
            List<ErrandRiderInvite> next = new ArrayList<>(order);
            next.removeIf(row -> row.orderId().equals(invite.orderId()) && row.riderId().equals(invite.riderId()));
            next.add(invite);
            order = next;
        }
    }

    /** 记录事件；同时记录发布顺序（配合 upserted 断言"先落库后发事件"）。 */
    private static final class RecordingEvents implements DomainEventPublisher {

        final List<DomainEventEnvelope<?>> envelopes = new ArrayList<>();
        boolean failOnPublish;

        @Override
        public void publish(DomainEventEnvelope<?> envelope) {
            if (failOnPublish) {
                throw new IllegalStateException("outbox unavailable");
            }
            envelopes.add(envelope);
        }
    }

    private static final class InMemoryInviteEvents implements ErrandRiderInviteEventRepository {

        final List<ErrandRiderInviteEvent> rows = new ArrayList<>();

        @Override
        public void append(ErrandRiderInviteEvent event) {
            if (rows.stream().noneMatch(row -> row.tenantId() == event.tenantId()
                    && row.attemptId().equals(event.attemptId()) && row.type() == event.type())) {
                rows.add(event);
            }
        }

        @Override
        public List<ErrandRiderInviteEvent> listByInvite(long tenantId, PublicId inviteId) {
            return rows.stream().filter(row -> row.tenantId() == tenantId && row.inviteId().equals(inviteId))
                    .toList();
        }
    }

    private static final class CountingUnitOfWork implements UnitOfWork {

        int transactions;

        @Override
        public <T> T inTransaction(java.util.function.Supplier<T> action) {
            transactions++;
            return action.get();
        }
    }

    /** 订单号 / 事件 ID：固定前缀 + 自增，形态由 {@link PublicId#random()} 保证合法。 */
    private static final class SequencedIdentifiers implements com.feige.v2.commerce.port.OrderNumberGenerator {

        private int seq = 0;

        @Override
        public PublicId nextPublicId() {
            return PublicId.random();
        }

        @Override
        public String nextOrderNo(long tenantId, Channel channel, Instant at) {
            return channel.name() + "-" + (++seq);
        }
    }
}
