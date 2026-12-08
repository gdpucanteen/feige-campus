package com.feige.v2.content.application;

import com.feige.v2.contracts.access.BusinessAction;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.content.application.ContentCacheKeyFactory.ViewerClass;
import com.feige.v2.content.config.ContentPolicyConfiguration;
import com.feige.v2.content.domain.AccessPurpose;
import com.feige.v2.content.domain.Content;
import com.feige.v2.content.domain.ContentFact;
import com.feige.v2.content.domain.ContentFactKind;
import com.feige.v2.content.domain.ContentListQuery;
import com.feige.v2.content.domain.ContentOutlet;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.domain.SearchPolicyFilter;
import com.feige.v2.content.domain.SearchableContent;
import com.feige.v2.content.port.AuthorQueryPort;
import com.feige.v2.content.port.CommentThreadQueryPort;
import com.feige.v2.content.port.ContentCachePort;
import com.feige.v2.content.port.ContentFactRepository;
import com.feige.v2.content.port.ContentRepository;
import com.feige.v2.content.port.MediaAccessPort;
import com.feige.v2.content.port.SearchIndexPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 八个正文出口的落地处：详情、列表、搜索摘要、分享、评论列表、通知正文、WS 正文、AI 摘要。
 *
 * <p>本类的每个公开方法都以一次 {@link ContentAccessPolicy} 判定开头，并且只能通过
 * {@link OutletProjection} 输出文本——投影在构造期就会拒绝"被拒却带正文"的结果。
 * 新增出口时在这里加方法，不要在 Controller / MQ / WS 适配器里就地拼字符串。
 *
 * <p>缓存只是<b>判定之后</b>的投影备忘：决策永远先算，缓存只省掉重复的作者查询与脱敏计算，
 * 因此它不可能是新的授权来源；它的 key 含 policyVersion 与读者类别，策略一变更即整体失效。
 */
public final class ContentOutletService {

    private static final org.slf4j.Logger LOG =
            org.slf4j.LoggerFactory.getLogger(ContentOutletService.class);

    private final ContentRepository contents;
    private final ContentAccessPolicy access;
    private final ContentCacheKeyFactory keys;
    private final ContentCachePort cache;
    private volatile com.feige.v2.content.port.ContentEngagementStatsQuery engagementStats;

    public void setEngagementStatsQuery(com.feige.v2.content.port.ContentEngagementStatsQuery query) {
        engagementStats = Objects.requireNonNull(query, "query");
    }
    private com.feige.v2.contracts.access.ActionDecisionPort actionDecisions;

    public void setActionDecisions(com.feige.v2.contracts.access.ActionDecisionPort port) {
        actionDecisions = java.util.Objects.requireNonNull(port);
    }

    public void requireActions(ViewerAccess viewer, PublicId objectId, BusinessAction... actions) {
        if (actionDecisions == null) return;
        actionDecisions.require(viewer.actionActor(), objectId, null, actions);
    }
    private final CommentThreadQueryPort commentThread;
    private final MediaAccessPort media;
    private final SearchIndexPort searchIndex;
    private final ContentFactRepository facts;
    private final AuthorQueryPort authors;
    private final java.util.function.Supplier<ContentPolicyConfiguration> settings;
    private final TimeProvider time;
    private final V2Metrics metrics;
    // 可选（V55 后置过滤）：null = 不做拉黑过滤。用户偏好不进 AccessPolicy，见 BlockVisibilityPort 注释。
    private volatile com.feige.v2.content.port.BlockVisibilityPort blockVisibility;
    // 可选（话题系统 v1）：null = 不解析话题名，出口回带空列表（纯内容单测环境零感知）。
    private volatile com.feige.v2.content.port.TopicQueryPort topicQueries;
    // 可选（投票机制 2026-10-06）：null = 详情不带投票态（纯内容单测环境零感知）。
    private volatile com.feige.v2.content.port.PollVoteRepository pollVotes;
    // 可选（组局 v1 2026-10-14）：null = 详情/列表不带组局态（纯内容单测环境零感知）。
    private volatile com.feige.v2.content.port.PartyRepository partyRepository;
    // 可选（匿名 persona，V138）：null = 匿名帖主展示名回落"认证用户"（纯内容单测环境零感知）。
    private volatile com.feige.v2.content.port.AnonymousPersonaPort personas;
    // 可选（内容五格计数，V-14 2026-11-02）：null = 详情不带 ContentStats（纯内容单测环境零感知）。
    private volatile com.feige.v2.content.port.ContentStatsQuery statsQuery;

    /** 匿名 persona 端口：装配期由 bootstrap 注入（与写侧同一实现实例，读侧单帖/批量两口径）。 */
    public void setAnonymousPersonaPort(com.feige.v2.content.port.AnonymousPersonaPort personas) {
        this.personas = personas;
    }

    /** 五格计数端口（V-14）：装配期由 bootstrap 注入；未注入时详情不带 stats（逐字段缺席）。 */
    public void setStatsQuery(com.feige.v2.content.port.ContentStatsQuery statsQuery) {
        this.statsQuery = statsQuery;
    }

    public ContentOutletService(ContentRepository contents, ContentAccessPolicy access,
                                ContentCacheKeyFactory keys, ContentCachePort cache,
                                CommentThreadQueryPort commentThread, MediaAccessPort media,
                                SearchIndexPort searchIndex,
                                ContentFactRepository facts, AuthorQueryPort authors,
                                java.util.function.Supplier<ContentPolicyConfiguration> settings, TimeProvider time) {
        this(contents, access, keys, cache, commentThread, media, searchIndex, facts, authors,
                settings, time, V2Metrics.noop());
    }

    public ContentOutletService(ContentRepository contents, ContentAccessPolicy access,
                                ContentCacheKeyFactory keys, ContentCachePort cache,
                                CommentThreadQueryPort commentThread, MediaAccessPort media,
                                SearchIndexPort searchIndex,
                                ContentFactRepository facts, AuthorQueryPort authors,
                                java.util.function.Supplier<ContentPolicyConfiguration> settings, TimeProvider time, V2Metrics metrics) {
        this.contents = Objects.requireNonNull(contents, "contents");
        this.access = Objects.requireNonNull(access, "access");
        this.keys = Objects.requireNonNull(keys, "keys");
        this.cache = Objects.requireNonNull(cache, "cache");
        this.commentThread = Objects.requireNonNull(commentThread, "commentThread");
        this.media = Objects.requireNonNull(media, "media");
        this.searchIndex = Objects.requireNonNull(searchIndex, "searchIndex");
        this.facts = Objects.requireNonNull(facts, "facts");
        this.authors = Objects.requireNonNull(authors, "authors");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.time = Objects.requireNonNull(time, "time");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    /** V55 拉黑可见性：装配期由 bootstrap 注入；未注入（纯内容单测/无 social 表环境）保持不过滤。 */
    public void setBlockVisibilityPort(com.feige.v2.content.port.BlockVisibilityPort port) {
        this.blockVisibility = port;
    }

    /** 话题名解析（2026-10-06）：装配期注入；未注入时出口的话题字段恒为空列表。 */
    public void setTopicQueryPort(com.feige.v2.content.port.TopicQueryPort port) {
        this.topicQueries = port;
    }

    /** 投票事实端口（2026-10-06）：装配期注入；未注入时详情不带投票态。 */
    public void setPollVoteRepository(com.feige.v2.content.port.PollVoteRepository repository) {
        this.pollVotes = repository;
    }

    /** 组局事实端口（组局 v1）：装配期注入；未注入时详情/列表不带组局态。 */
    public void setPartyRepository(com.feige.v2.content.port.PartyRepository repository) {
        this.partyRepository = repository;
    }

    // 可选（UV/新用户维度 2026-11-06）：null = 不记浏览用户（切片装配零感知）。
    private volatile com.feige.v2.content.port.ContentViewPort contentViewPort;

    /** 独立浏览用户端口：装配期注入；未注入时浏览只记 PV 事实，不加 UV 维度。 */
    public void setContentViewPort(com.feige.v2.content.port.ContentViewPort port) {
        this.contentViewPort = port;
    }

    /**
     * 投票帖的读出口状态：选项（含 0 计数）+ 总票数 + 读者当前票。
     * 每次详情装配现算（3 个点查）——缓存只存共享投影，myVote 是读者维度事实绝不落缓存；
     * 端口缺席或查询故障返回 null（详情不因展示性投票态失败），非投票帖也返回 null。
     */
    public ContentPollState pollStateOf(ViewerAccess viewer, Content content) {
        if (content.type() != ContentType.POLL || !content.status().published()) {
            return null;
        }
        com.feige.v2.content.port.PollVoteRepository votes = this.pollVotes;
        if (votes == null) {
            return null;
        }
        try {
            List<ContentRepository.PollOptionRow> rows = contents.pollOptionsOf(content.id());
            if (rows.isEmpty()) {
                return null;
            }
            java.util.Map<PublicId, Long> counts = votes.countsByOption(content.tenantId(), content.id());
            List<ContentPollState.OptionState> options = new ArrayList<>(rows.size());
            long total = 0;
            for (ContentRepository.PollOptionRow row : rows) {
                long count = counts.getOrDefault(row.optionId(), 0L);
                total += count;
                options.add(new ContentPollState.OptionState(row.optionId(), row.label(), count));
            }
            PublicId myOption = viewer.anonymous() ? null
                    : votes.findMyOption(content.tenantId(), content.id(), viewer.actorId()).orElse(null);
            return new ContentPollState(content.id(), options, total, myOption);
        } catch (RuntimeException ex) {
            // 降级可观测：静默吞掉等于投票态永远黑盒（2026-10-06 poll=null 排障教训）。
            LOG.warn("投票态读回失败，详情降级为无投票态 contentId={} type={} status={}",
                    content.id().value(), content.type(), content.status(), ex);
            return null;
        }
    }

    /**
     * 组局帖的读出口状态（组局 v1）：事实 + 当前有效报名数 + 读者是否已报名。
     * 每次详情装配现算（1 次点查 + 1 次成员探测）——缓存只存共享投影，viewerJoined 是读者维度
     * 事实绝不落缓存；未登录读者不带 viewerJoined。端口缺席或查询故障返回 null
     * （详情不因展示性组局态失败），非组局帖也返回 null。
     */
    public ContentPartyState partyStateOf(ViewerAccess viewer, Content content) {
        if (content.type() != ContentType.PARTY || !content.status().published()) {
            return null;
        }
        com.feige.v2.content.port.PartyRepository parties = this.partyRepository;
        if (parties == null) {
            return null;
        }
        try {
            com.feige.v2.content.port.PartyRepository.PartyRow row =
                    parties.find(content.tenantId(), content.id()).orElse(null);
            if (row == null) {
                return null;
            }
            Boolean viewerJoined = viewer.anonymous() ? null
                    : parties.findMember(content.tenantId(), content.id(), viewer.actorId())
                            .map(com.feige.v2.content.port.PartyRepository.Member::active).orElse(false);
            return new ContentPartyState(content.id(), row.facts(), row.signedUpCount(), row.closedAt(),
                    viewerJoined);
        } catch (RuntimeException ex) {
            // 降级可观测：静默吞掉等于组局态永远黑盒（与投票态同一教训）。
            LOG.warn("组局态读回失败，详情降级为无组局态 contentId={} type={} status={}",
                    content.id().value(), content.type(), content.status(), ex);
            return null;
        }
    }

    /**
     * 详情五格计数（V-14 2026-11-02）：契约 {@code ContentStats} 的读出口。
     * 每次详情装配现算（端口实现内 1 次聚合点查）——缓存只存共享投影，计数是随时被
     * 写侧推进的事实，绝不进缓存；被拒详情不带计数（占位视图不给"计数探针"）；
     * 端口缺席或查询故障返回 null（详情不因展示性计数失败），列表出口刻意不接
     * （成本边界登记在 {@code V2ContentController} 类注释，不在读出口顺手扩散）。
     */
    private com.feige.v2.content.port.ContentStatsQuery.Stats statsOf(Content content, AccessDecision decision) {
        if (!decision.allowed()) {
            return null;
        }
        com.feige.v2.content.port.ContentStatsQuery query = this.statsQuery;
        if (query == null) {
            return null;
        }
        try {
            return query.statsOf(content.tenantId(), content.id());
        } catch (RuntimeException ex) {
            // 降级可观测：静默吞掉等于计数永远黑盒（与投票态/组局态同一教训）。
            LOG.warn("内容计数读回失败，详情降级为无统计 contentId={} type={} status={}",
                    content.id().value(), content.type(), content.status(), ex);
            return null;
        }
    }

    /**
     * 一页候选的组局轻量摘要（列表出口批量装配）：一次批量查询取本页全部 PARTY 行，
     * 防"每行一次点查"的 N+1。viewerJoined 是读者维度事实，列表恒不带（null）；
     * 端口缺席或查询失败返回空映射，列表不因展示性摘要失败。
     */
    private java.util.Map<PublicId, ContentPartyState> resolvePartySummaries(long tenantId,
                                                                             List<Content> contentsInPage) {
        com.feige.v2.content.port.PartyRepository parties = this.partyRepository;
        if (parties == null || contentsInPage.isEmpty()) {
            return java.util.Map.of();
        }
        List<PublicId> partyIds = contentsInPage.stream()
                .filter(content -> content.type() == ContentType.PARTY)
                .map(Content::id)
                .toList();
        if (partyIds.isEmpty()) {
            return java.util.Map.of();
        }
        try {
            java.util.Map<PublicId, ContentPartyState> summaries = new java.util.LinkedHashMap<>();
            for (com.feige.v2.content.port.PartyRepository.PartyRow row : parties.findByContentIds(tenantId, partyIds)) {
                summaries.put(row.contentId(), new ContentPartyState(row.contentId(), row.facts(),
                        row.signedUpCount(), null));
            }
            return summaries;
        } catch (RuntimeException ex) {
            LOG.warn("组局列表摘要读回失败，本页降级为无组局摘要 tenantId={} partyIds={}",
                    tenantId, partyIds.size(), ex);
            return java.util.Map.of();
        }
    }

    // ------------------------------------------------------------------ 出口 1：详情

    public ContentDetailView detail(ViewerAccess viewer, PublicId contentId) {
        return detail(viewer, contentId, AccessPurpose.USER_READ, null, true);
    }

    /**
     * 写回执专用详情：读<b>刚提交的那一行</b>，不经过读缓存。
     *
     * <p>POST/PATCH 成功后要把契约 {@code Content} 回给客户端，此前这一步复用了带缓存的
     * {@link #detail}，于是"环境没接 Redis"会让一次<b>已经成功</b>的写入返回 503——
     * 客户端只能拿同一个幂等键重试，而它看到的是一句"能力未配置"。写回执的权威性来自
     * 领域刚写完的事实，缓存对它既不是必要条件也不是充分条件（本类的详情路径无论命中与否
     * 都会先按主键读一次行）。读侧是否要在没有 Redis 时降级，是另一条口径，见交接台账。
     */
    public ContentDetailView detailForReceipt(ViewerAccess viewer, PublicId contentId) {
        return detail(viewer, contentId, AccessPurpose.USER_READ, null, false);
    }

    /** 审核视角详情：必须带审计理由，且只有管理员命中；否则退化为普通判定（内容审核台用这一条）。 */
    public ContentDetailView detail(ViewerAccess viewer, PublicId contentId, AccessPurpose purpose,
                                    String reviewJustification) {
        return detail(viewer, contentId, purpose, reviewJustification, true);
    }

    private ContentDetailView detail(ViewerAccess viewer, PublicId contentId, AccessPurpose purpose,
                                     String reviewJustification, boolean useCache) {
        if (purpose == AccessPurpose.USER_READ && useCache) requireActions(viewer, contentId, BusinessAction.FORUM_DETAIL);
        Content content = load(contentId);
        long tenantId = content.tenantId();
        long policyVersion = access.policyOf(tenantId, viewer).policyVersion();
        AccessDecision decision = access.canRead(viewer, content, purpose, reviewJustification);
        ViewerClass viewerClass = keys.classOf(viewer, tenantId);
        String cacheKey = keys.outlet(ContentOutlet.DETAIL, tenantId, policyVersion, viewer, contentId);

        if (!decision.allowed()) {
            recordDenial(viewer, content);
            OutletProjection denied = OutletProjection.project(ContentOutlet.DETAIL, decision, null,
                    AuthorPresentation.undisclosed(), policyVersion);
            // 拒绝投影不落缓存（B2）：占位与放行投影共用同一 viewerClass 桶（缓存键无关系维度），
            // 落桶会把同桶内好友的放行投影挤成 miss——"只写不读"的审计价值与命中率损失不成比例。
            return assemble(viewer, content, decision, denied, AuthorPresentation.undisclosed(), CommentPage.EMPTY,
                    List.of(), cacheKey, policyVersion, false);
        }
        metrics.contentRead("detail");

        // 浏览量事实（论坛 P1-12）：只计真实用户读（写回执/审核视角不计；匿名读者无稳定标识，
        // recordView 内部自行跳过）。缓存命中与否都要过这一步，否则热点内容反而少计。
        if (purpose == AccessPurpose.USER_READ && useCache) {
            recordView(viewer, content, decision);
        }

        AuthorPresentation author = projectionAuthor(content, decision).orElse(null);
        if (useCache) {
            Optional<ContentCachePort.CachedProjection> hit = cacheGetQuietly(cacheKey)
                    .filter(value -> value.consistentWith(policyVersion, viewerClass.name()));
            if (hit.isPresent() && hit.get().allowed()) {
                var cachedVerification = hit.get().authorVerification() == null ? null
                        : com.feige.v2.contracts.access.VerificationStatus.valueOf(hit.get().authorVerification());
                AuthorPresentation cachedAuthor = AuthorPresentation.of(hit.get().exposedAuthorId(),
                        hit.get().authorHandle(), hit.get().authorMasked(), cachedVerification);
                OutletProjection body = new OutletProjection(ContentOutlet.DETAIL, true, null,
                        hit.get().projectedText(), cachedAuthor.exposedAuthorId(), cachedAuthor.handle(),
                        policyVersion);
                // 评论页 EMPTY（B2）：契约四出口（详情/列表/feed/搜索）均不携带 comments——
                // 命中路径此前仍白跑一页评论查询（2 条 SQL + ≤20 次解密）再被交付层丢弃。
                return assemble(viewer, content, decision, body, cachedAuthor,
                        CommentPage.EMPTY, signFor(content, decision), cacheKey, policyVersion, true);
            }
        }

        AuthorPresentation resolvedAuthor = author == null ? realAuthorPresentation(content) : author;
        OutletProjection body = OutletProjection.project(ContentOutlet.DETAIL, decision,
                content.redactedBody(decision), resolvedAuthor, policyVersion);
        if (useCache) {
            cachePutQuietly(cacheKey, new ContentCachePort.CachedProjection(content.id(), policyVersion,
                    viewerClass.name(), true, resolvedAuthor.masked(), body.text(),
                    resolvedAuthor.exposedAuthorId(), resolvedAuthor.handle(),
                    resolvedAuthor.verification() == null ? null : resolvedAuthor.verification().name(),
                    time.now()), settings.get().cacheTtl());
        }
        return assemble(viewer, content, decision, body, resolvedAuthor,
                purpose == AccessPurpose.USER_READ ? CommentPage.EMPTY : loadComments(content, decision, policyVersion, null),
                signFor(content, decision), cacheKey, policyVersion, false);
    }

    // ------------------------------------------------------------------ 出口 2：列表 / 用户主页

    /**
     * 列表出口<b>不做读缓存</b>（2026-10-12 核实并留档）：投影依赖"按人"的拉黑过滤
     * （{@link #filterBlocked}）与按人可见性判定，而 {@code ContentCacheKeyFactory.list()}
     * 的读者维度只到类别级，用它缓存会把同桶内一名用户的过滤结果发给另一名用户。
     * 列表的陈旧问题由客户端承担：小程序游标翻页器首页带 5 秒 LruCache，写操作后由
     * {@code invalidateScope} 清空，显式下拉刷新则声明 {@code skipCache} 强制回源。
     */
    public CursorPage<ContentListItem> list(ViewerAccess viewer, ContentListQuery query) {
        CursorPage<Content> page = contents.list(query);
        return toItems(viewer, query, page);
    }

    /** 供 {@code ContentApplicationService} 复用：候选已经过 canList 过滤，游标仍取存储层结果。 */
    public CursorPage<ContentListItem> toItems(ViewerAccess viewer, ContentListQuery query, CursorPage<Content> page) {
        switch (query.scope()) {
            case HOT -> requireActions(viewer, null, BusinessAction.FORUM_LIST, BusinessAction.FORUM_HOT);
            case TOPIC -> requireActions(viewer, null, BusinessAction.FORUM_LIST, BusinessAction.FORUM_TOPIC_READ);
            case BOARD -> requireActions(viewer, null, BusinessAction.FORUM_LIST, BusinessAction.FORUM_BOARD_READ);
            case THREAD -> requireActions(viewer, null, BusinessAction.FORUM_LIST, BusinessAction.FORUM_DETAIL);
            case AUTHOR_HOME -> requireActions(viewer, null, BusinessAction.FORUM_LIST, BusinessAction.PROFILE_PUBLIC_READ);
            case FEED, FOLLOWING -> requireActions(viewer, null, BusinessAction.FORUM_LIST);
            case REVIEW_QUEUE -> { }
        }
        ContentListAccess listAccess = access.canList(viewer, ContentListQueryContext.of(query, page.items()));
        long policyVersion = access.policyOf(query.tenantId(), viewer).policyVersion();
        List<Content> visible = filterBlocked(viewer, listAccess.allowed());
        java.util.Map<PublicId, com.feige.v2.content.port.ContentEngagementStatsQuery.Stats> engagement =
                resolveEngagementStats(query.tenantId(), visible);
        java.util.Map<PublicId, TopicRef> topicNames = resolveTopics(query.tenantId(), visible);
        java.util.Map<PublicId, ContentPartyState> partySummaries = resolvePartySummaries(query.tenantId(), visible);
        // R-56：作者句柄一次性批量取数——修复前本循环逐帖 realHandleOf → findAuthor（2 SQL/帖）。
        java.util.Map<PublicId, String> handlesById = resolveHandles(listAccess, visible);
        // 匿名帖主 persona 一次批量取（V138）：页面内匿名帖共享一次 IN 查询，逐帖查询会退化成 N+1。
        java.util.Map<PublicId, com.feige.v2.kernel.anon.AnonymousPersona> personaById =
                resolveAnonymousPersonas(visible);
        List<ContentListItem> items = new ArrayList<>(visible.size());
        for (Content content : visible) {
            metrics.contentRead("feed");
            AccessDecision decision = listAccess.decisionOf(content.id());
            AuthorPresentation author = presentationWithPersona(content.visibility(), decision,
                    resolveHandle(content, decision, handlesById), personaById);
            items.add(new ContentListItem(content.id(), content.type(), content.status(),
                    OutletProjection.project(ContentOutlet.LIST, decision,
                            content.summary(decision, settings.get().searchExcerptCodePoints()), author, policyVersion),
                    author, content.redactedTitle(decision), content.boardId(), content.createdAt(),
                    content.publishedAt(), content.pinned(), policyVersion, content.visibility().visibility(),
                    content.mediaRefs().stream().map(ref -> ref.mediaId().value()).toList(),
                    topicsOf(content, topicNames), partySummaries.get(content.id()), null,
                    engagement.containsKey(content.id()) ? engagement.get(content.id()).actualReactionCount() : null,
                    engagement.containsKey(content.id()) ? engagement.get(content.id()).reactionCount() : null));
        }
        return new CursorPage<>(List.copyOf(items), page.nextCursor(), page.hasMore());
    }

    private java.util.Map<PublicId, com.feige.v2.content.port.ContentEngagementStatsQuery.Stats>
    resolveEngagementStats(long tenantId, List<Content> page) {
        var query = engagementStats;
        if (query == null || page.isEmpty()) return java.util.Map.of();
        try {
            return query.byContentIds(tenantId, page.stream().map(Content::id).toList());
        } catch (RuntimeException ex) {
            LOG.warn("信息流表态计数批量读取失败，当前页省略互动数 tenantId={} size={}", tenantId, page.size(), ex);
            return java.util.Map.of();
        }
    }

    /**
     * 热门流出站：候选由仓储按实时热度分倒序取出（{@link ContentRepository#hotList}），
     * 判定/拉黑/话题/作者句柄与 {@link #toItems} 同链——区别只在最后把每页实时分按 ID 回填，
     * 供契约"热"标签使用。分在仓储排序时已算出一遍，这里只是随行携带，不二次查库。
     */
    public CursorPage<ContentListItem> hotList(ViewerAccess viewer, ContentListQuery query) {
        CursorPage<ContentRepository.ScoredContent> scored = contents.hotList(query);
        java.util.Map<PublicId, Long> scoreById = new java.util.HashMap<>();
        List<Content> candidates = new ArrayList<>(scored.items().size());
        for (ContentRepository.ScoredContent row : scored.items()) {
            candidates.add(row.content());
            scoreById.put(row.content().id(), row.hotScore());
        }
        CursorPage<ContentListItem> page = toItems(viewer, query,
                new CursorPage<>(candidates, scored.nextCursor(), scored.hasMore()));
        List<ContentListItem> items = page.items().stream()
                .map(item -> item.withHotScore(scoreById.get(item.contentId()))).toList();
        return new CursorPage<>(List.copyOf(items), page.nextCursor(), page.hasMore());
    }

    /** 批量解析一页候选的话题名；端口缺席或查询失败返回空映射，读出口不因展示解析而失败。 */
    private java.util.Map<PublicId, TopicRef> resolveTopics(long tenantId, List<Content> contentsInPage) {
        com.feige.v2.content.port.TopicQueryPort port = this.topicQueries;
        if (port == null || contentsInPage.isEmpty()) {
            return java.util.Map.of();
        }
        java.util.Set<PublicId> all = new java.util.LinkedHashSet<>();
        for (Content content : contentsInPage) {
            all.addAll(content.topicIds());
        }
        if (all.isEmpty()) {
            return java.util.Map.of();
        }
        try {
            java.util.Map<PublicId, TopicRef> names = new java.util.LinkedHashMap<>();
            for (com.feige.v2.content.port.TopicQueryPort.TopicSummary summary : port.findActiveByIds(tenantId, all)) {
                names.put(summary.id(), new TopicRef(summary.id(), summary.name()));
            }
            return names;
        } catch (RuntimeException ex) {
            return java.util.Map.of();
        }
    }

    /** 单条内容的挂载话题投影：死引用（话题已删/停用）静默丢弃，不阻断出口。 */
    private List<TopicRef> topicsOf(Content content, java.util.Map<PublicId, TopicRef> topicNames) {
        if (content.topicIds().isEmpty() || topicNames.isEmpty()) {
            return List.of();
        }
        List<TopicRef> refs = new ArrayList<>(content.topicIds().size());
        for (PublicId id : content.topicIds()) {
            TopicRef ref = topicNames.get(id);
            if (ref != null) {
                refs.add(ref);
            }
        }
        return refs;
    }

    /**
     * V55 拉黑后置过滤：与 viewer 存在任一方向拉黑关系的作者，其帖子不再进入列表出口。
     * 匿名访问 / 未装配端口 / 候选为空时直接放行；port 抛错按降级处理（放行并记日志），
     * 拉黑是偏好不是安全边界，不能因偏好查询故障把整个 feed 打挂。
     */
    private List<Content> filterBlocked(ViewerAccess viewer, List<Content> allowed) {
        com.feige.v2.content.port.BlockVisibilityPort port = this.blockVisibility;
        if (port == null || viewer.anonymous() || allowed.isEmpty()) {
            return allowed;
        }
        java.util.Set<PublicId> authors = new java.util.LinkedHashSet<>();
        for (Content content : allowed) {
            authors.add(content.authorId());
        }
        try {
            java.util.Set<PublicId> blocked = port.blockedAuthorIds(viewer.activeTenantId(),
                    viewer.actorId(), authors);
            if (blocked.isEmpty()) {
                return allowed;
            }
            List<Content> visible = new ArrayList<>(allowed.size());
            for (Content content : allowed) {
                if (!blocked.contains(content.authorId())) {
                    visible.add(content);
                }
            }
            return visible;
        } catch (RuntimeException ex) {
            metrics.contentRead("block-filter-degraded");
            return allowed;
        }
    }

    // ------------------------------------------------------------------ 出口 3：搜索摘要与索引

    /** 检索链路：先带 policy filter 召回，再逐条判定，最后只输出允许条目的摘要。 */
    public CursorPage<ContentListItem> search(ViewerAccess viewer, SearchIndexPort.Query query) {
        requireActions(viewer, null, BusinessAction.FORUM_SEARCH);
        SearchPolicyFilter filter = SearchPolicyFilter.forViewer(viewer, access.policyOf(query.tenantId(), viewer));
        SearchIndexPort.SearchPage searchPage = searchIndex.searchPage(query, filter);
        List<PublicId> ids = searchPage.contentIds();
        if (ids.isEmpty()) {
            return CursorPage.empty();
        }
        long policyVersion = access.policyOf(query.tenantId(), viewer).policyVersion();
        List<Content> recalled = contents.findByIds(ids);
        // A3（2026-11-15）：搜索出口与列表出口同口径——与 viewer 存在任一方向拉黑关系的作者
        // 不再进入搜索结果（此前只在 list/toItems 过滤，搜索召回面漏了这层偏好过滤）。
        // fail-open 与列表同口径：拉黑是偏好不是安全边界，端口故障放行并记降级指标。
        List<Content> visible = filterBlocked(viewer, recalled);
        // A2（2026-11-15）：作者句柄一次批量取（R-56 同型）——修掉此前循环内逐条
        // realHandleOf→findAuthor 的 N+1（每页最多 50 次）。候选集是拉黑过滤后的放行面。
        java.util.Map<PublicId, String> handlesById = resolveHandlesOf(visible);
        java.util.Map<PublicId, TopicRef> topicNames = resolveTopics(query.tenantId(), visible);
        java.util.Map<PublicId, ContentPartyState> partySummaries = resolvePartySummaries(query.tenantId(), visible);
        // 匿名帖主 persona 一次批量取（V138）：与 feed 同口径，页面内匿名帖共享一次 IN 查询。
        java.util.Map<PublicId, com.feige.v2.kernel.anon.AnonymousPersona> personaById =
                resolveAnonymousPersonas(visible);
        List<ContentListItem> items = new ArrayList<>();
        for (Content content : visible) {
            AccessDecision decision = access.canRead(viewer, content, AccessPurpose.USER_READ, null);
            if (!decision.allowed()) {
                // ES 不可用降级到 SQL 时 filter 可能形同虚设，这里兜住第二条链路。
                recordDenial(viewer, content);
                continue;
            }
            metrics.contentRead("search");
            AuthorPresentation author = presentationWithPersona(content.visibility(), decision,
                    resolveHandle(content, decision, handlesById), personaById);
            items.add(new ContentListItem(content.id(), content.type(), content.status(),
                    OutletProjection.project(ContentOutlet.SEARCH_SUMMARY, decision,
                            content.summary(decision, settings.get().searchExcerptCodePoints()), author, policyVersion),
                    author, content.redactedTitle(decision), content.boardId(), content.createdAt(),
                    content.publishedAt(), content.pinned(), policyVersion, content.visibility().visibility(),
                    content.mediaRefs().stream().map(ref -> ref.mediaId().value()).toList(),
                    topicsOf(content, topicNames), partySummaries.get(content.id()), null));
        }
        return new CursorPage<>(List.copyOf(items), searchPage.nextCursor(), searchPage.hasMore());
    }

    /** 搜索出口的作者句柄批查（A2）：非匿名候选的作者一次 IN 取回；与 {@link #resolveHandles} 同口径。 */
    private java.util.Map<PublicId, String> resolveHandlesOf(List<Content> candidates) {
        java.util.Set<PublicId> needed = new java.util.LinkedHashSet<>();
        for (Content content : candidates) {
            if (!content.visibility().anonymous()) {
                needed.add(content.visibility().authorId());
            }
        }
        if (needed.isEmpty()) {
            return java.util.Map.of();
        }
        java.util.Map<PublicId, String> handles = new java.util.HashMap<>();
        for (AuthorSnapshot snapshot : authors.findAuthors(List.copyOf(needed))) {
            handles.put(snapshot.authorId(), snapshot.handle());
        }
        return handles;
    }

    public OutletProjection searchSummary(ViewerAccess viewer, PublicId contentId) {
        return project(ContentOutlet.SEARCH_SUMMARY, viewer, contentId,
                content -> content.summary(access.canRead(viewer, content, AccessPurpose.USER_READ, null),
                        settings.get().searchExcerptCodePoints()));
    }

    /**
     * 写入索引的文档。
     *
     * <p>摘要按"最严格的公开读者"（未登录访客）生成：他能看到的字节就是索引里允许存在的字节。
     * 闸门生效的内容另附 filter 字段，让 ES 在查询前就把它们排除，而不是召回后再丢。
     */
    public SearchableContent indexDocument(PublicId contentId) {
        Content content = load(contentId);
        ContentVisibilitySnapshot snapshot = content.visibility();
        var policy = access.policyOf(content.tenantId());
        AccessDecision strictest = access.canRead(
                ViewerAccess.anonymous(content.tenantId(), policy.policyVersion()), content,
                AccessPurpose.USER_READ, null);
        boolean gated = !strictest.allowed();
        String bodyForStorage = content.persistedBodyForStorage();
        return new SearchableContent(content.id().value(), content.tenantId(), policy.policyVersion(),
                content.status().name(), snapshot.visibility().name(), snapshot.exposedAuthorId().value(),
                snapshot.anonymous(), snapshot.authorVerification() == VerificationStatus.VERIFIED,
                gated, gated ? snapshot.authorVerificationSchoolId() : null,
                content.summary(strictest, settings.get().searchExcerptCodePoints()),
                bodyForStorage.codePointCount(0, bodyForStorage.length()),
                content.boardId() == null ? null : content.boardId().value(),
                content.topicIds().stream().map(PublicId::value).toList(), time.now(), content.publishedAt());
    }

    /**
     * 镜像落库：把索引文档写入检索事实源（{@code search_document_content}）。
     *
     * <p>"先写镜像，再投递索引收敛事件"是写路径的既定顺序——镜像写失败必须让业务写失败
     * （事实缺失会让重建漏文档）；ES 收敛由消费方从镜像现取，事件在途异常由 catch-up 兜底。
     */
    public void indexMirrorUpsert(SearchableContent document) {
        searchIndex.upsert(Objects.requireNonNull(document, "document"));
    }

    /** 镜像摘除：内容删除/退出索引时同步摘掉检索事实源，召回侧立刻不可见。 */
    public void indexMirrorDelete(PublicId contentId) {
        searchIndex.delete(Objects.requireNonNull(contentId, "contentId"));
    }

    // ------------------------------------------------------------------ 出口 4：分享视图

    // ------------------------------------------------------------------ 出口 5~8：评论 / 通知 / WS / AI

    public List<ContentDetailView.CommentView> commentThread(ViewerAccess viewer, PublicId contentId, String cursor) {
        requireActions(viewer, contentId, BusinessAction.FORUM_DETAIL, BusinessAction.FORUM_COMMENTS_READ);
        Content content = load(contentId);
        long tenantId = content.tenantId();
        long policyVersion = access.policyOf(tenantId, viewer).policyVersion();
        AccessDecision decision = access.canRead(viewer, content, AccessPurpose.USER_READ, null);
        if (!decision.allowed()) {
            recordDenial(viewer, content);
            return List.of();
        }
        metrics.contentRead("comment");
        return loadComments(content, decision, policyVersion, cursor).views();
    }

    /** 通知正文：与详情同一决策；通知存储里永远不落明文。 */
    public OutletProjection notificationBody(ViewerAccess viewer, PublicId contentId) {
        return project(ContentOutlet.NOTIFICATION_BODY, viewer, contentId,
                content -> content.summary(access.canRead(viewer, content, AccessPurpose.USER_READ, null),
                        settings.get().searchExcerptCodePoints()));
    }

    /** WebSocket / SSE 推送正文：推送前重新判定，连接建立时的判定不得复用。 */
    public OutletProjection realtimeBody(ViewerAccess viewer, PublicId contentId) {
        return project(ContentOutlet.REALTIME_BODY, viewer, contentId,
                content -> content.summary(access.canRead(viewer, content, AccessPurpose.USER_READ, null),
                        settings.get().searchExcerptCodePoints()));
    }

    /** AI 摘要输入：被拒时把占位文案交给模型，绝不把原文塞进 prompt（否则模型侧成为新出口）。 */
    public OutletProjection aiSummaryInput(ViewerAccess viewer, PublicId contentId) {
        return project(ContentOutlet.AI_SUMMARY, viewer, contentId,
                content -> content.summary(access.canRead(viewer, content, AccessPurpose.USER_READ, null),
                        settings.get().searchExcerptCodePoints()));
    }

    /** 转发附言独立出口：源内容无权时，转发视图里也不出现源正文。 */
    public OutletProjection repostNoteView(ViewerAccess viewer, PublicId contentId) {
        return project(ContentOutlet.REPOST_NOTE, viewer, contentId,
                content -> content.redactedRepostNote(access.canRead(viewer, content, AccessPurpose.USER_READ, null)));
    }

    // ------------------------------------------------------------------ 事实

    /** 放行才累加；被拒读取落 DENIED_READ（不计数），用于发现绕过尝试。 */
    public void recordView(ViewerAccess viewer, PublicId contentId, AccessDecision decision) {
        recordView(viewer, load(contentId), decision);
    }

    /** 详情路径复用已加载的聚合，避免为计一条浏览再查一次主键。 */
    private void recordView(ViewerAccess viewer, Content content, AccessDecision decision) {
        if (viewer.anonymous()) {
            // 匿名读者没有稳定标识，伪造 actorId 会污染"谁看过"的审计链；PV 由基础设施计数器承担。
            return;
        }
        ContentFactKind kind = decision.allowed() ? ContentFactKind.VIEW : ContentFactKind.DENIED_READ;
        // UV/新用户维度（2026-11-06）：只有放行读取才记独立浏览用户——被拒读取不该把
        // 越权尝试算进"几个人看过"；端口缺席（切片）时跳过，PV 事实照旧。
        if (decision.allowed() && contentViewPort != null) {
            try {
                contentViewPort.record(content.tenantId(), content.id(), viewer.actorId(), time.now());
            } catch (RuntimeException ex) {
                // UV 是展示性维度，失败不阻断详情装配（PV 事实已落）；缺口由对账发现。
                LOG.warn("浏览用户记录失败 contentId={} viewer={}", content.id().value(),
                        viewer.actorId().value(), ex);
            }
        }
        String scope = kind.name() + ":" + content.id().value() + ":" + viewer.actorId().value()
                + ":" + time.nowEpochSecond();
        facts.insertIfAbsent(decision.allowed()
                ? new ContentFact(PublicId.random(), content.id(), content.tenantId(), viewer.actorId(), kind,
                scope, true, time.now())
                : ContentFact.notCounted(PublicId.random(), content.id(), content.tenantId(), viewer.actorId(),
                kind, scope, time.now()));
    }

    // ------------------------------------------------------------------ 内部

    /**
     * 没有材料的动态不需要签名 URL：文本帖、纯转发的 {@code mediaRefs()} 是空表，
     * 此时去问对象存储"给我这批空引用的可下载地址"，在未接入 OSS 的环境里会得到
     * {@code CAPABILITY_NOT_CONFIGURED}，于是"看一条文字动态"也变成 503。
     * 空引用直接返回空列表——这与端口自己约定的"无权时返回空列表"同形，不是新的兜底语义。
     */
    private java.util.List<MediaAccessPort.SignedMedia> signFor(Content content, AccessDecision decision) {
        return content.mediaRefs().isEmpty()
                ? java.util.List.of()
                : media.signFor(content.mediaRefs(), decision);
    }

    private OutletProjection project(ContentOutlet outlet, ViewerAccess viewer, PublicId contentId,
                                      Function<Content, String> textExtractor) {
        requireActions(viewer, contentId, outlet == ContentOutlet.SEARCH_SUMMARY
                ? BusinessAction.FORUM_SEARCH : BusinessAction.FORUM_DETAIL);
        Content content = load(contentId);
        long tenantId = content.tenantId();
        long policyVersion = access.policyOf(tenantId, viewer).policyVersion();
        AccessDecision decision = access.canRead(viewer, content, AccessPurpose.USER_READ, null);
        ViewerClass viewerClass = keys.classOf(viewer, tenantId);
        String cacheKey = keys.outlet(outlet, tenantId, policyVersion, viewer, contentId);
        if (!decision.allowed()) {
            recordDenial(viewer, content);
            return OutletProjection.project(outlet, decision, null, AuthorPresentation.undisclosed(), policyVersion);
        }
        Optional<ContentCachePort.CachedProjection> hit = cacheGetQuietly(cacheKey)
                .filter(value -> value.consistentWith(policyVersion, viewerClass.name()) && value.allowed());
        if (hit.isPresent()) {
            return new OutletProjection(outlet, true, null, hit.get().projectedText(),
                    hit.get().exposedAuthorId(), hit.get().authorHandle(), policyVersion);
        }
        AuthorPresentation author = projectionAuthor(content, decision).orElse(realAuthorPresentation(content));
        OutletProjection projection = OutletProjection.project(outlet, decision, textExtractor.apply(content),
                author, policyVersion);
        // quiet 变体（B2）：这五个出口（通知正文/WS 推送/AI 摘要/搜索摘要/转发附言）的消费者
        // 一旦在未配缓存的部署上接线，裸 cache.get/put 会把 CAPABILITY_NOT_CONFIGURED 翻成 503——
        // 加速器缺席不得改变出口语义（与 detail 路径同一纪律）。
        cachePutQuietly(cacheKey, new ContentCachePort.CachedProjection(content.id(), policyVersion,
                viewerClass.name(), true, author.masked(), projection.text(), author.exposedAuthorId(),
                author.handle(), author.verification() == null ? null : author.verification().name(),
                time.now()), settings.get().cacheTtl());
        return projection;
    }

    private CommentPage loadComments(Content content, AccessDecision decision, long policyVersion, String cursor) {
        int limit = settings.get().clampPageSize(settings.get().commentPageSize());
        CursorPage<CommentThreadQueryPort.RawComment> page = commentThread.topLevelOf(content.id(), cursor, limit);
        List<ContentDetailView.CommentView> views = page.items().stream()
                .map(raw -> new ContentDetailView.CommentView(raw.commentId(),
                        OutletProjection.project(ContentOutlet.COMMENT_THREAD, decision, raw.body(),
                                commentAuthor(raw, decision), policyVersion),
                        commentAuthor(raw, decision), raw.parentId(), raw.createdAt(), raw.replyCount()))
                .toList();
        return new CommentPage(views, page.nextCursor());
    }

    private AuthorPresentation commentAuthor(CommentThreadQueryPort.RawComment raw, AccessDecision decision) {
        if (!decision.allowed() || raw.reportedHidden()) {
            return AuthorPresentation.undisclosed();
        }
        return raw.anonymous()
                ? AuthorPresentation.ofPersona(raw.pseudonymId(), personaOf(raw.anonAlias(), raw.anonAvatarKey()),
                        raw.authorVerification())
                : AuthorPresentation.of(raw.authorId(), raw.authorHandle(), false, raw.authorVerification());
    }

    /** raw 行 persona 列可缺（能力未装配切片写 NULL）：两列齐备才构造，缺席由 ofPersona 回落"认证用户"。 */
    private static com.feige.v2.kernel.anon.AnonymousPersona personaOf(String alias, String avatarKey) {
        return alias == null || avatarKey == null
                ? null
                : new com.feige.v2.kernel.anon.AnonymousPersona(alias, avatarKey);
    }

    /** 匿名/需脱敏时直接用快照别名，不查身份，避免把真实 handle 带进结果。 */
    private Optional<AuthorPresentation> projectionAuthor(Content content, AccessDecision decision) {
        ContentVisibilitySnapshot snapshot = content.visibility();
        if (!decision.allowed()) {
            return Optional.of(AuthorPresentation.undisclosed());
        }
        if (snapshot.anonymous() || decision.maskAuthor()) {
            // 匿名帖主 persona（V138）：端口可得时下发昵称+头像 key；不可得回落"认证用户"（切片零感知）。
            com.feige.v2.kernel.anon.AnonymousPersona persona = null;
            if (snapshot.anonymous() && personas != null) {
                persona = personas.personaOfContent(content.id()).orElse(null);
            }
            return Optional.of(AuthorPresentation.ofPersona(snapshot.exposedAuthorId(), persona,
                    snapshot.authorVerification()));
        }
        return Optional.empty();
    }

    private AuthorPresentation realAuthorPresentation(Content content) {
        return AuthorPresentation.of(content.visibility().authorId(), realHandleOf(content, AccessDecision.allow()),
                false, content.visibility().authorVerification());
    }

    /**
     * 列表作者呈现（V138）：匿名走 persona（缺席回落"认证用户"），非匿名沿用策略口径。
     * persona 缺席时 {@code ofPersona} 的回落与 {@code ContentAccessPolicy.MASKED_AUTHOR_HANDLE} 同名，
     * 口径仍单源。
     */
    private AuthorPresentation presentationWithPersona(ContentVisibilitySnapshot snapshot, AccessDecision decision,
                                                       String handle,
                                                       java.util.Map<PublicId, com.feige.v2.kernel.anon.AnonymousPersona> personaById) {
        if (snapshot.anonymous()) {
            return AuthorPresentation.ofPersona(snapshot.exposedAuthorId(),
                    personaById.get(snapshot.contentId()), snapshot.authorVerification());
        }
        return access.presentation(snapshot, decision, handle);
    }

    /** 页面内匿名帖主 persona 一次批量取；端口未装配（纯内容单测切片）返回空映射（零感知）。 */
    private java.util.Map<PublicId, com.feige.v2.kernel.anon.AnonymousPersona> resolveAnonymousPersonas(
            List<Content> candidates) {
        if (personas == null) {
            return java.util.Map.of();
        }
        List<PublicId> anonymousIds = candidates.stream()
                .filter(content -> content.visibility().anonymous())
                .map(Content::id)
                .toList();
        return anonymousIds.isEmpty() ? java.util.Map.of() : personas.personasOfContents(anonymousIds);
    }

    private String realHandleOf(Content content, AccessDecision decision) {
        if (!decision.allowed() || content.visibility().anonymous()) {
            return null;
        }
        return authors.findAuthor(content.visibility().authorId()).map(AuthorSnapshot::handle).orElse(null);
    }

    /**
     * R-56：本页需要句柄解析的作者（放行且非匿名的帖子）一次性批量取数；
     * 缺失作者与 {@link #realHandleOf} 同语义——静默为 null，不阻断出口。
     */
    private java.util.Map<PublicId, String> resolveHandles(ContentListAccess listAccess, List<Content> visible) {
        java.util.Set<PublicId> needed = new java.util.LinkedHashSet<>();
        for (Content content : visible) {
            AccessDecision decision = listAccess.decisionOf(content.id());
            if (decision.allowed() && !content.visibility().anonymous()) {
                needed.add(content.visibility().authorId());
            }
        }
        if (needed.isEmpty()) {
            return java.util.Map.of();
        }
        java.util.Map<PublicId, String> handles = new java.util.HashMap<>();
        for (AuthorSnapshot snapshot : authors.findAuthors(List.copyOf(needed))) {
            handles.put(snapshot.authorId(), snapshot.handle());
        }
        return handles;
    }

    /** R-56：批量解析后的逐条取句柄，判定口径与 {@link #realHandleOf} 完全一致。 */
    private String resolveHandle(Content content, AccessDecision decision,
                                 java.util.Map<PublicId, String> handlesById) {
        if (!decision.allowed() || content.visibility().anonymous()) {
            return null;
        }
        return handlesById.get(content.visibility().authorId());
    }

    private ContentDetailView assemble(ViewerAccess viewer, Content content, AccessDecision decision,
                                       OutletProjection body,
                                       AuthorPresentation author, CommentPage comments,
                                       List<MediaAccessPort.SignedMedia> signedMedia, String cacheKey,
                                       long policyVersion, boolean fromCache) {
        OutletProjection note = content.repostOf() == null ? null
                : OutletProjection.project(ContentOutlet.REPOST_NOTE, decision,
                        content.redactedRepostNote(decision), author, policyVersion);
        java.util.Map<PublicId, TopicRef> topicNames = resolveTopics(content.tenantId(), List.of(content));
        ContentPollState poll = decision.allowed() ? pollStateOf(viewer, content) : null;
        ContentPartyState party = decision.allowed() ? partyStateOf(viewer, content) : null;
        com.feige.v2.content.port.ContentStatsQuery.Stats stats = statsOf(content, decision);
        return new ContentDetailView(content.id(), content.tenantId(), content.type(), content.status(),
                content.revision(), policyVersion, body, note, content.redactedTitle(decision), content.repostOf(),
                author, signedMedia, topicsOf(content, topicNames), content.boardId(),
                content.pinned(), content.collapsed(),
                content.createdAt(), content.publishedAt(), decision.allowed() ? content.lostAndFoundInfo() : null,
                comments.views(), comments.nextCursor(), cacheKey, fromCache,
                content.visibility().visibility(), poll, content.threadRootId(), party, stats,
                content.visibility().anonymous(),
                viewer != null && !viewer.anonymous()
                        && viewer.actorId().equals(content.visibility().authorId()));
    }

    private Content load(PublicId contentId) {
        return contents.findById(contentId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("内容不存在: " + contentId));
    }

    private void recordDenial(ViewerAccess viewer, Content content) {
        metrics.contentVisibilityDenied();
        if (viewer.anonymous()) {
            return;
        }
        facts.insertIfAbsent(ContentFact.notCounted(PublicId.random(), content.id(), content.tenantId(),
                viewer.actorId(), ContentFactKind.DENIED_READ,
                "denied:" + content.id().value() + ":" + viewer.actorId().value() + ":" + time.nowEpochSecond(),
                time.now()));
    }

    // ------------------------------------------------------------------ 缓存能力缺失的读侧降级

    private static final java.util.concurrent.atomic.AtomicBoolean CACHE_UNCONFIGURED_WARNED =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /**
     * 读侧对"环境没接 Redis"显式降级（论坛 P1-11）：{@code UnconfiguredContentCacheAdapter}
     * 的拒绝式实现原样保留（它对自己契约的诚实不打折），但详情是八个读出口里唯一强依赖缓存
     * 的——出厂配置（不开 {@code feige.v2.cache.enabled}）下，一条已经读到的内容不该因为
     * "加速器缺席"变成 503。这里只翻译 {@code CAPABILITY_NOT_CONFIGURED} 这一种拒绝
     * （当作未命中，直查库照常返回），真 Redis 错误照常上抛；WARN 每进程一次 +
     * 指标里 contentRead 照打，穿透压力可被观测——"显式降级"而不是静默零缓存。
     */
    private java.util.Optional<ContentCachePort.CachedProjection> cacheGetQuietly(String key) {
        try {
            return cache.get(key);
        } catch (com.feige.v2.kernel.error.V2Exception refusal) {
            if (refusal.errorCode() != ErrorCode.CAPABILITY_NOT_CONFIGURED) {
                throw refusal;
            }
            warnCacheUnconfiguredOnce();
            return java.util.Optional.empty();
        }
    }

    private void cachePutQuietly(String key, ContentCachePort.CachedProjection value, java.time.Duration ttl) {
        try {
            cache.put(key, value, ttl);
        } catch (com.feige.v2.kernel.error.V2Exception refusal) {
            if (refusal.errorCode() != ErrorCode.CAPABILITY_NOT_CONFIGURED) {
                throw refusal;
            }
            warnCacheUnconfiguredOnce();
        }
    }

    private static final System.Logger CACHE_UNCONFIGURED_LOG = System.getLogger(ContentOutletService.class.getName());

    private static void warnCacheUnconfiguredOnce() {
        if (CACHE_UNCONFIGURED_WARNED.compareAndSet(false, true)) {
            CACHE_UNCONFIGURED_LOG.log(System.Logger.Level.WARNING,
                    "内容读缓存未配置（feige.v2.cache.enabled 未开启）：详情读已降级为直查库，"
                            + "热点流量将全部穿透到 MySQL——生产环境请接入 Redis");
        }
    }

    /** 评论页中间结果，避免为承载游标再暴露一个公开视图类型。 */
    private record CommentPage(List<ContentDetailView.CommentView> views, String nextCursor) {

        static final CommentPage EMPTY = new CommentPage(List.of(), null);
    }
}
