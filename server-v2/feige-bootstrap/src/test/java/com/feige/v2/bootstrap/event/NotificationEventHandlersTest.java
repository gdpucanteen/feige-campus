package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;

import java.util.List;
import java.util.Map;

import com.feige.v2.bootstrap.event.EventConsumerTestSupport.InMemoryDeadLetters;
import com.feige.v2.bootstrap.event.EventConsumerTestSupport.InMemoryInbox;
import com.feige.v2.bootstrap.event.EventConsumerTestSupport.NotificationApplicationServiceWiring;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.event.EventBusMetrics;
import com.feige.v2.platform.event.InboxConsumerTemplate;
import com.feige.v2.platform.event.InboxEventDispatcher;
import com.feige.v2.platform.notification.NotificationApplicationService;
import com.feige.v2.platform.notification.NotificationFact;
import com.feige.v2.social.domain.Notification;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 事件消费侧业务处理器（HANDOFF §17.3 收口）：负载到通知命令的逐字段映射、
 * 坏负载显式死信（不吞不空转）、重复事件与处理器重入的幂等。
 * 全部走真实 {@link InboxConsumerTemplate} 三段管线，替身只替数据库与外部渠道。
 */
@DisplayName("事件处理器：通知类（notification.issued + 订单状态）")
class NotificationEventHandlersTest {

    private static final long TENANT = 7L;

    private NotificationApplicationServiceWiring wiring;
    private NotificationApplicationService service;
    private SocialNotificationEventHandler social;
    private TradeOrderNotificationHandler trade;
    private InboxConsumerTemplate template;
    private InMemoryInbox inbox;
    private InMemoryDeadLetters deadLetters;

    @BeforeEach
    void setUp() {
        wiring = EventConsumerTestSupport.notificationService();
        service = wiring.service();
        social = new SocialNotificationEventHandler(service);
        trade = new TradeOrderNotificationHandler(service);
        inbox = new InMemoryInbox();
        deadLetters = new InMemoryDeadLetters();
        template = new InboxConsumerTemplate(inbox, deadLetters, wiring.clock, 5, EventBusMetrics.noop());
    }

    private InboxConsumerTemplate.Result consume(String queue, String eventType,
                                                 InboxConsumerTemplate.BusinessHandler handler,
                                                 DomainEventEnvelope<?> envelope) {
        return new InboxEventDispatcher(template, Map.of(queue, Map.of(eventType, handler)))
                .consume(new InboxEventDispatcher.DecodedEvent(queue, envelope,
                        EventConsumerTestSupport.payloadHash(envelope)));
    }

    // ----------------------------------------------------- notification.issued

    @Test
    @DisplayName("notification.issued：负载事实逐字段落成通知命令与事实行")
    void issuedEventMapsPayloadFactsToCommand() {
        PublicId recipient = PublicId.random();
        PublicId actor = PublicId.random();
        PublicId target = PublicId.random();
        PublicId content = PublicId.random();
        String eventId = PublicId.random().value();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.NOTIFICATION_ISSUED,
                eventId, TENANT, recipient, Map.of(
                        "recipientId", recipient.value(),
                        "action", "COMMENT",
                        "targetId", target.value(),
                        "contentId", content.value(),
                        "scopedIdempotencyKey",
                        recipient.value() + ":" + actor.value() + ":COMMENT:" + target.value()));

        InboxConsumerTemplate.Result result = consume("feige.v2.notify.queue", "notification.issued",
                social::handleNotificationIssued, envelope);

        assertThat(result).isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        assertThat(wiring.facts.rows).hasSize(1);
        NotificationFact fact = wiring.facts.rows.values().iterator().next();
        assertThat(fact.recipientId()).isEqualTo(recipient);
        assertThat(fact.tenantId()).isEqualTo(TENANT);
        // 操作者从 scopedIdempotencyKey 解析：幂等键不可把不同 actor 合并
        assertThat(fact.dedupeKey())
                .isEqualTo(actor.value() + ":COMMENT:-:" + target.value());
        assertThat(fact.kind()).isEqualTo("SOCIAL_COMMENT");
        assertThat(fact.title()).isEqualTo("你的内容收到了新评论");
        assertThat(fact.targetId()).isEqualTo(target);
        assertThat(fact.route()).isEqualTo("/v2/pages/content-detail/index?id=" + content.value());
        assertThat(fact.sourceEventId()).isEqualTo(eventId);
        assertThat(fact.masked()).isFalse();
        // 请求渠道只有 WEBSOCKET：消费侧不代用户决定短信/推送
        assertThat(wiring.websocket.sent).hasSize(1);
        assertThat(wiring.websocket.sent.get(0).channel())
                .isEqualTo(com.feige.v2.platform.notification.NotificationDelivery.Channel.WEBSOCKET);
        assertThat(wiring.websocket.sent.get(0).title()).isEqualTo("你的内容收到了新评论");
    }

    @Test
    void issuedDiscussionRouteReachesDeliveryWithTheSamePostRootAndComment() {
        PublicId recipient = PublicId.random();
        PublicId actor = PublicId.random();
        PublicId target = PublicId.random();
        PublicId post = PublicId.random();
        PublicId root = PublicId.random();
        String route = "/v2/pages/content-detail/index?id=" + post.value() + "&rootCommentId=" + root.value()
                + "&commentId=" + target.value();
        var envelope = EventConsumerTestSupport.envelope(EventKind.NOTIFICATION_ISSUED, PublicId.random().value(),
                TENANT, recipient, Map.of("recipientId", recipient.value(), "action", "REPLY", "targetId", target.value(),
                "contentId", post.value(), "route", route, "scopedIdempotencyKey",
                recipient.value() + ":" + actor.value() + ":REPLY:" + target.value()));
        assertThat(consume("feige.v2.notify.queue", "notification.issued", social::handleNotificationIssued, envelope))
                .isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        assertThat(wiring.facts.rows.values()).singleElement().satisfies(fact -> assertThat(fact.route()).isEqualTo(route));
        assertThat(wiring.websocket.sent).singleElement().satisfies(frame -> assertThat(frame.route()).isEqualTo(route));
    }

    @Test
    @DisplayName("system 操作者的 issued 事件：幂等键退化为 system 段且仍可去重")
    void systemActorFallsBackToSystemSegment() {
        PublicId recipient = PublicId.random();
        PublicId target = PublicId.random();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.NOTIFICATION_ISSUED,
                PublicId.random().value(), TENANT, recipient, Map.of(
                        "recipientId", recipient.value(),
                        "action", "SYSTEM",
                        "targetId", target.value(),
                        "scopedIdempotencyKey",
                        recipient.value() + ":system:SYSTEM:" + target.value()));

        InboxConsumerTemplate.Result first = consume("feige.v2.notify.queue", "notification.issued",
                social::handleNotificationIssued, envelope);

        assertThat(first).isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        assertThat(wiring.facts.rows.values().iterator().next().dedupeKey())
                .isEqualTo("system:SYSTEM:-:" + target.value());
    }

    @Test
    @DisplayName("逐消息 DM 仍消费通知事件，但不复制到平台通知 WS 通道")
    void perMessageDirectMessageEventsDoNotCreateDuplicatePlatformNotifications() {
        PublicId recipient = PublicId.random();
        PublicId actor = PublicId.random();
        PublicId conversation = PublicId.random();
        // 保留键形状校验，确保旧事件能被正常确认；消息正文与到达由独立的 DM 实时投递路径负责。
        String keyOne = Notification.scopeOf(recipient, actor, Notification.NotificationAction.DIRECT_MESSAGE,
                conversation, PublicId.random().value());
        String keyTwo = Notification.scopeOf(recipient, actor, Notification.NotificationAction.DIRECT_MESSAGE,
                conversation, PublicId.random().value());

        for (String key : List.of(keyOne, keyTwo)) {
            DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.NOTIFICATION_ISSUED,
                    PublicId.random().value(), TENANT, recipient, Map.of(
                            "recipientId", recipient.value(),
                            "action", "DIRECT_MESSAGE",
                            "targetId", conversation.value(),
                            "scopedIdempotencyKey", key));
            assertThat(consume("feige.v2.notify.queue", "notification.issued",
                    social::handleNotificationIssued, envelope))
                    .as("DM 通知事件应确认，不进入重复的平台通知投递")
                    .isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        }

        assertThat(wiring.facts.rows).as("DM 的通知事实仍留在 social 域，不复制平台 Inbox 事实").isEmpty();
        assertThat(wiring.websocket.sent).as("DM 到达只走带会话权限复核的实时投递").isEmpty();
    }

    @Test
    @DisplayName("历史 4 段 DM 键（无令牌）仍确认消费且不复制平台通知")
    void legacyFourSegmentDirectMessageKeyIsAcknowledgedWithoutDuplicatePlatformNotification() {
        PublicId recipient = PublicId.random();
        PublicId actor = PublicId.random();
        PublicId conversation = PublicId.random();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.NOTIFICATION_ISSUED,
                PublicId.random().value(), TENANT, recipient, Map.of(
                        "recipientId", recipient.value(),
                        "action", "DIRECT_MESSAGE",
                        "targetId", conversation.value(),
                        "scopedIdempotencyKey",
                        Notification.scopeOf(recipient, actor, Notification.NotificationAction.DIRECT_MESSAGE,
                                conversation)));

        assertThat(consume("feige.v2.notify.queue", "notification.issued",
                social::handleNotificationIssued, envelope)).isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        assertThat(wiring.facts.rows).isEmpty();
    }

    @Test
    @DisplayName("缺 recipientId：VALIDATION_FAILED 显式死信，不重试不落事实")
    void missingRecipientGoesDead() {
        PublicId actor = PublicId.random();
        PublicId target = PublicId.random();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.NOTIFICATION_ISSUED,
                PublicId.random().value(), TENANT, target, Map.of(
                        "action", "LIKE",
                        "targetId", target.value(),
                        "scopedIdempotencyKey", actor.value() + ":LIKE:" + target.value()));

        InboxConsumerTemplate.Result result = consume("feige.v2.notify.queue", "notification.issued",
                social::handleNotificationIssued, envelope);

        assertThat(result).isEqualTo(InboxConsumerTemplate.Result.DEAD);
        assertThat(deadLetters.rows).hasSize(1);
        assertThat(deadLetters.rows.get(0).errorClass()).isEqualTo(V2Exception.class.getSimpleName());
        assertThat(wiring.facts.rows).isEmpty();
        assertThat(wiring.websocket.sent).isEmpty();
    }

    @Test
    @DisplayName("幂等键与负载事实不一致：契约漂移进死信，绝不错认操作者")
    void mismatchedScopedKeyGoesDead() {
        PublicId recipient = PublicId.random();
        PublicId actor = PublicId.random();
        PublicId otherActor = PublicId.random();
        PublicId target = PublicId.random();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.NOTIFICATION_ISSUED,
                PublicId.random().value(), TENANT, recipient, Map.of(
                        "recipientId", recipient.value(),
                        "action", "LIKE",
                        "targetId", target.value(),
                        "scopedIdempotencyKey",
                        // 键里是 otherActor，负载没有 actor 字段可对照——格式校验靠自洽性
                        recipient.value() + ":" + actor.value() + ":LIKE:"
                                + otherActor.value()));

        InboxConsumerTemplate.Result result = consume("feige.v2.notify.queue", "notification.issued",
                social::handleNotificationIssued, envelope);

        assertThat(result).isEqualTo(InboxConsumerTemplate.Result.DEAD);
        assertThat(wiring.facts.rows).isEmpty();
    }

    @Test
    @DisplayName("白名单外动作：死信而不是编一条通知")
    void unknownActionGoesDead() {
        PublicId recipient = PublicId.random();
        PublicId actor = PublicId.random();
        PublicId target = PublicId.random();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.NOTIFICATION_ISSUED,
                PublicId.random().value(), TENANT, recipient, Map.of(
                        "recipientId", recipient.value(),
                        "action", "SUPER_LIKE",
                        "targetId", target.value(),
                        "scopedIdempotencyKey",
                        recipient.value() + ":" + actor.value() + ":SUPER_LIKE:" + target.value()));

        InboxConsumerTemplate.Result result = consume("feige.v2.notify.queue", "notification.issued",
                social::handleNotificationIssued, envelope);

        assertThat(result).isEqualTo(InboxConsumerTemplate.Result.DEAD);
        assertThat(wiring.facts.rows).isEmpty();
    }

    @Test
    @DisplayName("消费侧白名单与 social 的 NotificationAction 不得漂移：每个动作都真能消费成")
    void everySocialActionIsConsumable() {
        // KNOWN_ACTIONS 是 social 枚举的镜像（platform 禁止 import social，见 handler 类注释）。
        // 镜像只能靠这种"遍历真枚举"的用例兜住：social 加一个动作而这里没跟上时，
        // 那条动作的每一条通知都会在运行时被判成契约漂移 → 死信，而编译与既有单测全都还是绿的。
        for (Notification.NotificationAction action : Notification.NotificationAction.values()) {
            PublicId recipient = PublicId.random();
            PublicId actor = PublicId.random();
            PublicId target = PublicId.random();
            DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.NOTIFICATION_ISSUED,
                    PublicId.random().value(), TENANT, recipient, Map.of(
                            "recipientId", recipient.value(),
                            "action", action.name(),
                            "targetId", target.value(),
                            "scopedIdempotencyKey",
                            recipient.value() + ":" + actor.value() + ":" + action.name() + ":" + target.value()));

            assertThat(consume("feige.v2.notify.queue", "notification.issued",
                    social::handleNotificationIssued, envelope))
                    .as("social 侧动作 %s 在消费侧没有对应白名单条目：上线后这类通知会整批死信", action)
                    .isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        }
        assertThat(wiring.facts.rows).as("除由 DM 专用投递处理的 DIRECT_MESSAGE 外，其余动作各落一条平台事实")
                .hasSize(Notification.NotificationAction.values().length - 1);
    }

    @Test
    @DisplayName("同一 issued 事件重投：Inbox 判重只落 1 条事实、只触达 1 次渠道")
    void duplicateEventIsNotifiedOnce() {
        PublicId recipient = PublicId.random();
        PublicId actor = PublicId.random();
        PublicId target = PublicId.random();
        String eventId = PublicId.random().value();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.NOTIFICATION_ISSUED,
                eventId, TENANT, recipient, Map.of(
                        "recipientId", recipient.value(),
                        "action", "FOLLOW",
                        "targetId", target.value(),
                        "scopedIdempotencyKey",
                        recipient.value() + ":" + actor.value() + ":FOLLOW:" + target.value()));

        InboxConsumerTemplate.Result first = consume("feige.v2.notify.queue", "notification.issued",
                social::handleNotificationIssued, envelope);
        InboxConsumerTemplate.Result second = consume("feige.v2.notify.queue", "notification.issued",
                social::handleNotificationIssued, envelope);

        assertThat(first).isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        assertThat(second).isEqualTo(InboxConsumerTemplate.Result.DUPLICATE);
        assertThat(wiring.facts.rows).hasSize(1);
        assertThat(wiring.websocket.sent).hasSize(1);
    }

    @Test
    @DisplayName("处理器自身可重入：业务成功后 Inbox 落库前崩溃，重跑命中事实唯一键")
    void handlerIsReentrantOnBusinessKey() {
        PublicId recipient = PublicId.random();
        PublicId actor = PublicId.random();
        PublicId target = PublicId.random();
        String eventId = PublicId.random().value();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.NOTIFICATION_ISSUED,
                eventId, TENANT, recipient, Map.of(
                        "recipientId", recipient.value(),
                        "action", "MENTION",
                        "targetId", target.value(),
                        "scopedIdempotencyKey",
                        recipient.value() + ":" + actor.value() + ":MENTION:" + target.value()));

        String firstSummary = social.handleNotificationIssued(envelope);
        String secondSummary = social.handleNotificationIssued(envelope);

        assertThat(firstSummary).startsWith("notification-issued:SENT");
        assertThat(secondSummary).startsWith("notification-issued:DUPLICATE");
        assertThat(wiring.facts.rows).hasSize(1);
        assertThat(wiring.facts.duplicates).isEqualTo(1);
        // 渠道触达也只发生一次：第二次在渠道选择前就被幂等拦截
        assertThat(wiring.websocket.sent).hasSize(1);
    }

    @Test
    @DisplayName("缺 tenantId 的信封：死信（通知事实行 tenant_id NOT NULL）")
    void missingTenantGoesDead() {
        PublicId recipient = PublicId.random();
        PublicId actor = PublicId.random();
        PublicId target = PublicId.random();
        // tenantId=0 触发 requireTenant 的守卫
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.NOTIFICATION_ISSUED,
                PublicId.random().value(), 0L, recipient, Map.of(
                        "recipientId", recipient.value(),
                        "action", "LIKE",
                        "targetId", target.value(),
                        "scopedIdempotencyKey",
                        recipient.value() + ":" + actor.value() + ":LIKE:" + target.value()));

        InboxConsumerTemplate.Result result = consume("feige.v2.notify.queue", "notification.issued",
                social::handleNotificationIssued, envelope);

        assertThat(result).isEqualTo(InboxConsumerTemplate.Result.DEAD);
        assertThat(wiring.facts.rows).isEmpty();
    }

    // ----------------------------------------------------- 交易状态 → 订单通知

    @Test
    @DisplayName("secondhand.shipped：买家收发货通知，操作者是卖家，正文带快递单号")
    void shippedNotifiesBuyer() {
        PublicId orderId = PublicId.random();
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.SECONDHAND_SHIPPED,
                PublicId.random().value(), TENANT, orderId, Map.of(
                        "orderId", orderId.value(),
                        "buyerId", buyer.value(),
                        "sellerId", seller.value(),
                        "trackingNo", "SF123456789"));

        InboxConsumerTemplate.Result result = consume("feige.v2.trade.queue", "secondhand.shipped",
                trade::onSecondhandShipped, envelope);

        assertThat(result).isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        assertThat(wiring.facts.rows).hasSize(1);
        NotificationFact fact = wiring.facts.rows.values().iterator().next();
        assertThat(fact.recipientId()).isEqualTo(buyer);
        assertThat(fact.dedupeKey())
                .isEqualTo(seller.value() + ":SECONDHAND_SHIPPED:secondhand_order:" + orderId.value());
        assertThat(fact.kind()).isEqualTo(TradeOrderNotificationHandler.KIND_TRADE_ORDER);
        assertThat(fact.title()).isEqualTo("您的二手订单已发货");
        assertThat(fact.body()).isEqualTo("快递单号：SF123456789");
        assertThat(wiring.websocket.sent).hasSize(1);
    }

    @Test
    @DisplayName("secondhand.completed：卖家收完成通知，操作者是买家，正文带解冻金额")
    void completedNotifiesSeller() {
        PublicId orderId = PublicId.random();
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.SECONDHAND_COMPLETED,
                PublicId.random().value(), TENANT, orderId, Map.of(
                        "orderId", orderId.value(),
                        "buyerId", buyer.value(),
                        "sellerId", seller.value(),
                        "heldMinor", 1250L));

        InboxConsumerTemplate.Result result = consume("feige.v2.trade.queue", "secondhand.completed",
                trade::onSecondhandCompleted, envelope);

        assertThat(result).isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        NotificationFact fact = wiring.facts.rows.values().iterator().next();
        assertThat(fact.recipientId()).isEqualTo(seller);
        assertThat(fact.dedupeKey())
                .isEqualTo(buyer.value() + ":SECONDHAND_COMPLETED:secondhand_order:" + orderId.value());
        assertThat(fact.title()).isEqualTo("订单已完成，货款待结算");
        assertThat(fact.body()).isEqualTo("解冻货款 1250 分");
    }

    @Test
    @DisplayName("secondhand.refundFinal：买家收退款终态通知，操作者为 system")
    void refundFinalNotifiesBuyerWithSystemActor() {
        PublicId orderId = PublicId.random();
        PublicId buyer = PublicId.random();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.SECONDHAND_REFUND_FINAL,
                PublicId.random().value(), TENANT, orderId, Map.of(
                        "orderId", orderId.value(),
                        "buyerId", buyer.value(),
                        "paymentState", "REFUNDED",
                        "refundedMinor", 800L));

        InboxConsumerTemplate.Result result = consume("feige.v2.trade.queue", "secondhand.refundFinal",
                trade::onSecondhandRefundFinal, envelope);

        assertThat(result).isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        NotificationFact fact = wiring.facts.rows.values().iterator().next();
        assertThat(fact.recipientId()).isEqualTo(buyer);
        assertThat(fact.dedupeKey())
                .isEqualTo("system:SECONDHAND_REFUND_FINAL:secondhand_order:" + orderId.value());
        assertThat(fact.body()).isEqualTo("退款金额 800 分，状态：REFUNDED");
    }

    @Test
    @DisplayName("errand.accepted：发布人收接单通知，操作者是骑手")
    void errandAcceptedNotifiesPublisher() {
        PublicId orderId = PublicId.random();
        PublicId rider = PublicId.random();
        PublicId publisher = PublicId.random();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.ERRAND_ACCEPTED,
                PublicId.random().value(), TENANT, orderId, Map.of(
                        "orderId", orderId.value(),
                        "riderId", rider.value(),
                        "publisherId", publisher.value(),
                        "tenantId", TENANT));

        InboxConsumerTemplate.Result result = consume("feige.v2.trade.queue", "errand.accepted",
                trade::onErrandAccepted, envelope);

        assertThat(result).isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        NotificationFact fact = wiring.facts.rows.values().iterator().next();
        assertThat(fact.recipientId()).isEqualTo(publisher);
        assertThat(fact.dedupeKey())
                .isEqualTo(rider.value() + ":ERRAND_ACCEPTED:errand_order:" + orderId.value());
        assertThat(fact.title()).isEqualTo("你的跑腿订单已被接单");
    }

    @Test
    @DisplayName("errand.riderApproved：认证通过只通知骑手本人并落认证页")
    void errandRiderApprovedNotifiesRider() {
        PublicId rider = PublicId.random();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.ERRAND_RIDER_APPROVED,
                PublicId.random().value(), TENANT, rider, Map.of("tenantId", TENANT));

        InboxConsumerTemplate.Result result = consume("feige.v2.trade.queue", "errand.riderApproved",
                trade::onRiderApproved, envelope);

        assertThat(result).isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        assertThat(wiring.facts.rows).hasSize(1);
        NotificationFact fact = wiring.facts.rows.values().iterator().next();
        assertThat(fact.recipientId()).isEqualTo(rider);
        assertThat(fact.tenantId()).isEqualTo(TENANT);
        assertThat(fact.kind()).isEqualTo(TradeOrderNotificationHandler.KIND_RIDER_CERT);
        assertThat(fact.title()).isEqualTo("骑手认证已通过");
        assertThat(fact.route()).isEqualTo("/v2/pages-trade/rider-onboarding/index");
        assertThat(wiring.websocket.sent).singleElement().satisfies(frame -> {
            assertThat(frame.recipientId()).isEqualTo(rider);
            assertThat(frame.route()).isEqualTo("/v2/pages-trade/rider-onboarding/index");
        });
    }

    @Test
    @DisplayName("errand.riderDenied：认证驳回只通知骑手本人并携带驳回原因")
    void errandRiderDeniedNotifiesRiderWithReason() {
        PublicId rider = PublicId.random();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.ERRAND_RIDER_DENIED,
                PublicId.random().value(), TENANT, rider, Map.of("reason", "证件照片不清晰", "tenantId", TENANT));

        InboxConsumerTemplate.Result result = consume("feige.v2.trade.queue", "errand.riderDenied",
                trade::onRiderDenied, envelope);

        assertThat(result).isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        assertThat(wiring.facts.rows).hasSize(1);
        NotificationFact fact = wiring.facts.rows.values().iterator().next();
        assertThat(fact.recipientId()).isEqualTo(rider);
        assertThat(fact.tenantId()).isEqualTo(TENANT);
        assertThat(fact.kind()).isEqualTo(TradeOrderNotificationHandler.KIND_RIDER_CERT);
        assertThat(fact.title()).isEqualTo("骑手认证未通过");
        assertThat(fact.body()).contains("证件照片不清晰");
        assertThat(fact.route()).isEqualTo("/v2/pages-trade/rider-onboarding/index");
        assertThat(wiring.websocket.sent).singleElement().satisfies(frame -> {
            assertThat(frame.recipientId()).isEqualTo(rider);
            assertThat(frame.route()).isEqualTo("/v2/pages-trade/rider-onboarding/index");
        });
    }

    @Test
    @DisplayName("errand.riderInvited：被邀骑手收「有人点名请你接单」，按邀约轮次去重")
    void errandRiderInvitedNotifiesRider() {
        PublicId orderId = PublicId.random();
        PublicId rider = PublicId.random();
        PublicId inviteId = PublicId.random();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.ERRAND_RIDER_INVITED,
                PublicId.random().value(), TENANT, orderId, Map.of(
                        "orderId", orderId.value(),
                        "riderId", rider.value(),
                        "inviteId", inviteId.value(),
                        "orderNo", "E202611110001",
                        "ttlMinutes", "360",
                        "tenantId", TENANT));

        InboxConsumerTemplate.Result result = consume("feige.v2.trade.queue", "errand.riderInvited",
                trade::onErrandRiderInvited, envelope);

        assertThat(result).isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        NotificationFact fact = wiring.facts.rows.values().iterator().next();
        assertThat(fact.recipientId()).isEqualTo(rider);
        // actor 为空 → system 段：换哪个管理员来邀，同一单同一骑手都只留一条事实（不重复打扰）
        assertThat(fact.dedupeKey())
                .isEqualTo("system:ERRAND_RIDER_INVITED:errand_order:" + orderId.value() + ":" + envelope.eventId());
        assertThat(fact.kind()).isEqualTo(TradeOrderNotificationHandler.KIND_ERRAND_RIDER_INVITE);
        assertThat(fact.title()).isEqualTo("有人点名请你接单");
        assertThat(fact.body()).contains("E202611110001").contains("360");
        assertThat(fact.route()).isEqualTo("/v2/pages-trade/rider-invites/index");
        // 接通知：同一份事实必须真的扇到 WS（App 红点/实时帧），不是只落库——
        // 渠道载荷要带 notificationId 与 route，小程序 realtime-notify 靠 notificationId 认帧、靠 route 跳页。
        assertThat(wiring.websocket.sent).hasSize(1);
        com.feige.v2.platform.notification.NotificationDelivery ws = wiring.websocket.sent.get(0);
        assertThat(ws.notificationId()).isEqualTo(fact.id());
        assertThat(ws.recipientId()).isEqualTo(rider);
        assertThat(ws.kind()).isEqualTo(TradeOrderNotificationHandler.KIND_ERRAND_RIDER_INVITE);
        assertThat(ws.route()).isEqualTo("/v2/pages-trade/rider-invites/index");
    }

    @Test
    @DisplayName("同一单同一骑手重邀用新事件键提醒新一轮，同轮重放仍合并为一条通知")
    void errandRiderReinviteCreatesOneNotificationPerAttempt() {
        PublicId orderId = PublicId.random();
        PublicId rider = PublicId.random();
        PublicId inviteId = PublicId.random();
        DomainEventEnvelope<?> first = invitedEnvelope(orderId, rider, inviteId, PublicId.random());
        DomainEventEnvelope<?> reissued = invitedEnvelope(orderId, rider, inviteId, PublicId.random());

        consume("feige.v2.trade.queue", "errand.riderInvited", trade::onErrandRiderInvited, first);
        consume("feige.v2.trade.queue", "errand.riderInvited", trade::onErrandRiderInvited, first);
        consume("feige.v2.trade.queue", "errand.riderInvited", trade::onErrandRiderInvited, reissued);

        assertThat(wiring.facts.rows).hasSize(2);
        assertThat(wiring.facts.rows.values()).extracting(NotificationFact::dedupeKey)
                .contains("system:ERRAND_RIDER_INVITED:errand_order:" + orderId.value() + ":" + first.eventId(),
                        "system:ERRAND_RIDER_INVITED:errand_order:" + orderId.value() + ":" + reissued.eventId());
        assertThat(wiring.websocket.sent).hasSize(2);
    }

    private static DomainEventEnvelope<?> invitedEnvelope(PublicId orderId, PublicId rider, PublicId inviteId,
                                                           PublicId eventId) {
        return EventConsumerTestSupport.envelope(EventKind.ERRAND_RIDER_INVITED, eventId.value(), TENANT, orderId,
                Map.of("orderId", orderId.value(), "riderId", rider.value(), "inviteId", inviteId.value(),
                        "orderNo", "E202611110001", "ttlMinutes", "360", "tenantId", TENANT));
    }

    @Test
    @DisplayName("errand.riderInvited 缺 riderId：死信，不落半条事实")
    void errandRiderInvitedMissingRiderGoesDead() {
        PublicId orderId = PublicId.random();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.ERRAND_RIDER_INVITED,
                PublicId.random().value(), TENANT, orderId, Map.of(
                        "orderId", orderId.value(),
                        "tenantId", TENANT));

        InboxConsumerTemplate.Result result = consume("feige.v2.trade.queue", "errand.riderInvited",
                trade::onErrandRiderInvited, envelope);

        assertThat(result).isEqualTo(InboxConsumerTemplate.Result.DEAD);
        assertThat(wiring.facts.rows).isEmpty();
    }

    @Test
    @DisplayName("secondhand.shipped 缺 buyerId：死信，不落半条事实")
    void shippedMissingBuyerGoesDead() {
        PublicId orderId = PublicId.random();
        PublicId seller = PublicId.random();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.SECONDHAND_SHIPPED,
                PublicId.random().value(), TENANT, orderId, Map.of(
                        "orderId", orderId.value(),
                        "sellerId", seller.value()));

        InboxConsumerTemplate.Result result = consume("feige.v2.trade.queue", "secondhand.shipped",
                trade::onSecondhandShipped, envelope);

        assertThat(result).isEqualTo(InboxConsumerTemplate.Result.DEAD);
        assertThat(deadLetters.rows).hasSize(1);
        assertThat(wiring.facts.rows).isEmpty();
    }

    @Test
    @DisplayName("负载里 buyerId 不是 PublicId：死信（PublicId 只收 UUIDv7）")
    void malformedBuyerIdGoesDead() {
        PublicId orderId = PublicId.random();
        PublicId seller = PublicId.random();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.SECONDHAND_SHIPPED,
                PublicId.random().value(), TENANT, orderId, Map.of(
                        "orderId", orderId.value(),
                        "buyerId", "not-a-uuid",
                        "sellerId", seller.value()));

        InboxConsumerTemplate.Result result = consume("feige.v2.trade.queue", "secondhand.shipped",
                trade::onSecondhandShipped, envelope);

        assertThat(result).isEqualTo(InboxConsumerTemplate.Result.DEAD);
        assertThat(wiring.facts.rows).isEmpty();
    }

    @Test
    @DisplayName("同订单重放 completed：只通知一次（Inbox + 事实唯一键双保险）")
    void completedReplayNotifiesOnce() {
        PublicId orderId = PublicId.random();
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        String eventId = PublicId.random().value();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.SECONDHAND_COMPLETED,
                eventId, TENANT, orderId, Map.of(
                        "orderId", orderId.value(),
                        "buyerId", buyer.value(),
                        "sellerId", seller.value(),
                        "heldMinor", 100L));

        InboxConsumerTemplate.Result first = consume("feige.v2.trade.queue", "secondhand.completed",
                trade::onSecondhandCompleted, envelope);
        InboxConsumerTemplate.Result second = consume("feige.v2.trade.queue", "secondhand.completed",
                trade::onSecondhandCompleted, envelope);

        assertThat(first).isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        assertThat(second).isEqualTo(InboxConsumerTemplate.Result.DUPLICATE);
        assertThat(wiring.facts.rows).hasSize(1);
        assertThat(wiring.websocket.sent).hasSize(1);
    }

    @Test
    @DisplayName("被退订的 SOCIAL 类型：无任何副作用（无事实无渠道），事件仍按已处理收敛")
    void mutedPreferenceIsSuppressedButProcessed() {
        PublicId recipient = PublicId.random();
        PublicId actor = PublicId.random();
        PublicId target = PublicId.random();
        wiring.preferences.mutedKinds.add(SocialNotificationEventHandler.KIND);
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.NOTIFICATION_ISSUED,
                PublicId.random().value(), TENANT, recipient, Map.of(
                        "recipientId", recipient.value(),
                        "action", "LIKE",
                        "targetId", target.value(),
                        "scopedIdempotencyKey",
                        recipient.value() + ":" + actor.value() + ":LIKE:" + target.value()));

        InboxConsumerTemplate.Result result = consume("feige.v2.notify.queue", "notification.issued",
                social::handleNotificationIssued, envelope);

        assertThat(result).isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        assertThat(wiring.facts.rows).isEmpty();
        assertThat(wiring.websocket.sent).isEmpty();
    }

    @Test
    @DisplayName("登记表只登记确有处理器支撑的业务 (队列, 事件类型)")
    void registryRegistersExactlyTheImplementedPairs() {
        StatsCounterEventHandler stats = new StatsCounterEventHandler(
                new EventConsumerTestSupport.FakeStatsCounters());
        TradePaymentEventHandler payment = new TradePaymentEventHandler(new TradePaymentEventHandlerTest.FakePaymentQuery(),
                notice -> null, notice -> null, notice -> null, notice -> null, notice -> null,
                org.mockito.Mockito.mock(com.feige.v2.money.application.RefundApplicationService.class),
                com.feige.v2.kernel.tx.UnitOfWork.passthrough());
        com.feige.v2.bootstrap.event.AccessPolicyChangeHandler accessPolicy =
                new com.feige.v2.bootstrap.event.AccessPolicyChangeHandler(
                        org.mockito.Mockito.mock(com.feige.v2.content.application.ContentApplicationService.class));
        ContentReviewNotificationHandler contentReview = new ContentReviewNotificationHandler(
                org.mockito.Mockito.mock(com.feige.v2.content.port.ContentRepository.class), service);
        com.feige.v2.bootstrap.event.ContentModerationNotificationHandler contentModeration =
                new com.feige.v2.bootstrap.event.ContentModerationNotificationHandler(
                        org.mockito.Mockito.mock(com.feige.v2.content.port.ContentRepository.class), service);
        com.feige.v2.content.application.ContentApplicationService contentCache =
                org.mockito.Mockito.mock(com.feige.v2.content.application.ContentApplicationService.class);
        PublicId verificationAccount = PublicId.random();
        org.mockito.Mockito.when(contentCache.invalidateForViewer(eq(TENANT), eq(verificationAccount),
                        eq(com.feige.v2.content.application.ContentCacheKeyFactory.ViewerClass.PENDING), eq(List.of())))
                .thenReturn(List.of("v2:content:7:1:PENDING:detail:post"));
        com.feige.v2.bootstrap.event.StudentVerificationChangeHandler studentVerification =
                new com.feige.v2.bootstrap.event.StudentVerificationChangeHandler(contentCache);
        InboxEventDispatcher.Registry registry = new com.feige.v2.bootstrap.config.V2EventBusinessHandlerConfiguration()
                .businessEventConsumerRegistry(social, trade, payment, new SearchIndexMirrorHandler(
                        new EventConsumerTestSupport.FakeMirror(), new EventConsumerTestSupport.FakeSearchPort(),
                        "alias"), stats, accessPolicy, contentReview, contentModeration, studentVerification,
                        org.mockito.Mockito.mock(com.feige.v2.bootstrap.event.AnnouncementPublishedNotificationHandler.class));

        assertThat(registry.registeredEventTypes("feige.v2.notify.queue"))
                .containsExactly("notification.issued", "content.reviewed", "content.moderated",
                        "announcement.published");
        assertThat(registry.registeredEventTypes("feige.v2.money.queue")).containsExactly(
                "payment.succeeded", "refund.succeeded");
        assertThat(registry.registeredEventTypes("feige.v2.trade.queue")).containsExactly(
                "secondhand.shipped", "secondhand.completed", "secondhand.refundFinal", "errand.accepted",
                "errand.riderApproved", "errand.riderDenied", "errand.riderInvited");
        // accessPolicy.changed（策略版本变更 → 内容侧失效/重索引）登记后 search 队列共 5 种事件
        assertThat(registry.registeredEventTypes("feige.v2.search.queue")).containsExactly(
                "search.indexUpsert", "search.indexDelete", "content.published", "content.stateChanged",
                "accessPolicy.changed");
        assertThat(registry.registeredEventTypes("feige.v2.stats.queue")).containsExactly("stats.counterIncremented");
        assertThat(registry.registeredEventTypes("feige.v2.cache.queue"))
                .containsExactly("studentVerification.changed");
        DomainEventEnvelope<?> verificationChanged = EventConsumerTestSupport.envelope(
                EventKind.STUDENT_VERIFICATION_CHANGED, PublicId.random().value(), TENANT, PublicId.random(), Map.of(
                        "accountId", verificationAccount.value(), "schoolId", TENANT,
                        "previousStatus", "PENDING", "status", "VERIFIED", "policyVersion", 1L));
        assertThat(registry.build(template).consume(new InboxEventDispatcher.DecodedEvent(
                EventKind.STUDENT_VERIFICATION_CHANGED.queueName(), verificationChanged,
                EventConsumerTestSupport.payloadHash(verificationChanged))))
                .isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        org.mockito.Mockito.verify(contentCache).invalidateForViewer(eq(TENANT), eq(verificationAccount),
                eq(com.feige.v2.content.application.ContentCacheKeyFactory.ViewerClass.PENDING), eq(List.of()));
        PublicId orderId = PublicId.random();
        DomainEventEnvelope<?> completed = EventConsumerTestSupport.envelope(EventKind.SECONDHAND_COMPLETED,
                PublicId.random().value(), TENANT, orderId, Map.of(
                        "orderId", orderId.value(), "buyerId", PublicId.random().value(),
                        "sellerId", PublicId.random().value(), "heldMinor", 1250L));
        assertThat(registry.build(template).consume(new InboxEventDispatcher.DecodedEvent(
                EventKind.SECONDHAND_COMPLETED.queueName(), completed,
                EventConsumerTestSupport.payloadHash(completed))))
                .isEqualTo(InboxConsumerTemplate.Result.PROCESSED);
        assertThat(wiring.facts.rows).hasSize(1);
        // 其余保持不注册：chat.messageRouted(send 已同步投递,事件消费=重复投递)/reminder.due(无生产者)
        // ——WARN 继续点名；announcement.published 已于 2026-12-19 接入租户扇出；ai+job+cache 各自 Task 领域；
        // money 队列只接 payment.succeeded + refund.succeeded（AC-08 退款联动权益回收）；
        // payment.failed/requested/settlement.* 归资金 worker 领域，未接
        assertThat(registry.registeredEventTypes("feige.v2.ai.queue")).isEmpty();
        assertThat(registry.registeredEventTypes("feige.v2.job.queue")).isEmpty();
    }

    @Test
    @DisplayName("渠道失败被通知服务吞掉：站内事实照落，事件按已处理收敛，不进重试不死信")
    void channelFailureDoesNotBreakHandler() throws Exception {
        PublicId recipient = PublicId.random();
        PublicId actor = PublicId.random();
        PublicId target = PublicId.random();
        // 用一个投递即失败的渠道重开一套 wiring：渠道失败不得让事件进重试
        NotificationApplicationService failingChannelService =
                new NotificationApplicationService(wiring.facts, wiring.preferences,
                        new EventConsumerTestSupport.AccessNeverUsed(), new EventConsumerTestSupport.NoopJobs(),
                        wiring.clock, List.of(new com.feige.v2.platform.port.NotificationChannelGateway() {
                            @Override
                            public com.feige.v2.platform.notification.NotificationDelivery.Channel channel() {
                                return com.feige.v2.platform.notification.NotificationDelivery.Channel.WEBSOCKET;
                            }

                            @Override
                            public void deliver(com.feige.v2.platform.notification.NotificationDelivery delivery)
                                    throws com.feige.v2.platform.port.NotificationChannelGateway.ChannelException {
                                throw new com.feige.v2.platform.port.NotificationChannelGateway.ChannelException(
                                        "WS 网关不可用", true);
                            }
                        }));
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.NOTIFICATION_ISSUED,
                PublicId.random().value(), TENANT, recipient, Map.of(
                        "recipientId", recipient.value(),
                        "action", "LIKE",
                        "targetId", target.value(),
                        "scopedIdempotencyKey",
                        recipient.value() + ":" + actor.value() + ":LIKE:" + target.value()));

        String summary = new SocialNotificationEventHandler(failingChannelService)
                .handleNotificationIssued(envelope);

        assertThat(summary).startsWith("notification-issued:SENT");
        assertThat(wiring.facts.rows).hasSize(1);
        assertThat(deadLetters.rows).isEmpty();
    }
}
