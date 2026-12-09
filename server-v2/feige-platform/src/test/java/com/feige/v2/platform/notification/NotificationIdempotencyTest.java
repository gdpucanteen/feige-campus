package com.feige.v2.platform.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.TestDoubles;
import com.feige.v2.platform.jobs.DurableJobRunner;
import com.feige.v2.platform.port.NotificationChannelGateway;
import com.feige.v2.platform.port.NotificationPreferenceGateway;
import com.feige.v2.platform.port.V2PlatformTestFakes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Task 10 通知验收：稳定幂等键、不同 actor 不合并、渠道失败不阻塞、免打扰延后。
 */
@DisplayName("通知：渠道编排与幂等")
class NotificationIdempotencyTest {

    /** 固定在一个"北京时间 23:30"的时刻，正好落在 23:00~07:00 的免打扰窗口内。 */
    private static final Instant QUIET_MOMENT = Instant.parse("2026-06-01T15:30:00Z");
    private static final Instant ACTIVE_MOMENT = Instant.parse("2026-06-01T02:00:00Z");
    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");

    private final PublicId recipient = V2PlatformTestFakes.id();
    private final PublicId actorA = V2PlatformTestFakes.id();
    private final PublicId actorB = V2PlatformTestFakes.id();
    private final PublicId target = V2PlatformTestFakes.id();
    private final PublicId contentId = V2PlatformTestFakes.id();

    private V2PlatformTestFakes.FakeNotificationFacts facts;
    private V2PlatformTestFakes.FakePreferences preferences;
    private V2PlatformTestFakes.FakeAccessGateway access;
    private TestDoubles.InMemoryJobs jobs;
    private V2PlatformTestFakes.FakeChannel websocket;
    private V2PlatformTestFakes.FakeChannel sms;
    private V2PlatformTestFakes.FakeChannel wechatSubscribe;
    private V2PlatformTestFakes.FakeChannel wechatOfficial;
    private TimeProvider.MutableTimeProvider clock;
    private NotificationApplicationService service;

    @BeforeEach
    void setUp() {
        facts = new V2PlatformTestFakes.FakeNotificationFacts();
        preferences = new V2PlatformTestFakes.FakePreferences();
        access = new V2PlatformTestFakes.FakeAccessGateway();
        jobs = new TestDoubles.InMemoryJobs();
        clock = TimeProvider.mutable(ACTIVE_MOMENT);
        websocket = new V2PlatformTestFakes.FakeChannel(NotificationDelivery.Channel.WEBSOCKET);
        sms = new V2PlatformTestFakes.FakeChannel(NotificationDelivery.Channel.SMS);
        wechatSubscribe = new V2PlatformTestFakes.FakeChannel(NotificationDelivery.Channel.WECHAT_SUBSCRIBE);
        wechatOfficial = new V2PlatformTestFakes.FakeChannel(NotificationDelivery.Channel.WECHAT_OFFICIAL);
        service = new NotificationApplicationService(facts, preferences, access, jobs, clock,
                List.of(websocket, sms, wechatSubscribe, wechatOfficial));
        access.register(V2PlatformTestFakes.snapshot(contentId, V2PlatformTestFakes.SCHOOL_A,
                V2PlatformTestFakes.id(), VerificationStatus.VERIFIED, V2PlatformTestFakes.SCHOOL_A, false,
                ContentVisibilitySnapshot.Visibility.PUBLIC));
    }

    private NotificationApplicationService.NotificationCommand command(PublicId actorId, String action,
                                                                       String sourceEventId,
                                                                       EnumSet<NotificationDelivery.Channel> channels,
                                                                       PublicId notificationId) {
        ViewerAccess recipientViewer = new ViewerAccess(recipient, ActorRole.STUDENT,
                V2PlatformTestFakes.SCHOOL_A, VerificationStatus.UNVERIFIED, null,
                V2PlatformTestFakes.POLICY_VERSION);
        return new NotificationApplicationService.NotificationCommand(V2PlatformTestFakes.SCHOOL_A, recipient,
                actorId, action, "COMMENT_REPLY", "CONTENT", target, contentId, sourceEventId,
                "有人回复了你", "正文：快来看看", notificationId, recipientViewer, channels, "trace-1");
    }

    private static EnumSet<NotificationDelivery.Channel> allChannels() {
        return EnumSet.of(NotificationDelivery.Channel.WEBSOCKET, NotificationDelivery.Channel.SMS);
    }

    /** 带去重令牌的命令（论坛 P1-3 逐消息口径）：键尾多一段，其余与 {@link #command} 相同。 */
    private NotificationApplicationService.NotificationCommand command(PublicId actorId, String action,
                                                                       String sourceEventId,
                                                                       EnumSet<NotificationDelivery.Channel> channels,
                                                                       PublicId notificationId, String dedupeToken) {
        ViewerAccess recipientViewer = new ViewerAccess(recipient, ActorRole.STUDENT,
                V2PlatformTestFakes.SCHOOL_A, VerificationStatus.UNVERIFIED, null,
                V2PlatformTestFakes.POLICY_VERSION);
        return new NotificationApplicationService.NotificationCommand(V2PlatformTestFakes.SCHOOL_A, recipient,
                actorId, action, "SOCIAL", null, target, null, sourceEventId,
                "你收到一条新的私信", null, notificationId, recipientViewer, channels, "trace-1", dedupeToken);
    }

    @Test
    void schoolQuietHoursDeferOnlyOptionalSecondhandExternalDelivery() {
        clock.set(QUIET_MOMENT);
        Instant resume = Instant.parse("2026-06-01T23:00:00Z");
        service = new NotificationApplicationService(facts, preferences, access, jobs, clock,
                List.of(sms), (school, now) -> school == V2PlatformTestFakes.SCHOOL_A && now.isBefore(resume)
                        ? Optional.of(resume) : Optional.empty());
        var optional = EnumSet.of(NotificationDelivery.Channel.SMS);
        var delayed = service.notifyRecipient(new NotificationApplicationService.NotificationCommand(
                V2PlatformTestFakes.SCHOOL_A, recipient, actorA, "SECONDHAND_OPTIONAL_REMINDER",
                "secondhand.price.drop.subscribed", "LISTING", target, null, PublicId.random().value(),
                "降价提醒", "正文", null, null, optional, null));
        service.notifyRecipient(new NotificationApplicationService.NotificationCommand(
                V2PlatformTestFakes.SCHOOL_B, recipient, actorB, "SECONDHAND_OPTIONAL_REMINDER",
                "secondhand.sale.restock", "LISTING", target, null, PublicId.random().value(),
                "另一校提醒", "正文", null, null, optional, null));
        service.notifyRecipient(new NotificationApplicationService.NotificationCommand(
                V2PlatformTestFakes.SCHOOL_A, recipient, actorA, "secondhand.refund.approved",
                "TRADE_ORDER", "SECONDHAND_ORDER", target, null, PublicId.random().value(),
                "订单退款", "正文", null, null, optional, null));

        assertThat(facts.size()).isEqualTo(3);
        assertThat(sms.sent).extracting(NotificationDelivery::title).containsExactly("另一校提醒", "订单退款");
        String key = NotificationApplicationService.quietBusinessKey(delayed.notificationId(), List.of(NotificationDelivery.Channel.SMS));
        assertThat(jobs.findByBusinessKey(NotificationApplicationService.JOB_NOTIFY_QUIET, key)).isPresent();
        clock.set(resume);
        assertThat(service.releaseQuietHoursFromJob(key)).isEqualTo(1);
        assertThat(sms.sent).extracting(NotificationDelivery::title).containsExactly("另一校提醒", "订单退款", "降价提醒");
    }

    @Test
    void optionalReminderReleaseRechecksTheSchoolWindowAndUnsubscribe() {
        clock.set(QUIET_MOMENT);
        Instant firstEnd = Instant.parse("2026-06-01T23:00:00Z");
        Instant laterEnd = firstEnd.plusSeconds(3600);
        var resumeAt = new AtomicReference<>(firstEnd);
        service = new NotificationApplicationService(facts, preferences, access, jobs, clock,
                List.of(sms), (school, now) -> Optional.of(resumeAt.get()).filter(now::isBefore));
        var delayed = service.notifyRecipient(new NotificationApplicationService.NotificationCommand(
                V2PlatformTestFakes.SCHOOL_A, recipient, actorA, "SECONDHAND_OPTIONAL_REMINDER",
                "secondhand.campaign.started", "CAMPAIGN", target, null, PublicId.random().value(),
                "专题启动", "正文", null, null, EnumSet.of(NotificationDelivery.Channel.SMS), null));
        String quietKey = NotificationApplicationService.quietBusinessKey(delayed.notificationId(),
                List.of(NotificationDelivery.Channel.SMS));
        String retryKey = delayed.notificationId().value() + ":SMS";

        resumeAt.set(laterEnd);
        clock.set(firstEnd);
        assertThatThrownBy(() -> service.releaseQuietHoursFromJob(quietKey))
                .isInstanceOfSatisfying(DurableJobRunner.DeferUntil.class,
                        postponement -> assertThat(postponement.resumeAt()).isEqualTo(laterEnd));
        assertThatThrownBy(() -> service.retryFromJob(retryKey))
                .isInstanceOfSatisfying(DurableJobRunner.DeferUntil.class,
                        postponement -> assertThat(postponement.resumeAt()).isEqualTo(laterEnd));

        preferences.upsertMutedKinds(recipient, Set.of("secondhand.campaign.started"));
        clock.set(laterEnd);
        assertThat(service.releaseQuietHoursFromJob(quietKey)).isZero();
        assertThat(service.retryFromJob(retryKey)).isTrue();
        assertThat(sms.sent).isEmpty();
        assertThat(facts.size()).isOne();
    }

    @Test
    @DisplayName("同一事件重复投递只落 1 条事实")
    void duplicateEventProducesSingleFact() {
        String eventId = PublicId.random().value();
        NotificationApplicationService.NotificationOutcome first =
                service.notifyRecipient(command(actorA, "REPLY", eventId, allChannels(), null));
        NotificationApplicationService.NotificationOutcome second =
                service.notifyRecipient(command(actorA, "REPLY", eventId, allChannels(), PublicId.random()));
        NotificationApplicationService.NotificationOutcome third =
                service.notifyRecipient(command(actorA, "REPLY", eventId, allChannels(), PublicId.random()));

        assertThat(first.status()).isEqualTo(NotificationApplicationService.OutcomeStatus.SENT);
        assertThat(second.status()).isEqualTo(NotificationApplicationService.OutcomeStatus.DUPLICATE);
        assertThat(third.status()).isEqualTo(NotificationApplicationService.OutcomeStatus.DUPLICATE);
        assertThat(facts.size()).isEqualTo(1);
        assertThat(facts.duplicates).isEqualTo(2);
        assertThat(websocket.sent).as("重复事件不得再次触达渠道").hasSize(1);
        assertThat(sms.sent).hasSize(1);
    }

    @Test
    @DisplayName("不同 actor 做同一动作不合并：两条独立事实")
    void differentActorsAreNotMerged() {
        service.notifyRecipient(command(actorA, "LIKE", PublicId.random().value(), allChannels(), null));
        service.notifyRecipient(command(actorB, "LIKE", PublicId.random().value(), allChannels(), null));

        assertThat(facts.size()).isEqualTo(2);
        assertThat(facts.rows.keySet()).doesNotHaveDuplicates();
        String keyA = facts.rows.values().iterator().next().dedupeKey();
        String keyB = new java.util.ArrayList<>(facts.rows.values()).get(1).dedupeKey();
        assertThat(keyA).startsWith(actorA.value()).endsWith(target.value());
        assertThat(keyB).startsWith(actorB.value());
    }

    @Test
    @DisplayName("同一 actor 的不同动作不合并")
    void differentActionsAreNotMerged() {
        service.notifyRecipient(command(actorA, "LIKE", PublicId.random().value(), allChannels(), null));
        service.notifyRecipient(command(actorA, "REPLY", PublicId.random().value(), allChannels(), null));
        assertThat(facts.size()).isEqualTo(2);
    }

    @Test
    @DisplayName("用户退订二手降价提醒时不落该可选通知事实，也不投递渠道")
    void mutedSecondhandOptionalReminderIsSuppressed() {
        String kind = "secondhand.price.drop.subscribed";
        preferences.upsertMutedKinds(recipient, java.util.Set.of(kind));
        var viewer = new ViewerAccess(recipient, ActorRole.STUDENT, V2PlatformTestFakes.SCHOOL_A,
                VerificationStatus.UNVERIFIED, null, V2PlatformTestFakes.POLICY_VERSION);
        var mutedCommand = new NotificationApplicationService.NotificationCommand(
                V2PlatformTestFakes.SCHOOL_A, recipient, null, "SECONDHAND_OPTIONAL_REMINDER", kind,
                "listing", target, null, PublicId.random().value(), "商品已降价", "现在售价更低", null,
                viewer, java.util.Set.of(NotificationDelivery.Channel.WECHAT_SUBSCRIBE,
                        NotificationDelivery.Channel.WECHAT_OFFICIAL), "trace-secondhand", "subscription-1");

        var outcome = service.notifyRecipient(mutedCommand);

        assertThat(outcome.status()).isEqualTo(NotificationApplicationService.OutcomeStatus.SUPPRESSED);
        assertThat(facts.size()).isZero();
        assertThat(wechatSubscribe.sent).isEmpty();
        assertThat(wechatOfficial.sent).isEmpty();
    }

    @Test
    @DisplayName("用户退订校园专题开始提醒时不生成通知事实或渠道投递")
    void mutedCampaignStartReminderIsSuppressed() {
        String kind = "secondhand.campaign.started";
        preferences.upsertMutedKinds(recipient, java.util.Set.of(kind));
        var viewer = new ViewerAccess(recipient, ActorRole.STUDENT, V2PlatformTestFakes.SCHOOL_A,
                VerificationStatus.UNVERIFIED, null, V2PlatformTestFakes.POLICY_VERSION);
        var campaignReminder = new NotificationApplicationService.NotificationCommand(
                V2PlatformTestFakes.SCHOOL_A, recipient, null, "SECONDHAND_OPTIONAL_REMINDER", kind,
                "campaign", target, null, PublicId.random().value(), "专题开始了", "专题已开始", "/campaign",
                null, viewer, java.util.Set.of(NotificationDelivery.Channel.WECHAT_SUBSCRIBE,
                NotificationDelivery.Channel.WECHAT_OFFICIAL), "trace-campaign", "occurrence-1");

        var outcome = service.notifyRecipient(campaignReminder);

        assertThat(outcome.status()).isEqualTo(NotificationApplicationService.OutcomeStatus.SUPPRESSED);
        assertThat(facts.size()).isZero();
        assertThat(wechatSubscribe.sent).isEmpty();
        assertThat(wechatOfficial.sent).isEmpty();
    }

    @Test
    @DisplayName("退订二手可选提醒不会抑制 TRADE_ORDER 事务通知")
    void optionalReminderMutesDoNotSuppressTradeOrders() {
        preferences.upsertMutedKinds(recipient, java.util.Set.of(
                "secondhand.price.drop.subscribed", "secondhand.sale.restock", "TRADE_ORDER"));
        var viewer = new ViewerAccess(recipient, ActorRole.STUDENT, V2PlatformTestFakes.SCHOOL_A,
                VerificationStatus.UNVERIFIED, null, V2PlatformTestFakes.POLICY_VERSION);
        var transactionNotice = new NotificationApplicationService.NotificationCommand(
                V2PlatformTestFakes.SCHOOL_A, recipient, actorA, "SECONDHAND_SHIPPED", "TRADE_ORDER",
                "SECONDHAND_ORDER", target, null, PublicId.random().value(), "订单已发货", "请查看订单", null,
                viewer, java.util.Set.of(), "trace-order");

        var outcome = service.notifyRecipient(transactionNotice);

        assertThat(outcome.status()).isEqualTo(NotificationApplicationService.OutcomeStatus.IN_APP_ONLY);
        assertThat(facts.size()).isEqualTo(1);
    }

    @Test
    @DisplayName("二手可选提醒处于静默时保留站内事实并延迟所有请求渠道")
    void quietHoursDeferAllChannelsForSecondhandOptionalReminder() {
        clock.set(QUIET_MOMENT);
        preferences.put(recipient, new NotificationPreferenceGateway.Preference(recipient, java.util.Set.of(),
                LocalTime.of(23, 0), LocalTime.of(7, 0), BEIJING, false, false));
        var viewer = new ViewerAccess(recipient, ActorRole.STUDENT, V2PlatformTestFakes.SCHOOL_A,
                VerificationStatus.UNVERIFIED, null, V2PlatformTestFakes.POLICY_VERSION);
        var reminder = new NotificationApplicationService.NotificationCommand(
                V2PlatformTestFakes.SCHOOL_A, recipient, null, "SECONDHAND_OPTIONAL_REMINDER",
                "secondhand.sale.restock", "listing", target, null, PublicId.random().value(),
                "商品恢复在售", "现在可以查看商品", null, viewer,
                java.util.Set.of(NotificationDelivery.Channel.WECHAT_SUBSCRIBE,
                        NotificationDelivery.Channel.WECHAT_OFFICIAL), "trace-secondhand", "subscription-2");

        var outcome = service.notifyRecipient(reminder);

        assertThat(outcome.deferred()).containsExactlyInAnyOrder(
                NotificationDelivery.Channel.WECHAT_SUBSCRIBE, NotificationDelivery.Channel.WECHAT_OFFICIAL);
        assertThat(outcome.delivered()).isEmpty();
        assertThat(facts.size()).isEqualTo(1);
        assertThat(wechatSubscribe.sent).isEmpty();
        assertThat(wechatOfficial.sent).isEmpty();
        var fact = facts.rows.values().iterator().next();
        assertThat(jobs.findByBusinessKey(NotificationApplicationService.JOB_NOTIFY_QUIET,
                NotificationApplicationService.quietBusinessKey(fact.id(), List.of(
                        NotificationDelivery.Channel.WECHAT_SUBSCRIBE,
                        NotificationDelivery.Channel.WECHAT_OFFICIAL)))).isPresent();
    }

    @Test
    @DisplayName("校园专题提醒处于免打扰时保留站内事实并创建 durable 渠道任务")
    void quietHoursDeferCampaignStartReminder() {
        clock.set(QUIET_MOMENT);
        preferences.put(recipient, new NotificationPreferenceGateway.Preference(recipient, java.util.Set.of(),
                LocalTime.of(23, 0), LocalTime.of(7, 0), BEIJING, false, false));
        var viewer = new ViewerAccess(recipient, ActorRole.STUDENT, V2PlatformTestFakes.SCHOOL_A,
                VerificationStatus.UNVERIFIED, null, V2PlatformTestFakes.POLICY_VERSION);
        var reminder = new NotificationApplicationService.NotificationCommand(
                V2PlatformTestFakes.SCHOOL_A, recipient, null, "SECONDHAND_OPTIONAL_REMINDER",
                "secondhand.campaign.started", "campaign", target, null, PublicId.random().value(),
                "专题开始了", "专题已开始", "/campaign", null, viewer,
                java.util.Set.of(NotificationDelivery.Channel.WECHAT_SUBSCRIBE,
                        NotificationDelivery.Channel.WECHAT_OFFICIAL), "trace-campaign-quiet", "occurrence-2");

        var outcome = service.notifyRecipient(reminder);

        assertThat(outcome.deferred()).containsExactlyInAnyOrder(
                NotificationDelivery.Channel.WECHAT_SUBSCRIBE, NotificationDelivery.Channel.WECHAT_OFFICIAL);
        assertThat(facts.size()).isEqualTo(1);
        assertThat(wechatSubscribe.sent).isEmpty();
        assertThat(wechatOfficial.sent).isEmpty();
        var fact = facts.rows.values().iterator().next();
        assertThat(jobs.findByBusinessKey(NotificationApplicationService.JOB_NOTIFY_QUIET,
                NotificationApplicationService.quietBusinessKey(fact.id(), List.of(
                        NotificationDelivery.Channel.WECHAT_SUBSCRIBE,
                        NotificationDelivery.Channel.WECHAT_OFFICIAL)))).isPresent();
    }

    @Test
    @DisplayName("强制 TRADE_ORDER 在免打扰时仍保留事实并延迟外部渠道")
    void mandatoryTradeOrderSurvivesQuietHours() {
        clock.set(QUIET_MOMENT);
        preferences.put(recipient, new NotificationPreferenceGateway.Preference(recipient, java.util.Set.of(),
                LocalTime.of(23, 0), LocalTime.of(7, 0), BEIJING, false, false));
        var viewer = new ViewerAccess(recipient, ActorRole.STUDENT, V2PlatformTestFakes.SCHOOL_A,
                VerificationStatus.UNVERIFIED, null, V2PlatformTestFakes.POLICY_VERSION);
        var transactionNotice = new NotificationApplicationService.NotificationCommand(
                V2PlatformTestFakes.SCHOOL_A, recipient, null, "secondhand.refund.requested", "TRADE_ORDER",
                "SECONDHAND_ORDER", target, null, PublicId.random().value(), "收到退款申请", "请查看订单",
                "/v2/pages-trade/secondhand-order/index?id=" + target.value(), null, viewer,
                java.util.Set.of(NotificationDelivery.Channel.WECHAT_SUBSCRIBE,
                        NotificationDelivery.Channel.WECHAT_OFFICIAL), "trace-trade-quiet", null);

        var outcome = service.notifyRecipient(transactionNotice);

        assertThat(outcome.status()).isEqualTo(NotificationApplicationService.OutcomeStatus.SENT);
        assertThat(outcome.deferred()).containsExactlyInAnyOrder(
                NotificationDelivery.Channel.WECHAT_SUBSCRIBE, NotificationDelivery.Channel.WECHAT_OFFICIAL);
        assertThat(outcome.delivered()).isEmpty();
        assertThat(facts.size()).isEqualTo(1);
        assertThat(wechatSubscribe.sent).isEmpty();
        assertThat(wechatOfficial.sent).isEmpty();
        assertThat(facts.rows.values().iterator().next().kind()).isEqualTo("TRADE_ORDER");
    }

    @Test
    @DisplayName("direct TRADE_ORDER 只落事实并将外部渠道排入 durable retry")
    void deferredTradeOrderQueuesExternalDeliveryWithoutCallingChannels() {
        var viewer = new ViewerAccess(recipient, ActorRole.STUDENT, V2PlatformTestFakes.SCHOOL_A,
                VerificationStatus.UNVERIFIED, null, V2PlatformTestFakes.POLICY_VERSION);
        var command = new NotificationApplicationService.NotificationCommand(
                V2PlatformTestFakes.SCHOOL_A, recipient, null, "secondhand.refund.requested", "TRADE_ORDER",
                "SECONDHAND_ORDER", target, null, PublicId.random().value(), "收到退款申请", "请查看订单",
                "/v2/pages-trade/secondhand-order/index?id=" + target.value(), null, viewer,
                java.util.Set.of(NotificationDelivery.Channel.WECHAT_SUBSCRIBE,
                        NotificationDelivery.Channel.WECHAT_OFFICIAL), "trace-trade-deferred", null)
                .withDeferredExternalDelivery();

        var outcome = service.notifyRecipient(command);

        var fact = facts.rows.values().iterator().next();
        assertThat(outcome.status()).isEqualTo(NotificationApplicationService.OutcomeStatus.SENT);
        assertThat(outcome.retrying()).containsExactlyInAnyOrder(
                NotificationDelivery.Channel.WECHAT_SUBSCRIBE, NotificationDelivery.Channel.WECHAT_OFFICIAL);
        assertThat(outcome.delivered()).isEmpty();
        assertThat(facts.size()).isEqualTo(1);
        assertThat(wechatSubscribe.sent).isEmpty();
        assertThat(wechatOfficial.sent).isEmpty();
        assertThat(jobs.findByBusinessKey(NotificationApplicationService.JOB_NOTIFY_RETRY,
                fact.id().value() + ":WECHAT_SUBSCRIBE")).isPresent();
        assertThat(jobs.findByBusinessKey(NotificationApplicationService.JOB_NOTIFY_RETRY,
                fact.id().value() + ":WECHAT_OFFICIAL")).isPresent();

        var replay = service.notifyRecipient(command);

        assertThat(replay.status()).isEqualTo(NotificationApplicationService.OutcomeStatus.DUPLICATE);
        assertThat(facts.size()).isEqualTo(1);
        assertThat(wechatSubscribe.sent).isEmpty();
        assertThat(wechatOfficial.sent).isEmpty();
    }

    @Test
    @DisplayName("dedupeToken 进键：同会话逐消息事实不合并、渠道各自触达（论坛 P1-3）")
    void dedupeTokenSplitsFactsPerMessage() {
        NotificationApplicationService.NotificationOutcome first = service.notifyRecipient(
                command(actorA, "DIRECT_MESSAGE", PublicId.random().value(), allChannels(), null, "msg-1"));
        NotificationApplicationService.NotificationOutcome second = service.notifyRecipient(
                command(actorA, "DIRECT_MESSAGE", PublicId.random().value(), allChannels(), null, "msg-2"));

        assertThat(first.status()).isEqualTo(NotificationApplicationService.OutcomeStatus.SENT);
        assertThat(second.status()).as("同会话第二条消息不得命中第一条的键（令牌区分维度）")
                .isEqualTo(NotificationApplicationService.OutcomeStatus.SENT);
        assertThat(facts.size()).isEqualTo(2);
        assertThat(websocket.sent).as("逐消息事实各自触达渠道").hasSize(2);
    }

    @Test
    @DisplayName("渠道抛可重试异常：不阻塞、事实已在、重试任务已排")
    void retryableChannelFailureDoesNotBlock() {
        sms = new V2PlatformTestFakes.FakeChannel(NotificationDelivery.Channel.SMS,
                new NotificationChannelGateway.ChannelException("运营商限流", true));
        service = new NotificationApplicationService(facts, preferences, access, jobs, clock,
                List.of(websocket, sms));

        NotificationApplicationService.NotificationOutcome outcome =
                service.notifyRecipient(command(actorA, "REPLY", PublicId.random().value(), allChannels(), null));

        assertThat(outcome.status()).isEqualTo(NotificationApplicationService.OutcomeStatus.SENT);
        assertThat(outcome.businessSafe()).isTrue();
        assertThat(outcome.retrying()).containsExactly(NotificationDelivery.Channel.SMS);
        assertThat(outcome.delivered()).containsExactly(NotificationDelivery.Channel.WEBSOCKET);
        assertThat(facts.size()).as("站内事实不受渠道失败影响").isEqualTo(1);
        PublicId notificationId = facts.rows.values().iterator().next().id();
        assertThat(jobs.findByBusinessKey(NotificationApplicationService.JOB_NOTIFY_RETRY,
                notificationId.value() + ":SMS")).isPresent();
    }

    @Test
    @DisplayName("渠道抛非受检异常也被吞掉（通知链路不得阻断业务）")
    void runtimeChannelFailureIsSwallowed() {
        websocket = V2PlatformTestFakes.FakeChannel.withHardFailure(NotificationDelivery.Channel.WEBSOCKET,
                "连接池炸了");
        sms = V2PlatformTestFakes.FakeChannel.withHardFailure(NotificationDelivery.Channel.SMS, "SDK NPE");
        service = new NotificationApplicationService(facts, preferences, access, jobs, clock,
                List.of(websocket, sms));

        NotificationApplicationService.NotificationOutcome outcome =
                service.notifyRecipient(command(actorA, "REPLY", PublicId.random().value(), allChannels(), null));

        assertThat(outcome.status()).isEqualTo(NotificationApplicationService.OutcomeStatus.SENT);
        assertThat(outcome.blockedAnyChannel()).isTrue();
        assertThat(facts.size()).isEqualTo(1);
    }

    @Test
    @DisplayName("不可重试的渠道失败直接丢弃，不无限重投")
    void nonRetryableFailureDropsChannel() {
        sms = new V2PlatformTestFakes.FakeChannel(NotificationDelivery.Channel.SMS,
                new NotificationChannelGateway.ChannelException("号码无效", false));
        service = new NotificationApplicationService(facts, preferences, access, jobs, clock, List.of(sms));

        NotificationApplicationService.NotificationOutcome outcome = service.notifyRecipient(
                command(actorA, "REPLY", PublicId.random().value(),
                        EnumSet.of(NotificationDelivery.Channel.SMS), null));

        assertThat(outcome.dropped()).containsExactly(NotificationDelivery.Channel.SMS);
        assertThat(jobs.countStalled(clock.now())).isZero();
        assertThat(facts.size()).isEqualTo(1);
    }

    @Test
    @DisplayName("免打扰时段：站内事实照常，外部渠道延后到窗口结束")
    void quietHoursDefersExternalChannels() {
        clock.set(QUIET_MOMENT);
        preferences.put(recipient, new NotificationPreferenceGateway.Preference(recipient, java.util.Set.of(),
                LocalTime.of(23, 0), LocalTime.of(7, 0), BEIJING, false, false));
        service = new NotificationApplicationService(facts, preferences, access, jobs, clock,
                List.of(websocket, sms));

        NotificationApplicationService.NotificationOutcome outcome =
                service.notifyRecipient(command(actorA, "REPLY", PublicId.random().value(), allChannels(), null));

        assertThat(outcome.deferred()).containsExactly(NotificationDelivery.Channel.SMS);
        assertThat(outcome.delivered()).containsExactly(NotificationDelivery.Channel.WEBSOCKET);
        assertThat(sms.sent).as("免打扰时段不得发短信").isEmpty();
        assertThat(facts.size()).as("站内事实不受免打扰影响").isEqualTo(1);
        PublicId notificationId = facts.rows.values().iterator().next().id();
        // V-02 设计定案：释放任务的业务键携带被延后的渠道清单（<notificationId>:<CHANNEL[,..]>），
        // 到点按键里的清单重投——键不是裸 notificationId（旧形状断言已随设计更新）。
        assertThat(jobs.findByBusinessKey(NotificationApplicationService.JOB_NOTIFY_QUIET,
                NotificationApplicationService.quietBusinessKey(notificationId,
                        java.util.List.of(NotificationDelivery.Channel.SMS)))).isPresent();
    }

    @Test
    @DisplayName("跨午夜免打扰任务准确排到次日结束时刻")
    void midnightEndSchedulesForTheNextDay() {
        clock.set(Instant.parse("2026-06-01T14:00:00Z"));
        preferences.put(recipient, new NotificationPreferenceGateway.Preference(recipient, java.util.Set.of(),
                LocalTime.of(22, 0), LocalTime.MIDNIGHT, BEIJING, false, false));
        service.notifyRecipient(command(actorA, "REPLY", PublicId.random().value(), allChannels(), null));
        PublicId notificationId = facts.rows.values().iterator().next().id();
        var scheduled = jobs.findByBusinessKey(NotificationApplicationService.JOB_NOTIFY_QUIET,
                NotificationApplicationService.quietBusinessKey(notificationId,
                        List.of(NotificationDelivery.Channel.SMS))).orElseThrow();
        assertThat(scheduled.runAfter()).isEqualTo(Instant.parse("2026-06-01T16:00:00Z"));
        assertThat(sms.sent).isEmpty();
        assertThat(websocket.sent).hasSize(1);
    }

    @Test
    @DisplayName("渠道重试遇到新免打扰窗口时延后原任务，保留重试预算并在结束后投递")
    void retryRespectsTheLatestQuietWindow() {
        clock.set(Instant.parse("2026-06-01T13:50:00Z"));
        sms = new V2PlatformTestFakes.FakeChannel(NotificationDelivery.Channel.SMS,
                new NotificationChannelGateway.ChannelException("临时失败", true));
        service = new NotificationApplicationService(facts, preferences, access, jobs, clock, List.of(sms));
        service.notifyRecipient(command(actorA, "REPLY", PublicId.random().value(),
                EnumSet.of(NotificationDelivery.Channel.SMS), null));
        PublicId notificationId = facts.rows.values().iterator().next().id();
        String key = notificationId.value() + ":SMS";
        int attempts = jobs.findByBusinessKey(NotificationApplicationService.JOB_NOTIFY_RETRY, key)
                .orElseThrow().attempts();
        sms = new V2PlatformTestFakes.FakeChannel(NotificationDelivery.Channel.SMS);
        service = new NotificationApplicationService(facts, preferences, access, jobs, clock, List.of(sms));
        preferences.put(recipient, new NotificationPreferenceGateway.Preference(recipient, java.util.Set.of(),
                LocalTime.of(22, 0), LocalTime.MIDNIGHT, BEIJING, false, false));
        clock.set(Instant.parse("2026-06-01T14:00:00Z"));
        var runner = new DurableJobRunner(jobs, clock, java.time.Duration.ofMinutes(1),
                java.time.Duration.ofSeconds(1));
        DurableJobRunner.JobHandler handler = job -> {
            if (!service.retryFromJob(job.businessKey())) throw new IllegalStateException("渠道仍失败");
            return DurableJobRunner.Progress.done(1);
        };
        var deferred = runner.runBatch(NotificationApplicationService.JOB_NOTIFY_RETRY, "test-worker", 20, handler);
        assertThat(deferred.progressing()).isEqualTo(1);
        assertThat(sms.sent).isEmpty();
        var waiting = jobs.findByBusinessKey(NotificationApplicationService.JOB_NOTIFY_RETRY, key).orElseThrow();
        assertThat(waiting.runAfter()).isEqualTo(Instant.parse("2026-06-01T16:00:00Z"));
        assertThat(waiting.attempts()).isEqualTo(attempts);

        clock.set(Instant.parse("2026-06-01T16:00:00Z"));
        var delivered = runner.runBatch(NotificationApplicationService.JOB_NOTIFY_RETRY, "test-worker", 20, handler);
        assertThat(delivered.succeeded()).isEqualTo(1);
        assertThat(sms.sent).hasSize(1);
        assertThat(facts.size()).isEqualTo(1);
    }

    @Test
    @DisplayName("免打扰窗口按读者时区判定：同一 UTC 时刻在别处不是深夜")
    void quietHoursUseReaderZoneNotServerZone() {
        preferences.put(recipient, new NotificationPreferenceGateway.Preference(recipient, java.util.Set.of(),
                LocalTime.of(23, 0), LocalTime.of(7, 0), ZoneId.of("UTC"), false, false));
        service = new NotificationApplicationService(facts, preferences, access, jobs, clock,
                List.of(websocket, sms));
        // 同一个 UTC 时刻，读者时区是 UTC 时当地时间为 15:30 -> 不在窗口内
        clock.set(QUIET_MOMENT);
        NotificationApplicationService.NotificationOutcome outcome =
                service.notifyRecipient(command(actorA, "REPLY", PublicId.random().value(), allChannels(), null));
        assertThat(outcome.deferred()).isEmpty();
        assertThat(sms.sent).hasSize(1);
    }

    @Test
    @DisplayName("退订偏好：完全不产生事实，也不触达渠道")
    void unsubscribedKindIsSkipped() {
        preferences.put(recipient, new NotificationPreferenceGateway.Preference(recipient,
                java.util.Set.of("COMMENT_REPLY"), null, null, BEIJING, false, false));
        service = new NotificationApplicationService(facts, preferences, access, jobs, clock,
                List.of(websocket, sms));

        NotificationApplicationService.NotificationOutcome outcome =
                service.notifyRecipient(command(actorA, "REPLY", PublicId.random().value(), allChannels(), null));

        assertThat(outcome.status()).isEqualTo(NotificationApplicationService.OutcomeStatus.SUPPRESSED);
        assertThat(facts.size()).isZero();
        assertThat(websocket.sent).isEmpty();
        assertThat(sms.sent).isEmpty();
    }

    @Test
    @DisplayName("短信/PUSH 总开关与凭据缺失时自动降级为站内")
    void missingChannelCredentialsDegradeToInApp() {
        preferences.put(recipient, new NotificationPreferenceGateway.Preference(recipient, java.util.Set.of(),
                null, null, BEIJING, true, true));
        service = new NotificationApplicationService(facts, preferences, access, jobs, clock,
                List.of(websocket, sms));

        NotificationApplicationService.NotificationOutcome outcome = service.notifyRecipient(
                new NotificationApplicationService.NotificationCommand(V2PlatformTestFakes.SCHOOL_A, recipient,
                        actorA, "REPLY", "COMMENT_REPLY", "CONTENT", target, contentId,
                        PublicId.random().value(), "标题", "正文", null,
                        viewer(VerificationStatus.UNVERIFIED, null),
                        EnumSet.of(NotificationDelivery.Channel.SMS, NotificationDelivery.Channel.PUSH),
                        "trace-2"));

        assertThat(outcome.status()).isEqualTo(NotificationApplicationService.OutcomeStatus.IN_APP_ONLY);
        assertThat(facts.size()).isEqualTo(1);
    }

    @Test
    @DisplayName("正文授权走策略端口：被拒通知只落占位，masked=1")
    void bodyFollowsAccessDecision() {
        access.withMode(SchoolAccessPolicyMode.VERIFIED_ONLY);
        ViewerAccess stranger = viewer(VerificationStatus.UNVERIFIED, null);
        NotificationApplicationService.NotificationOutcome outcome = service.notifyRecipient(
                new NotificationApplicationService.NotificationCommand(V2PlatformTestFakes.SCHOOL_A, recipient,
                        actorA, "REPLY", "COMMENT_REPLY", "CONTENT", target, contentId,
                        PublicId.random().value(), "有人回复了你", "正文：快来看看", null, stranger,
                        EnumSet.of(NotificationDelivery.Channel.WEBSOCKET), "trace-3"));

        assertThat(outcome.masked()).isTrue();
        NotificationFact fact = facts.rows.values().iterator().next();
        assertThat(fact.masked()).isTrue();
        assertThat(fact.body()).isEqualTo(AccessDecision.MASKED_EXCERPT);
        assertThat(fact.body()).doesNotContain("快来看看");
        assertThat(websocket.sent).hasSize(1);
        assertThat(websocket.sent.get(0).masked()).isTrue();
    }

    @Test
    @DisplayName("缺少收件人访问快照时拒绝写正文，避免绕过策略")
    void requiresViewerSnapshotForContentBoundNotifications() {
        assertThat(org.assertj.core.api.Assertions.catchThrowableOfType(() -> service.notifyRecipient(
                new NotificationApplicationService.NotificationCommand(V2PlatformTestFakes.SCHOOL_A, recipient,
                        actorA, "REPLY", "COMMENT_REPLY", "CONTENT", target, contentId,
                        PublicId.random().value(), "标题", "正文", null, null,
                        EnumSet.of(NotificationDelivery.Channel.WEBSOCKET), "trace-4")),
                com.feige.v2.kernel.error.V2Exception.class))
                .hasMessageContaining("收件人访问快照");
    }

    @Test
    @DisplayName("dedupe_key 单点构造：稳定且包含 actor/action/target")
    void dedupeKeyIsStable() {
        String key = NotificationFact.dedupeKeyOf(actorA, "LIKE", "CONTENT", target);
        assertThat(key).isEqualTo(actorA.value() + ":LIKE:CONTENT:" + target.value());
        assertThat(NotificationFact.dedupeKeyOf(null, "SYSTEM_BROADCAST", null, null))
                .startsWith("system:");
    }

    @Test
    @DisplayName("微信订阅渠道未配模板（不可重试）：站内信必达、渠道如实记 dropped、不排重试任务")
    void wechatSubscribeWithoutTemplateDropsButInAppFactStays() {
        // WechatSubscribeMessageChannelAdapter 在该 kind 未配模板 ID 时抛不可重试 ChannelException；
        // 编排层必须：① 站内事实照落（站内信必达）② 渠道记 dropped（如实，不谎报 delivered）③ 不排重试任务。
        V2PlatformTestFakes.FakeChannel wechat = new V2PlatformTestFakes.FakeChannel(
                NotificationDelivery.Channel.WECHAT_SUBSCRIBE,
                new NotificationChannelGateway.ChannelException("未配置该 kind 的微信订阅模板 ID", false));
        service = new NotificationApplicationService(facts, preferences, access, jobs, clock, List.of(wechat));

        NotificationApplicationService.NotificationOutcome outcome = service.notifyRecipient(
                command(actorA, "ASSIGNMENT_DUE", PublicId.random().value(),
                        EnumSet.of(NotificationDelivery.Channel.WECHAT_SUBSCRIBE), null));

        assertThat(outcome.status()).isEqualTo(NotificationApplicationService.OutcomeStatus.SENT);
        assertThat(outcome.businessSafe()).as("外部渠道失败不得让业务侧失败").isTrue();
        assertThat(outcome.dropped()).containsExactly(NotificationDelivery.Channel.WECHAT_SUBSCRIBE);
        assertThat(outcome.delivered()).isEmpty();
        assertThat(outcome.retrying()).isEmpty();
        assertThat(facts.size()).as("无模板/无 openid 时站内事实必须照落（站内信必达）").isEqualTo(1);
        assertThat(jobs.countStalled(clock.now())).as("不可重试失败不得排重试任务（不无限重投）").isZero();
    }

    private ViewerAccess viewer(VerificationStatus status, Long schoolId) {
        return new ViewerAccess(recipient, ActorRole.STUDENT, V2PlatformTestFakes.SCHOOL_A, status, schoolId,
                V2PlatformTestFakes.POLICY_VERSION);
    }
}
