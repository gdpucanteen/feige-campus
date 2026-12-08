package com.feige.v2.bootstrap.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.social.JooqCommentRepository;
import com.feige.v2.infrastructure.db.social.JooqNotificationRepository;
import com.feige.v2.infrastructure.db.social.JooqSocialIdempotentCommandRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.social.application.CommentApplicationService;
import com.feige.v2.social.application.UserBlockApplicationService;
import com.feige.v2.social.application.NotificationApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.config.SocialOperationSettings;
import com.feige.v2.social.domain.Comment;
import com.feige.v2.social.domain.ContentInteractionVerb;
import com.feige.v2.social.port.CommentRepository;
import com.feige.v2.social.port.ContentAccessQueryPort;
import com.feige.v2.social.port.ContentSummaryQueryPort;
import com.feige.v2.social.domain.ContentSummary;
import com.feige.v2.social.domain.RealtimeRouteToken;
import com.feige.v2.social.port.IdempotentCommandRepository;
import com.feige.v2.social.port.RealtimeDeliveryPort;
import com.feige.v2.social.port.SocialActorQueryPort;
import com.feige.v2.testutil.V2TestSchemas;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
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
 * 真库回滚用例（§16.4：social 接 UnitOfWork 的验收证据）。
 *
 * <p>场景：楼中楼回复 = "幂等占有 → 子评论落库 → 父评论计数 CAS → 通知镜像"。装饰器在
 * 父评论计数那条 CAS 上注入故障——接边界之前，子评论早已各自提交，异常留下
 * "孤儿回复 + 被占死的幂等键"；接上之后，回滚把本轮抹平，同键可以安全重试。
 *
 * <p>读路径（可见性判定/作者快照/摘要）用内存桩：回滚语义只关乎<b>写</b>，读桩不参与事务。
 * 对照组用不注入故障的同一链路，证明断言查的是真实参与写入的表。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("social 评论事务原子性（真库回滚）")
class SocialCommentRollbackIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 9601L;
    private static final byte[] CIPHER_KEY = "feige-social-it-aes-key-01234567".getBytes();  // 32 字节
    private static final PublicId OWNER = PublicId.random();

    private static JdbcTemplate jdbc;
    private static org.jooq.DSLContext dsl;
    private static UnitOfWork unitOfWork;
    private static JooqCommentRepository plainComments;
    private static IdempotentCommandRepository idempotency;
    private static NotificationApplicationService notificationService;
    private static volatile boolean explodeOnParentUpdate;

    private final PublicId authorId = PublicId.random();

    @BeforeAll
    static void wireAgainstRealDatabase() {
        DriverManagerDataSource flywaySource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(flywaySource)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(flywaySource);
        // 池化 + READ COMMITTED + ThreadLocal 事务提供者：与生产同构（money/commerce IT 同款三件套）。
        javax.sql.DataSource dataSource = V2TestSchemas.pooledDataSource(MYSQL);
        org.jooq.impl.DefaultConfiguration jooqConfiguration = new org.jooq.impl.DefaultConfiguration();
        jooqConfiguration.setConnectionProvider(new org.jooq.impl.DataSourceConnectionProvider(dataSource));
        jooqConfiguration.setTransactionProvider(new org.jooq.impl.ThreadLocalTransactionProvider(
                jooqConfiguration.connectionProvider()));
        jooqConfiguration.set(SQLDialect.MYSQL);
        dsl = DSL.using(jooqConfiguration);
        unitOfWork = new JooqUnitOfWork(dsl);
        TimeProvider time = TimeProvider.system();
        var cipher = new AesGcmCipher(CIPHER_KEY);
        plainComments = new JooqCommentRepository(dsl, cipher);
        idempotency = new JooqSocialIdempotentCommandRepository(dsl, cipher, time, Duration.ofDays(7));
        notificationService = new NotificationApplicationService(new JooqNotificationRepository(dsl),
                access(), summaries(), realtime(), event -> {
                }, (tenantId, recipientId, action) -> false, () -> SocialOperationSettings.productionDefaults(), time);
    }

    @BeforeEach
    void reset() {
        explodeOnParentUpdate = false;
        jdbc.update("DELETE FROM comment_media");
        jdbc.update("DELETE FROM content_comment");
        jdbc.update("DELETE FROM idempotency_record");
        jdbc.update("DELETE FROM notification");
    }

    @AfterAll
    static void tearDown() {
        explodeOnParentUpdate = false;
    }

    @Test
    @DisplayName("父评论计数注入故障：子评论/占有/通知镜像全部回滚，父计数不变")
    void failedReplyLeavesZeroRows() {
        PublicId contentId = PublicId.random();
        PublicId parentId = PublicId.random();
        seedParent(contentId, parentId);
        CommentApplicationService service = service(new ExplodingComments(plainComments, true));

        assertThatThrownBy(() -> service.replyTo(ctx(), parentId, "回复正文", false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("IT 注入");

        assertThat(countComments()).as("孤儿子评论必须随事务回滚消失").isEqualTo(1);
        assertThat(replyCountOf(parentId)).as("父评论计数不得被部分推进").isZero();
        assertThat(countTable("idempotency_record")).as("幂等占有随回滚消失，同键可安全重试").isZero();
        assertThat(countTable("notification")).as("通知镜像随回滚消失").isZero();
    }

    @Test
    @DisplayName("对照组：不注入故障时同一回复全部落库（证明断言查的是真实参与写入的表）")
    void successfulReplyPersistsEverything() {
        PublicId contentId = PublicId.random();
        PublicId parentId = PublicId.random();
        seedParent(contentId, parentId);
        CommentApplicationService service = service(plainComments);

        PublicId created = service.replyTo(ctx(), parentId, "回复正文", false).commentId();
        assertThat(plainComments.findById(parentId).orElseThrow().replyToCommentId()).isNull();
        assertThat(plainComments.findById(created).orElseThrow().replyToCommentId()).isEqualTo(parentId);

        assertThat(countComments()).isEqualTo(2);
        assertThat(replyCountOf(parentId)).isEqualTo(1);
        assertThat(countTable("idempotency_record")).isEqualTo(1);
        // 原帖作者同时是回复对象，只保留 REPLY。
        assertThat(countTable("notification")).isEqualTo(1);
    }

    @Test
    @DisplayName("历史匿名评论实名重发在真库持久建立永久来源映射，换幂等键返回同一新一级评论")
    void legacyAnonymousRepublishMappingSurvivesDifferentIdempotencyKeys() {
        PublicId contentId = PublicId.random();
        PublicId parentId = PublicId.random();
        seedParent(contentId, parentId);
        PublicId sourceId = PublicId.random();
        plainComments.insert(Comment.post(sourceId, contentId, TENANT, authorId, true, PublicId.random(),
                VerificationStatus.UNVERIFIED, "旧匿名回复", Instant.now().minus(Duration.ofMinutes(1))));
        CommentApplicationService service = service(plainComments);

        String commandKey = "it-legacy-republish-expiry-" + System.nanoTime();
        PublicId first = service.republishLegacyAnonymous(ctx(commandKey), sourceId).commentId();
        jdbc.update("DELETE FROM idempotency_record WHERE scoped_key LIKE 'social-cmd:%'");
        PublicId afterIdempotencyExpiry = service.republishLegacyAnonymous(ctx(commandKey), sourceId).commentId();
        PublicId afterDifferentKey = service.republishLegacyAnonymous(ctx(commandKey + "-new"), sourceId).commentId();

        assertThat(afterIdempotencyExpiry).isEqualTo(first);
        assertThat(afterDifferentKey).isEqualTo(first);
        assertThat(countComments()).isEqualTo(3);
        assertThat(plainComments.findById(first).orElseThrow().anonymous()).isFalse();
        assertThat(plainComments.findById(first).orElseThrow().parentId()).isNull();
        assertThat(plainComments.legacyRepublishTarget(TENANT, authorId, sourceId)).contains(first);
        assertThat(countTable("idempotency_record")).isZero();
    }

    @Test
    @DisplayName("并发且使用不同幂等键重发同一历史评论时，源行锁和唯一映射只提交一条实名评论")
    void concurrentLegacyRepublishWithDifferentKeysCreatesOnePublicComment() throws Exception {
        PublicId contentId = PublicId.random();
        PublicId parentId = PublicId.random();
        seedParent(contentId, parentId);
        PublicId sourceId = PublicId.random();
        plainComments.insert(Comment.post(sourceId, contentId, TENANT, authorId, true, PublicId.random(),
                VerificationStatus.UNVERIFIED, "旧匿名回复", Instant.now().minus(Duration.ofMinutes(1))));
        CommentApplicationService service = service(plainComments);
        var start = new java.util.concurrent.CountDownLatch(1);
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<PublicId> submit = () -> {
                start.await();
                return service.republishLegacyAnonymous(ctx(), sourceId).commentId();
            };
            var first = executor.submit(submit);
            var second = executor.submit(submit);
            start.countDown();
            assertThat(first.get(30, java.util.concurrent.TimeUnit.SECONDS))
                    .isEqualTo(second.get(30, java.util.concurrent.TimeUnit.SECONDS));
        }
        assertThat(countComments()).isEqualTo(3);
        assertThat(countTable("notification")).isEqualTo(1);
    }

    @Test
    void concurrentSameKeyProducesOneReplyThenChangedTargetConflicts() throws Exception {
        PublicId content = PublicId.random();
        PublicId root = PublicId.random();
        seedParent(content, root);
        var service = service(plainComments);
        var command = ctx();
        var start = new java.util.concurrent.CountDownLatch(1);
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<PublicId> submit = () -> {
                start.await();
                try {
                    return service.replyTo(command, root, "once", false).commentId();
                } catch (com.feige.v2.kernel.error.V2Exception conflict) {
                    // An in-flight command may request a retry; the committed result must replay.
                    if (conflict.errorCode() != com.feige.v2.kernel.error.ErrorCode.IDEMPOTENT_REPLAY) throw conflict;
                    return null;
                }
            };
            var first = executor.submit(submit);
            var second = executor.submit(submit);
            start.countDown();
            var firstId = first.get(20, java.util.concurrent.TimeUnit.SECONDS);
            var secondId = second.get(20, java.util.concurrent.TimeUnit.SECONDS);
            PublicId committed = service.replyTo(command, root, "once", false).commentId();
            assertThat(firstId == null || firstId.equals(committed)).isTrue();
            assertThat(secondId == null || secondId.equals(committed)).isTrue();
            assertThatThrownBy(() -> service.replyTo(command, root, "once", false, List.of(), committed))
                    .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
            assertThat(countComments()).isEqualTo(2);
            assertThat(countTable("notification")).isOne();
            assertThat(plainComments.findById(committed).orElseThrow().replyToCommentId()).isEqualTo(root);
        }
    }

    @Test
    void deepContextAndEncryptedMentionsUseRealRows() {
        PublicId content = PublicId.random();
        PublicId root = PublicId.random();
        seedParent(content, root);
        var parent = plainComments.findById(root).orElseThrow();
        var ids = new java.util.ArrayList<PublicId>();
        for (int i = 0; i < 26; i++) {
            PublicId id = PublicId.random();
            plainComments.insert(Comment.reply(parent, id, authorId, false, null, VerificationStatus.VERIFIED,
                    "child" + i, Instant.now(), List.of(), null, null, null, root));
            ids.add(id);
        }
        ids.sort(java.util.Comparator.comparing(PublicId::value));
        var service = service(plainComments);
        var page = service.context(ctx().viewerAccess(), ids.get(20), null, 2, 2);
        assertThat(page.items()).extracting(CommentApplicationService.CommentView::commentId)
                .containsExactly(ids.get(22), ids.get(21), ids.get(20), ids.get(19), ids.get(18));
        assertThat(service.context(ctx().viewerAccess(), ids.get(20), page.newerCursor(), 2, 2).items())
                .extracting(CommentApplicationService.CommentView::commentId).containsExactly(ids.get(24), ids.get(23));
        assertThat(service.context(ctx().viewerAccess(), ids.get(20), page.olderCursor(), 2, 2).items())
                .extracting(CommentApplicationService.CommentView::commentId).containsExactly(ids.get(17), ids.get(16));
        var mentions = List.of(new com.feige.v2.social.domain.CommentMention(authorId, 0, 3));
        plainComments.storeMentions(root, mentions);
        assertThat(plainComments.readMentions(root)).isEqualTo(mentions);
        jdbc.update("UPDATE content_comment SET mention_ciphertext = ? WHERE id = UNHEX(REPLACE(?, '-', ''))",
                new byte[]{2, 3, 4}, root.value());
        assertThat(plainComments.readMentions(root)).isEmpty();
    }

    @Test
    void displayedMemberIdsAndCategoryReadLeaveOtherFactsUnread() {
        var repo = new JooqNotificationRepository(dsl);
        var facts = new java.util.ArrayList<com.feige.v2.social.domain.Notification>();
        for (var action : List.of("LIKE", "LIKE", "LIKE", "COMMENT", "REPLY", "DIRECT_MESSAGE")) {
            PublicId id = PublicId.random();
            var fact = com.feige.v2.social.domain.Notification.of(id, id.value(), OWNER, PublicId.random(),
                    com.feige.v2.social.domain.Notification.NotificationAction.valueOf(action),
                    com.feige.v2.social.domain.Notification.NotificationTargetType.COMMENT,
                    PublicId.random(), PublicId.random(), TENANT, null, Instant.now());
            repo.insertIfNew(fact);
            facts.add(fact);
        }
        var ids = facts.stream().map(com.feige.v2.social.domain.Notification::notificationId).toList();
        assertThatThrownBy(() -> repo.markBatchRead(OWNER, TENANT, List.of(ids.get(0), PublicId.random()), Instant.now()))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        assertThat(repo.unreadCount(OWNER, TENANT)).isEqualTo(6);
        assertThat(repo.markBatchRead(OWNER, TENANT, ids.subList(0, 2), Instant.now())).isEqualTo(2);
        assertThat(repo.markAllRead(OWNER, TENANT, Instant.now(), NotificationApplicationService.actionsOfCategory("COMMENT")))
                .isEqualTo(1);
        assertThat(repo.pageOf(OWNER, TENANT, true, null, 10).items())
                .extracting(com.feige.v2.social.domain.Notification::notificationId)
                .containsExactlyInAnyOrder(ids.get(2), ids.get(4), ids.get(5));
    }

    @Test
    void platformTradeCategoryLeavesSystemAndOtherSchoolUnread() {
        var repo = new com.feige.v2.infrastructure.db.platform.JooqNotificationFactGateway(dsl, new AesGcmCipher(CIPHER_KEY));
        var data = List.of("TRADE_ORDER", "ERRAND_RIDER_INVITE", "ANNOUNCEMENT", "RIDER_CERT");
        for (String kind : data) {
            PublicId id = PublicId.random();
            repo.appendIfAbsent(new com.feige.v2.platform.notification.NotificationFact(id, TENANT, OWNER,
                    id.value(), kind, "title", null, null, false, null, null, id.value(), null, Instant.now()));
        }
        PublicId other = PublicId.random();
        repo.appendIfAbsent(new com.feige.v2.platform.notification.NotificationFact(other, TENANT + 1, OWNER,
                other.value(), "TRADE_ORDER", "title", null, null, false, null, null, other.value(), null, Instant.now()));
        assertThat(repo.markAllInboxRead(OWNER, TENANT, Instant.now(), "TRADE")).isEqualTo(2);
        assertThat(repo.unreadInboxCountsByKind(OWNER, TENANT)).containsOnlyKeys("ANNOUNCEMENT", "RIDER_CERT");
        assertThat(repo.unreadInboxCount(OWNER, TENANT + 1)).isOne();
    }

    // ------------------------------------------------------------------ 装配

    private CommentApplicationService service(CommentRepository comments) {
        return new CommentApplicationService(comments, access(), actors(), idempotency,
                notificationService,
                new com.feige.v2.infrastructure.db.social.JooqCommentMediaAdapter(new com.feige.v2.infrastructure.storage.JooqMediaAccessAdapter(dsl)),
                () -> SocialOperationSettings.productionDefaults(), TimeProvider.system(), unitOfWork,
                new UserBlockApplicationService(new com.feige.v2.infrastructure.db.social.JooqUserBlockRepository(dsl), actors(), TimeProvider.system()));
    }

    private void seedParent(PublicId contentId, PublicId parentId) {
        // 评论继承内容行的策略快照（JooqCommentRepository.contentSnapshot JOIN content 表）：
        // 先种一条最小内容行，再种顶层评论。
        String insertContent = "INSERT INTO content (id, tenant_id, author_id, kind, state, visibility,"
                + " author_verification, policy_version, created_at, updated_at)"
                + " VALUES (UNHEX(REPLACE(?, '-', '')), ?, UNHEX(REPLACE(?, '-', '')), 'POST', 'PUBLISHED',"
                + " 'SCHOOL_ONLY', 'VERIFIED', 1, NOW(6), NOW(6))";
        jdbc.update(insertContent, contentId.value(), TENANT, OWNER.value());
        plainComments.insert(Comment.post(parentId, contentId, TENANT, OWNER, false, null,
                VerificationStatus.VERIFIED, "顶层", Instant.now()));
    }

    private SocialCommandContext ctx() {
        return ctx("it-comment-" + System.nanoTime());
    }

    private SocialCommandContext ctx(String idempotencyValue) {
        return new SocialCommandContext(
                new ActiveTenant(authorId, TENANT, TENANT, ActorRole.STUDENT, 1L, java.util.Set.of()),
                VerificationStatus.UNVERIFIED, null,
                IdempotencyKey.of(idempotencyValue), 1L, "trace-it");
    }

    private int countComments() {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM content_comment", Integer.class);
        return count == null ? 0 : count;
    }

    @Test
    @DisplayName("评论配图（V64）：media 引用与评论同事务落库，读回按 position 还原；无图评论不占行")
    void commentMediaRoundTrip() {
        PublicId contentId = PublicId.random();
        PublicId parentId = PublicId.random();
        seedParent(contentId, parentId);
        Comment parent = plainComments.findById(parentId).orElseThrow();
        PublicId mediaA = PublicId.random();
        PublicId mediaB = PublicId.random();
        Instant now = Instant.now();

        Comment withMedia = Comment.reply(parent, PublicId.random(), authorId, false, null,
                VerificationStatus.VERIFIED, "带图回复", now, java.util.List.of(mediaA, mediaB));
        Comment withoutMedia = Comment.post(PublicId.random(), contentId, TENANT, authorId, false, null,
                VerificationStatus.VERIFIED, "纯文字", now);
        plainComments.insert(withMedia);
        plainComments.insert(withoutMedia);

        // 读回：按 position 升序还原入参顺序；无图评论聚合侧同为空表
        assertThat(plainComments.findById(withMedia.id()).orElseThrow().mediaIds())
                .containsExactly(mediaA, mediaB);
        assertThat(plainComments.findById(withoutMedia.id()).orElseThrow().mediaIds()).isEmpty();

        // 行数事实：带图 2 行、无图 0 行（不是"写 null 列"而是"没有引用行"）
        Integer mediaRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM comment_media WHERE comment_id = UNHEX(REPLACE(?, '-', ''))",
                Integer.class, withMedia.id().value());
        assertThat(mediaRows).isEqualTo(2);
        Integer orphanRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM comment_media WHERE comment_id = UNHEX(REPLACE(?, '-', ''))",
                Integer.class, withoutMedia.id().value());
        assertThat(orphanRows).isZero();

        // 列表读路径（topLevelOf/repliesOf）整页批量装载配图，与 findById 同值
        assertThat(plainComments.repliesOf(parentId, null, 10).items().get(0).mediaIds())
                .containsExactly(mediaA, mediaB);
        assertThat(plainComments.topLevelOf(contentId, null, 10, false).items())
                .allSatisfy(comment -> assertThat(comment.mediaIds()).isEmpty());
    }

    private int countTable(String table) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
        return count == null ? 0 : count;
    }

    /** 表上没有 reply_count 列：回复数由子行推导（与仓储读路径同一口径）。 */
    private int replyCountOf(PublicId commentId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM content_comment WHERE parent_id = UNHEX(REPLACE(?, '-', ''))",
                Integer.class, commentId.value());
        return count == null ? -1 : count;
    }

    // ------------------------------------------------------------------ 读桩与故障注入

    /** 可见性判定的读桩：全部放行（回滚语义只关乎写，读桩不参与事务）。 */
    private static ContentAccessQueryPort access() {
        return new ContentAccessQueryPort() {
            @Override
            public AccessDecision decideRead(com.feige.v2.contracts.access.ViewerAccess viewer,
                                             PublicId contentId) {
                return AccessDecision.allow();
            }

            @Override
            public AccessDecision decideInteract(com.feige.v2.contracts.access.ViewerAccess viewer,
                                                 PublicId contentId, ContentInteractionVerb verb) {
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
                return Optional.of(OWNER);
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
                return Optional.of(new AuthorSnapshot(actorId, "作者", TENANT,
                        VerificationStatus.VERIFIED, false));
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
            public ContentSummary summaryFor(com.feige.v2.contracts.access.ViewerAccess viewer,
                                             PublicId contentId) {
                return new ContentSummary(contentId, TENANT, 1L, "正文", OWNER, false, false, false);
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

    /**
     * 故障注入装饰器：子评论 INSERT 上抛注入异常，其余调用原样透传。
     * P1-13 起回复不再回写父行（reply_count 读侧推导），回复事务里唯一可炸的写就是
     * 子评论 insert 本身——炸它同样验证"任一写失败 ⇒ 整事务回滚零残留"。
     */
    private record ExplodingComments(JooqCommentRepository delegate, boolean failOnInsert)
            implements CommentRepository {

        @Override
        public void insert(Comment comment) {
            delegate.insert(comment);
            if (failOnInsert) {
                throw new IllegalStateException("IT 注入的子评论落库故障");
            }
        }

        @Override
        public void update(Comment comment, long expectedLockVersion) {
            delegate.update(comment, expectedLockVersion);
        }

        @Override
        public Optional<Comment> findById(PublicId commentId) {
            return delegate.findById(commentId);
        }

        @Override
        public com.feige.v2.kernel.pagination.CursorPage<Comment> topLevelOf(PublicId contentId, String cursor,
                                                                            int limit, boolean hottest) {
            return delegate.topLevelOf(contentId, cursor, limit, hottest);
        }

        @Override
        public com.feige.v2.kernel.pagination.CursorPage<Comment> repliesOf(PublicId rootCommentId, String cursor,
                                                                           int limit) {
            return delegate.repliesOf(rootCommentId, cursor, limit);
        }

        @Override
        public com.feige.v2.kernel.pagination.CursorPage<Comment> byAuthor(PublicId authorId, long tenantId,
                                                                          String cursor, int limit) {
            return delegate.byAuthor(authorId, tenantId, cursor, limit);
        }

        @Override
        public long countOf(PublicId contentId) {
            return delegate.countOf(contentId);
        }

        @Override
        public Optional<java.time.Instant> lastAuthoredAt(long tenantId, PublicId authorId) {
            return delegate.lastAuthoredAt(tenantId, authorId);
        }

        @Override
        public long countAuthoredSince(long tenantId, PublicId authorId, java.time.Instant since) {
            return delegate.countAuthoredSince(tenantId, authorId, since);
        }

        @Override
        public com.feige.v2.kernel.pagination.CursorPage<Comment> adminPageOfContent(
                long tenantId, PublicId contentId, String cursor, int limit) {
            return delegate.adminPageOfContent(tenantId, contentId, cursor, limit);
        }

        @Override
        public com.feige.v2.kernel.pagination.CursorPage<Comment> adminPageByAuthor(
                long tenantId, PublicId authorId, String cursor, int limit) {
            return delegate.adminPageByAuthor(tenantId, authorId, cursor, limit);
        }

        @Override
        public java.util.List<Comment> recentOf(PublicId contentId, int limit) {
            return delegate.recentOf(contentId, limit);
        }

        @Override
        public java.util.Map<PublicId, java.util.List<Comment>> recentRepliesByRootIds(
                java.util.Collection<PublicId> rootIds, int limit) {
            return delegate.recentRepliesByRootIds(rootIds, limit);
        }

        @Override
        public java.util.Optional<com.feige.v2.kernel.anon.AnonymousPersona> findAuthorPersonaInThread(
                PublicId contentId, PublicId authorId) {
            return delegate.findAuthorPersonaInThread(contentId, authorId);
        }

        @Override
        public java.util.Set<com.feige.v2.kernel.anon.AnonymousPersona> findThreadPersonas(PublicId contentId) {
            return delegate.findThreadPersonas(contentId);
        }
    }
}
