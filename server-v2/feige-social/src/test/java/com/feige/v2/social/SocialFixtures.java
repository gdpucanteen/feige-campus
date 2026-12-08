package com.feige.v2.social;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.social.application.AppealApplicationService;
import com.feige.v2.social.application.CommentApplicationService;
import com.feige.v2.social.application.DirectMessageApplicationService;
import com.feige.v2.social.application.FavoriteApplicationService;
import com.feige.v2.social.application.FollowApplicationService;
import com.feige.v2.social.application.NotificationApplicationService;
import com.feige.v2.social.application.ProfilePrivacyApplicationService;
import com.feige.v2.social.application.ReactionApplicationService;
import com.feige.v2.social.application.ReportApplicationService;
import com.feige.v2.social.application.ReportOutcomeQuery;
import com.feige.v2.social.application.UserBlockApplicationService;
import com.feige.v2.social.application.UserRestrictApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.config.SocialOperationSettings;
import com.feige.v2.social.domain.Comment;
import com.feige.v2.social.domain.CommentStatus;
import com.feige.v2.social.domain.ContentInteractionVerb;
import com.feige.v2.social.domain.ContentSummary;
import com.feige.v2.social.domain.Conversation;
import com.feige.v2.social.domain.ConversationListScope;
import com.feige.v2.social.domain.UserBlock;
import com.feige.v2.social.domain.DirectMessage;
import com.feige.v2.social.domain.FavoriteFolder;
import com.feige.v2.social.domain.FollowFact;
import com.feige.v2.social.domain.Notification;
import com.feige.v2.social.domain.ProfilePrivacySettings;
import com.feige.v2.social.domain.ProfilePrivacySettings.DirectMessagePolicy;
import com.feige.v2.social.domain.RealtimeRouteToken;
import com.feige.v2.social.domain.Reaction;
import com.feige.v2.social.domain.ReactionKind;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.domain.Report;
import com.feige.v2.social.port.CommentRepository;
import com.feige.v2.social.port.ContentAccessQueryPort;
import com.feige.v2.social.port.ContentModerationPort;
import com.feige.v2.social.port.ContentSummaryQueryPort;
import com.feige.v2.social.port.ConversationRepository;
import com.feige.v2.social.port.DirectMessageRepository;
import com.feige.v2.social.port.DomainEventPublisher;
import com.feige.v2.social.port.FavoriteRepository;
import com.feige.v2.social.port.FollowRepository;
import com.feige.v2.social.port.IdempotentCommandRepository;
import com.feige.v2.social.port.IdempotentNotificationRepository;
import com.feige.v2.social.port.ProfileAccess;
import com.feige.v2.social.port.ProfilePrivacySettingsPort;
import com.feige.v2.social.port.RealtimeDeliveryPort;
import com.feige.v2.social.port.ReactionRepository;
import com.feige.v2.social.port.ReportRepository;
import com.feige.v2.social.port.SocialActorQueryPort;
import com.feige.v2.social.port.UserProfilePrivacyPort;
import com.feige.v2.contracts.event.DomainEventEnvelope;

/**
 * 社交侧内存 fake 与脚手架：无 Docker、无数据库、无 Spring。
 *
 * <p>fake 的 {@link FakeContentAccess} 只是内容策略的<b>替身</b>：生产实现由 infrastructure
 * 把 {@code ContentAccessQueryPort} 适配到 feige-content 的 ContentAccessPolicy（社交模块不依赖它）。
 * 因此这里的测试覆盖的是"社交各出口是否真的问了端口、拿到拒绝后是否真的脱敏"，
 * 而矩阵本身在 feige-content 侧验证。
 */
public final class SocialFixtures {

    public static final String SECRET_BODY = "受闸门保护的内容正文";
    public static final String SECRET_COMMENT = "评论正文标记-COMMENT";
    public static final String SECRET_REPLY = "楼中楼回复标记-REPLY";
    public static final String SECRET_DM = "私信正文标记-DM";
    public static final long SCHOOL_A = 100L;
    public static final long SCHOOL_B = 200L;

    public static final PublicId CONTENT_OWNER = id("a0");
    public static final PublicId VERIFIED_COMMENTER = id("a3");
    public static final PublicId UNVERIFIED_READER = id("a4");
    public static final PublicId OTHER_SCHOOL_READER = id("a5");
    public static final PublicId DM_SENDER = id("a6");
    public static final PublicId DM_RECEIVER = id("a7");
    public static final PublicId OWNER_INSTANCE = id("b0");
    public static final PublicId OTHER_INSTANCE = id("b1");
    public static final PublicId GATED_CONTENT = id("c0");
    public static final PublicId OPEN_CONTENT = id("c1");

    private SocialFixtures() {
    }

    public static PublicId id(String tail) {
        return PublicId.parse("01991306-7c39-7000-8000-0000000000" + tail);
    }

    public static final class World {

        public final TimeProvider time = TimeProvider.fixed(Instant.parse("2026-09-18T10:00:00Z"));
        // 防注水三闸（2026-10-24）在公共台架上默认关闭（间隔 0 / 每日 0 / 机审 0）：
        // 台架时钟是固定值，开着冷却闸会让所有"同一作者连发两条"的既有用例全部撞 429。
        // 节奏/机审的行为验收在 CommentFloodGatesTest 里用自己的供给器专项打开。
        public final SocialOperationSettings settings = new SocialOperationSettings(20, 10, 3,
                Duration.ofMinutes(5), Duration.ofDays(90), 50, 5, 0, 0, 0);
        public final FakeContentAccess contentAccess = new FakeContentAccess();
        public final FakeContentSummary contentSummaries = new FakeContentSummary(contentAccess);
        public final InMemoryActorPort actors = new InMemoryActorPort();
        public final InMemoryCommentRepository comments = new InMemoryCommentRepository();
        public final InMemoryReactionRepository reactions = new InMemoryReactionRepository();
        // 收藏夹 fake 需要看到条目表才能派生计数（与 DB 同口径）：条目由 reactions 侧登记/清理
        public final InMemoryFavoriteRepository folders = new InMemoryFavoriteRepository(reactions);
        public final InMemoryReportRepository reports = new InMemoryReportRepository();
        public final InMemoryFollowRepository follows = new InMemoryFollowRepository();
        public final InMemoryUserRestrictRepository restricts = new InMemoryUserRestrictRepository();
        public final InMemoryNotificationRepository notifications = new InMemoryNotificationRepository();
        public final InMemoryConversationRepository conversations = new InMemoryConversationRepository();
        // V125：会话置顶/免打扰偏好（按参与者维度）。
        public final InMemoryConversationParticipantPrefRepository prefs =
                new InMemoryConversationParticipantPrefRepository();
        // 未读总览（R-3）的会话级谓词（隐藏请求/限制对端）需要会话事实：与收藏夹 fake 注入
        // reactions 同款构造注入（字段初始化顺序保证 conversations 先就位）。
        public final InMemoryDirectMessageRepository messages = new InMemoryDirectMessageRepository(conversations);
        public final InMemoryIdempotency idempotency = new InMemoryIdempotency();
        public final FakeRealtime realtime = new FakeRealtime();
        public final FakeModeration moderation = new FakeModeration();
        public final RecordingEvents events = new RecordingEvents();
        public final FakePrivacy privacy = new FakePrivacy();
        public final InMemoryProfilePrivacySettings profilePrivacy = new InMemoryProfilePrivacySettings();
        public final InMemoryUserBlocks userBlocks = new InMemoryUserBlocks();
        /**
         * 商品可见性闸（测试台可控）：登记在这里的商品对举报服务视同"已下架/跨校/不存在"——
         * 与生产 {@code visibleInTenant}（同租户 + ON_SALE + 未软删）不可见时同答 404。
         */
        public final java.util.Set<PublicId> hiddenListings = java.util.concurrent.ConcurrentHashMap.newKeySet();
        public final java.util.Set<PublicId> reportableMessages = java.util.concurrent.ConcurrentHashMap.newKeySet();

        public final NotificationApplicationService notificationService;
        public final CommentApplicationService commentService;
        public final ReactionApplicationService reactionService;
        public final FavoriteApplicationService favoriteService;
        public final ReportApplicationService reportService;
        private final ThreadLocal<Boolean> reportTransaction = ThreadLocal.withInitial(() -> false);
        private final UnitOfWork reportUnitOfWork = new UnitOfWork() {
            @Override
            public <T> T inTransaction(java.util.function.Supplier<T> action) {
                boolean previous = reportTransaction.get();
                reportTransaction.set(true);
                try {
                    return action.get();
                } finally {
                    reportTransaction.set(previous);
                }
            }

            @Override
            public boolean inTransaction() {
                return reportTransaction.get();
            }
        };
        public final FollowApplicationService followService;
        public final DirectMessageApplicationService messageService;
        public final ProfilePrivacyApplicationService privacySettingsService;
        public final InMemoryAppealRepository appeals = new InMemoryAppealRepository();
        public final AppealApplicationService appealService;
        public final UserBlockApplicationService userBlockService;
        public final UserRestrictApplicationService restrictService;

        public World() {
            actors.register(CONTENT_OWNER, "内容作者", SCHOOL_A, VerificationStatus.VERIFIED);
            actors.register(VERIFIED_COMMENTER, "认证同学", SCHOOL_A, VerificationStatus.VERIFIED);
            actors.register(UNVERIFIED_READER, "未认证同学", SCHOOL_A, VerificationStatus.UNVERIFIED);
            actors.register(OTHER_SCHOOL_READER, "外校同学", SCHOOL_B, VerificationStatus.VERIFIED);
            actors.register(DM_SENDER, "发信人", SCHOOL_A, VerificationStatus.VERIFIED);
            actors.register(DM_RECEIVER, "收信人", SCHOOL_A, VerificationStatus.UNVERIFIED);
            // 运行参数供给器（B5 二期热更语义）：测试台给固定值供给，行为与冻结快照一致
            java.util.function.Supplier<SocialOperationSettings> settingsSupplier = () -> settings;
            this.notificationService = new NotificationApplicationService(notifications, contentAccess,
                    contentSummaries, realtime, events, (tenantId, recipientId, action) -> false, settingsSupplier, time);
            // 与 SocialConfiguration.compose 同款装配（PMX-P1-12）：台架也走"通知渲染回读举报行"，
            // 否则台架绿而生产装配漏接这一根线是两种不同的行为。
            this.notificationService.setReportOutcomes(new ReportOutcomeQuery(reports));
            this.userBlockService = new UserBlockApplicationService(userBlocks, actors, time);
            this.commentService = new CommentApplicationService(comments, contentAccess, actors, idempotency,
                    notificationService,
                    // 配图闸的测试台实现：放行（存在/归属判定由 jOOQ 适配器与交付面测试覆盖，
                    // 领域面这里只验收"引用冻结进聚合并随视图出栈"）
                    (tenantId, actorId, mediaIds) -> { }, settingsSupplier, time, UnitOfWork.passthrough(), userBlockService);
            this.reactionService = new ReactionApplicationService(reactions, comments, contentAccess,
                    actors, (tenantId, listingId) -> true, notificationService, time,
                    UnitOfWork.passthrough());
            this.favoriteService = new FavoriteApplicationService(folders, reactions, comments, contentAccess,
                    contentSummaries, (tenantId, listingId) -> true, reactionService, settingsSupplier, time,
                    UnitOfWork.passthrough());
            this.reportService = new ReportApplicationService(reports, comments, commentService, contentAccess,
                    moderation, actors, notificationService, settingsSupplier, time,
                    reportUnitOfWork, (tenantId, listingId) -> !hiddenListings.contains(listingId),
                    (tenantId, reporterId, messageId) -> tenantId == SCHOOL_A
                            && (reporterId.equals(DM_SENDER) || reporterId.equals(DM_RECEIVER))
                            && reportableMessages.contains(messageId));
            this.commentService.setMentionFollows(follows);
            this.followService = new FollowApplicationService(follows, privacy, profilePrivacy, actors,
                    notificationService, time, UnitOfWork.passthrough());
            this.privacySettingsService = new ProfilePrivacyApplicationService(profilePrivacy, follows);
            // 申诉用例（W2-I-P1-002）：仓储内存假件 + 治理事实走 FakeContentAccess.governanceFactOf。
            this.appealService = new AppealApplicationService(appeals, comments, contentAccess,
                    notificationService, time, UnitOfWork.passthrough());
            this.restrictService = new UserRestrictApplicationService(restricts, actors, time);
            this.messageService = new DirectMessageApplicationService(conversations, messages, contentAccess,
                    contentSummaries, realtime, actors, notificationService, events, settingsSupplier, time,
                    privacySettingsService, userBlockService, restrictService, follows, prefs,
                    UnitOfWork.passthrough());
            this.reportService.setDirectMessageReportAuthorizer((reporter, messageId) -> {
                if (!reportUnitOfWork.inTransaction()) {
                    throw new IllegalStateException("私信历史权限必须在举报写事务内校验");
                }
                if (reporter.tenantId() != SCHOOL_A || !reporter.actorId().equals(DM_RECEIVER)
                        || !reportableMessages.contains(messageId)) {
                    throw com.feige.v2.kernel.error.ErrorCode.RESOURCE_NOT_FOUND
                            .of("私信不存在或不可举报");
                }
            });
        }

        /** 一条"认证用户发布、学校已开启闸门"的内容。 */
        public void gatedContent(PublicId contentId, PublicId owner, SchoolAccessPolicyMode mode) {
            contentAccess.register(contentId, owner, SCHOOL_A, true, mode);
        }

        public void openContent(PublicId contentId, PublicId owner) {
            contentAccess.register(contentId, owner, SCHOOL_A, true, SchoolAccessPolicyMode.OFF);
        }

        public static SocialCommandContext ctx(PublicId actorId, ActorRole role, long tenantId,
                                               VerificationStatus verification, Long verificationSchool,
                                               String idempotencyValue) {
            return new SocialCommandContext(new ActiveTenant(actorId, tenantId, tenantId, role, 1L, Set.of()),
                    verification, verificationSchool,
                    com.feige.v2.contracts.idempotency.IdempotencyKey.of(idempotencyValue), 1L, "trace-1");
        }

        public SocialCommandContext verifiedCommenter(String key) {
            return ctx(VERIFIED_COMMENTER, ActorRole.STUDENT, SCHOOL_A, VerificationStatus.VERIFIED, SCHOOL_A, key);
        }

        public SocialCommandContext unverifiedReader(String key) {
            return ctx(UNVERIFIED_READER, ActorRole.STUDENT, SCHOOL_A, VerificationStatus.UNVERIFIED, null, key);
        }

        public SocialCommandContext owner(String key) {
            return ctx(CONTENT_OWNER, ActorRole.STUDENT, SCHOOL_A, VerificationStatus.VERIFIED, SCHOOL_A, key);
        }

        public SocialCommandContext admin(String key) {
            return ctx(id("ad"), ActorRole.SCHOOL_ADMIN, SCHOOL_A, VerificationStatus.VERIFIED, SCHOOL_A, key);
        }

        public ViewerAccess unverifiedViewer() {
            return new ViewerAccess(UNVERIFIED_READER, ActorRole.STUDENT, SCHOOL_A,
                    VerificationStatus.UNVERIFIED, null, 1L);
        }

        public ViewerAccess verifiedViewer() {
            return new ViewerAccess(VERIFIED_COMMENTER, ActorRole.STUDENT, SCHOOL_A, VerificationStatus.VERIFIED,
                    SCHOOL_A, 1L);
        }

        public ViewerAccess ownerViewer() {
            return new ViewerAccess(CONTENT_OWNER, ActorRole.STUDENT, SCHOOL_A, VerificationStatus.VERIFIED,
                    SCHOOL_A, 1L);
        }

        public ViewerAccess newViewer(PublicId actorId, VerificationStatus status, Long verificationSchool) {
            return new ViewerAccess(actorId, ActorRole.STUDENT, SCHOOL_A, status, verificationSchool, 1L);
        }

        public SocialCommandContext sender(String key) {
            return ctx(DM_SENDER, ActorRole.STUDENT, SCHOOL_A, VerificationStatus.VERIFIED, SCHOOL_A, key);
        }

        public SocialCommandContext receiver(String key) {
            return ctx(DM_RECEIVER, ActorRole.STUDENT, SCHOOL_A, VerificationStatus.UNVERIFIED, null, key);
        }

        public List<Comment> rawComments() {
            return comments.all();
        }
    }

    // ------------------------------------------------------------------ 内容端口替身

    /** 内容闸门替身：与 feige-content 的 AccessPolicyEngine 同一判定口径。 */
    public static final class FakeContentAccess implements ContentAccessQueryPort {

        private record Gate(long tenantId, PublicId owner, boolean authorVerified, SchoolAccessPolicyMode mode,
                            boolean anonymousAuthor, boolean deleted,
                            com.feige.v2.kernel.anon.AnonymousPersona persona,
                            boolean governanceHidden, boolean governanceCollapsed) {

            private Gate(long tenantId, PublicId owner, boolean authorVerified, SchoolAccessPolicyMode mode,
                         boolean anonymousAuthor, boolean deleted,
                         com.feige.v2.kernel.anon.AnonymousPersona persona) {
                this(tenantId, owner, authorVerified, mode, anonymousAuthor, deleted, persona, false, false);
            }
        }

        private final Map<String, Gate> gates = new ConcurrentHashMap<>();

        public void register(PublicId contentId, PublicId owner, long tenantId, boolean authorVerified,
                             SchoolAccessPolicyMode mode) {
            register(contentId, owner, tenantId, authorVerified, mode, null);
        }

        /** 注册匿名内容（V138 persona）：gate 记住帖主 persona，供 personaFactOf 撑起楼主复用分支。 */
        public void register(PublicId contentId, PublicId owner, long tenantId, boolean authorVerified,
                             SchoolAccessPolicyMode mode, com.feige.v2.kernel.anon.AnonymousPersona persona) {
            gates.put(contentId.value(), new Gate(tenantId, owner, authorVerified, mode,
                    persona != null, false, persona));
        }

        /** 注册被治理内容（申诉受理用）：hidden/collapsed 两格进 Gate。 */
        public void registerGoverned(PublicId contentId, PublicId owner, long tenantId,
                                     boolean hidden, boolean collapsed) {
            Gate base = gates.get(contentId.value());
            if (base != null) {
                gates.put(contentId.value(), new Gate(base.tenantId(), base.owner(), base.authorVerified(),
                        base.mode(), base.anonymousAuthor(), base.deleted(), base.persona(), hidden, collapsed));
                return;
            }
            gates.put(contentId.value(), new Gate(tenantId, owner, true, SchoolAccessPolicyMode.OFF,
                    false, false, null, hidden, collapsed));
        }

        /** @return 帖主 persona（匿名内容注册时给出）；测试断言楼主评论复用分支用。 */
        public com.feige.v2.kernel.anon.AnonymousPersona personaOf(PublicId contentId) {
            Gate gate = gates.get(contentId.value());
            return gate == null ? null : gate.persona();
        }

        public void markDeleted(PublicId contentId) {
            Gate gate = gates.get(contentId.value());
            gates.put(contentId.value(), new Gate(gate.tenantId(), gate.owner(), gate.authorVerified(), gate.mode(),
                    gate.anonymousAuthor(), true, gate.persona()));
        }

        public SchoolAccessPolicyMode modeOf(PublicId contentId) {
            Gate gate = gates.get(contentId.value());
            return gate == null ? SchoolAccessPolicyMode.OFF : gate.mode();
        }

        @Override
        public AccessDecision decideRead(ViewerAccess viewer, PublicId contentId) {
            Gate gate = gates.get(contentId.value());
            if (gate == null) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("内容不存在: " + contentId);
            }
            if (gate.deleted()) {
                return AccessDecision.deny(ErrorCode.CONTENT_DELETED);
            }
            if (viewer.actorId() != null && viewer.actorId().equals(gate.owner())) {
                return AccessDecision.allow();
            }
            if (!gate.authorVerified() || gate.mode() == SchoolAccessPolicyMode.OFF) {
                return AccessDecision.allow();
            }
            if (!viewer.verified()) {
                return AccessDecision.deny(ErrorCode.STUDENT_VERIFICATION_REQUIRED);
            }
            if (gate.mode() == SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL
                    && !Objects.equals(viewer.verificationSchoolId(), gate.tenantId())) {
                return AccessDecision.deny(ErrorCode.STUDENT_VERIFICATION_REQUIRED);
            }
            return AccessDecision.allow();
        }

        @Override
        public AccessDecision decideInteract(ViewerAccess viewer, PublicId contentId, ContentInteractionVerb verb) {
            return decideRead(viewer, contentId);
        }

        @Override
        public Optional<Long> tenantOf(PublicId contentId) {
            return Optional.ofNullable(gates.get(contentId.value())).map(Gate::tenantId);
        }

        @Override
        public boolean deleted(PublicId contentId) {
            Gate gate = gates.get(contentId.value());
            return gate != null && gate.deleted();
        }

        @Override
        public Optional<PublicId> ownerForNotification(PublicId contentId) {
            return Optional.ofNullable(gates.get(contentId.value())).map(Gate::owner);
        }

        /** 楼主复用分支的事实源（V138 §4.3）：fake 直读 gate 上注册的 persona。 */
        @Override
        public java.util.Optional<ContentPersonaFact> personaFactOf(PublicId contentId) {
            Gate gate = gates.get(contentId.value());
            if (gate == null) {
                return Optional.empty();
            }
            return Optional.of(new ContentPersonaFact(gate.owner(), gate.anonymousAuthor(),
                    Optional.ofNullable(gate.persona())));
        }

        @Override
        public java.util.Optional<ContentGovernanceFact> governanceFactOf(PublicId contentId) {
            Gate gate = gates.get(contentId.value());
            if (gate == null) {
                return Optional.empty();
            }
            return Optional.of(new ContentGovernanceFact(gate.owner(), gate.governanceHidden(),
                    gate.governanceCollapsed()));
        }

        @Override
        public long policyVersionOf(long tenantId) {
            return 1L;
        }
    }

    /** 摘要端口替身：无权时返回占位摘要，有权时返回正文前缀。 */
    public static final class FakeContentSummary implements ContentSummaryQueryPort {

        private final FakeContentAccess access;
        public final Map<String, String> bodies = new ConcurrentHashMap<>();

        FakeContentSummary(FakeContentAccess access) {
            this.access = access;
        }

        public void seed(PublicId contentId, String body) {
            bodies.put(contentId.value(), body);
        }

        @Override
        public ContentSummary summaryFor(ViewerAccess viewer, PublicId contentId) {
            AccessDecision decision = access.decideRead(viewer, contentId);
            PublicId owner = access.ownerForNotification(contentId).orElse(null);
            if (!decision.allowed()) {
                return new ContentSummary(contentId, 0L, 1L, AccessDecision.MASKED_EXCERPT, null, false, true,
                        decision.denial() == ErrorCode.CONTENT_DELETED);
            }
            return new ContentSummary(contentId, 0L, 1L, bodies.getOrDefault(contentId.value(), ""), owner, false,
                    false, false);
        }
    }

    // ------------------------------------------------------------------ 账号 / 幂等

    public static final class InMemoryActorPort implements SocialActorQueryPort {

        private final Map<String, AuthorSnapshot> actors = new ConcurrentHashMap<>();
        private final Map<String, PublicId> pseudonyms = new ConcurrentHashMap<>();

        public void register(PublicId id, String handle, Long homeSchool, VerificationStatus status) {
            actors.put(id.value(), new AuthorSnapshot(id, handle, homeSchool, status, false));
        }

        /** 注销账号（A1 缺席兜底用）：模拟账号行被删后的历史评论读取。 */
        public void unregister(PublicId id) {
            actors.remove(id.value());
        }

        @Override
        public Optional<AuthorSnapshot> findActor(PublicId actorId) {
            return Optional.ofNullable(actors.get(actorId.value()));
        }

        /** 与生产 JooqSocialActorQuery.handlesOf 同口径：注册过的账号批量回 display_name。 */
        @Override
        public java.util.Map<PublicId, String> handlesOf(java.util.Collection<PublicId> actorIds) {
            java.util.Map<PublicId, String> found = new java.util.LinkedHashMap<>();
            for (PublicId actorId : actorIds) {
                AuthorSnapshot snapshot = actors.get(actorId.value());
                if (snapshot != null) {
                    found.put(actorId, snapshot.handle());
                }
            }
            return java.util.Map.copyOf(found);
        }

        @Override
        public PublicId pseudonymFor(PublicId actorId, long schoolId) {
            return pseudonyms.computeIfAbsent(actorId.value() + "@" + schoolId, key -> PublicId.random());
        }
    }

    /** 申诉仓储内存假件（W2-I-P1-002 测试切片）：行存 Map，CAS 校验与 OPEN 查询同生产口径。 */
    public static final class InMemoryAppealRepository implements com.feige.v2.social.port.AppealRepository {

        private final Map<String, com.feige.v2.social.domain.Appeal> rows = new ConcurrentHashMap<>();

        public int size() {
            return rows.size();
        }

        @Override
        public void insert(com.feige.v2.social.domain.Appeal appeal) {
            if (rows.putIfAbsent(appeal.id().value(), appeal) != null) {
                throw ErrorCode.CONFLICT.of("申诉 " + appeal.id() + " 已存在");
            }
        }

        @Override
        public java.util.Optional<com.feige.v2.social.domain.Appeal> findById(PublicId appealId) {
            return java.util.Optional.ofNullable(rows.get(appealId.value()));
        }

        @Override
        public java.util.Optional<com.feige.v2.social.domain.Appeal> findOpenByTarget(
                long tenantId, com.feige.v2.social.domain.Appeal.TargetType targetType, PublicId targetId) {
            return rows.values().stream()
                    .filter(appeal -> appeal.tenantId() == tenantId)
                    .filter(appeal -> appeal.targetType() == targetType)
                    .filter(appeal -> appeal.targetId().equals(targetId))
                    .filter(appeal -> appeal.status() == com.feige.v2.social.domain.Appeal.Status.OPEN)
                    .findFirst();
        }

        @Override
        public com.feige.v2.kernel.pagination.CursorPage<com.feige.v2.social.domain.Appeal> pageByAppellant(
                long tenantId, PublicId appellantId, String cursor, int limit) {
            var matches = rows.values().stream()
                    .filter(appeal -> appeal.tenantId() == tenantId)
                    .filter(appeal -> appeal.appellantId().equals(appellantId))
                    .sorted(java.util.Comparator.comparing(com.feige.v2.social.domain.Appeal::createdAt).reversed())
                    .toList();
            return page(matches, limit, appeal -> appeal.id().value(), cursor);
        }

        @Override
        public com.feige.v2.kernel.pagination.CursorPage<com.feige.v2.social.domain.Appeal> pageOpenByDue(
                long tenantId, String cursor, int limit) {
            var matches = rows.values().stream()
                    .filter(appeal -> appeal.tenantId() == tenantId)
                    .filter(appeal -> appeal.status() == com.feige.v2.social.domain.Appeal.Status.OPEN)
                    .sorted(java.util.Comparator.comparing(com.feige.v2.social.domain.Appeal::dueAt))
                    .toList();
            return page(matches, limit, appeal -> String.valueOf(appeal.dueAt().toEpochMilli()), cursor);
        }

        @Override
        public void update(com.feige.v2.social.domain.Appeal appeal, long expectedVersion) {
            if (appeal.version() != expectedVersion + 1) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("申诉乐观锁冲突");
            }
            rows.put(appeal.id().value(), appeal);
        }

        private static com.feige.v2.kernel.pagination.CursorPage<com.feige.v2.social.domain.Appeal> page(
                java.util.List<com.feige.v2.social.domain.Appeal> matches, int limit,
                java.util.function.Function<com.feige.v2.social.domain.Appeal, String> keyOf, String cursor) {
            java.util.List<com.feige.v2.social.domain.Appeal> items = cursor == null ? matches : matches.stream()
                    .filter(appeal -> !appeal.id().value().equals(cursor))
                    .toList();
            boolean hasMore = items.size() > limit;
            java.util.List<com.feige.v2.social.domain.Appeal> shown = hasMore ? items.subList(0, limit) : items;
            return new com.feige.v2.kernel.pagination.CursorPage<>(java.util.List.copyOf(shown),
                    hasMore ? keyOf.apply(shown.get(shown.size() - 1)) : null, hasMore);
        }
    }

    public static final class InMemoryIdempotency implements IdempotentCommandRepository {

        private final Map<String, String> results = new ConcurrentHashMap<>();
        private final Set<String> inFlight = ConcurrentHashMap.newKeySet();

        @Override
        public State start(String scopedKey, PublicId actorId, String action) {
            if (results.containsKey(scopedKey)) {
                return State.REPLAY;
            }
            return inFlight.add(scopedKey) ? State.PROCEED : State.IN_FLIGHT;
        }

        @Override
        public Optional<String> existingResult(String scopedKey) {
            return Optional.ofNullable(results.get(scopedKey));
        }

        @Override
        public void complete(String scopedKey, String resultRef) {
            inFlight.remove(scopedKey);
            results.put(scopedKey, resultRef);
        }

        @Override
        public void abandon(String scopedKey) {
            inFlight.remove(scopedKey);
        }
    }

    // ------------------------------------------------------------------ 仓储 fake

    public static final class InMemoryCommentRepository implements CommentRepository {

        private final Map<PublicId, List<com.feige.v2.social.domain.CommentMention>> mentions = new ConcurrentHashMap<>();

        public void storeMentions(PublicId id, List<com.feige.v2.social.domain.CommentMention> list) {
            mentions.put(id, List.copyOf(list));
        }

        public List<com.feige.v2.social.domain.CommentMention> readMentions(PublicId id) {
            return mentions.getOrDefault(id, List.of());
        }

        private final Map<String, Comment> rows = new ConcurrentHashMap<>();
        private final Map<String, PublicId> legacyRepublishes = new ConcurrentHashMap<>();

        /** 版本戳：内存 fake 也要复刻 {@code UPDATE ... WHERE id = ? AND version = ?}。
         *  内存里存的是同一个可变聚合引用，聚合在调用 update 前就已自增 lockVersion，
         *  直接读 stored.lockVersion() 会把一次正常更新误判成并发冲突。 */
        private final Map<String, Long> versions = new ConcurrentHashMap<>();

        @Override
        public void insert(Comment comment) {
            rows.put(comment.id().value(), comment);
            versions.put(comment.id().value(), comment.lockVersion());
        }

        /** 生产 jOOQ 的 reply_count 是按 root_id 子查询推导的，父行本不应被回复路径改写；
         * 该计数让"回复不得触碰父行"成为可断言的回归口径（论坛 P1-13）。 */
        final java.util.concurrent.atomic.AtomicInteger updateCalls = new java.util.concurrent.atomic.AtomicInteger();

        @Override
        public void update(Comment comment, long expectedLockVersion) {
            updateCalls.incrementAndGet();
            Comment stored = rows.get(comment.id().value());
            if (stored == null) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("评论不存在");
            }
            Long stamped = versions.get(comment.id().value());
            if (stamped == null || stamped != expectedLockVersion) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("评论并发更新冲突");
            }
            versions.put(comment.id().value(), comment.lockVersion());
            rows.put(comment.id().value(), comment);
        }

        @Override
        public List<Comment> contextSide(long tenantId, PublicId content, PublicId root,
                                         PublicId anchor, boolean newer, int limit) {
            return rows.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.contentId().equals(content)
                            && root.equals(row.parentId()) && !row.anonymous())
                    .filter(row -> anchor == null || (newer ? PublicId.compare(row.id(), anchor) > 0
                            : PublicId.compare(row.id(), anchor) < 0))
                    .sorted(newer ? ID_DESC.reversed() : ID_DESC).limit(limit).toList();
        }

        @Override
        public Optional<Comment> findById(PublicId commentId) {
            return Optional.ofNullable(rows.get(commentId.value()));
        }

        @Override
        public Optional<Comment> findForLegacyRepublish(PublicId commentId) {
            return findById(commentId);
        }

        @Override
        public java.util.Optional<PublicId> legacyRepublishTarget(long tenantId, PublicId authorId,
                                                                  PublicId sourceCommentId) {
            Comment source = rows.get(sourceCommentId.value());
            if (source == null || source.tenantId() != tenantId || !source.authorId().equals(authorId)) {
                return java.util.Optional.empty();
            }
            return java.util.Optional.ofNullable(legacyRepublishes.get(sourceCommentId.value()));
        }

        @Override
        public void linkLegacyRepublish(long tenantId, PublicId authorId, PublicId sourceCommentId,
                                        PublicId publishedCommentId) {
            Comment source = rows.get(sourceCommentId.value());
            if (source == null || source.tenantId() != tenantId || !source.authorId().equals(authorId)) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("历史评论不存在或无权重发");
            }
            PublicId previous = legacyRepublishes.putIfAbsent(sourceCommentId.value(), publishedCommentId);
            if (previous != null && !previous.equals(publishedCommentId)) {
                throw ErrorCode.CONFLICT.of("历史评论已经实名重发");
            }
        }

        /** 与 jOOQ 同口径：含已删/折叠行（防"删评洗身份"）、直读列、NULL 列不派生 legacy。 */
        @Override
        public java.util.Optional<com.feige.v2.kernel.anon.AnonymousPersona> findAuthorPersonaInThread(
                PublicId contentId, PublicId authorId) {
            return rows.values().stream()
                    .filter(c -> c.contentId().equals(contentId) && c.authorId().equals(authorId))
                    .filter(Comment::anonymous)
                    .filter(c -> c.anonAlias() != null)
                    .min((left, right) -> left.createdAt().compareTo(right.createdAt()))
                    .map(c -> new com.feige.v2.kernel.anon.AnonymousPersona(c.anonAlias(), c.anonAvatarKey()));
        }

        /** distinct (alias, avatarKey)；实现注记：同帖同作者恒同 persona（写链保证），去重靠取本人首行同法。 */
        @Override
        public java.util.Set<com.feige.v2.kernel.anon.AnonymousPersona> findThreadPersonas(PublicId contentId) {
            java.util.Set<com.feige.v2.kernel.anon.AnonymousPersona> personas = new java.util.LinkedHashSet<>();
            for (Comment c : rows.values()) {
                if (c.contentId().equals(contentId) && c.anonymous() && c.anonAlias() != null) {
                    personas.add(new com.feige.v2.kernel.anon.AnonymousPersona(c.anonAlias(), c.anonAvatarKey()));
                }
            }
            return personas;
        }

        /** 与 jOOQ 同口径：NEWEST = id 降序；HOTTEST = (replyCount, id) 复合降序。 */
        private static final java.util.Comparator<Comment> ID_DESC =
                (left, right) -> PublicId.compare(right.id(), left.id());
        private static final java.util.Comparator<Comment> HEAT_DESC = (left, right) -> {
            int byHeat = Integer.compare(right.replyCount(), left.replyCount());
            return byHeat != 0 ? byHeat : PublicId.compare(right.id(), left.id());
        };

        @Override
        public CursorPage<Comment> topLevelOf(PublicId contentId, String cursor, int limit, boolean hottest) {
            List<Comment> sorted = filtered(contentId, true).stream().filter(c -> !c.anonymous()).toList();
            sorted = new ArrayList<>(sorted);
            sorted.sort(hottest ? HEAT_DESC : ID_DESC);
            return pageOf(sorted, cursor, limit, hottest);
        }

        @Override
        public CursorPage<Comment> repliesOf(PublicId rootCommentId, String cursor, int limit) {
            List<Comment> replies = rows.values().stream()
                    .filter(comment -> rootCommentId.equals(comment.rootId()) && !rootCommentId.equals(comment.id())
                            && !comment.anonymous())
                    .sorted(ID_DESC)
                    .toList();
            return pageOf(replies, cursor, limit, false);
        }

        @Override
        public java.util.Map<PublicId, List<Comment>> recentRepliesByRootIds(java.util.Collection<PublicId> rootIds,
                                                                             int perRootLimit) {
            if (rootIds == null || rootIds.isEmpty() || perRootLimit < 1) {
                return java.util.Map.of();
            }
            java.util.Set<PublicId> wanted = new java.util.HashSet<>(rootIds);
            java.util.Map<PublicId, List<Comment>> byRoot = new java.util.LinkedHashMap<>();
            rows.values().stream()
                    .filter(comment -> wanted.contains(comment.rootId())
                            && !comment.rootId().equals(comment.id()) && !comment.anonymous())
                    .sorted(ID_DESC)
                    .forEach(comment -> byRoot.computeIfAbsent(comment.rootId(), key -> new ArrayList<>())
                            .add(comment));
            // 每根截断到 perRootLimit（ID_DESC 已保证前 N 条是最新）
            byRoot.replaceAll((key, list) -> List.copyOf(list.subList(0, Math.min(perRootLimit, list.size()))));
            return byRoot;
        }

        @Override
        public CursorPage<Comment> byAuthor(PublicId authorId, long tenantId, String cursor, int limit) {
            List<Comment> authored = rows.values().stream()
                    .filter(c -> c.authorId().equals(authorId) && !c.anonymous())
                    .sorted(ID_DESC)
                    .toList();
            return pageOf(authored, cursor, limit, false);
        }

        @Override
        public CursorPage<Comment> legacyAnonymousByAuthor(long tenantId, PublicId authorId, String cursor, int limit) {
            List<Comment> authored = rows.values().stream()
                    .filter(c -> c.tenantId() == tenantId && c.authorId().equals(authorId) && c.anonymous()
                            && c.status() != CommentStatus.DELETED && c.deletedAt() == null)
                    .sorted(ID_DESC)
                    .toList();
            return pageOf(authored, cursor, limit, false);
        }

        @Override
        public CursorPage<Comment> adminPageOfContent(long tenantId, PublicId contentId, String cursor, int limit) {
            // 治理视角（2026-10-24 编译补齐）：同一条内容的全部评论，不过滤状态，id 倒序游标分页
            List<Comment> ofContent = rows.values().stream()
                    .filter(c -> c.tenantId() == tenantId && contentId.equals(c.contentId()))
                    .sorted(ID_DESC)
                    .toList();
            return pageOf(ofContent, cursor, limit, false);
        }

        @Override
        public CursorPage<Comment> adminPageByAuthor(long tenantId, PublicId authorId, String cursor, int limit) {
            // 治理视角（并行批次 adminPageByAuthor 收口，2026-11-07）：同租户某作者的全部评论，
            // 不过滤状态，id 倒序游标分页（与 adminPageOfContent 同形，jOOQ 实现同语义）。
            List<Comment> ofAuthor = rows.values().stream()
                    .filter(c -> c.tenantId() == tenantId && authorId.equals(c.authorId()))
                    .sorted(ID_DESC)
                    .toList();
            return pageOf(ofAuthor, cursor, limit, false);
        }

        @Override
        public long countAuthoredSince(long tenantId, PublicId authorId, java.time.Instant since) {
            // 防注水计数（2026-10-24 编译补齐）：同租户、同作者、since 之后落库的评论条数
            return rows.values().stream()
                    .filter(c -> c.tenantId() == tenantId
                            && c.authorId().equals(authorId)
                            && !c.createdAt().isBefore(since))
                    .count();
        }

        @Override
        public java.util.Optional<java.time.Instant> lastAuthoredAt(long tenantId, PublicId authorId) {
            // 冷却计时（2026-10-24）：含已删行——"发一条删一条"不能洗掉节奏事实（端口契约口径）
            return rows.values().stream()
                    .filter(c -> c.tenantId() == tenantId && c.authorId().equals(authorId))
                    .map(Comment::createdAt)
                    .max(java.time.Instant::compareTo);
        }

        /** 测试断言用的行数快照（含已删/被折叠行）。 */
        public int rowsSize() {
            return rows.size();
        }

        /** 与生产 page() 同口径的 keyset 翻页：HOTTEST 游标 = replyCount:id（B1.3 复合 keyset）。 */
        private CursorPage<Comment> pageOf(List<Comment> sorted, String cursor, int limit, boolean hottest) {
            int from = 0;
            if (cursor != null && !cursor.isBlank()) {
                if (hottest) {
                    int separator = cursor.indexOf(':');
                    int heat = Integer.parseInt(cursor.substring(0, separator));
                    PublicId tail = PublicId.parse(cursor.substring(separator + 1));
                    while (from < sorted.size()) {
                        Comment candidate = sorted.get(from);
                        int replyCount = candidate.replyCount();
                        if (replyCount < heat
                                || (replyCount == heat && PublicId.compare(candidate.id(), tail) < 0)) {
                            break;
                        }
                        from++;
                    }
                } else {
                    PublicId tail = PublicId.parse(cursor);
                    while (from < sorted.size() && PublicId.compare(sorted.get(from).id(), tail) >= 0) {
                        from++;
                    }
                }
            }
            List<Comment> window = sorted.subList(from, Math.min(from + limit + 1, sorted.size()));
            boolean hasMore = window.size() > limit;
            List<Comment> items = hasMore ? window.subList(0, limit) : window;
            if (items.isEmpty()) {
                return CursorPage.empty();
            }
            Comment last = items.get(items.size() - 1);
            String nextCursor = hasMore
                    ? (hottest ? last.replyCount() + ":" + last.id().value() : last.id().value())
                    : null;
            return new CursorPage<>(List.copyOf(items), nextCursor, hasMore);
        }

        @Override
        public long countOf(PublicId contentId) {
            // 与生产仓储 JooqCommentRepository.countOf 同口径（B2）：已删行不计入，
            // 否则 fake 会把"删了还计数"的错误语义当成正确行为固化进测试。
            return filtered(contentId, false).stream()
                    .filter(comment -> comment.status() != CommentStatus.DELETED && !comment.anonymous())
                    .filter(comment -> comment.parentId() == null || rows.values().stream()
                            .anyMatch(root -> root.id().equals(comment.rootId()) && !root.anonymous()))
                    .count();
        }

        @Override
        public List<Comment> recentOf(PublicId contentId, int limit) {
            return filtered(contentId, false);
        }

        private List<Comment> filtered(PublicId contentId, boolean topLevelOnly) {
            List<Comment> matched = new ArrayList<>(rows.values().stream()
                    .filter(comment -> comment.contentId().equals(contentId))
                    .filter(comment -> !topLevelOnly || comment.isTopLevel())
                    .toList());
            matched.sort((left, right) -> PublicId.compare(right.id(), left.id()));
            return matched;
        }

        public List<Comment> all() {
            return List.copyOf(rows.values());
        }
    }

    /**
     * 反应事实 fake。
     *
     * <p>唯一键 = (actor, targetType, targetId, kind) 的"生效"槽位，用 {@code putIfAbsent} 实现，
     * 因此并发重复提交只有一个线程能占到槽位——与生产库的部分唯一索引语义一致，
     * 幂等测试测的就是这条约束而不是应用层的先查后写。
     */
    public static final class InMemoryReactionRepository implements ReactionRepository {

        private final Map<String, Reaction> activeSlots = new ConcurrentHashMap<>();
        /** 已撤销槽：生产库是同行状态翻转（行不消失），复活分支依赖这半区被建模——
         * 此前 fake 直接丢行，"取消→再反应"的复活路径在 fake 世界等于全新插入，
         * 条目登记缺口因此不可见（论坛审查 2026-10-01 P1-N4① 的漏检根因）。 */
        private final Map<String, Reaction> revokedSlots = new ConcurrentHashMap<>();
        private final Map<String, Reaction> bySlotKey = new ConcurrentHashMap<>();
        private final List<Reaction> history = new CopyOnWriteArrayList<>();
        private final Map<String, Reaction> folderSlots = new ConcurrentHashMap<>();

        @Override
        public Optional<Reaction> insertIfNew(Reaction reaction) {
            history.add(reaction);
            bySlotKey.put(reaction.scopedIdempotencyKey(), reaction);
            String slot = slotOf(reaction);
            Reaction active = activeSlots.get(slot);
            if (active != null) {
                // 幂等重放（行仍生效）与修复后的 jOOQ 同口径：删夹→重建→再收藏时条目表已空，
                // 重放路径补登记条目（论坛审查 2026-10-01 P1-N4②）；条目仍在时等价于 upsert no-op。
                registerIntoFolder(reaction);
                return Optional.empty();
            }
            // 唯一键撞上已撤销行 = 状态 CAS 复活：条目随之补登记（论坛审查 2026-10-01 P1-N4①）。
            Reaction revoked = revokedSlots.remove(slot);
            Reaction stored = revoked == null ? reaction
                    : new Reaction(revoked.reactionId(), revoked.targetId(), revoked.targetType(),
                            revoked.tenantId(), revoked.actorId(), revoked.kind(), true, reaction.folderId(),
                            revoked.scopedIdempotencyKey(), revoked.createdAt(), null);
            registerIntoFolder(stored);
            activeSlots.put(slot, stored);
            return Optional.of(stored);
        }

        /** 登记条目，并与生产 jOOQ 同口径走移动语义（T8）：本人该目标在**其它夹**里的条目先清掉。 */
        private void registerIntoFolder(Reaction reaction) {
            if (reaction.folderId() == null) {
                return;
            }
            String keep = folderKey(reaction.folderId(), reaction.targetType(), reaction.targetId(),
                    reaction.actorId());
            folderSlots.entrySet().removeIf(entry -> {
                Reaction held = entry.getValue();
                return !entry.getKey().equals(keep) && held.actorId().equals(reaction.actorId())
                        && held.targetId().equals(reaction.targetId())
                        && held.targetType() == reaction.targetType();
            });
            folderSlots.put(keep, reaction);
        }

        @Override
        public Optional<Reaction> findByTargetAndActor(PublicId targetId, ReactionTargetType targetType,
                                                      PublicId actorId, ReactionKind kind) {
            Reaction stored = activeSlots.get(slotKey(targetId, targetType, actorId, kind));
            if (stored == null) {
                return Optional.empty();
            }
            if (stored.kind() == ReactionKind.FAVORITE && stored.folderId() == null) {
                PublicId folderId = folderSlots.values().stream()
                        .filter(item -> item.actorId().equals(actorId) && item.targetId().equals(targetId)
                                && item.targetType() == targetType)
                        .map(Reaction::folderId).findFirst().orElse(null);
                if (folderId != null) {
                    stored = new Reaction(stored.reactionId(), stored.targetId(), stored.targetType(),
                            stored.tenantId(), stored.actorId(), stored.kind(), stored.active(), folderId,
                            stored.scopedIdempotencyKey(), stored.createdAt(), stored.revokedAt());
                }
            }
            return Optional.of(stored);
        }

        @Override
        public Optional<Reaction> findByTargetAndActorInFolder(PublicId targetId, ReactionTargetType targetType,
                                                               PublicId actorId, ReactionKind kind,
                                                               PublicId folderId) {
            // 收藏夹归属调用方已知：返回原事实，与 jOOQ 适配器 map(row, presetFolderId) 同口径
            return Optional.ofNullable(activeSlots.get(slotKey(targetId, targetType, actorId, kind)));
        }

        @Override
        public List<Reaction> activeBy(PublicId actorId, long tenantId, ReactionKind kind, int limit) {
            return activeSlots.values().stream()
                    .filter(reaction -> reaction.actorId().equals(actorId) && reaction.kind() == kind)
                    .toList();
        }

        @Override
        public long tally(PublicId targetId, ReactionTargetType targetType, ReactionKind kind) {
            return activeSlots.values().stream()
                    .filter(reaction -> reaction.active() && reaction.targetId().equals(targetId)
                            && reaction.targetType() == targetType && reaction.kind() == kind)
                    .count();
        }

        @Override
        public boolean revoke(PublicId targetId, ReactionTargetType targetType, PublicId actorId, ReactionKind kind,
                             Reaction revoked) {
            Reaction removed = activeSlots.remove(slotKey(targetId, targetType, actorId, kind));
            if (removed == null) {
                return false;
            }
            history.add(revoked);
            revokedSlots.put(slotKey(targetId, targetType, actorId, kind), removed);
            folderSlots.values().removeIf(entry -> entry.targetId().equals(targetId)
                    && entry.actorId().equals(actorId) && entry.kind() == kind);
            return true;
        }

        /**
         * 夹内条目计数——与生产库<b>同口径的派生值</b>：{@code favorite_folder} 表没有 item_count 列，
         * 仓储读的是 {@code favorite_item} 的实时 COUNT。内存 fake 此前把 itemCount 当聚合状态存，
         * 于是"取消收藏不回扣"在 fake 世界成立、在 DB 世界不成立（论坛审查 2026-10-12 P2-3 更正）。
         * 这里改成派生后，fake 与 DB 的行为才一致。
         */
        int countItemsInFolder(PublicId folderId) {
            return (int) folderSlots.values().stream()
                    .filter(reaction -> reaction.folderId() != null && reaction.folderId().equals(folderId))
                    .count();
        }

        @Override
        public boolean existsInFolder(PublicId folderId, PublicId targetId, ReactionTargetType targetType,
                                      PublicId actorId) {
            return folderSlots.containsKey(folderKey(folderId, targetType, targetId, actorId));
        }

        @Override
        public CursorPage<Reaction> pageOfFolder(PublicId folderId, PublicId actorId, String cursor, int limit) {
            Collection<Reaction> entries = new ArrayList<>(folderSlots.values());
            return CursorPage.of(entries.stream()
                    .filter(reaction -> reaction.folderId() != null && reaction.folderId().equals(folderId)
                            && reaction.actorId().equals(actorId))
                    .toList(), null);
        }

        @Override
        public CursorPage<Reaction> pageOfTarget(PublicId targetId, ReactionTargetType targetType, ReactionKind kind,
                                                 String cursor, int limit) {
            // activeSlots 是唯一生效事实源（bySlotKey 含撤销历史）；非生效事实不入流。
            // fake 不模拟游标续传（返回整流），分页语义的验收在 jOOQ 语句形状测试里。
            List<Reaction> stream = activeSlots.values().stream()
                    .filter(reaction -> reaction.active() && reaction.targetId().equals(targetId)
                            && reaction.targetType() == targetType && (kind == null || reaction.kind() == kind))
                    .sorted(java.util.Comparator.comparing(Reaction::createdAt).reversed()
                            .thenComparing(reaction -> reaction.actorId().value(),
                                    java.util.Comparator.reverseOrder())
                            .thenComparing(reaction -> reaction.kind().name(), java.util.Comparator.reverseOrder()))
                    .toList();
            return CursorPage.of(stream, null);
        }

        private static String slotOf(Reaction reaction) {
            return slotKey(reaction.targetId(), reaction.targetType(), reaction.actorId(), reaction.kind());
        }

        private static String slotKey(PublicId targetId, ReactionTargetType targetType, PublicId actorId,
                                      ReactionKind kind) {
            return actorId.value() + "|" + targetType + "|" + targetId.value() + "|" + kind;
        }

        private static String folderKey(PublicId folderId, ReactionTargetType targetType, PublicId targetId,
                                        PublicId actorId) {
            return folderId.value() + "|" + targetType + "|" + actorId.value() + "|" + targetId.value();
        }

        public int historySize() {
            return history.size();
        }

        public Optional<Reaction> byIdempotencyKey(String key) {
            return Optional.ofNullable(bySlotKey.get(key));
        }
    }

    public static final class InMemoryFavoriteRepository implements FavoriteRepository {

        private final InMemoryReactionRepository reactions;
        private final Map<String, FavoriteFolder> rows = new ConcurrentHashMap<>();
        /** 软删标记：生产库软删（deleted_at 置位、行保留），findById/ownedBy 必须过滤——
         * 此前 fake 直接丢行，"软删夹仍可读"（论坛审查 2026-10-01 P1-N4④）在 fake 世界不可见。 */
        private final Set<String> deleted = ConcurrentHashMap.newKeySet();

        /** 版本戳：内存 fake 也要复刻 {@code UPDATE ... WHERE id = ? AND version = ?}。
         *  内存里存的是同一个可变聚合引用，聚合在调用 update 前就已自增 lockVersion，
         *  直接读 stored.lockVersion() 会把一次正常更新误判成并发冲突。 */
        private final Map<String, Long> versions = new ConcurrentHashMap<>();

        InMemoryFavoriteRepository(InMemoryReactionRepository reactions) {
            this.reactions = Objects.requireNonNull(reactions, "reactions");
        }

        /**
         * 读出口一律派生 itemCount（与生产库同口径：{@code favorite_folder} 无 item_count 列）。
         * 聚合上的 {@code addItem/removeItem} 只影响内存对象、不落库，因此读值必须由条目表现状决定。
         */
        private FavoriteFolder withDerivedCount(FavoriteFolder folder) {
            return FavoriteFolder.restore(folder.folderId(), folder.ownerId(), folder.tenantId(), folder.name(),
                    folder.visibility(), reactions.countItemsInFolder(folder.folderId()), folder.createdAt(),
                    folder.updatedAt(), folder.lockVersion());
        }

        @Override
        public void insert(FavoriteFolder folder) {
            rows.put(folder.folderId().value(), folder);
            versions.put(folder.folderId().value(), folder.lockVersion());
        }

        @Override
        public void update(FavoriteFolder folder, long expectedLockVersion) {
            FavoriteFolder stored = rows.get(folder.folderId().value());
            if (stored == null) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("收藏夹不存在");
            }
            if (deleted.contains(folder.folderId().value())) {
                // 生产 UPDATE 带 deleted_at IS NULL 谓词：软删行 0 行受影响 = 乐观锁冲突口径
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("收藏夹并发更新冲突");
            }
            Long stamped = versions.get(folder.folderId().value());
            if (stamped == null || stamped != expectedLockVersion) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("收藏夹并发更新冲突");
            }
            versions.put(folder.folderId().value(), folder.lockVersion());
            rows.put(folder.folderId().value(), folder);
        }

        @Override
        public Optional<FavoriteFolder> findById(PublicId folderId) {
            return Optional.ofNullable(rows.get(folderId.value()))
                    .filter(folder -> !deleted.contains(folder.folderId().value()))
                    .map(this::withDerivedCount);
        }

        @Override
        public List<FavoriteFolder> ownedBy(PublicId ownerId, long tenantId) {
            return rows.values().stream().filter(folder -> folder.ownerId().equals(ownerId)
                    && !deleted.contains(folder.folderId().value()))
                    .map(this::withDerivedCount).toList();
        }

        @Override
        public void delete(PublicId folderId) {
            deleted.add(folderId.value());
        }

            }

    public static final class InMemoryReportRepository implements ReportRepository {

        private final Map<String, Report> rows = new ConcurrentHashMap<>();
        private final Set<String> reporterSlots = ConcurrentHashMap.newKeySet();

        @Override
        public Optional<Report> insertIfNew(Report report) {
            history(report);
            String slot = report.reporterId().value() + "|" + report.targetType() + "|" + report.targetId().value();
            if (!reporterSlots.add(slot)) {
                return Optional.empty();
            }
            rows.put(report.reportId().value(), report);
            return Optional.of(report);
        }

        private void history(Report report) {
            rows.put(report.reportId().value(), report);
        }

        @Override
        public Optional<Report> findById(PublicId reportId) {
            return Optional.ofNullable(rows.get(reportId.value()));
        }

        @Override
        public List<Report> findByIds(long tenantId, Collection<PublicId> reportIds) {
            List<Report> found = new ArrayList<>();
            for (PublicId reportId : reportIds) {
                Report report = reportId == null ? null : rows.get(reportId.value());
                // 与 jOOQ 同口径：租户是谓词而不是事后筛——跨校 ID 根本不进结果。
                if (report != null && report.tenantId() == tenantId) {
                    found.add(report);
                }
            }
            return List.copyOf(found);
        }

        /** 仓内举报行数（含已裁决历史行）：用于断言"被闸掉的路径零落库"。 */
        public int rowsCount() {
            return rows.size();
        }

        @Override
        public void update(Report report) {
            rows.put(report.reportId().value(), report);
        }

        @Override
        public long distinctReporters(PublicId targetId, ReactionTargetType targetType) {
            // 与 jOOQ 同口径（B2 / D5）：只数未决两态的独立举报人，终态不计入阈值
            return rows.values().stream()
                    .filter(report -> report.targetId().equals(targetId) && report.targetType() == targetType)
                    .filter(report -> report.status() == Report.Status.PENDING
                            || report.status() == Report.Status.FOLDED)
                    .map(report -> report.reporterId().value())
                    .distinct()
                    .count();
        }

        @Override
        public List<Report> pendingFor(PublicId targetId, ReactionTargetType targetType, int limit) {
            // 未决 = PENDING + FOLDED（与 jOOQ 实现同口径），终态不算未决
            return rows.values().stream()
                    .filter(report -> report.targetId().equals(targetId) && report.targetType() == targetType)
                    .filter(report -> report.status() == Report.Status.PENDING
                            || report.status() == Report.Status.FOLDED)
                    .limit(Math.max(1, limit))
                    .toList();
        }

        @Override
        public CursorPage<Report> pageByState(long tenantId, Collection<Report.Status> states,
                                              String cursor, int limit) {
            List<Report> matched = rows.values().stream()
                    .filter(report -> report.tenantId() == tenantId && states.contains(report.status()))
                    .sorted((left, right) -> PublicId.compare(right.reportId(), left.reportId()))
                    .toList();
            if (cursor != null && !cursor.isBlank()) {
                PublicId exclusiveLower = PublicId.parse(cursor);
                matched = matched.stream()
                        .filter(report -> PublicId.compare(report.reportId(), exclusiveLower) < 0)
                        .toList();
            }
            int bounded = Math.max(1, limit);
            return CursorPage.of(matched.stream().limit(bounded + 1).toList(), null);
        }

        @Override
        public CursorPage<Report> pageByReporter(long tenantId, PublicId reporterId,
                                                 String cursor, int limit) {
            List<Report> matched = rows.values().stream()
                    .filter(report -> report.tenantId() == tenantId
                            && report.reporterId().equals(reporterId))
                    .sorted((left, right) -> PublicId.compare(right.reportId(), left.reportId()))
                    .toList();
            if (cursor != null && !cursor.isBlank()) {
                PublicId exclusiveLower = PublicId.parse(cursor);
                matched = matched.stream()
                        .filter(report -> PublicId.compare(report.reportId(), exclusiveLower) < 0)
                        .toList();
            }
            int bounded = Math.max(1, limit);
            return CursorPage.of(matched.stream().limit(bounded + 1).toList(), null);
        }
    }

    public static final class InMemoryFollowRepository implements FollowRepository {

        private final Map<String, FollowFact> active = new ConcurrentHashMap<>();
        private final List<FollowFact> history = new CopyOnWriteArrayList<>();

        @Override
        public Optional<FollowFact> insertIfNew(FollowFact fact) {
            history.add(fact);
            return active.putIfAbsent(key(fact.followerId(), fact.followeeId()), fact) == null
                    ? Optional.of(fact) : Optional.empty();
        }

        @Override
        public Optional<FollowFact> findActive(PublicId followerId, PublicId followeeId) {
            return Optional.ofNullable(active.get(key(followerId, followeeId)));
        }

        @Override
        public void update(PublicId followId, FollowFact updated) {
            // 取关 = updated 不再生效，必须把生效行从 active 摘掉。生产库是"同行置 revoked_at"，
            // 而 COUNT 谓词带 REVOKED_AT IS NULL；内存 fake 的 active 表存<b>全是生效行</b>，
            // 因此这里只能看 updated.active()。
            // 此前谓词写成 `!fact.active()` —— 被遍历的 fact 本身来自 active 表、恒为 true，
            // 条件恒假 ⇒ 取关后 active 里那行还在、计数不回落（fake 与 DB 的语义漂移，
            // 由 FollowCountTest「取关后总数回退」抓到）。别再把方向写反。
            if (!updated.active()) {
                active.values().removeIf(fact -> fact.followId().equals(followId));
            }
            history.add(updated);
        }

        @Override
        public boolean connected(PublicId left, PublicId right) {
            return active.containsKey(key(left, right)) || active.containsKey(key(right, left));
        }

        @Override
        public CursorPage<FollowFact> followersOf(PublicId targetId, long tenantId, String cursor, int limit) {
            return CursorPage.of(active.values().stream()
                    .filter(fact -> fact.followeeId().equals(targetId)).toList(), null);
        }

        @Override
        public CursorPage<FollowFact> followingOf(PublicId targetId, long tenantId, String cursor, int limit) {
            return CursorPage.of(active.values().stream()
                    .filter(fact -> fact.followerId().equals(targetId)).toList(), null);
        }

        @Override
        public long countActiveFollowers(PublicId targetId, long tenantId) {
            return active.values().stream()
                    .filter(fact -> fact.followeeId().equals(targetId) && fact.tenantId() == tenantId)
                    .count();
        }

        @Override
        public long countActiveFollowing(PublicId targetId, long tenantId) {
            return active.values().stream()
                    .filter(fact -> fact.followerId().equals(targetId) && fact.tenantId() == tenantId)
                    .count();
        }

        @Override
        public java.util.Set<PublicId> followingAmong(PublicId followerId, List<PublicId> candidateIds, long tenantId) {
            return active.values().stream()
                    .filter(fact -> fact.followerId().equals(followerId)
                            && fact.tenantId() == tenantId
                            && candidateIds.contains(fact.followeeId()))
                    .map(FollowFact::followeeId)
                    .collect(java.util.stream.Collectors.toSet());
        }

        @Override
        public List<PublicId> followerIdsOf(PublicId targetId, int limit) {
            return followersOf(targetId, 0L, null, limit).items().stream().map(FollowFact::followerId).toList();
        }

        private static String key(PublicId follower, PublicId followee) {
            return follower.value() + "->" + followee.value();
        }

        public int historySize() {
            return history.size();
        }
    }

    public static final class InMemoryNotificationRepository implements IdempotentNotificationRepository {

        private final Map<String, Notification> byScope = new ConcurrentHashMap<>();
        private final Map<String, Notification> byEvent = new ConcurrentHashMap<>();
        private final Map<String, Notification> byId = new ConcurrentHashMap<>();
        public final java.util.Set<PublicId> consultationConversations = ConcurrentHashMap.newKeySet();

        @Override
        public Optional<Notification> insertIfNew(Notification notification) {
            Notification existing = byScope.putIfAbsent(notification.scopedIdempotencyKey(), notification);
            if (existing != null) {
                return Optional.empty();
            }
            byEvent.put(notification.eventId(), notification);
            byId.put(notification.notificationId().value(), notification);
            return Optional.of(notification);
        }

        @Override
        public Optional<Notification> findByScope(String scopedIdempotencyKey) {
            return Optional.ofNullable(byScope.get(scopedIdempotencyKey));
        }

        @Override
        public Optional<Notification> findByEventId(String eventId) {
            return Optional.ofNullable(byEvent.get(eventId));
        }

        @Override
        public Optional<Notification> findById(PublicId notificationId) {
            return Optional.ofNullable(byId.get(notificationId.value()));
        }

        @Override
        public CursorPage<Notification> pageOf(PublicId recipientId, long tenantId, boolean unreadOnly, String cursor,
                                               int limit) {
            return CursorPage.of(byId.values().stream()
                    .filter(notification -> notification.recipientId().equals(recipientId))
                    .filter(notification -> !unreadOnly || !notification.read())
                    .toList(), null);
        }

        @Override
        public long unreadCount(PublicId recipientId, long tenantId) {
            return byId.values().stream().filter(n -> n.recipientId().equals(recipientId) && !n.read()).count();
        }

        @Override
        public java.util.Map<Notification.NotificationAction, Long> unreadCountsByAction(PublicId recipientId,
                                                                                          long tenantId) {
            java.util.Map<Notification.NotificationAction, Long> counts =
                    new java.util.EnumMap<>(Notification.NotificationAction.class);
            byId.values().stream()
                    .filter(n -> n.recipientId().equals(recipientId) && n.tenantId() == tenantId && !n.read())
                    .forEach(n -> counts.merge(n.action(), 1L, Long::sum));
            return counts;
        }

        @Override
        public List<IdempotentNotificationRepository.UnreadDirectMessageTarget> unreadDirectMessageTargets(
                PublicId recipientId, long tenantId) {
            java.util.Map<PublicId, Long> counts = new java.util.HashMap<>();
            byId.values().stream()
                    .filter(n -> n.recipientId().equals(recipientId) && n.tenantId() == tenantId && !n.read())
                    .filter(n -> n.action() == Notification.NotificationAction.DIRECT_MESSAGE)
                    .filter(n -> n.targetType() == Notification.NotificationTargetType.CONVERSATION)
                    .forEach(n -> counts.merge(n.targetId(), 1L, Long::sum));
            return counts.entrySet().stream()
                    .map(entry -> new IdempotentNotificationRepository.UnreadDirectMessageTarget(
                            entry.getKey(), byId.values().stream().filter(n -> n.targetId().equals(entry.getKey()))
                                    .findFirst().orElseThrow().actorId(),
                            consultationConversations.contains(entry.getKey()), true, entry.getValue()))
                    .toList();
        }

        @Override
        public void markRead(PublicId notificationId, Notification read) {
            byId.put(notificationId.value(), read);
            byScope.put(read.scopedIdempotencyKey(), read);
        }

        @Override
        public int markDirectMessageReadThrough(PublicId recipient, long tenant, PublicId conversation,
                                                PublicId anchor, Instant at) {
            var match = byId.values().stream().filter(n -> !n.read() && n.recipientId().equals(recipient)
                    && n.tenantId() == tenant && conversation.equals(n.targetId())
                    && n.action() == Notification.NotificationAction.DIRECT_MESSAGE && n.eventId().startsWith("dm:")
                    && n.eventId().substring(3).compareTo(anchor.value()) <= 0).toList();
            match.forEach(n -> markRead(n.notificationId(), n.markRead(at)));
            return match.size();
        }

        @Override
        public int markAllRead(PublicId recipientId, long tenantId, Instant readAt) {
            List<Notification> targets = byId.values().stream()
                    .filter(n -> n.recipientId().equals(recipientId) && !n.read()).toList();
            targets.forEach(n -> markRead(n.notificationId(), n.markRead(readAt)));
            return targets.size();
        }

        public int size() {
            return byId.size();
        }

        public List<Notification> all() {
            return List.copyOf(byId.values());
        }

        public Optional<Notification> findFirstFor(PublicId recipientId) {
            return byId.values().stream().filter(n -> n.recipientId().equals(recipientId)).findFirst();
        }
    }

    /** 限制关系 fake：与生产同语义——唯一对、解除删行、方向查询。 */
    public static final class InMemoryUserRestrictRepository implements com.feige.v2.social.port.UserRestrictRepository {

        private final Map<String, com.feige.v2.social.domain.UserRestrict> rows = new ConcurrentHashMap<>();

        @Override
        public boolean insertIfNew(com.feige.v2.social.domain.UserRestrict restrict) {
            return rows.putIfAbsent(restrict.restrictorId().value() + "->" + restrict.restrictedId().value(),
                    restrict) == null;
        }

        @Override
        public boolean existsDirection(long tenantId, PublicId restrictorId, PublicId restrictedId) {
            return findDirection(tenantId, restrictorId, restrictedId).isPresent();
        }

        @Override
        public Optional<com.feige.v2.social.domain.UserRestrict> findDirection(long tenantId, PublicId restrictorId,
                                                                               PublicId restrictedId) {
            com.feige.v2.social.domain.UserRestrict row = rows.get(restrictorId.value() + "->" + restrictedId.value());
            return row != null && row.tenantId() == tenantId ? Optional.of(row) : Optional.empty();
        }

        @Override
        public boolean delete(long tenantId, PublicId restrictorId, PublicId restrictedId) {
            com.feige.v2.social.domain.UserRestrict row = rows.get(restrictorId.value() + "->" + restrictedId.value());
            return row != null && row.tenantId() == tenantId && rows.remove(restrictorId.value() + "->"
                    + restrictedId.value()) != null;
        }

        @Override
        public CursorPage<com.feige.v2.social.domain.UserRestrict> listByRestrictor(long tenantId,
                                                                                     PublicId restrictorId,
                                                                                     String cursor, int limit) {
            List<com.feige.v2.social.domain.UserRestrict> matched = rows.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.restrictorId().equals(restrictorId))
                    .toList();
            return CursorPage.of(matched, null);
        }

        @Override
        public java.util.Set<PublicId> restrictedIdsOf(long tenantId, PublicId restrictorId) {
            return rows.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.restrictorId().equals(restrictorId))
                    .map(com.feige.v2.social.domain.UserRestrict::restrictedId)
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
        }
    }

    public static final class InMemoryConversationRepository implements ConversationRepository {

        private final Map<String, Conversation> rows = new ConcurrentHashMap<>();

        /** 版本戳：内存 fake 也要复刻 {@code UPDATE ... WHERE id = ? AND version = ?}。
         *  内存里存的是同一个可变聚合引用，聚合在调用 update 前就已自增 lockVersion，
         *  直接读 stored.lockVersion() 会把一次正常更新误判成并发冲突。 */
        private final Map<String, Long> versions = new ConcurrentHashMap<>();

        @Override
        public void insert(Conversation conversation) {
            rows.put(conversation.id().value(), conversation);
            versions.put(conversation.id().value(), conversation.lockVersion());
        }

        @Override
        public void update(Conversation conversation, long expectedLockVersion) {
            Conversation stored = rows.get(conversation.id().value());
            if (stored == null) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("会话不存在");
            }
            Long stamped = versions.get(conversation.id().value());
            if (stamped == null || stamped != expectedLockVersion) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("会话并发更新冲突");
            }
            // 与生产 JooqConversationRepository 同口径（requireNextVersion）：聚合必须已自增到
            // expected + 1。此前 fake 只比对版本戳，不复刻这条谓词，"聚合没动版本就 CAS"
            // 的缺陷（recordUndeliveredFromDelivery / 幂等 acceptRequest）在单测里永远测不出来。
            if (conversation.lockVersion() != expectedLockVersion + 1) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("会话乐观锁版本不连续：期望 "
                        + (expectedLockVersion + 1) + "，实际 " + conversation.lockVersion());
            }
            versions.put(conversation.id().value(), conversation.lockVersion());
            rows.put(conversation.id().value(), conversation);
        }

        /** 与生产同口径（B2）：位点只前进不回退、无版本谓词、不触碰版本戳。 */
        @Override
        public void touchLastMessageAt(PublicId conversationId, java.time.Instant lastMessageAt) {
            Conversation stored = rows.get(conversationId.value());
            if (stored == null) {
                return;
            }
            if (stored.lastMessageAt() == null || stored.lastMessageAt().isBefore(lastMessageAt)) {
                stored.recordMessage(lastMessageAt);
                // recordMessage 经 touch() 自增 lockVersion：真库路径下行版本随行走，
                // 这里必须同步重盖版本戳，否则后续按聚合当前版本做 CAS 会被误判并发冲突。
                versions.put(conversationId.value(), stored.lockVersion());
            }
        }

        @Override
        public Optional<Conversation> findById(PublicId conversationId) {
            return Optional.ofNullable(rows.get(conversationId.value()));
        }

        @Override
        public Optional<Conversation> findBetween(PublicId first, PublicId second, long tenantId) {
            return rows.values().stream()
                    .filter(conversation -> conversation.tenantId() == tenantId)
                    .filter(conversation -> (conversation.firstParticipant().equals(first)
                            && conversation.secondParticipant().equals(second))
                            || (conversation.firstParticipant().equals(second)
                            && conversation.secondParticipant().equals(first)))
                    .findFirst();
        }

        @Override
        public Optional<Conversation> findBetween(PublicId first, PublicId second, long tenantId,
                                                  PublicId listingId) {
            return rows.values().stream()
                    .filter(conversation -> conversation.tenantId() == tenantId)
                    .filter(conversation -> java.util.Objects.equals(conversation.listingId(), listingId))
                    .filter(conversation -> conversation.hasParticipant(first)
                            && conversation.hasParticipant(second))
                    .findFirst();
        }

        @Override
        public Optional<Conversation> findBetweenForUpdate(PublicId first, PublicId second, long tenantId) {
            // 内存 fake 无行锁语义：同结果返回。锁的正确性由 JooqConversationRepository 的
            // FOR UPDATE 承担（见端口契约），fake 只保证 get-or-create 的控制流可测。
            return findBetween(first, second, tenantId);
        }

        @Override
        public Optional<Conversation> findBetweenForUpdate(PublicId first, PublicId second, long tenantId,
                                                           PublicId listingId) {
            return rows.values().stream()
                    .filter(conversation -> conversation.tenantId() == tenantId)
                    .filter(conversation -> java.util.Objects.equals(conversation.listingId(), listingId))
                    .filter(conversation -> conversation.hasParticipant(first)
                            && conversation.hasParticipant(second))
                    .findFirst();
        }

        @Override
        public CursorPage<Conversation> pageOf(PublicId participantId, long tenantId,
                                               ConversationListScope scope,
                                               java.util.Set<PublicId> peersRestrictedByViewer,
                                               String cursor, int limit, String query) {
            // query（R-6b 服务端会话搜索）的 LIKE 语义由 JooqConversationRepositoryTest 覆盖；
            // 内存 fake 无 account 名单，不做过滤

            java.util.Set<PublicId> restricted = peersRestrictedByViewer == null
                    ? java.util.Set.of() : peersRestrictedByViewer;
            java.util.List<Conversation> matched = rows.values().stream()
                    .filter(conversation -> conversation.hasParticipant(participantId))
                    .filter(conversation -> {
                        PublicId peer = conversation.otherParticipant(participantId);
                        // 与生产同口径（V68）：被我限制的对端——不进收件箱、并入请求视角
                        boolean restrictedPeer = restricted.contains(peer);
                        return switch (scope) {
                            // 与生产 SQL 同口径（V65）：隐藏只影响接收方视图；存量 opener=null 恒普通会话
                            case INBOX -> !restrictedPeer && (!conversation.requestHidden()
                                    || conversation.openerId() == null
                                    || conversation.openerId().equals(participantId));
                            case REQUESTS -> restrictedPeer || (conversation.pendingRequest()
                                    && conversation.openerId() != null
                                    && !conversation.openerId().equals(participantId)
                                    && !conversation.requestHidden());
                            case HIDDEN -> !restrictedPeer && conversation.pendingRequest()
                                    && conversation.openerId() != null
                                    && !conversation.openerId().equals(participantId)
                                    && conversation.requestHidden();
                        };
                    })
                    .toList();
            return CursorPage.of(matched, null);
        }

        @Override
        public CursorPage<Conversation> adminPageOfParticipant(long tenantId, PublicId accountId, String cursor,
                                                               int limit) {
            // 治理视角（2026-10-24）：与生产同口径——不做三视角过滤，按 id 倒序游标分页
            java.util.List<Conversation> matched = rows.values().stream()
                    .filter(conversation -> conversation.tenantId() == tenantId)
                    .filter(conversation -> conversation.hasParticipant(accountId))
                    .sorted(java.util.Comparator.comparing(Conversation::id,
                            java.util.Comparator.comparing(PublicId::value).reversed()))
                    .toList();
            // fake 不分页（同 pageOf 口径）：全量返回，游标恒空
            return CursorPage.of(matched, null);
        }

        public int size() {
            return rows.size();
        }

        /** 某参与者的第一个会话 ID（未读总览测试定位会话用）。 */
        public Optional<PublicId> firstConversationIdOf(PublicId participantId) {
            return rows.values().stream()
                    .filter(conversation -> conversation.hasParticipant(participantId))
                    .map(Conversation::id)
                    .findFirst();
        }
    }

    /** V125 会话偏好 fake：主键 (conversation, participant)，upsert 与生产同口径（只改被置位列）。 */
    public static final class InMemoryConversationParticipantPrefRepository
            implements com.feige.v2.social.port.ConversationParticipantPrefRepository {

        private final Map<String, Pref> rows = new ConcurrentHashMap<>();

        private String key(PublicId conversationId, PublicId participantId) {
            return conversationId.value() + "|" + participantId.value();
        }

        @Override
        public Optional<Pref> find(PublicId conversationId, PublicId participantId) {
            return Optional.ofNullable(rows.get(key(conversationId, participantId)));
        }

        @Override
        public void setPinnedAt(PublicId conversationId, PublicId participantId, long tenantId,
                                java.time.Instant pinnedAt) {
            String k = key(conversationId, participantId);
            Pref existing = rows.getOrDefault(k,
                    new Pref(conversationId, participantId, tenantId, null, null));
            rows.put(k, new Pref(conversationId, participantId, tenantId, pinnedAt, existing.mutedUntil()));
        }

        @Override
        public void setMutedUntil(PublicId conversationId, PublicId participantId, long tenantId,
                                  java.time.Instant mutedUntil) {
            String k = key(conversationId, participantId);
            Pref existing = rows.getOrDefault(k,
                    new Pref(conversationId, participantId, tenantId, null, null));
            rows.put(k, new Pref(conversationId, participantId, tenantId, existing.pinnedAt(), mutedUntil));
        }

        @Override
        public Map<PublicId, Pref> findAllForParticipant(PublicId participantId, long tenantId,
                                                         java.util.Set<PublicId> conversationIds) {
            java.util.Map<PublicId, Pref> out = new java.util.HashMap<>();
            for (Pref p : rows.values()) {
                if (p.participantId().equals(participantId) && p.tenantId() == tenantId
                        && conversationIds.contains(p.conversationId())) {
                    out.put(p.conversationId(), p);
                }
            }
            return out;
        }

        @Override
        public java.util.Set<PublicId> mutedConversationIds(PublicId participantId, long tenantId,
                                                            java.time.Instant now) {
            java.util.Set<PublicId> out = new java.util.HashSet<>();
            for (Pref p : rows.values()) {
                if (p.participantId().equals(participantId) && p.tenantId() == tenantId && p.mutedNow(now)) {
                    out.add(p.conversationId());
                }
            }
            return out;
        }
    }

    /** 私信 fake：幂等由 {@code scopedIdempotencyKey} 的 putIfAbsent 承担。 */
    public static final class InMemoryDirectMessageRepository implements DirectMessageRepository {

        private final Map<String, DirectMessage> byId = new ConcurrentHashMap<>();

        /** 未读总览（R-3）的会话事实来源（隐藏请求/请求态谓词在会话行上）。 */
        private final InMemoryConversationRepository conversationSource;

        public InMemoryDirectMessageRepository(InMemoryConversationRepository conversationSource) {
            this.conversationSource = conversationSource;
        }

        /** 版本戳：内存 fake 也要复刻 {@code UPDATE ... WHERE id = ? AND version = ?}。
         *  内存里存的是同一个可变聚合引用，聚合在调用 update 前就已自增 lockVersion，
         *  直接读 stored.lockVersion() 会把一次正常更新误判成并发冲突。 */
        private final Map<String, Long> versions = new ConcurrentHashMap<>();
        private final Map<String, DirectMessage> byScope = new ConcurrentHashMap<>();

        @Override
        public Optional<DirectMessage> insertIfNew(DirectMessage message) {
            byId.put(message.id().value(), message);
            versions.put(message.id().value(), message.lockVersion());
            return byScope.putIfAbsent(message.scopedIdempotencyKey(), message) == null
                    ? Optional.of(message) : Optional.empty();
        }

        @Override
        public void update(DirectMessage message, long expectedLockVersion) {
            DirectMessage stored = byId.get(message.id().value());
            if (stored == null) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("消息不存在");
            }
            Long stamped = versions.get(message.id().value());
            if (stamped == null || stamped != expectedLockVersion) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("消息并发更新冲突");
            }
            versions.put(message.id().value(), message.lockVersion());
            byId.put(message.id().value(), message);
        }

        @Override
        public Optional<DirectMessage> findById(PublicId messageId) {
            return Optional.ofNullable(byId.get(messageId.value()));
        }

        @Override
        public Optional<DirectMessage> findByScope(String scopedKey) {
            return Optional.ofNullable(byScope.get(scopedKey));
        }

        @Override
        public CursorPage<DirectMessage> pageOf(PublicId conversationId, Instant after, String cursor, int limit) {
            List<DirectMessage> rows = byId.values().stream()
                    .filter(message -> message.conversationId().equals(conversationId))
                    .filter(message -> after == null || message.createdAt().isAfter(after))
                    .sorted((left, right) -> PublicId.compare(left.id(), right.id()))
                    .toList();
            return CursorPage.of(rows, null);
        }

        @Override
        public CursorPage<DirectMessage> searchCandidatesInConversation(PublicId conversationId,
                                                                        String cursor, int limit) {
            PublicId before = cursor == null ? null : PublicId.parse(cursor);
            List<DirectMessage> candidates = byId.values().stream()
                    .filter(message -> message.conversationId().equals(conversationId))
                    .filter(message -> !message.revoked() && !message.destroyed())
                    .filter(message -> before == null || PublicId.compare(message.id(), before) < 0)
                    .sorted((left, right) -> PublicId.compare(right.id(), left.id()))
                    .limit(limit + 1L)
                    .toList();
            boolean more = candidates.size() > limit;
            List<DirectMessage> page = more ? candidates.subList(0, limit) : candidates;
            String next = more && !page.isEmpty() ? page.getLast().id().value() : null;
            return new CursorPage<>(page, next, more);
        }

        @Override
        public List<DirectMessage> undeliveredFor(PublicId recipientId, long tenantId, PublicId afterId, int limit) {
            return byId.values().stream()
                    .filter(message -> message.recipientId().equals(recipientId) && message.deliveredAt() == null)
                    .filter(message -> message.tenantId() == tenantId && !message.revoked() && !message.destroyed())
                    .filter(message -> afterId == null || PublicId.compare(message.id(), afterId) > 0)
                    .sorted((a, b) -> PublicId.compare(a.id(), b.id()))
                    .limit(limit)
                    .toList();
        }

        @Override
        public List<DirectMessage> undeliveredInConversation(PublicId conversationId, PublicId recipientId,
                                                             int limit) {
            return byId.values().stream()
                    .filter(message -> message.conversationId().equals(conversationId))
                    .filter(message -> message.recipientId().equals(recipientId) && message.deliveredAt() == null)
                    .limit(limit)
                    .toList();
        }

        @Override
        public long countActiveBySender(PublicId conversationId, PublicId senderId) {
            // 与 SQL 口径一致：撤回不释放名额（Threads 口径），含撤回消息。
            // 内存模型无 90 天销毁概念，不再额外过滤。
            return byId.values().stream()
                    .filter(message -> message.conversationId().equals(conversationId))
                    .filter(message -> message.senderId().equals(senderId))
                    .count();
        }

        @Override
        public List<DirectMessage> neighbours(PublicId conversationId, PublicId target, boolean older, int limit) {
            var order = java.util.Comparator.comparing(DirectMessage::id, PublicId::compare);
            return byId.values().stream().filter(m -> m.conversationId().equals(conversationId))
                    .filter(m -> older ? PublicId.compare(m.id(), target) < 0 : PublicId.compare(m.id(), target) > 0)
                    .sorted(older ? order.reversed() : order).limit(limit).toList();
        }

        @Override
        public Optional<Instant> latestUnansweredConsultationAt(long tenantId, PublicId conversationId,
                PublicId listingId, PublicId buyer, PublicId seller, Instant after) {
            return latestFor(conversationId).filter(message -> message.tenantId() == tenantId
                            && message.createdAt().isAfter(after) && message.senderId().equals(buyer)
                            && message.recipientId().equals(seller))
                    .map(DirectMessage::createdAt);
        }

        @Override
        public Optional<DirectMessage> latestFor(PublicId conversationId) {
            return byId.values().stream()
                    .filter(message -> message.conversationId().equals(conversationId))
                    .max((left, right) -> PublicId.compare(left.id(), right.id()));
        }

        @Override
        public long unreadCount(PublicId conversationId, PublicId participantId, Instant lastReadAt) {
            return byId.values().stream()
                    .filter(message -> message.conversationId().equals(conversationId))
                    .filter(message -> message.recipientId().equals(participantId)
                            && !message.revoked() && !message.destroyed() && message.readAt() == null)
                    .count();
        }

        @Override
        public ReadStateAggregate readStateOfMine(PublicId conversationId, PublicId senderId) {
            List<DirectMessage> mine = byId.values().stream()
                    .filter(message -> message.conversationId().equals(conversationId))
                    .filter(message -> message.senderId().equals(senderId))
                    .filter(message -> message.revokedAt() == null)
                    .toList();
            Instant latestRead = mine.stream()
                    .map(DirectMessage::readAt)
                    .filter(java.util.Objects::nonNull)
                    .max(Instant::compareTo)
                    .orElse(null);
            long read = mine.stream().filter(m -> m.readAt() != null).count();
            long unread = mine.size() - read;
            return new ReadStateAggregate(latestRead, read, unread, mine.stream().filter(m -> m.readAt() != null)
                    .map(DirectMessage::id).max(PublicId::compare).orElse(null));
        }

        @Override
        public int markReadThrough(PublicId conversationId, PublicId readerId, PublicId anchor, Instant readAt) {
            List<DirectMessage> targets = byId.values().stream()
                    .filter(message -> message.conversationId().equals(conversationId))
                    .filter(message -> !message.senderId().equals(readerId))
                    .filter(message -> anchor == null || PublicId.compare(message.id(), anchor) <= 0)
                    .filter(message -> !message.revoked() && !message.destroyed() && message.readAt() == null)
                    .toList();
            targets.forEach(message -> {
                message.markRead(readAt);
                // markRead 经 touch() 自增派生版本：真库的 DERIVED_VERSION 随行走，fake 的版本戳必须同步重盖，
                // 否则后续 revoke/update 的 CAS 会被旧戳误判冲突（R-2 送达落库后 send→revoke 成为常见序列）。
                versions.put(message.id().value(), message.lockVersion());
                byId.put(message.id().value(), message);
            });
            return targets.size();
        }

        @Override
        public int markDelivered(PublicId messageId, PublicId conversationId, long tenantId, PublicId recipientId, Instant deliveredAt) {
            // 与 SQL 同口径（IM 打磨 2026-10-24 R-2）：对方的、尚未投递、未撤回，一次置位
            List<DirectMessage> targets = byId.values().stream()
                    .filter(message -> message.conversationId().equals(conversationId))
                    .filter(message -> !message.senderId().equals(recipientId))
                    .filter(message -> message.id().equals(messageId) && message.tenantId() == tenantId)
                    .filter(message -> message.deliveredAt() == null && message.revokedAt() == null)
                    .toList();
            targets.forEach(message -> {
                message.markDelivered(deliveredAt);
                // 同 markConversationRead：派生版本随行走，版本戳同步重盖
                versions.put(message.id().value(), message.lockVersion());
                byId.put(message.id().value(), message);
            });
            return targets.size();
        }

        public int size() {
            return byId.size();
        }

        public DirectMessage only() {
            return byId.values().iterator().next();
        }

        /** 按收件人过滤（投递闭环测试用）。 */
        public List<DirectMessage> byRecipient(PublicId recipientId) {
            return byId.values().stream()
                    .filter(message -> message.recipientId().equals(recipientId))
                    .toList();
        }

        @Override
        public UnreadSummary unreadSummaryOf(long tenantId, PublicId participantId,
                                             java.util.Set<PublicId> restrictedPeers) {
            // 与 SQL 同口径（R-3）：对方发/未读/未撤回 + 排除我隐藏的请求与我限制的对端
            java.util.Set<PublicId> restricted = restrictedPeers == null ? java.util.Set.of() : restrictedPeers;
            java.util.function.Function<PublicId, Conversation> lookup =
                    id -> conversationSource.rows.get(id.value());
            var unread = byId.values().stream()
                    .filter(message -> message.recipientId().equals(participantId))
                    .filter(message -> message.readAt() == null)
                    .filter(message -> message.revokedAt() == null)
                    .filter(message -> !message.destroyed())
                    .filter(message -> !restricted.contains(message.senderId()))
                    .filter(message -> {
                        Conversation conversation = lookup.apply(message.conversationId());
                        if (conversation == null || conversation.tenantId() != tenantId) {
                            return false;
                        }
                        return !(conversation.pendingRequest() && conversation.requestHidden()
                                && !conversation.isOpener(participantId));
                    })
                    .toList();
            long pending = conversationSource.rows.values().stream()
                    .filter(conversation -> conversation.tenantId() == tenantId
                            && conversation.hasParticipant(participantId))
                    .filter(conversation -> conversation.pendingRequest()
                            && conversation.openerId() != null
                            && !conversation.openerId().equals(participantId)
                            && !conversation.requestHidden()
                            && !restricted.contains(conversation.openerId()))
                    .count();
            return new UnreadSummary(unread.size(), pending, unread.stream().map(DirectMessage::conversationId).distinct().count());
        }

        @Override
        public List<UnreadConsultationContribution> unreadConsultationContributions(long tenantId,
                PublicId participantId, java.util.Set<PublicId> restrictedPeers) {
            return unreadConversationContributions(tenantId, participantId, restrictedPeers).stream()
                    .filter(UnreadConversationContribution::consultation)
                    .map(row -> new UnreadConsultationContribution(row.conversationId(), row.peerId(), row.unreadCount(), row.pendingRequest()))
                    .toList();
        }

        @Override
        public List<UnreadConversationContribution> unreadConversationContributions(long tenantId,
                PublicId participantId, java.util.Set<PublicId> restrictedPeers) {
            java.util.Set<PublicId> restricted = restrictedPeers == null ? java.util.Set.of() : restrictedPeers;
            return conversationSource.rows.values().stream()
                    .filter(conversation -> conversation.tenantId() == tenantId
                            && conversation.hasParticipant(participantId))
                    .filter(conversation -> !restricted.contains(conversation.otherParticipant(participantId)))
                    .filter(conversation -> !(conversation.pendingRequest() && conversation.requestHidden()
                            && !conversation.isOpener(participantId)))
                    .map(conversation -> {
                        long unread = byId.values().stream()
                                .filter(message -> message.conversationId().equals(conversation.id()))
                                .filter(message -> message.recipientId().equals(participantId)
                                        && message.readAt() == null && !message.revoked() && !message.destroyed())
                                .count();
                        boolean pending = conversation.pendingRequest() && conversation.openerId() != null
                                && !conversation.isOpener(participantId);
                        return new UnreadConversationContribution(conversation.id(),
                                conversation.otherParticipant(participantId), unread, pending, conversation.listingId() != null);
                    })
                    .filter(row -> row.unreadCount() > 0 || row.pendingRequest())
                    .toList();
        }
    }

    // ------------------------------------------------------------------ 实时 / 治理 / 隐私 fake

    public static final class FakeRealtime implements RealtimeDeliveryPort {

        public record Push(Receipt receipt, Outcome outcome) {
        }

        public final List<Push> pushes = new CopyOnWriteArrayList<>();
        public final List<Receipt> replacements = new CopyOnWriteArrayList<>();
        private final Map<String, RealtimeRouteToken> routes = new ConcurrentHashMap<>();

        @Override
        public Result deliver(Receipt receipt) {
            RealtimeRouteToken token = routes.get(receipt.recipientId().value());
            Outcome outcome = token == null ? Outcome.OFFLINE_QUEUED
                    : token.instanceId().equals(OWNER_INSTANCE) ? Outcome.DELIVERED_LOCAL : Outcome.ROUTED_REMOTE;
            pushes.add(new Push(receipt, outcome));
            return new Result(outcome, token == null ? null : token.instanceId(), null);
        }

        @Override
        public void registerRoute(RealtimeRouteToken token) {
            routes.put(token.recipientId().value(), token);
        }

        @Override
        public void renewRoute(PublicId recipientId, long sessionGeneration, java.time.Instant now,
                               java.time.Duration ttl) {
            // 续期语义由 InMemoryRealtimeDelivery 单测覆盖；fake 保持令牌不可变
        }

        @Override
        public Optional<RealtimeRouteToken> routeOf(PublicId recipientId) {
            return Optional.ofNullable(routes.get(recipientId.value()));
        }

        @Override
        public Outcome planFor(PublicId recipientId) {
            // 与 deliver 同口径（R-1 如实化）：只读路由事实，不产生投递
            RealtimeRouteToken token = routes.get(recipientId.value());
            if (token == null) {
                return Outcome.OFFLINE_QUEUED;
            }
            return token.instanceId().equals(OWNER_INSTANCE) ? Outcome.DELIVERED_LOCAL : Outcome.ROUTED_REMOTE;
        }

        @Override
        public boolean replaceDelivered(Receipt receipt) {
            replacements.add(receipt);
            return true;
        }

        public List<String> deliveredTexts() {
            return pushes.stream().map(push -> push.receipt().payloadText()).toList();
        }

        public void routeTo(PublicId recipientId, PublicId instance, long generation) {
            Instant now = Instant.parse("2026-09-18T10:00:00Z");
            registerRoute(new RealtimeRouteToken(recipientId, instance, generation, now, now.plusSeconds(3600)));
        }
    }

    public static final class FakeModeration implements ContentModerationPort {

        public record Request(PublicId contentId, PublicId reportId, PublicId actorId, String reason) {
        }

        public final List<Request> collapsed = new CopyOnWriteArrayList<>();
        public final List<Request> expanded = new CopyOnWriteArrayList<>();
        public final List<Request> hidden = new CopyOnWriteArrayList<>();

        @Override
        public boolean requestCollapse(PublicId contentId, PublicId reportId, PublicId actorId, String reason) {
            return collapsed.add(new Request(contentId, reportId, actorId, reason));
        }

        @Override
        public boolean requestHide(PublicId contentId, PublicId reportId, PublicId actorId, String reason) {
            return hidden.add(new Request(contentId, reportId, actorId, reason));
        }

        @Override
        public boolean requestExpand(PublicId contentId, PublicId reportId, PublicId actorId, String reason) {
            return expanded.add(new Request(contentId, reportId, actorId, reason));
        }
    }

    public static final class FakePrivacy implements UserProfilePrivacyPort {

        private final Map<String, ProfileAccess> overrides = new ConcurrentHashMap<>();
        public final List<String> visits = new CopyOnWriteArrayList<>();
        /** 默认全部可见；测试按用户收窄。 */
        public ProfileAccess defaultAccess = ProfileAccess.full();

        public void restrict(PublicId targetId, ProfileAccess access) {
            overrides.put(targetId.value(), access);
        }

        @Override
        public ProfileAccess accessOf(ViewerAccess viewer, PublicId targetUserId) {
            return overrides.getOrDefault(targetUserId.value(), defaultAccess);
        }

        @Override
        public void recordVisit(ViewerAccess viewer, PublicId targetUserId) {
            visits.add(viewer.actorId().value() + "->" + targetUserId.value());
        }
    }

    /**
     * 隐私设置端口的内存实现：按 (账号, 学校) 存一行，与 V19 的主键同形。
     * 缺行 = 未设置，由应用层给默认值（{@code EVERYONE} 放行），因此默认不影响任何既有私信用例。
     */
    public static final class InMemoryProfilePrivacySettings implements ProfilePrivacySettingsPort {

        private final Map<String, ProfilePrivacySettings> rows = new ConcurrentHashMap<>();

        /** 关注列表公开开关：直接改判定输入，等价于设置页保存后的落库行。 */
        public void followingListVisible(PublicId accountId, long tenantId, boolean visible) {
            String key = tenantId + ":" + accountId.value();
            rows.compute(key, (ignored, current) -> {
                ProfilePrivacySettings base = current == null ? ProfilePrivacySettings.defaults() : current;
                return new ProfilePrivacySettings(base.directMessagePolicy(), visible, base.showFavoritesList(),
                        base.showWalletEntry(), base.allowSearchIndexing(), base.showCampusBadge(),
                        base.updatedAt(), base.version());
            });
        }

        /** 收件人视角直接设策略，不经过"读—合并—写"，因为这里要设的就是判定的输入。 */
        public void policyOf(PublicId accountId, long tenantId, DirectMessagePolicy policy) {
            String key = tenantId + ":" + accountId.value();
            rows.compute(key, (ignored, current) -> {
                ProfilePrivacySettings base = current == null ? ProfilePrivacySettings.defaults() : current;
                return new ProfilePrivacySettings(policy, base.showFollowingList(), base.showFavoritesList(),
                        base.showWalletEntry(), base.allowSearchIndexing(), base.showCampusBadge(),
                        base.updatedAt(), base.version());
            });
        }

        @Override
        public Optional<ProfilePrivacySettings> find(long tenantId, PublicId accountId) {
            return Optional.ofNullable(rows.get(tenantId + ":" + accountId.value()));
        }

        @Override
        public ProfilePrivacySettings save(long tenantId, PublicId accountId, ProfilePrivacySettings settings) {
            ProfilePrivacySettings stamped = new ProfilePrivacySettings(settings.directMessagePolicy(),
                    settings.showFollowingList(), settings.showFavoritesList(), settings.showWalletEntry(),
                    settings.allowSearchIndexing(), settings.showCampusBadge(), settings.updatedAt(),
                    settings.version() == null ? 1L : settings.version() + 1);
            rows.put(tenantId + ":" + accountId.value(), stamped);
            return stamped;
        }
    }

    public static final class RecordingEvents implements DomainEventPublisher {

        public final List<DomainEventEnvelope<?>> published = new CopyOnWriteArrayList<>();

        @Override
        public void publish(DomainEventEnvelope<?> envelope) {
            published.add(envelope);
        }

        public List<String> eventTypes() {
            return published.stream().map(DomainEventEnvelope::eventType).toList();
        }
    }

    /** 内存拉黑关系仓：唯一键 (tenant, blocker, blocked)，list 简化为全量返回（测试不翻页）。 */
    public static final class InMemoryUserBlocks implements com.feige.v2.social.port.UserBlockRepository {

        private final java.util.concurrent.ConcurrentHashMap<String, UserBlock> rows =
                new java.util.concurrent.ConcurrentHashMap<>();

        private String key(long tenantId, PublicId blocker, PublicId blocked) {
            return tenantId + ":" + blocker.value() + ":" + blocked.value();
        }

        @Override
        public boolean insertIfNew(UserBlock block) {
            return rows.putIfAbsent(key(block.tenantId(), block.blockerId(), block.blockedId()), block) == null;
        }

        @Override
        public boolean existsDirection(long tenantId, PublicId blockerId, PublicId blockedId) {
            return rows.containsKey(key(tenantId, blockerId, blockedId));
        }

        @Override
        public java.util.Optional<UserBlock> findDirection(long tenantId, PublicId blockerId, PublicId blockedId) {
            return java.util.Optional.ofNullable(rows.get(key(tenantId, blockerId, blockedId)));
        }

        @Override
        public boolean delete(long tenantId, PublicId blockerId, PublicId blockedId) {
            return rows.remove(key(tenantId, blockerId, blockedId)) != null;
        }

        @Override
        public CursorPage<UserBlock> listByBlocker(long tenantId, PublicId blockerId, String cursor, int limit) {
            var matched = rows.values().stream()
                    .filter(block -> block.tenantId() == tenantId && block.blockerId().equals(blockerId))
                    .sorted(java.util.Comparator.comparing((UserBlock block) -> block.id().value()).reversed())
                    .limit(Math.max(1, limit))
                    .toList();
            return CursorPage.of(matched, null);
        }
    }
}
