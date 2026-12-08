package com.feige.v2.bootstrap.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.OutboxRepositoryJooq;
import com.feige.v2.infrastructure.db.social.JooqCommentRepository;
import com.feige.v2.infrastructure.db.social.JooqConversationRepository;
import com.feige.v2.infrastructure.db.social.JooqDirectMessageRepository;
import com.feige.v2.infrastructure.db.social.JooqFollowRepository;
import com.feige.v2.infrastructure.db.social.JooqUserRestrictRepository;
import com.feige.v2.infrastructure.db.social.JooqNotificationRepository;
import com.feige.v2.infrastructure.db.social.JooqProfilePrivacySettingsAdapter;
import com.feige.v2.infrastructure.db.social.JooqReactionRepository;
import com.feige.v2.infrastructure.db.social.JooqSocialIdempotentCommandRepository;
import com.feige.v2.infrastructure.event.JacksonEventCodec;
import com.feige.v2.infrastructure.event.OutboxAppenders;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.social.application.CommentApplicationService;
import com.feige.v2.social.application.UserBlockApplicationService;
import com.feige.v2.social.application.DirectMessageApplicationService;
import com.feige.v2.social.application.FollowApplicationService;
import com.feige.v2.social.application.NotificationApplicationService;
import com.feige.v2.social.application.ProfilePrivacyApplicationService;
import com.feige.v2.social.application.ReactionApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.config.SocialOperationSettings;
import com.feige.v2.social.domain.Comment;
import com.feige.v2.social.domain.ContentInteractionVerb;
import com.feige.v2.social.domain.ContentSummary;
import com.feige.v2.social.domain.ReactionKind;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.domain.Notification;
import com.feige.v2.social.domain.RealtimeRouteToken;
import com.feige.v2.social.port.ContentAccessQueryPort;
import com.feige.v2.social.port.ContentSummaryQueryPort;
import com.feige.v2.social.port.DomainEventPublisher;
import com.feige.v2.social.port.IdempotentCommandRepository;
import com.feige.v2.social.port.ProfilePrivacySettingsPort;
import com.feige.v2.social.port.ProfileAccess;
import com.feige.v2.social.port.RealtimeDeliveryPort;
import com.feige.v2.social.port.SocialActorQueryPort;
import com.feige.v2.social.port.UserProfilePrivacyPort;
import com.feige.v2.testutil.V2TestSchemas;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 通知事件的 ID 身份：outbox 主键必须由通知事实自己的 UUID 派生，业务键不进信封。
 *
 * <p>这颗缺陷是 W6 二轮真进程冒烟在 {@code POST /api/v2/dm/...} 上实测出来的（§32.1）：
 * 通知发布器把业务级幂等键（{@code dm:<msgId>}、{@code <id>:reply}、{@code follow:a:b}、
 * {@code react:...}）当作事件信封的 {@code eventId} 发出去，而 {@code outbox_event.id} 是
 * {@code BINARY(16)} 主键、由 {@code UuidBytes.toBytes(eventId)} 派生——
 * {@code UUID string too large} 直接把私信/评论回复/关注/点赞通知打成 500。
 *
 * <p><b>为什么必须先有真 outbox</b>：既有 social IT 全部把 {@code DomainEventPublisher} 桩成
 * {@code event -> {}}，投递键的形态从来没碰过真库，所以这颗 P0 在 100 多例全绿之上照样成立。
 * 这里用真实的 {@link OutboxRepositoryJooq} + 真实 jOOQ 仓储 + 真 MySQL 8.4，读路径（可见性、
 * 作者、摘要、隐私设置）用内存桩——被检的是写侧的键形态，读桩不参与这件事。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("通知事件 ID：outbox 主键取通知自己的 UUID，业务键留在 notification.event_id")
class NotificationOutboxIdentityIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 9701L;
    private static final byte[] CIPHER_KEY = "feige-outbox-it-aes-key-01234567".getBytes();
    private static final PublicId CONTENT_OWNER = PublicId.random();
    private static final PublicId PEER = PublicId.random();

    private static JdbcTemplate jdbc;
    /** 真库 jOOQ 句柄：装配用它，PMX-P1-12 的按聚合回读断言也用它（不留第二个连接池）。 */
    private static org.jooq.DSLContext dsl;
    private static OutboxAppenders.Appender appender;
    private static NotificationApplicationService notifications;
    private static DirectMessageApplicationService directMessages;
    private static FollowApplicationService follows;
    private static CommentApplicationService comments;
    private static ReactionApplicationService reactions;
    private static JooqCommentRepository commentRows;

    private final PublicId sender = PublicId.random();

    @BeforeAll
    static void wireAgainstRealDatabase() {
        DriverManagerDataSource flywaySource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(flywaySource)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(flywaySource);
        javax.sql.DataSource dataSource = V2TestSchemas.pooledDataSource(MYSQL);
        org.jooq.impl.DefaultConfiguration jooqConfiguration = new org.jooq.impl.DefaultConfiguration();
        jooqConfiguration.setConnectionProvider(new org.jooq.impl.DataSourceConnectionProvider(dataSource));
        jooqConfiguration.setTransactionProvider(new org.jooq.impl.ThreadLocalTransactionProvider(
                jooqConfiguration.connectionProvider()));
        jooqConfiguration.set(SQLDialect.MYSQL);
        org.jooq.DSLContext configured = DSL.using(jooqConfiguration);
        dsl = configured;
        UnitOfWork unitOfWork = new JooqUnitOfWork(configured);
        TimeProvider time = TimeProvider.system();
        var cipher = new AesGcmCipher(CIPHER_KEY);
        // 关键区别：这里的事件发布器是真的落 outbox 的，不是 event -> {}。
        JacksonEventCodec codec = new JacksonEventCodec(cipher);
        appender = new OutboxAppenders.Appender(new OutboxRepositoryJooq(dsl, codec, 3), codec, time);
        DomainEventPublisher events = new OutboxAppenders.ForSocial(appender);

        notifications = new NotificationApplicationService(new JooqNotificationRepository(dsl), access(),
                summaries(), realtime(), events, (tenantId, recipientId, action) -> false,
                () -> SocialOperationSettings.productionDefaults(), time);
        var followRows = new JooqFollowRepository(dsl);
        ProfilePrivacySettingsPort privacyRows = new JooqProfilePrivacySettingsAdapter(dsl, time);
        ProfilePrivacyApplicationService privacyCases = new ProfilePrivacyApplicationService(privacyRows,
                followRows);
        follows = new FollowApplicationService(followRows, privacy(), privacyRows, actors(), notifications, time,
                unitOfWork);
        var userBlocks = new com.feige.v2.social.application.UserBlockApplicationService(
                new com.feige.v2.infrastructure.db.social.JooqUserBlockRepository(dsl), actors(), time);
        directMessages = new DirectMessageApplicationService(new JooqConversationRepository(dsl),
                new JooqDirectMessageRepository(dsl, cipher), access(), summaries(), realtime(), actors(),
                notifications, events, () -> SocialOperationSettings.productionDefaults(), time, privacyCases,
                userBlocks, new com.feige.v2.social.application.UserRestrictApplicationService(
                        new JooqUserRestrictRepository(dsl), actors(), time),
                new JooqFollowRepository(dsl),
                new com.feige.v2.infrastructure.db.social.JooqConversationParticipantPrefRepository(dsl),
                unitOfWork);
        commentRows = new JooqCommentRepository(dsl, cipher);
        IdempotentCommandRepository idempotency = new JooqSocialIdempotentCommandRepository(dsl, cipher, time,
                Duration.ofDays(7));
        comments = new CommentApplicationService(commentRows, access(), actors(), idempotency, notifications,
                new com.feige.v2.infrastructure.db.social.JooqCommentMediaAdapter(new com.feige.v2.infrastructure.storage.JooqMediaAccessAdapter(dsl)),
                () -> SocialOperationSettings.productionDefaults(), time, unitOfWork,
                new UserBlockApplicationService(new com.feige.v2.infrastructure.db.social.JooqUserBlockRepository(dsl), actors(), time));
        reactions = new ReactionApplicationService(new JooqReactionRepository(dsl), commentRows, access(),
                actors(), (tenantId, listingId) -> true, notifications,
                time, unitOfWork);
    }

    @BeforeEach
    void clearFacts() {
        jdbc.update("DELETE FROM direct_message");
        jdbc.update("DELETE FROM conversation");
        jdbc.update("DELETE FROM content_comment");
        jdbc.update("DELETE FROM content_reaction");
        jdbc.update("DELETE FROM notification");
        jdbc.update("DELETE FROM outbox_event");
        jdbc.update("DELETE FROM idempotency_record");
        jdbc.update("DELETE FROM follow_fact");
        jdbc.update("DELETE FROM content");
    }

    @Test
    @DisplayName("发一条私信：通知事件的 outbox 主键 = 通知行自己的 UUID，业务键只在 notification.event_id")
    void dmSendAppendsUuidKeyedOutboxRow() {
        var receipt = directMessages.send(ctx(sender), PEER, "在吗", null);

        List<String> issued = issuedEventIds();
        assertThat(issued).as("私信通知必须真的产出一条投递事件（修前在这里整链 500）").hasSize(1);
        assertThatCode(() -> UUID.fromString(issued.get(0)))
                .as("信封 eventId 必须是合法 UUID，否则 outbox 主键编码不下")
                .doesNotThrowAnyException();
        assertThat(issued.get(0))
                .as("信封 eventId 必须是通知事实自己的 ID")
                .isEqualTo(notificationIds().get(0));
        assertThat(jdbc.queryForObject("SELECT event_id FROM notification", String.class))
                .as("业务级幂等键仍留在自己的列里，供同一事件扇出分组与重放查找")
                .isEqualTo("dm:" + receipt.messageId().value());
    }

    @Test
    void finalStrangerMessageIsAtomicAndReplaysWithoutAnotherEvent() throws Exception {
        var first = directMessages.send(ctx(sender), PEER, "one", null);
        directMessages.send(ctx(sender), PEER, "two", null);
        var start = new java.util.concurrent.CountDownLatch(1);
        var attempts = List.of(ctx(sender), ctx(sender));
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var results = attempts.stream().map(attempt -> executor.submit(() -> {
                start.await();
                try {
                    return directMessages.sendIn(attempt, first.conversationId(), "three", null).message().messageId();
                } catch (com.feige.v2.kernel.error.V2Exception denied) {
                    assertThat(denied.errorCode()).isEqualTo(com.feige.v2.kernel.error.ErrorCode.DM_REQUEST_LIMIT);
                    return null;
                }
            })).toList();
            start.countDown();
            var ids = new java.util.ArrayList<PublicId>();
            for (var result : results) {
                ids.add(result.get(20, java.util.concurrent.TimeUnit.SECONDS));
            }
            assertThat(ids.stream().filter(java.util.Objects::nonNull).count()).isEqualTo(1);
            int winner = ids.getFirst() == null ? 1 : 0;
            var replay = directMessages.sendIn(attempts.get(winner), first.conversationId(), "three", null);
            assertThat(replay.replay()).isTrue();
            assertThat(replay.message().messageId()).isEqualTo(ids.get(winner));
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM direct_message", Integer.class)).isEqualTo(3);
        assertThat(issuedEventIds()).hasSize(3);
    }

    @Test
    void deepContextRetainsTargetAndExcludesContinuationEdges() {
        var root = directMessages.send(ctx(sender), PEER, "old needle", null);
        var senderCtx = ctx(sender);
        var peerCtx = ctx(PEER);
        directMessages.acceptRequest(peerCtx, root.conversationId());
        var rows = new JooqDirectMessageRepository(dsl, new AesGcmCipher(CIPHER_KEY));
        var anchor = root.messageId();
        var ids = new java.util.ArrayList<PublicId>();
        ids.add(anchor);
        for (int n = 1; n < 505; n++) {
            var id = PublicId.random();
            rows.insertIfNew(com.feige.v2.social.domain.DirectMessage.send(id, root.conversationId(), sender,
                    PEER, TENANT, null, "needle " + n, "ctx-" + n, Instant.now()));
            ids.add(id);
        }
        var first = directMessages.context(peerCtx, root.conversationId(), anchor, 2, 2, null, null);
        assertThat(first.items()).extracting(DirectMessageApplicationService.MessageView::messageId)
                .containsExactlyElementsOf(ids.subList(0, 3));
        var next = directMessages.context(peerCtx, root.conversationId(), anchor, 2, 2, null, first.newerCursor());
        assertThat(next.target().messageId()).isEqualTo(anchor);
        assertThat(next.items()).extracting(DirectMessageApplicationService.MessageView::messageId)
                .containsExactlyElementsOf(ids.subList(3, 5));
        var searchPage = directMessages.searchThread(peerCtx, root.conversationId(), "old needle", null, 10);
        var searchMatches = new java.util.ArrayList<DirectMessageApplicationService.MessageView>(searchPage.items());
        while (searchPage.nextCursor() != null) {
            searchPage = directMessages.searchThread(peerCtx, root.conversationId(), "old needle",
                    searchPage.nextCursor(), 10);
            searchMatches.addAll(searchPage.items());
        }
        assertThat(searchMatches)
                .extracting(DirectMessageApplicationService.MessageView::messageId).containsExactly(anchor);
        var badge = directMessages.unreadSummary(peerCtx);
        assertThat(badge.totalUnread()).isEqualTo(505);
        assertThat(badge.unreadConversations()).isEqualTo(1);
        directMessages.markMessageRead(peerCtx, anchor);
        assertThat(directMessages.readState(senderCtx, root.conversationId()).readThrough()).isEqualTo(anchor);
        assertThat(directMessages.unreadSummary(peerCtx).totalUnread()).isEqualTo(504);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE read_at IS NULL", Integer.class)).isZero();
        directMessages.revoke(senderCtx, anchor);
        var revoked = directMessages.context(peerCtx, root.conversationId(), anchor, 1, 2, null, first.newerCursor());
        assertThat(revoked.targetState()).isEqualTo("RECALLED");
        assertThat(revoked.target().body()).doesNotContain("needle");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {1, 50, 51, 101, 120})
    void backlogTraversesEveryFactWithOldSchoolRowsAhead(int size) {
        var conversations = new JooqConversationRepository(dsl);
        var messages = new JooqDirectMessageRepository(dsl, new AesGcmCipher(CIPHER_KEY));
        var oldSchool = com.feige.v2.social.domain.Conversation.open(PublicId.random(), TENANT + 1, PublicId.random(),
                PEER, Instant.now(), false);
        var currentSchool = com.feige.v2.social.domain.Conversation.open(PublicId.random(), TENANT, sender,
                PEER, Instant.now(), false);
        var other = com.feige.v2.social.domain.Conversation.open(PublicId.random(), TENANT, CONTENT_OWNER,
                PEER, Instant.now(), false);
        for (var conversation : List.of(oldSchool, currentSchool, other)) {
            conversations.insert(conversation);
        }
        for (int i = 0; i < 55; i++) {
            messages.insertIfNew(com.feige.v2.social.domain.DirectMessage.send(PublicId.random(), oldSchool.id(),
                    oldSchool.otherParticipant(PEER), PEER, TENANT + 1, null, "older", "old-" + i, Instant.now()));
        }
        var expected = new java.util.LinkedHashSet<PublicId>();
        for (int i = 0; i < size; i++) {
            var conversation = i % 2 == 0 ? currentSchool : other;
            PublicId id = PublicId.random();
            expected.add(id);
            messages.insertIfNew(com.feige.v2.social.domain.DirectMessage.send(id, conversation.id(),
                    conversation.otherParticipant(PEER), PEER, TENANT, null, "current", "new-" + i, Instant.now()));
        }
        PublicId cursor = null;
        int total = 0;
        do {
            var page = directMessages.flushUndeliveredPage(ctx(PEER), cursor);
            total += page.routed();
            cursor = page.nextCursor();
            assertThat(total).isLessThanOrEqualTo(size);
        } while (cursor != null);
        assertThat(total).isEqualTo(size);
        assertThat(messages.undeliveredFor(PEER, TENANT, null, size + 1))
                .extracting(com.feige.v2.social.domain.DirectMessage::id).containsExactlyElementsOf(expected);
        var first = messages.findById(expected.getFirst()).orElseThrow();
        directMessages.markDeliveredFromFanout(new RealtimeDeliveryPort.Receipt(PEER, first.conversationId(),
                first.id(), "written", first.id().value()));
        assertThat(messages.undeliveredFor(PEER, TENANT, null, size + 1)).hasSize(size - 1);
        assertThat(messages.undeliveredFor(PEER, TENANT + 1, null, 100)).hasSize(55);
    }

    @Test
    @DisplayName("楼中楼回复扇出两位收件人：两条通知各自一条 outbox，不再撞主键被静默吞掉")
    void replyFanOutProducesOneRowPerRecipient() {
        PublicId contentId = PublicId.random();
        PublicId parentId = PublicId.random();
        // 父评论作者与内容作者必须是两个人：扇出按收件人去重（同一人只收一条、本人动作优先），
        // 父评论若也挂在内容作者名下，这里物理上只有一位收件人。
        seedParent(contentId, parentId, PEER);

        comments.replyTo(ctx(sender), parentId, "回复正文", false);

        List<String> issued = issuedEventIds();
        // 内容作者一条 COMMENT、被回复者一条 REPLY：业务键分别是 <commentId> 与 <commentId>:reply，
        // 但信封里谁都不出现——各自的通知 ID 才是事件身份。
        assertThat(issued).as("两位收件人 = 两条投递事件").hasSize(2);
        assertThat(issued).as("两条事件的 ID 必须互不相同（相同会被 outbox 主键去重静默吞第二条）").doesNotHaveDuplicates();
        assertThat(issued).allSatisfy(id -> assertThatCode(() -> UUID.fromString(id)).doesNotThrowAnyException());
        assertThat(notificationIds()).containsExactlyInAnyOrderElementsOf(issued);
    }

    @Test
    @DisplayName("关注：follow:a:b 这类拼接键留在 event_id 列，信封带的是通知自己的 ID")
    void followKeepsBusinessKeyOutOfTheEnvelope() {
        follows.follow(ctx(sender), PEER, "IT");

        assertThat(jdbc.queryForObject("SELECT event_id FROM notification", String.class))
                .isEqualTo("follow:" + sender.value() + ":" + PEER.value());
        assertThat(issuedEventIds()).singleElement().isEqualTo(notificationIds().get(0));
    }

    @Test
    @DisplayName("点赞：react:a:KIND:t 拼接键留在 event_id 列，通知事件照常落 outbox")
    void reactionNotifiesOwnerThroughRealOutbox() {
        PublicId contentId = PublicId.random();
        seedContent(contentId);

        reactions.react(ctx(sender), contentId, ReactionTargetType.CONTENT, ReactionKind.LIKE, null);

        assertThat(jdbc.queryForObject("SELECT event_id FROM notification", String.class))
                .isEqualTo("react:" + sender.value() + ":LIKE:" + contentId.value());
        assertThat(issuedEventIds()).singleElement().isEqualTo(notificationIds().get(0));
    }

    @Test
    @DisplayName("同一业务事件扇出给两个人：两行通知、两条事件，第二行不再被静默丢弃")
    void sameBusinessEventForTwoRecipientsStillYieldsTwoEvents() {
        notifications.issue(issuance(PublicId.random(), "it:one:event"));
        notifications.issue(issuance(PEER, "it:one:event"));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification", Integer.class))
                .as("幂等唯一性在 (recipient_id, dedupe_key) 上，不按业务事件键合并收件人").isEqualTo(2);
        assertThat(issuedEventIds()).hasSize(2).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("正/负对照：合法事件 ID 写得进 outbox，业务键连信封构造都过不去")
    void onlyCanonicalEventIdsReachTheOutbox() {
        // 正对照先证明"这张表真的读得到"，否则下面的"一行都没有"是空转。
        appender.append(DomainEventEnvelope.of(EventKind.NOTIFICATION_ISSUED, PublicId.random().value(),
                PublicId.random().value(), TENANT, Instant.now(), null,
                new NotificationApplicationService.IssuedPayload(PEER.value(), "FOLLOW",
                        PublicId.random().value(), null, "r:a:FOLLOW:t")));
        assertThat(issuedEventIds()).hasSize(1);

        // §34 当时它是在 append 里炸的：outbox_event.id 是 BINARY(16)，由 UuidBytes.toBytes(eventId)
        // 编码，"dm:<msgId>" 这种串要等真实装配才抛 IllegalArgumentException → 500。
        // 台账 §35 把形态校住挪到了 DomainEventEnvelope 构造期，这里就是第二道闸的证据。
        assertThatThrownBy(() -> DomainEventEnvelope.of(EventKind.NOTIFICATION_ISSUED, "dm:not-a-uuid",
                PublicId.random().value(), TENANT, Instant.now(), null,
                new NotificationApplicationService.IssuedPayload(PEER.value(), "DIRECT_MESSAGE",
                        PublicId.random().value(), null, "r:a:DIRECT_MESSAGE:t")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("禁止从业务字段拼接");
        assertThat(issuedEventIds()).as("非法事件连信封都构造不出来，不会多出半行").hasSize(1);
    }

    @Test
    @DisplayName("举报结果通知：route 落进 V111 真列、按聚合回读，重放不多落行（PMX-P1-12）")
    void reportOutcomeRouteRoundTripsThroughRealColumn() {
        PublicId reporter = PublicId.random();
        PublicId reportId = PublicId.random();
        PublicId reportedComment = PublicId.random();
        String businessKey = "report:outcome:" + reportId.value();
        NotificationApplicationService.Issuance outcome = new NotificationApplicationService.Issuance(
                reporter, null, Notification.NotificationAction.SYSTEM,
                Notification.NotificationTargetType.COMMENT, reportedComment, null, TENANT, businessKey,
                null, null, null, "/v2/pages/reports/index");

        NotificationApplicationService.Receipt created = notifications.issue(outcome);
        assertThat(created.created()).as("第一次裁决扇出应真的落库").isTrue();

        // 列名/列宽只有真库说得清：mock 连接证的是 SQL 形状，这里证 notification.route 真的收得下这条路由。
        assertThat(jdbc.queryForObject("SELECT route FROM notification WHERE event_id = ?", String.class,
                businessKey)).isEqualTo("/v2/pages/reports/index");

        // 读路径按聚合还原（渲染侧要从 notification.route 取到它才能下发给客户端）
        Notification restored = new JooqNotificationRepository(dsl).findById(
                created.notification().notificationId()).orElseThrow();
        assertThat(restored.route()).as("route 随聚合回读，不是只写得进读不出").isEqualTo("/v2/pages/reports/index");

        NotificationApplicationService.Receipt replay = notifications.issue(outcome);
        assertThat(replay.outcome()).isEqualTo(NotificationApplicationService.Receipt.Outcome.REPLAY);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE event_id = ?", Integer.class,
                businessKey)).as("一次裁决只扇出一条：幂等键吸收重放").isEqualTo(1);
    }

    // ------------------------------------------------------------------ 断言辅助

    private List<String> issuedEventIds() {
        return jdbc.queryForList("SELECT event_id FROM outbox_event WHERE event_type = ? ORDER BY id",
                        String.class, EventKind.NOTIFICATION_ISSUED.eventType())
                .stream().sorted().toList();
    }

    private List<String> notificationIds() {
        return jdbc.queryForList("SELECT id FROM notification", byte[].class).stream()
                .map(UuidBytes::toString).sorted().toList();
    }

    private NotificationApplicationService.Issuance issuance(PublicId recipientId, String businessEventId) {
        return new NotificationApplicationService.Issuance(recipientId, sender,
                Notification.NotificationAction.FOLLOW, Notification.NotificationTargetType.USER, sender,
                null, TENANT, businessEventId, sender);
    }

    // ------------------------------------------------------------------ 装配与桩

    private void seedParent(PublicId contentId, PublicId parentId, PublicId parentAuthor) {
        seedContent(contentId);
        commentRows.insert(Comment.post(parentId, contentId, TENANT, parentAuthor, false, null,
                VerificationStatus.VERIFIED, "顶层", Instant.now()));
    }

    /** 评论/反应继承内容行的策略快照，所以必须先有一条真实 content 行。 */
    private void seedContent(PublicId contentId) {
        jdbc.update("INSERT INTO content (id, tenant_id, author_id, kind, state, visibility,"
                        + " author_verification, policy_version, created_at, updated_at)"
                        + " VALUES (UNHEX(REPLACE(?, '-', '')), ?, UNHEX(REPLACE(?, '-', '')), 'POST',"
                        + " 'PUBLISHED', 'SCHOOL_ONLY', 'VERIFIED', 1, NOW(6), NOW(6))",
                contentId.value(), TENANT, CONTENT_OWNER.value());
    }

    private SocialCommandContext ctx(PublicId actorId) {
        return new SocialCommandContext(
                new ActiveTenant(actorId, TENANT, TENANT, ActorRole.STUDENT, 1L, java.util.Set.of()),
                VerificationStatus.UNVERIFIED, null,
                IdempotencyKey.of("it-outbox-" + System.nanoTime()), 1L, "trace-it");
    }

    /** 可见性判定读桩：全部放行。被检的是写侧的键形态，判定矩阵在 feige-content 侧另有覆盖。 */
    private static ContentAccessQueryPort access() {
        return new ContentAccessQueryPort() {
            @Override
            public AccessDecision decideRead(ViewerAccess viewer, PublicId contentId) {
                return AccessDecision.allow();
            }

            @Override
            public AccessDecision decideInteract(ViewerAccess viewer, PublicId contentId,
                                                 ContentInteractionVerb verb) {
                return AccessDecision.allow();
            }

            @Override
            public Optional<Long> tenantOf(PublicId contentId) {
                return Optional.of(TENANT);
            }

            @Override
            public boolean deleted(PublicId contentId) {
                return false;
            }

            @Override
            public long policyVersionOf(long tenantId) {
                return 1L;
            }

            @Override
            public Optional<PublicId> ownerForNotification(PublicId contentId) {
                return Optional.of(CONTENT_OWNER);
            }

            @Override
            public Optional<com.feige.v2.social.port.ContentAccessQueryPort.ContentPersonaFact> personaFactOf(
                    PublicId contentId) {
                return Optional.empty();
            }
        };
    }

    private static SocialActorQueryPort actors() {
        return new SocialActorQueryPort() {
            @Override
            public Optional<AuthorSnapshot> findActor(PublicId actorId) {
                return Optional.of(new AuthorSnapshot(actorId, "作者", TENANT, VerificationStatus.VERIFIED, false));
            }

            @Override
            public PublicId pseudonymFor(PublicId actorId, long schoolId) {
                return PublicId.random();
            }
        };
    }

    private static ContentSummaryQueryPort summaries() {
        return new ContentSummaryQueryPort() {
            @Override
            public ContentSummary summaryFor(ViewerAccess viewer, PublicId contentId) {
                return new ContentSummary(contentId, TENANT, 1L, "正文", CONTENT_OWNER, false, false, false);
            }
        };
    }

    /** 关注一律放行；私信准入用领域默认值（无设置行 = EVERYONE）。 */
    private static UserProfilePrivacyPort privacy() {
        return new UserProfilePrivacyPort() {
            @Override
            public ProfileAccess accessOf(ViewerAccess viewer, PublicId targetUserId) {
                return ProfileAccess.full();
            }

            @Override
            public void recordVisit(ViewerAccess viewer, PublicId targetUserId) {
            }
        };
    }

    private static RealtimeDeliveryPort realtime() {
        return new RealtimeDeliveryPort() {
            @Override
            public Result deliver(Receipt receipt) {
                return new Result(Outcome.DELIVERED_LOCAL, receipt.recipientId(), null);
            }

            @Override
            public Outcome planFor(PublicId recipientId) {
                return Outcome.DELIVERED_LOCAL;
            }

            @Override
            public void renewRoute(PublicId recipientId, long sessionGeneration, java.time.Instant now,
                                   java.time.Duration ttl) {
            }

            @Override
            public void registerRoute(RealtimeRouteToken token) {
            }

            @Override
            public Optional<RealtimeRouteToken> routeOf(PublicId recipientId) {
                return Optional.empty();
            }

            @Override
            public boolean replaceDelivered(Receipt receipt) {
                return true;
            }
        };
    }
}
