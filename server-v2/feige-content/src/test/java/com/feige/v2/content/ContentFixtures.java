package com.feige.v2.content;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.content.application.CommandContext;
import com.feige.v2.content.application.ContentAccessPolicy;
import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.application.ContentCacheKeyFactory;
import com.feige.v2.content.application.ContentCommands;
import com.feige.v2.content.application.ContentOutletService;
import com.feige.v2.content.config.ContentPolicyConfiguration;
import com.feige.v2.content.domain.AccessPolicyEngine;
import com.feige.v2.content.domain.Content;
import com.feige.v2.content.domain.ContentFact;
import com.feige.v2.content.domain.ContentFactKind;
import com.feige.v2.content.domain.ContentListQuery;
import com.feige.v2.content.domain.ContentRecord;
import com.feige.v2.content.domain.ReviewRecord;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.domain.MediaRef;
import com.feige.v2.content.domain.SearchPolicyFilter;
import com.feige.v2.content.domain.SearchableContent;
import com.feige.v2.content.domain.SchoolAccessPolicy;
import com.feige.v2.content.port.AccessPolicyRepository;
import com.feige.v2.content.port.AuthorQueryPort;
import com.feige.v2.content.port.CommentThreadQueryPort;
import com.feige.v2.content.port.ContentCachePort;
import com.feige.v2.content.port.ContentFactRepository;
import com.feige.v2.content.port.ContentRepository;
import com.feige.v2.content.port.DomainEventPublisher;
import com.feige.v2.content.port.IdempotentCommandRepository;
import com.feige.v2.content.port.MediaAccessPort;
import com.feige.v2.content.port.NotificationMirrorPort;
import com.feige.v2.content.port.SearchIndexPort;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 内存 fake 与测试脚手架：无 Docker、无数据库、无 Spring。
 *
 * <p>fake 只负责"存与取"，判定全部走真实的 {@link ContentAccessPolicy}，
 * 因此验收矩阵测的是策略与出口接线，而不是 fake 自己的行为。
 */
public final class ContentFixtures {

    /** 正文里的唯一标记：任何出口出现它即为泄漏。 */
    public static final String SECRET_BODY = "只有已认证同学能看到的正文标记";
    public static final String SECRET_COMMENT = "评论内容标记-COMMENT";
    public static final String SECRET_NOTE = "转发附言标记-NOTE";
    public static final long SCHOOL_A = 100L;
    public static final long SCHOOL_B = 200L;

    private ContentFixtures() {
    }

    public static final class World {

        /**
         * 可前进的时钟（fullaudit-20261006 D-FA-094）：串文链读按 created_at 排叙事序，
         * 固定时钟让同批发布的 created_at 全等、排序跌回 id 决胜——而 UUIDv7 同毫秒内
         * rand 位随机不保创建序，测试因此抖红。需要确定叙事序的用例自行 advance。
         */
        public final TimeProvider.MutableTimeProvider time =
                TimeProvider.mutable(Instant.parse("2026-09-18T10:00:00Z"));
        public final InMemoryContentRepository contents = new InMemoryContentRepository();
        public final InMemoryPolicyRepository policies = new InMemoryPolicyRepository(time);
        public final InMemoryAuthorPort authors = new InMemoryAuthorPort();
        public final InMemoryIdempotency idempotency = new InMemoryIdempotency();
        public final RecordingEventPublisher events = new RecordingEventPublisher();
        public final InMemoryCache cache = new InMemoryCache();
        public final FakeMediaAccess media = new FakeMediaAccess();
        public final FakeCommentThread comments = new FakeCommentThread();
        public final FakeSearchIndex search = new FakeSearchIndex(contents);
        public final FakeNotifications notifications = new FakeNotifications();
        public final InMemoryFacts facts = new InMemoryFacts();
        public final ContentPolicyConfiguration settings = ContentPolicyConfiguration.productionDefaults();
        public final ContentCacheKeyFactory keys = new ContentCacheKeyFactory();
        public final ContentAccessPolicy accessPolicy;
        public final ContentOutletService outlets;
        public final ContentApplicationService service;

        public World() {
            this.accessPolicy = new ContentAccessPolicy(policies, authors, new AccessPolicyEngine(), time);
            this.outlets = new ContentOutletService(contents, accessPolicy, keys, cache, comments, media, search,
                    facts, authors, () -> settings, time);
            this.service = new ContentApplicationService(contents, authors, media, idempotency, events,
                    notifications, policies, accessPolicy, keys, cache, outlets, () -> settings, time,
                    UnitOfWork.passthrough());
            this.events.upsertSink = search::upsert;
            this.events.deleteSink = search::delete;
        }

        /** 发布一条已过审的公开内容（走真实的 publish + 人工审核通过两步）。 */
        public PublicId publishPublished(PublicId authorId, VerificationStatus authorVerification,
                                         Long authorVerificationSchool, boolean anonymous,
                                         ContentVisibilitySnapshot.Visibility visibility, String body) {
            PublicId contentId = publishUnderReview(authorId, authorVerification, authorVerificationSchool,
                    anonymous, visibility, body);
            approve(contentId);
            return contentId;
        }

        /** 发布一条待审内容（POST 需审核，止步 UNDER_REVIEW，不送审不通过）。 */
        public PublicId publishUnderReview(PublicId authorId, VerificationStatus authorVerification,
                                           Long authorVerificationSchool, boolean anonymous,
                                           ContentVisibilitySnapshot.Visibility visibility, String body) {
            authors.registerIfAbsent(authorId, "作者-" + authorId.value().substring(24), SCHOOL_A, authorVerification);
            CommandFixture writer = new CommandFixture(authorId, ActorRole.STUDENT, SCHOOL_A, authorVerification,
                    authorVerificationSchool, "publish" + suffix(authorId));
            return service.publish(writer.context(), new ContentCommands.Publish(ContentType.POST,
                    PublicId.parse(BOARD_ID), null, List.of(), body, List.of(), visibility, anonymous, null,
                    null)).contentId();
        }

        /** 发布一条定时内容（POST + 未来 scheduledAt）：止步 UNDER_REVIEW，过审后持有到点。 */
        public PublicId publishScheduled(PublicId authorId, java.time.Instant scheduledAt, String body) {
            authors.registerIfAbsent(authorId, "作者-" + authorId.value().substring(24), SCHOOL_A,
                    VerificationStatus.VERIFIED);
            CommandFixture writer = new CommandFixture(authorId, ActorRole.STUDENT, SCHOOL_A,
                    VerificationStatus.VERIFIED, SCHOOL_A, "sched" + suffix(authorId));
            return service.publish(writer.context(), new ContentCommands.Publish(ContentType.POST,
                    PublicId.parse(BOARD_ID), null, List.of(), body, List.of(),
                    ContentVisibilitySnapshot.Visibility.PUBLIC, false, null, scheduledAt)).contentId();
        }

        /** 以本校管理员身份通过审核。 */
        public void approve(PublicId contentId) {
            CommandFixture reviewer = new CommandFixture(PublicId.parse(ADMIN_ID), ActorRole.SCHOOL_ADMIN,
                    SCHOOL_A, VerificationStatus.VERIFIED, SCHOOL_A, "review" + suffix(contentId));
            service.review(reviewer.context(), contentId, new ContentCommands.Review(PublicId.parse(ADMIN_ID),
                    "机审通过转人工确认", true, ReviewRecord.EvidenceType.ADMIN_CONFIRMED));
        }

        /** 已认证作者发布的公开帖，带一条真实评论（评论正文同样受策略约束）。 */
        public PublicId publishVerifiedAuthorPost(PublicId authorId, boolean anonymous,
                                                 ContentVisibilitySnapshot.Visibility visibility) {
            PublicId contentId = publishPublished(authorId, VerificationStatus.VERIFIED, SCHOOL_A, anonymous,
                    visibility, SECRET_BODY);
            comments.seed(contentId, authorId, "张三真实名字", anonymous,
                    anonymous ? authors.pseudonymFor(authorId, SCHOOL_A) : null, SECRET_COMMENT);
            return contentId;
        }

        private static String suffix(PublicId id) {
            return id.value().replace("-", "").substring(20, 32);
        }

        public void useMode(SchoolAccessPolicyMode mode) {
            policies.set(SCHOOL_A, mode);
            // 与生产 accessPolicy.changed 事件消费方同一动作：显式失效快照缓存。
            accessPolicy.invalidatePolicy(SCHOOL_A);
        }
    }

    /** 便捷构造命令上下文（真实系统里由适配器从 JWT 组装）。 */
    public record CommandFixture(PublicId actorId, ActorRole role, long tenantId, VerificationStatus verification,
                                 Long verificationSchool, String idempotencyValue) {

        public CommandContext context() {
            ActiveTenant tenant = new ActiveTenant(actorId, tenantId, tenantId, role, 1L, Set.of());
            return new CommandContext(tenant, verification, verificationSchool,
                    IdempotencyKey.of(idempotencyValue), "trace-1");
        }

        /** 换一把幂等键（同一账号的新动作）：join→quit→rejoin 这类动作序列各自独立命令。 */
        public CommandFixture withIdempotencyKey(String value) {
            return new CommandFixture(actorId, role, tenantId, verification, verificationSchool, value);
        }
    }

    public static final String AUTHOR_ID = "01991306-7c39-7000-8000-0000000000a1";
    public static final String ANON_AUTHOR_ID = "01991306-7c39-7000-8000-0000000000a2";
    public static final String ADMIN_ID = "01991306-7c39-7000-8000-0000000000ad";
    public static final String PLATFORM_ADMIN_ID = "01991306-7c39-7000-8000-0000000000fe";
    public static final String BOARD_ID = "01991306-7c39-7000-8000-0000000000b0";

    public static ViewerAccess viewer(PublicId actorId, ActorRole role, long activeTenant,
                                      VerificationStatus status, Long verificationSchool) {
        return new ViewerAccess(actorId, role, activeTenant, status, verificationSchool, 0L);
    }

    // ------------------------------------------------------------------ fakes

    public static final class InMemoryContentRepository implements ContentRepository {

        private final Map<String, ContentRecord> rows = new ConcurrentHashMap<>();

        /** 测试观测：当前已落库内容数（开关/写路径"无落库"断言用）。 */
        public int size() {
            return rows.size();
        }
        /** 测试观测：最近一次 list/hotList 收到的作用域（路由类断言用，不影响生产语义）。 */
        public volatile ContentListQuery.Scope lastListScope;
        public volatile ContentListQuery.Scope lastHotListScope;
        /** 投票选项（V57）：contentId → (optionId, label)，insert 时按标签生成稳定选项 ID。 */
        private final Map<String, List<ContentRepository.PollOptionRow>> pollOptions = new ConcurrentHashMap<>();
        /**
         * 关注事实 fake：{@code tenantId|followerId} → 生效关注对象集合（取关即移除，与生产
         * {@code follow_fact} 的 {@code revoked_at IS NULL} 口径一致）。
         *
         * <p>FOLLOWING 作用域的候选来源是"被关注作者"，不是"读者自己的内容"——此前 fake 把
         * {@code query.authorId()（=viewerId）} 直接当作者过滤，与生产 SQL 的
         * {@code EXISTS(follow_fact ...)} 语义相反，关注流测试因此只能空转（论坛 F1-c 登记）。
         */
        private final Map<String, Set<PublicId>> activeFollows = new ConcurrentHashMap<>();

        /** 测试摆位：建立一条生效关注（重复关注幂等）。 */
        public void follow(long tenantId, PublicId follower, PublicId followee) {
            activeFollows.computeIfAbsent(followKey(tenantId, follower), key -> ConcurrentHashMap.newKeySet())
                    .add(followee);
        }

        /** 测试摆位：取关（撤销）。 */
        public void unfollow(long tenantId, PublicId follower, PublicId followee) {
            Set<PublicId> followees = activeFollows.get(followKey(tenantId, follower));
            if (followees != null) {
                followees.remove(followee);
            }
        }

        private static String followKey(long tenantId, PublicId follower) {
            return tenantId + "|" + follower.value();
        }

        private Set<PublicId> followedBy(long tenantId, PublicId follower) {
            return activeFollows.getOrDefault(followKey(tenantId, follower), Set.of());
        }

        @Override
        public void insert(ContentRecord record) {
            if (rows.putIfAbsent(record.id().value(), record) != null) {
                throw ErrorCode.CONFLICT.of("内容已存在: " + record.id());
            }
            int index = 0;
            List<ContentRepository.PollOptionRow> optionRows = new ArrayList<>();
            for (String label : record.pollOptions()) {
                optionRows.add(new ContentRepository.PollOptionRow(
                        PublicId.random(), index++, label));
            }
            pollOptions.put(record.id().value(), optionRows);
        }

        @Override
        public void update(Content content, long expectedLockVersion) {
            ContentRecord stored = rows.get(content.id().value());
            if (stored == null) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("内容不存在: " + content.id());
            }
            if (stored.lockVersion() != expectedLockVersion) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("内容 " + content.id() + " 已被其他操作修改");
            }
            rows.put(content.id().value(), content.toRecord());
        }

        @Override
        public Optional<Content> findById(PublicId id) {
            return findRecordById(id).map(Content::restore);
        }

        @Override
        public Optional<ContentRecord> findRecordById(PublicId id) {
            return Optional.ofNullable(rows.get(id.value()));
        }

        @Override
        public List<ContentRepository.PollOptionRow> pollOptionsOf(PublicId contentId) {
            return pollOptions.getOrDefault(contentId.value(), List.of());
        }

        @Override
        public List<Content> findByIds(List<PublicId> ids) {
            return ids.stream().flatMap(id -> findById(id).stream()).toList();
        }

        @Override
        public CursorPage<Content> list(ContentListQuery query) {
            lastListScope = query.scope();
            List<Content> matched = rows.values().stream()
                    .map(Content::restore)
                    .filter(content -> content.tenantId() == query.tenantId())
                    .filter(content -> query.scope() != ContentListQuery.Scope.REVIEW_QUEUE
                            || content.status() == ContentStatus.UNDER_REVIEW)
                    // 作者过滤只属于 AUTHOR_HOME（生产 switch 每个作用域只加自己那条条件）。
                    // FOLLOWING 的作者维度是"被关注作者"，由关注事实判定——把读者当作者过滤
                    // 会只剩读者自己的内容，与生产 EXISTS(follow_fact) 语义相反。
                    .filter(content -> query.scope() != ContentListQuery.Scope.AUTHOR_HOME
                            || query.authorId() == null
                            || content.visibility().authorId().equals(query.authorId()))
                    .filter(content -> query.scope() != ContentListQuery.Scope.FOLLOWING
                            || followedBy(query.tenantId(), query.authorId())
                                    .contains(content.visibility().authorId()))
                    .filter(content -> query.boardId() == null || query.boardId().equals(content.boardId()))
                    .filter(content -> query.topicId() == null || content.topicIds().contains(query.topicId()))
                    .filter(content -> query.threadRootId() == null
                            || query.threadRootId().equals(content.threadRootId()))
                    // 串是叙事顺序：THREAD 范围按 created_at 升序、id 决胜（fullaudit-20261006
                    // D-FA-094——UUIDv7 同毫秒 rand 位随机，单靠 id 升序叙事序会随机翻转）；
                    // 其余范围维持倒序
                    .sorted((left, right) -> query.scope() == ContentListQuery.Scope.THREAD
                            ? left.createdAt().equals(right.createdAt())
                                    ? PublicId.compare(left.id(), right.id())
                                    : left.createdAt().isBefore(right.createdAt()) ? -1 : 1
                            : PublicId.compare(right.id(), left.id()))
                    .toList();
            return CursorPage.of(matched, null);
        }

        @Override
        public CursorPage<ContentRepository.ScoredContent> hotList(ContentListQuery query) {
            lastHotListScope = query.scope();
            // HOT 口径（与端口契约同句）：本租户 + 已发布，近 14 天窗口，实时热度分倒序、
            // id 决胜。fake 没有互动事实表——热度分退化为 0（排序落到 id 时间序），
            // 用例需要真实分数时往这里接 engagement fake 再说，不猜公式。
            java.time.Instant cutoff = java.time.Instant.now().minus(java.time.Duration.ofDays(14));
            List<ContentRepository.ScoredContent> hot = rows.values().stream()
                    .map(Content::restore)
                    .filter(content -> content.tenantId() == query.tenantId())
                    .filter(content -> content.status() == ContentStatus.PUBLISHED)
                    .filter(content -> content.createdAt().isAfter(cutoff))
                    .map(content -> new ContentRepository.ScoredContent(content, 0L))
                    .sorted((left, right) -> PublicId.compare(right.content().id(), left.content().id()))
                    .toList();
            return CursorPage.of(hot, null);
        }

        @Override
        public CursorPage<Content> listStalePolicyVersion(long tenantId, long beforePolicyVersion, String cursor,
                                                         int limit) {
            List<Content> stale = rows.values().stream()
                    .map(Content::restore)
                    .filter(content -> content.tenantId() == tenantId)
                    .filter(content -> content.visibility().policyVersion() < beforePolicyVersion)
                    .toList();
            return CursorPage.of(stale, null);
        }

        @Override
        public List<ContentRecord> dueScheduledPublish(java.time.Instant now, int limit) {
            return rows.values().stream()
                    .map(Content::restore)
                    .filter(content -> content.status() == ContentStatus.UNDER_REVIEW)
                    .filter(content -> content.review() != null && content.review().approved())
                    .filter(content -> content.publishAt() != null && !content.publishAt().isAfter(now))
                    .sorted(java.util.Comparator.comparing(Content::publishAt))
                    .limit(Math.max(1, limit))
                    .map(Content::toRecord)
                    .toList();
        }

        public void replace(Content content) {
            rows.put(content.id().value(), content.toRecord());
        }
    }

    public static final class InMemoryPolicyRepository implements AccessPolicyRepository {

        private final Map<Long, SchoolAccessPolicy> policies = new LinkedHashMap<>();
        private final TimeProvider time;

        InMemoryPolicyRepository(TimeProvider time) {
            this.time = time;
        }

        @Override
        public Optional<SchoolAccessPolicy> findPolicy(long tenantId) {
            return Optional.ofNullable(policies.get(tenantId));
        }

        /** 每次切换模式都递增版本，模拟真实策略写入。 */
        public void set(long tenantId, SchoolAccessPolicyMode mode) {
            SchoolAccessPolicy current = policies.get(tenantId);
            long next = current == null ? 1L : current.policyVersion() + 1;
            policies.put(tenantId, new SchoolAccessPolicy(tenantId, mode, next, time.now()));
        }

        public void putExact(SchoolAccessPolicy policy) {
            policies.put(policy.tenantId(), policy);
        }
    }

    public static final class InMemoryAuthorPort implements AuthorQueryPort {

        private final Map<String, AuthorSnapshot> actors = new ConcurrentHashMap<>();
        private final Map<String, PublicId> pseudonyms = new ConcurrentHashMap<>();
        private final Set<String> connections = ConcurrentHashMap.newKeySet();

        /** R-56 复现计数：列表出口不得逐帖调 {@link #findAuthor}，应一次 {@link #findAuthors}。 */
        public int findAuthorCalls;
        /** R-56 复现计数：批量解析被调用的次数。 */
        public int findAuthorsCalls;

        public void resetQueryCounters() {
            findAuthorCalls = 0;
            findAuthorsCalls = 0;
        }

        public void register(PublicId id, String handle, Long homeSchool, VerificationStatus status) {
            actors.put(id.value(), new AuthorSnapshot(id, handle, homeSchool, status, false));
        }

        public void registerIfAbsent(PublicId id, String handle, Long homeSchool, VerificationStatus status) {
            actors.putIfAbsent(id.value(), new AuthorSnapshot(id, handle, homeSchool, status, false));
        }

        public void disable(PublicId id) {
            AuthorSnapshot current = actors.get(id.value());
            actors.put(id.value(), new AuthorSnapshot(current.authorId(), current.handle(), current.homeSchoolId(),
                    current.verification(), true));
        }

        public void connect(PublicId left, PublicId right) {
            connections.add(left.value() + "|" + right.value());
            connections.add(right.value() + "|" + left.value());
        }

        @Override
        public Optional<AuthorSnapshot> findAuthor(PublicId authorId) {
            findAuthorCalls++;
            return Optional.ofNullable(actors.get(authorId.value()));
        }

        /** R-56：测试替身按 Map 直接批量取数（与生产 Jooq 适配器的批量语义一致：缺失作者跳过、不报错）。 */
        @Override
        public List<AuthorSnapshot> findAuthors(List<PublicId> authorIds) {
            findAuthorsCalls++;
            List<AuthorSnapshot> result = new ArrayList<>(authorIds.size());
            for (PublicId id : authorIds) {
                AuthorSnapshot snapshot = actors.get(id.value());
                if (snapshot != null) {
                    result.add(snapshot);
                }
            }
            return result;
        }

        @Override
        public PublicId pseudonymFor(PublicId authorId, long schoolId) {
            return pseudonyms.computeIfAbsent(authorId.value() + "@" + schoolId,
                    key -> PublicId.random());
        }

        @Override
        public boolean connected(PublicId left, PublicId right) {
            return connections.contains(left.value() + "|" + right.value());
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

        /** fake 无过期语义：返回 0，只证明调度链路接通不炸。 */
        @Override
        public int purgeExpired(java.time.Instant now) {
            return 0;
        }
    }

    /** 记录事件并把索引事件真正落到 fake 索引里，这样搜索出口测的是完整链路。 */
    public static final class RecordingEventPublisher implements DomainEventPublisher {

        public final List<DomainEventEnvelope<?>> published = new CopyOnWriteArrayList<>();
        public Consumer<SearchableContent> upsertSink;
        public Consumer<PublicId> deleteSink;

        @Override
        public void publish(DomainEventEnvelope<?> envelope) {
            published.add(envelope);
            if (upsertSink != null && "search.indexUpsert".equals(envelope.eventType())
                    && envelope.payload() instanceof SearchableContent document) {
                upsertSink.accept(document);
            }
            if (deleteSink != null && "search.indexDelete".equals(envelope.eventType())) {
                deleteSink.accept(PublicId.parse(envelope.aggregateId()));
            }
        }

        public List<String> eventTypes() {
            return published.stream().map(DomainEventEnvelope::eventType).toList();
        }
    }

    public static final class InMemoryCache implements ContentCachePort {

        public final Map<String, CachedProjection> entries = new ConcurrentHashMap<>();
        public final List<String> evicted = new CopyOnWriteArrayList<>();
        public int hits;

        @Override
        public Optional<CachedProjection> get(String key) {
            CachedProjection value = entries.get(key);
            if (value != null) {
                hits++;
            }
            return Optional.ofNullable(value);
        }

        @Override
        public void put(String key, CachedProjection value, Duration ttl) {
            entries.put(key, value);
        }

        @Override
        public void evict(Collection<String> keys) {
            this.evicted.addAll(keys);
            keys.forEach(entries::remove);
        }
    }

    public static final class FakeMediaAccess implements MediaAccessPort {

        public final List<String> signedFor = new CopyOnWriteArrayList<>();
        /** 每次退休级联记一条 {@code contentId -> mediaIds}，供删除链用例断言调用时机与载荷。 */
        public final Map<String, List<String>> retiredByContent = new ConcurrentHashMap<>();
        /** 置为 true 时级联抛错，用来验"退休失败不把已成立的删除带回"。 */
        public boolean retireFailures;

        @Override
        public List<MediaRef> requireAttachableImages(long tenantId, PublicId actorId, List<PublicId> mediaIds) {
            if (mediaIds == null || mediaIds.isEmpty()) {
                return List.of();
            }
            return mediaIds.stream()
                    .map(mediaId -> new MediaRef(new MediaRef.PublicMediaId(mediaId.value()), MediaRef.Kind.IMAGE,
                            1L, null))
                    .toList();
        }

        @Override
        public void requireUsable(long tenantId, PublicId actorId, List<MediaRef> refs) {
            refs.forEach(ref -> {
                if (ref.sizeBytes() <= 0) {
                    throw ErrorCode.MEDIA_REJECTED.of("媒体规格非法");
                }
            });
        }

        @Override
        public void release(long tenantId, PublicId actorId,
                            List<MediaRef> refs) {
            // no-op
        }

        @Override
        public void retireAfterContentDeletion(long tenantId, PublicId contentId, List<MediaRef> refs) {
            if (retireFailures) {
                throw ErrorCode.MEDIA_REJECTED.of("退休清点失败");
            }
            retiredByContent.put(contentId.value(),
                    refs.stream().map(ref -> ref.mediaId().value()).toList());
        }

        @Override
        public List<SignedMedia> signFor(List<MediaRef> refs,
                                         AccessDecision decision) {
            signedFor.add(Boolean.toString(decision != null && decision.allowed()));
            if (decision == null || !decision.allowed()) {
                return List.of();
            }
            return refs.stream()
                    .map(ref -> new SignedMedia(ref, "https://cdn.invalid/" + ref.mediaId().value(), 60L))
                    .toList();
        }
    }

    public static final class FakeCommentThread implements CommentThreadQueryPort {

        private final Map<String, List<RawComment>> threads = new LinkedHashMap<>();

        public void seed(PublicId contentId, PublicId authorId, String handle, boolean anonymous,
                         PublicId pseudonym, String body) {
            threads.computeIfAbsent(contentId.value(), key -> new ArrayList<>())
                    .add(new RawComment(PublicId.random(), contentId, authorId, handle, anonymous, pseudonym, null,
                            body, 1, Instant.parse("2026-09-18T10:01:00Z"), false,
                            VerificationStatus.VERIFIED));
        }

        @Override
        public CursorPage<RawComment> topLevelOf(PublicId contentId, String cursor, int limit) {
            return CursorPage.of(List.copyOf(threads.getOrDefault(contentId.value(), List.of())), null);
        }

        @Override
        public CursorPage<RawComment> repliesOf(PublicId rootCommentId, String cursor, int limit) {
            return CursorPage.of(List.of(), null);
        }

        @Override
        public long countOf(PublicId contentId) {
            return threads.getOrDefault(contentId.value(), List.of()).size();
        }
    }

    public static final class FakeSearchIndex implements SearchIndexPort {

        public final Map<String, SearchableContent> docs = new ConcurrentHashMap<>();
        private final InMemoryContentRepository contents;

        FakeSearchIndex(InMemoryContentRepository contents) {
            this.contents = contents;
        }

        @Override
        public void upsert(SearchableContent document) {
            docs.put(document.contentId(), document);
        }

        @Override
        public void delete(PublicId contentId) {
            docs.remove(contentId.value());
        }

        /** 打开后模拟 ES 降级/实现方漏写 filter 的最坏情况：应用层必须自己兜住。 */
        public boolean ignorePolicyFilter;

        @Override
        public List<PublicId> search(Query query, SearchPolicyFilter filter) {
            List<PublicId> hits = new ArrayList<>();
            docs.values().stream()
                    .filter(doc -> doc.tenantId() == query.tenantId())
                    .filter(doc -> ignorePolicyFilter || !filter.excludeGated() || !doc.hiddenFromUnverified())
                    .filter(doc -> query.keyword() == null || doc.excerpt().contains(query.keyword()))
                    .forEach(doc -> hits.add(PublicId.parse(doc.contentId())));
            return hits;
        }
    }

    public static final class FakeNotifications implements NotificationMirrorPort {

        public final List<MirroredContent> mirrored = new CopyOnWriteArrayList<>();
        public final List<String> evicted = new CopyOnWriteArrayList<>();

        @Override
        public void mirror(MirroredContent mirroredContent) {
            mirrored.add(mirroredContent);
        }

        @Override
        public void evict(PublicId contentId, long policyVersion) {
            evicted.add(contentId.value() + "@" + policyVersion);
        }
    }

    public static final class InMemoryFacts implements ContentFactRepository {

        public final Map<String, ContentFact> byKey = new ConcurrentHashMap<>();
        public final List<ContentFact> all = new CopyOnWriteArrayList<>();

        @Override
        public boolean insertIfAbsent(ContentFact fact) {
            ContentFact previous = byKey.putIfAbsent(fact.scopedIdempotencyKey(), fact);
            if (previous != null) {
                return false;
            }
            all.add(fact);
            return true;
        }

        @Override
        public Optional<ContentFact> findByIdempotencyKey(String scopedIdempotencyKey) {
            return Optional.ofNullable(byKey.get(scopedIdempotencyKey));
        }

        @Override
        public long tally(PublicId contentId, ContentFactKind kind) {
            return all.stream()
                    .filter(fact -> fact.counted() && fact.contentId().equals(contentId) && fact.kind() == kind)
                    .count();
        }
    }

    /**
     * V138 匿名 persona 端口 fake：录制 assign 调用（与生产同语义：已固化不覆盖），
     * 读取按 {@code stored} 回放。供写路径接线断言用；不注入本 fake 时发布链零感知。
     */
    public static final class RecordingPersonaPort
            implements com.feige.v2.content.port.AnonymousPersonaPort {

        /** assign 到达记录：contentId → persona（putIfAbsent，重复 assign 不覆盖）。 */
        public final Map<String, com.feige.v2.kernel.anon.AnonymousPersona> assigned =
                new ConcurrentHashMap<>();
        /** assign 调用总次数（含重复调用）。 */
        public final java.util.concurrent.atomic.AtomicInteger assignCalls =
                new java.util.concurrent.atomic.AtomicInteger();
        /** 读侧回放表：测试摆位用。 */
        public final Map<String, com.feige.v2.kernel.anon.AnonymousPersona> stored =
                new ConcurrentHashMap<>();

        @Override
        public Optional<com.feige.v2.kernel.anon.AnonymousPersona> personaOfContent(PublicId contentId) {
            return Optional.ofNullable(stored.get(contentId.value()));
        }

        @Override
        public Map<PublicId, com.feige.v2.kernel.anon.AnonymousPersona> personasOfContents(
                List<PublicId> contentIds) {
            Map<PublicId, com.feige.v2.kernel.anon.AnonymousPersona> result = new LinkedHashMap<>();
            for (PublicId contentId : contentIds) {
                com.feige.v2.kernel.anon.AnonymousPersona persona = stored.get(contentId.value());
                if (persona != null) {
                    result.put(contentId, persona);
                }
            }
            return result;
        }

        @Override
        public void assign(PublicId contentId, com.feige.v2.kernel.anon.AnonymousPersona persona) {
            assignCalls.incrementAndGet();
            assigned.putIfAbsent(contentId.value(), persona);
        }
    }
}
