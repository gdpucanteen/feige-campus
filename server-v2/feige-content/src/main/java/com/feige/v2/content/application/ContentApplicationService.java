package com.feige.v2.content.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.content.application.ContentCacheKeyFactory.ViewerClass;
import com.feige.v2.content.config.ContentPolicyConfiguration;
import com.feige.v2.content.domain.AccessPurpose;
import com.feige.v2.content.domain.Content;
import com.feige.v2.content.domain.ContentInteractionAction;
import com.feige.v2.content.domain.ContentListQuery;
import com.feige.v2.content.domain.ContentOutlet;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.content.domain.ContentRecord;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.domain.MachineDecision;
import com.feige.v2.content.domain.MediaRef;
import com.feige.v2.content.domain.ReviewRecord;
import com.feige.v2.content.domain.SchoolAccessPolicy;
import com.feige.v2.content.domain.SearchableContent;
import com.feige.v2.content.port.AccessPolicyRepository;
import com.feige.v2.content.port.AuthorQueryPort;
import com.feige.v2.content.port.ContentCachePort;
import com.feige.v2.content.port.ContentRepository;
import com.feige.v2.content.port.DomainEventPublisher;
import com.feige.v2.content.port.IdempotentCommandRepository;
import com.feige.v2.content.port.MediaAccessPort;
import com.feige.v2.content.port.NotificationMirrorPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 内容写侧用例。
 *
 * <p>每个用例固定四件事：服务端上下文（租户/角色/认证状态）、幂等键、状态机迁移、事件与缓存失效。
 * 读取一律委派给 {@link ContentOutletService}，这样"写完自己回读"也不会绕过策略。
 */
public final class ContentApplicationService {

    private static final org.slf4j.Logger LOG =
            org.slf4j.LoggerFactory.getLogger(ContentApplicationService.class);

    private final ContentRepository contents;
    private final AuthorQueryPort authors;
    private final MediaAccessPort media;
    private final IdempotentCommandRepository idempotency;
    private final DomainEventPublisher events;
    private final NotificationMirrorPort notifications;
    private final AccessPolicyRepository policyRepository;
    private final ContentAccessPolicy access;
    private final ContentCacheKeyFactory keys;
    private final ContentCachePort cache;
    private final ContentOutletService outlets;
    private final java.util.function.Supplier<ContentPolicyConfiguration> settings;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;

    public ContentApplicationService(ContentRepository contents, AuthorQueryPort authors, MediaAccessPort media,
                                     IdempotentCommandRepository idempotency, DomainEventPublisher events,
                                     NotificationMirrorPort notifications,
                                     AccessPolicyRepository policyRepository, ContentAccessPolicy access,
                                     ContentCacheKeyFactory keys, ContentCachePort cache,
                                     ContentOutletService outlets, java.util.function.Supplier<ContentPolicyConfiguration> settings,
                                     TimeProvider time, UnitOfWork unitOfWork) {
        this.contents = Objects.requireNonNull(contents, "contents");
        this.authors = Objects.requireNonNull(authors, "authors");
        this.media = Objects.requireNonNull(media, "media");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.events = Objects.requireNonNull(events, "events");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.policyRepository = Objects.requireNonNull(policyRepository, "policyRepository");
        this.access = Objects.requireNonNull(access, "access");
        this.keys = Objects.requireNonNull(keys, "keys");
        this.cache = Objects.requireNonNull(cache, "cache");
        this.outlets = Objects.requireNonNull(outlets, "outlets");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    // 可选（话题系统 v1 写侧）：null = 跳过话题存在性校验（纯内容单测环境零感知）。
    private volatile com.feige.v2.content.port.TopicQueryPort topicQueries;

    /** 话题存在性校验端口：装配期由 bootstrap 注入；未注入时发布/编辑不校验话题引用。 */
    public void setTopicQueryPort(com.feige.v2.content.port.TopicQueryPort port) {
        this.topicQueries = port;
    }

    // 可选（投票机制 2026-10-06）：null = 投票用例按能力未装配显式 503，不伪装成功。
    private volatile com.feige.v2.content.port.PollVoteRepository pollVotes;

    /** 投票事实端口：装配期由 bootstrap 注入（与出口共享同一实现实例）。 */
    public void setPollVoteRepository(com.feige.v2.content.port.PollVoteRepository repository) {
        this.pollVotes = repository;
    }

    // 可选（组局 v1 2026-10-14）：null = 组局用例按能力未装配显式 503，不伪装成功。
    private volatile com.feige.v2.content.port.PartyRepository partyRepository;

    /** 组局事实端口：装配期由 bootstrap 注入（与出口共享同一实现实例）。 */
    public void setPartyRepository(com.feige.v2.content.port.PartyRepository repository) {
        this.partyRepository = repository;
    }

    // 可选（组局生命周期 P0-8，2026-11-06）：null = 报名/退出不打扰组织者（纯内容单测环境零感知）。
    private volatile com.feige.v2.content.port.PartyNotificationPort partyNotifications;

    /** 组局报名通知端口：装配期由 bootstrap 注入（桥到社交通知域，收件人=组织者）。 */
    public void setPartyNotificationPort(com.feige.v2.content.port.PartyNotificationPort port) {
        this.partyNotifications = port;
    }

    // 可选（V69 机审）：null 或 available()=false = 微信内容安全未配置，发布主链路显式降级进人工队列。
    private volatile com.feige.v2.content.port.ContentSecurityScanPort securityScan;
    private volatile com.feige.v2.content.port.BoardAccessPort boardAccess;
    public record ScheduledAuthor(ActiveTenant actor, VerificationStatus verification, Long verificationSchool) {}
    private java.util.function.BiFunction<PublicId, Long, ScheduledAuthor> scheduledAuthor;
    private com.feige.v2.contracts.access.ActionDecisionPort actionDecisions;

    public void setActionDecisions(com.feige.v2.contracts.access.ActionDecisionPort decisions) {
        this.actionDecisions = Objects.requireNonNull(decisions);
    }

    private void requirePostActions(CommandContext ctx, PublicId id, ContentType type, boolean anonymous,
                                    List<MediaRef> media, java.time.Instant schedule) {
        if (actionDecisions == null || type.adminOnly()) return;
        var actions = new ArrayList<BusinessAction>();
        actions.add(switch (type) {
            case QUESTION -> BusinessAction.FORUM_POST_HELP;
            case VENT -> BusinessAction.FORUM_POST_VENT;
            case LOST_AND_FOUND -> BusinessAction.FORUM_POST_LOST_FOUND;
            case POLL -> BusinessAction.FORUM_POST_POLL;
            case PARTY -> BusinessAction.FORUM_POST_PARTY;
            case REPOST -> BusinessAction.FORUM_POST_REPOST;
            default -> BusinessAction.FORUM_POST_NORMAL;
        });
        if (anonymous) actions.add(BusinessAction.FORUM_POST_ANONYMOUS);
        if (!media.isEmpty()) actions.add(BusinessAction.FORUM_POST_ATTACHMENT);
        if (schedule != null) actions.add(BusinessAction.FORUM_POST_SCHEDULE);
        actionDecisions.require(ctx.tenant(), id, null, actions);
    }

    private void requireStoredPostActions(CommandContext ctx, Content content, List<MediaRef> media) {
        requirePostActions(ctx, content.id(), content.type(), content.visibility().anonymous(),
                media == null ? content.mediaRefs() : media, content.scheduledAt());
    }

    public void setScheduledAuthor(java.util.function.BiFunction<PublicId, Long, ScheduledAuthor> lookup) {
        scheduledAuthor = Objects.requireNonNull(lookup);
    }

    /** 机审端口：装配期由 bootstrap 在微信凭据齐备时注入。 */
    public void setSecurityScanPort(com.feige.v2.content.port.ContentSecurityScanPort port) {
        this.securityScan = port;
    }

    /** P2-12 板块可达性端口：生产装配必接（V2ContentConfiguration）；缺席=发布不校验板块（登记在案 fail-open）。 */
    public void setBoardAccessPort(com.feige.v2.content.port.BoardAccessPort port) {
        this.boardAccess = port;
    }

    // 可选（V82 本地敏感词库）：null = 词表能力未装配（纯内容单测环境零感知）。
    private volatile com.feige.v2.content.port.SensitiveWordPort sensitiveWords;

    /** 本地敏感词库端口：装配期由 bootstrap 注入；未注入时发布链路只走微信机审。 */
    public void setSensitiveWordPort(com.feige.v2.content.port.SensitiveWordPort port) {
        this.sensitiveWords = port;
    }



    // 可选（V82 人工审核推送）：null = 推送能力未装配，落队列照旧、只是管理端收不到即时提醒。
    private volatile com.feige.v2.content.port.ReviewQueueAlertPort reviewAlerts;

    /** 人工审核队列推送端口：装配期由 bootstrap 注入（SSE 扇出实现）。 */
    public void setReviewQueueAlertPort(com.feige.v2.content.port.ReviewQueueAlertPort port) {
        this.reviewAlerts = port;
    }

    // 可选（V138 匿名 persona 写侧）：null = 跳过帖主 persona 分配（纯内容单测环境零感知；bootstrap 必配）。
    private volatile com.feige.v2.content.port.AnonymousPersonaPort personas;

    /** 匿名 persona 端口：装配期由 bootstrap 注入（读存量列 + 幂等 assign，见端口 javadoc）。 */
    public void setAnonymousPersonaPort(com.feige.v2.content.port.AnonymousPersonaPort port) {
        this.personas = port;
    }

    // 可选（V138 匿名 persona 派生密钥）：null = 同上跳过。kernel 生成器是纯静态函数（构造器私有），
    // 装配层无法也无需持有生成器实例——这里只注入密钥字节供给器，派生全走 AnonymousPersonaGenerator 静态口径。
    private volatile java.util.function.Supplier<byte[]> personaSecrets;

    /**
     * 匿名 persona 派生密钥供给器：装配期由 bootstrap 注入
     * （{@code feige.v2.security.anon.persona-secret}）；供出空字节时由 kernel deriveSeed fail-closed。
     */
    public void setAnonymousPersonaSecretSupplier(java.util.function.Supplier<byte[]> supplier) {
        this.personaSecrets = supplier;
    }

    // 可选（关键操作结果埋点）：默认 noop，纯内容单测环境零感知；生产装配期由 bootstrap 注入。
    private volatile com.feige.v2.kernel.observability.V2Metrics metrics =
            com.feige.v2.kernel.observability.V2Metrics.noop();

    /** 业务指标端口：装配期由 bootstrap 在 compose 后注入。 */
    public void setMetrics(com.feige.v2.kernel.observability.V2Metrics metrics) {
        this.metrics = metrics == null ? com.feige.v2.kernel.observability.V2Metrics.noop() : metrics;
    }

    // 可选（成长体系积分接线 2026-10-25）：默认 noop，纯内容单测环境零感知；
    // bootstrap 在装配期注入吞异常适配器。发帖成功 +5 在 publishInTx 成功路径追加，失败不回滚发布。
    private volatile com.feige.v2.kernel.growth.GrowthEventPort growth =
            com.feige.v2.kernel.growth.GrowthEventPort.NOOP;

    /** 成长体系接线端口：装配期由 bootstrap 注入。 */
    public void setGrowthEventPort(com.feige.v2.kernel.growth.GrowthEventPort growth) {
        this.growth = growth == null ? com.feige.v2.kernel.growth.GrowthEventPort.NOOP : growth;
    }

    /**
     * 机审系统操作者：机审通过时以 AUTO_MODEL 证据落 APPROVED 审核行，
     * 与定时发布的系统操作者同一哨兵形态——只出现在事实行里，不参与访问判定。
     */
    static final PublicId MACHINE_REVIEW_SYSTEM_ACTOR =
            PublicId.parse("01900000-0000-7000-8000-0000000000fd");

    /**
     * 投票/改票：一人一票由存储唯一键保证，重复投同一选项是幂等空操作。
     * 交互闸走 VOTE（先能读）；选项必须属于该投票帖——跨帖选项引用一律 400。
     * 响应是投票后的完整投票态（含计数与本人当前票），客户端无需再拉一次详情。
     */
    public ContentPollState votePoll(CommandContext ctx, PublicId contentId, PublicId optionId) {
        if (actionDecisions != null) actionDecisions.require(ctx.tenant(), contentId, null,
                BusinessAction.FORUM_DETAIL, BusinessAction.FORUM_POLL_VOTE);
        return unitOfWork.inTransaction(() -> {
            Content content = load(contentId);
            ctx.tenant().requireSameTenant(content.tenantId());
            ViewerAccess viewer = ctx.viewerAccess(currentPolicy(content.tenantId()).policyVersion());
            requireAllowed(access.canInteract(viewer, content, ContentInteractionAction.VOTE),
                    "当前不可参与该投票");
            if (content.type() != ContentType.POLL || !content.status().published()) {
                throw ErrorCode.VALIDATION_FAILED.of("该内容不是进行中的投票帖");
            }
            com.feige.v2.content.port.PollVoteRepository votes = this.pollVotes;
            if (votes == null) {
                throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("投票能力未装配");
            }
            boolean knownOption = contents.pollOptionsOf(contentId).stream()
                    .anyMatch(row -> row.optionId().equals(optionId));
            if (!knownOption) {
                throw ErrorCode.VALIDATION_FAILED.of("投票选项不存在或不属于该内容");
            }
            votes.vote(content.tenantId(), contentId, ctx.actorId(), optionId);
            ContentPollState state = outlets.pollStateOf(viewer, content);
            if (state == null) {
                throw ErrorCode.INTERNAL_ERROR.of("投票写入后无法读回投票态");
            }
            return state;
        });
    }

    /**
     * 组局报名（组局 v1）：仅已发布的 PARTY 可报名，作者不可报名自己的组局（403），
     * 截止/满员/关闭由仓储的条件 UPDATE 裁决——满员竞争失败如实报"组局已满员"，
     * 重复报名幂等返回当前报名态。响应是报名后的完整组局态（含本人是否已报名）。
     *
     * <p>P0-8/P1（2026-11-06）：幂等键实际消费（占键→业务→complete 同事务，重放返回当前
     * 报名态而非 409）；报名成功打组织者通知（PARTY_JOIN，ALREADY_JOINED 重放不打扰）。
     */
    public ContentPartyState joinParty(CommandContext ctx, PublicId contentId) {
        if (actionDecisions != null) actionDecisions.require(ctx.tenant(), contentId, null,
                BusinessAction.FORUM_DETAIL, BusinessAction.FORUM_PARTY_JOIN);
        String scope = ctx.scopedIdempotencyKey("party.join");
        return unitOfWork.inTransaction(() -> {
            com.feige.v2.content.port.IdempotentCommandRepository.State startState = idempotency.start(scope,
                    ctx.actorId(), "party.join");
            if (startState == com.feige.v2.content.port.IdempotentCommandRepository.State.REPLAY) {
                // B3-P3-001 收口（A5）：重放早退——已完成的占有不再重跑 join 业务（此前重复走
                // 报名行探测、计数读回与幂等 complete）。existingResult 读空（理论不可达）时响亮失败。
                return replayPartyState(ctx, contentId, scope);
            }
            idempotency.requireProceed(startState);
            try {
                Content content = load(contentId);
                ctx.tenant().requireSameTenant(content.tenantId());
                ViewerAccess viewer = ctx.viewerAccess(currentPolicy(content.tenantId()).policyVersion());
                requireAllowed(access.canInteract(viewer, content, ContentInteractionAction.PARTY_JOIN),
                        "当前不可报名该组局");
                if (content.type() != ContentType.PARTY || !content.status().published()) {
                    throw ErrorCode.VALIDATION_FAILED.of("该内容不是可报名的组局");
                }
                if (content.authorId().equals(ctx.actorId())) {
                    throw new V2Exception(ErrorCode.ACCESS_DENIED, "不能报名自己的组局");
                }
                com.feige.v2.content.port.PartyRepository parties = this.partyRepository;
                if (parties == null) {
                    throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("组局能力未装配");
                }
                com.feige.v2.content.port.PartyRepository.JoinOutcome joinOutcome =
                        parties.join(content.tenantId(), contentId, ctx.actorId(), time.now());
                switch (joinOutcome) {
                    case JOINED, REJOINED, ALREADY_JOINED -> { /* 报名态以下方读回为准 */ }
                    case FULL -> throw ErrorCode.CONFLICT.of("组局已满员");
                    case DEADLINE_PASSED -> throw ErrorCode.VALIDATION_FAILED.of("报名已截止");
                    case CLOSED -> throw ErrorCode.CONFLICT.of("组织者已关闭报名");
                }
                if (joinOutcome != com.feige.v2.content.port.PartyRepository.JoinOutcome.ALREADY_JOINED) {
                    notifyOrganizer(content, ctx.actorId(), true);
                }
                ContentPartyState state = outlets.partyStateOf(viewer, content);
                if (state == null) {
                    throw ErrorCode.INTERNAL_ERROR.of("报名写入后无法读回组局态");
                }
                idempotency.complete(scope, contentId.value());
                return state;
            } catch (RuntimeException ex) {
                idempotency.abandon(scope);
                throw ex;
            }
        });
    }

    /** B3-P3-001（A5）：组局写用例的幂等重放早退——按已存结果返回当前报名态，绝不重跑业务。 */
    private ContentPartyState replayPartyState(CommandContext ctx, PublicId contentId, String scope) {
        if (idempotency.existingResult(scope).isEmpty()) {
            throw ErrorCode.IDEMPOTENT_REPLAY.of("幂等键已由先前请求完成，重放读取失败");
        }
        Content content = load(contentId);
        ctx.tenant().requireSameTenant(content.tenantId());
        if (content.type() != ContentType.PARTY) {
            throw ErrorCode.VALIDATION_FAILED.of("该内容不是组局");
        }
        // 用 relaxed 读回：quitParty 的重放不要求帖子仍 PUBLISHED（P0-4 口径，与首次执行一致）。
        ContentPartyState state = partyStateRelaxed(content, ctx.actorId());
        if (state == null) {
            throw ErrorCode.INTERNAL_ERROR.of("重放读取组局态失败");
        }
        return state;
    }

    /**
     * 组局退出报名：置 withdrawn_at 并递减计数（同一工作单元）；
     * 重复退出幂等返回当前报名态；从未报名如实 400。
     *
     * <p>P0-4（2026-11-06）：退出不再要求帖子仍 PUBLISHED——组局帖被隐藏/删除/编辑打回重审后，
     * 成员仍能收回自己的报名（数据卫生权利），否则报名行与 signed_up_count 被锁死。
     * 退出是"收回自己事实"的写动作，不依赖内容的可读性；租户闸保留。
     *
     * <p>P0-8/P1（2026-11-06）：幂等键实际消费；退出成功打组织者通知（PARTY_QUIT）。
     */
    public ContentPartyState quitParty(CommandContext ctx, PublicId contentId) {
        String scope = ctx.scopedIdempotencyKey("party.quit");
        return unitOfWork.inTransaction(() -> {
            com.feige.v2.content.port.IdempotentCommandRepository.State startState = idempotency.start(scope,
                    ctx.actorId(), "party.quit");
            if (startState == com.feige.v2.content.port.IdempotentCommandRepository.State.REPLAY) {
                // A5：重放早退（与 joinParty 同口径，B3-P3-001 收口）。
                return replayPartyState(ctx, contentId, scope);
            }
            idempotency.requireProceed(startState);
            try {
                Content content = load(contentId);
                ctx.tenant().requireSameTenant(content.tenantId());
                // P0-4：只认类型与租户——帖子 HIDDEN/DELETED/UNDER_REVIEW 都不挡"退出报名"。
                if (content.type() != ContentType.PARTY) {
                    throw ErrorCode.VALIDATION_FAILED.of("该内容不是组局");
                }
                com.feige.v2.content.port.PartyRepository parties = this.partyRepository;
                if (parties == null) {
                    throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("组局能力未装配");
                }
                switch (parties.quit(content.tenantId(), contentId, ctx.actorId(), time.now())) {
                    case QUIT, ALREADY_QUIT -> { /* 报名态以下方读回为准 */ }
                    case NOT_A_MEMBER -> throw ErrorCode.VALIDATION_FAILED.of("尚未报名该组局");
                }
                notifyOrganizer(content, ctx.actorId(), false);
                ContentPartyState state = partyStateRelaxed(content, ctx.actorId());
                if (state == null) {
                    throw ErrorCode.INTERNAL_ERROR.of("退出写入后无法读回组局态");
                }
                idempotency.complete(scope, contentId.value());
                return state;
            } catch (RuntimeException ex) {
                idempotency.abandon(scope);
                throw ex;
            }
        });
    }

    /**
     * 组织者关闭报名（P0-4/8，2026-11-06）：作者本人可关闭自己组局的报名通道；关闭是
     * 报名侧的终态事实（幂等空操作），不影响帖子本身、已入局成员与名册。
     */
    public ContentPartyState closeParty(CommandContext ctx, PublicId contentId) {
        String scope = ctx.scopedIdempotencyKey("party.close");
        return unitOfWork.inTransaction(() -> {
            com.feige.v2.content.port.IdempotentCommandRepository.State startState = idempotency.start(scope,
                    ctx.actorId(), "party.close");
            idempotency.requireProceed(startState);
            try {
                Content content = load(contentId);
                ctx.tenant().requireSameTenant(content.tenantId());
                if (content.type() != ContentType.PARTY) {
                    throw ErrorCode.VALIDATION_FAILED.of("该内容不是组局");
                }
                if (!content.status().published()) {
                    throw ErrorCode.VALIDATION_FAILED.of("组局帖不在已发布态，无法关闭报名");
                }
                boolean organizer = content.authorId().equals(ctx.actorId());
                if (!organizer && !ctx.administrative()) {
                    throw new V2Exception(ErrorCode.ACCESS_DENIED, "只有组织者可以关闭报名");
                }
                com.feige.v2.content.port.PartyRepository parties = this.partyRepository;
                if (parties == null) {
                    throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("组局能力未装配");
                }
                parties.close(content.tenantId(), contentId, time.now());
                ViewerAccess viewer = ctx.viewerAccess(currentPolicy(content.tenantId()).policyVersion());
                ContentPartyState state = outlets.partyStateOf(viewer, content);
                if (state == null) {
                    throw ErrorCode.INTERNAL_ERROR.of("关闭写入后无法读回组局态");
                }
                idempotency.complete(scope, contentId.value());
                return state;
            } catch (RuntimeException ex) {
                idempotency.abandon(scope);
                throw ex;
            }
        });
    }

    /**
     * 组局成员名册（P0-8，2026-11-06）：组织者与同校管理员可读，按加入时间升序；
     * 名册是组局内部事实，普通成员/游客不可枚举（防骚扰拉群）。
     */
    public java.util.List<PartyMemberView> partyMembers(CommandContext ctx, PublicId contentId) {
        Content content = load(contentId);
        ctx.tenant().requireSameTenant(content.tenantId());
        if (content.type() != ContentType.PARTY) {
            throw ErrorCode.VALIDATION_FAILED.of("该内容不是组局");
        }
        boolean organizer = content.authorId().equals(ctx.actorId());
        if (!organizer && !ctx.administrative()) {
            throw new V2Exception(ErrorCode.ACCESS_DENIED, "只有组织者可以查看报名名册");
        }
        com.feige.v2.content.port.PartyRepository parties = this.partyRepository;
        if (parties == null) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("组局能力未装配");
        }
        return parties.findMembers(content.tenantId(), contentId).stream()
                .filter(com.feige.v2.content.port.PartyRepository.Member::active)
                .map(member -> new PartyMemberView(member.accountId().value(), member.joinedAt()))
                .toList();
    }

    /** 契约 {@code PartyMember}：名册行（accountId 供组织者跳转用户主页/私信）。 */
    public record PartyMemberView(String accountId, java.time.Instant joinedAt) {
    }

    /** 退出/隐藏态的组局读回：不走详情出口的 published 门槛，直接从组局行取事实。 */
    private ContentPartyState partyStateRelaxed(Content content, PublicId viewerId) {
        com.feige.v2.content.port.PartyRepository parties = this.partyRepository;
        if (parties == null) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("组局能力未装配");
        }
        com.feige.v2.content.port.PartyRepository.PartyRow row =
                parties.find(content.tenantId(), content.id()).orElse(null);
        if (row == null) {
            return null;
        }
        Boolean viewerJoined = viewerId == null ? null
                : parties.findMember(content.tenantId(), content.id(), viewerId)
                        .map(com.feige.v2.content.port.PartyRepository.Member::active).orElse(false);
        return new ContentPartyState(content.id(), row.facts(), row.signedUpCount(), row.closedAt(), viewerJoined);
    }

    /** 组织者通知（P0-8）：报名/退出各打一条 PARTY_JOIN/PARTY_QUIT，重放不打扰。 */
    private void notifyOrganizer(Content content, PublicId memberId, boolean joined) {
        com.feige.v2.content.port.PartyNotificationPort port = this.partyNotifications;
        if (port == null) {
            return;
        }
        try {
            if (joined) {
                port.onMemberJoined(content.tenantId(), content.id(), content.authorId(), memberId);
            } else {
                port.onMemberQuit(content.tenantId(), content.id(), content.authorId(), memberId);
            }
        } catch (RuntimeException ex) {
            // 通知失败不阻断报名主链路（报名事实已落库）；缺口由通知域的对账发现。
            LOG.warn("组局报名通知投递失败 contentId={} memberId={} joined={}", content.id().value(),
                    memberId.value(), joined, ex);
        }
    }

    /**
     * 话题引用存在性闸（发布/转发/编辑共用）：任一 ID 非本租户 ACTIVE 话题即 400。
     * 引用完整性属于写路径事实，不是可见性策略，因此放应用服务而不是 AccessPolicy。
     */
    private void requireActiveTopics(long tenantId, java.util.List<PublicId> topicIds) {
        com.feige.v2.content.port.TopicQueryPort port = this.topicQueries;
        if (port == null || topicIds == null || topicIds.isEmpty()) {
            return;
        }
        java.util.Set<PublicId> distinct = new java.util.LinkedHashSet<>(topicIds);
        java.util.Set<PublicId> alive = new java.util.HashSet<>();
        for (com.feige.v2.content.port.TopicQueryPort.TopicSummary summary : port.findActiveByIds(tenantId, distinct)) {
            alive.add(summary.id());
        }
        if (!alive.containsAll(distinct)) {
            throw ErrorCode.VALIDATION_FAILED.of("话题不存在或已停用，无法挂载");
        }
    }

    /**
     * P2-12 板块闸：boardId 非空时必须在本租户下存在且 active——幽灵板块/外校板块 ID
     * 不再能落库。端口缺席（测试台架/降级形态）按可选能力口径放行并登记在案；
     * 生产装配必接（V2ContentConfiguration）。
     *
     * <p>V-full 追加：管理端建板块时的"仅认证学生可发帖"（{@code requiresVerification}）此前只
     * 落库 {@code board.verified_only} 并在用户侧列表中回显，发布链路从不读它——等于一个存了不
     * 执行的复选框。这里在同一个闸里把认证要求也收口：未认证作者发/转到该板块直接 403，
     * 管理端身份（板块预置内容/官方帖）不受限。
     */
    private void requireActiveBoard(CommandContext ctx, PublicId boardId) {
        if (boardId == null) {
            return;
        }
        com.feige.v2.content.port.BoardAccessPort port = this.boardAccess;
        if (port == null) {
            return;
        }
        if (!port.activeBoardExists(ctx.tenantId(), boardId)) {
            throw ErrorCode.VALIDATION_FAILED.of("板块不存在或未开放: " + boardId.value());
        }
        if (!ctx.administrative() && !ctx.verification().verified()
                && port.activeBoardRequiresVerification(ctx.tenantId(), boardId)) {
            throw ErrorCode.ACCESS_DENIED.of("该板块仅限已认证学生发帖：请先完成学生认证后再发布");
        }
    }

    /** 管理动作词表：折叠只影响分发权重，下架会改变可读性，两者不能混成一个开关。 */
    public enum Moderation {
        PIN, UNPIN, COLLAPSE, EXPAND, HIDE, UNHIDE, ARCHIVE, FEATURED, UNFEATURED
    }

    // ------------------------------------------------------------------ 发布

    public ContentOperationResult publish(CommandContext ctx, ContentCommands.Publish cmd) {
        if (!cmd.type().isDraftWorkspace()) {
            requirePostActions(ctx, null, cmd.type(), cmd.anonymous(), cmd.media(), cmd.scheduledAt());
        }
        requirePostingEnabled();
        requireAnonymousPostingEnabled(Boolean.TRUE.equals(cmd.anonymous()));
        // 机审在事务外完成（一次微信 RTT 不应拉长库事务）；结果随首次落库一次性写入。
        com.feige.v2.content.port.ContentSecurityScanPort.ScanResult scan =
                scanForPublish(ctx, cmd.type(), cmd.title(), cmd.body(), cmd.partyFacts());
        List<String> pendingEvictions = new ArrayList<>();
        ContentOperationResult result = unitOfWork.inTransaction(() -> publishInTx(ctx, cmd, scan, pendingEvictions));
        evictAfterCommit(pendingEvictions);
        return result;
    }

    /**
     * 发帖总开关（forum_setting {@code content.postingEnabled}）：0=管理员关闭发帖。在机审 RTT、
     * 事务与落库之前如实抛 CONFLICT——绝不静默丢弃、也不"发了但没存"。默认 1=行为不变。
     */
    private void requirePostingEnabled() {
        if (settings.get().postingEnabled() != 1) {
            throw com.feige.v2.kernel.error.ErrorCode.CONFLICT.of("发帖功能当前关闭，请稍后再试");
        }
    }

    /**
     * 匿名发布开关（forum_setting {@code content.anonymousPostingEnabled}，V138）：0=管理员关闭匿名，
     * 匿名发帖/转发在机审 RTT 与事务之前如实拒绝。默认 1=行为不变；存量匿名内容展示不受影响。
     */
    private void requireAnonymousPostingEnabled(boolean anonymous) {
        if (anonymous && settings.get().anonymousPostingEnabled() != 1) {
            throw com.feige.v2.kernel.error.ErrorCode.CONFLICT.of("匿名发布当前关闭，请关闭匿名后再发布");
        }
    }

    private com.feige.v2.content.port.ContentSecurityScanPort.ScanResult scanForPublish(
            CommandContext ctx, ContentType type, String title, String body,
            com.feige.v2.content.domain.PartyFacts partyFacts) {
        if (!type.requiresReview() || body == null || body.isBlank()) {
            return null;
        }
        // P1（2026-11-06）：组局地点是公开显示字段（1~128 字），此前从不进机审——敏感词
        // 可以绕过 title+body 双闸经 location 直接公开。拼进扫描文本，与 title/body 同闸。
        String extra = partyFacts == null ? "" : " " + partyFacts.location();
        return scanTextCore(ctx, title, body + extra);
    }

    /**
     * P2-9 草稿提交审核专用扫描：与发布同口径但不受 {@code type.requiresReview()} 闸——
     * DRAFT 的 requiresReview=false 不该成为提交进人工队列的免扫依据（旧实现正文带
     * machineDecision=NULL 进队列，审核台失去机器标签参考）。
     */
    private com.feige.v2.content.port.ContentSecurityScanPort.ScanResult scanForSubmit(
            CommandContext ctx, String title, String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        return scanTextCore(ctx, title, body);
    }

    /**
     * 扫描核（发布/提交共用）：本地敏感词 fail-safe 先行（命中即 RISKY 留人工），微信机审
     * 开关关闭或端口缺席/故障时显式降级，绝不静默放行。
     */
    private com.feige.v2.content.port.ContentSecurityScanPort.ScanResult scanTextCore(
            CommandContext ctx, String title, String body) {
        String text = (title == null || title.isBlank() ? "" : title + "\n") + body;
        // 本地敏感词库（V82）先扫，且无论微信机审是否可用都执行：词表在自己库里、永远可执行，
        // 是"微信未配置/故障"窗口期的 fail-safe。命中即 RISKY 留人工队列（机器结论 local-sensitive-word
        // 随内容落库），绝不自动发布、绝不静默放行，也不再消耗一次微信 RTT。
        com.feige.v2.content.port.SensitiveWordPort words = this.sensitiveWords;
        if (words != null) {
            java.util.Optional<String> localHit = words.firstHit(ctx.tenantId(), text);
            if (localHit.isPresent()) {
                return com.feige.v2.content.port.ContentSecurityScanPort.ScanResult.risky("local-sensitive-word");
            }
        }
        // 微信机审开关（2026-10-24 设置中心 content.machineReviewEnabled）：0 = 管理员显式关闭
        // 微信扫描（本地敏感词在上面已扫、命中照转人工）。默认 1 = V69 语义不变。
        if (settings.get().machineReviewEnabled() != 1) {
            return null;
        }
        com.feige.v2.content.port.ContentSecurityScanPort port = this.securityScan;
        if (port == null || !port.available()) {
            return null;
        }
        try {
            return port.scanText(ctx.tenantId(), ctx.actorId(), text);
        } catch (RuntimeException failure) {
            // 扫描通道故障不阻断发布主链路：显式记 ERROR 降级进人工队列，绝不静默放行。
            return com.feige.v2.content.port.ContentSecurityScanPort.ScanResult.error("scan-failed");
        }
    }

    /**
     * 机审结论落内容（V69）：PASS → 以 AUTO_MODEL 证据自动发布（定时帖保持过审持有）；
     * RISKY/ERROR → 留在人工队列并留下解释标签。草稿与免审类型不进机审。
     */
    private void applyMachineOutcome(Content content,
                                     com.feige.v2.content.port.ContentSecurityScanPort.ScanResult scan) {
        if (scan == null || content.status() != ContentStatus.UNDER_REVIEW) {
            return;
        }
        Instant now = time.now();
        switch (scan.verdict()) {
            case PASS -> {
                content.markMachineScan(MachineDecision.PASS, now, scan.detail());
                content.approve(ReviewRecord.approved(MACHINE_REVIEW_SYSTEM_ACTOR, now,
                        "机审通过（微信内容安全 msg_sec_check）", ReviewRecord.EvidenceType.AUTO_MODEL,
                        currentPolicy(content.tenantId()).policyVersion()), time);
            }
            case RISKY -> content.markMachineScan(MachineDecision.RISKY, now, scan.detail());
            case ERROR -> content.markMachineScan(MachineDecision.ERROR, now, scan.detail());
        }
    }

    /**
     * 人工审核队列推送（V82）：发布/转发落库后仍停在 UNDER_REVIEW（机审 RISKY/ERROR、
     * 本地敏感词命中或扫描未配置的显式降级）= 有人该来看了。经可选端口推给管理端
     * （SSE 扇出），收到后管理员重拉概况队列计数。
     *
     * <p>推送是<b>尽力而为的旁路信号</b>：实现方故障在这里吞掉（记不进任何事实，也不打日志——
     * 应用服务无日志面），绝不打断发布主链路；管理端另有轮询兜底，丢一次推送只是提醒迟到。
     */
    private void alertIfHumanReview(Content content) {
        if (content.status() != ContentStatus.UNDER_REVIEW || !content.type().requiresReview()) {
            return;
        }
        com.feige.v2.content.port.ReviewQueueAlertPort alerts = this.reviewAlerts;
        if (alerts == null) {
            return;
        }
        try {
            alerts.contentEnteredHumanReview(content.tenantId(), content.id());
        } catch (RuntimeException ignored) {
            // 推送失败不影响发布回执；队列事实已落库，管理员经概况页轮询仍可见。
        }
    }

    private ContentOperationResult publishInTx(CommandContext ctx, ContentCommands.Publish cmd,
                                               com.feige.v2.content.port.ContentSecurityScanPort.ScanResult scan,
                                               List<String> pendingEvictions) {
        String action = "content.publish";
        String scope = ctx.scopedIdempotencyKey(action);
        ContentOperationResult replay = replayOf(scope, ctx, true);
        if (replay != null) {
            return replay;
        }
        com.feige.v2.content.port.IdempotentCommandRepository.State startState =
                idempotency.start(scope, ctx.actorId(), action);
        if (startState == com.feige.v2.content.port.IdempotentCommandRepository.State.REPLAY) {
            return replayOnRace(scope, ctx, true);
        }
        idempotency.requireProceed(startState);
        try {
            activeAuthor(ctx);
            if (cmd.type().adminOnly() && !ctx.administrative()) {
                throw new V2Exception(ErrorCode.ACCESS_DENIED, "内容类型 " + cmd.type() + " 仅管理端可发布");
            }
            requireVerifiedVisibility(ctx, cmd.visibility());
            requireActiveTopics(ctx.tenantId(), cmd.topicIds());
            requireActiveBoard(ctx, cmd.boardId());
            PublicId threadRoot = requireValidThreadTarget(ctx, cmd.type(), cmd.threadRootId());
            SchoolAccessPolicy policy = currentPolicy(ctx.tenantId());
            PublicId contentId = PublicId.random();
            requireUsable(ctx.tenantId(), ctx.actorId(), cmd.media());
            ContentVisibilitySnapshot visibility = snapshotFor(contentId, ctx, cmd.anonymous(), cmd.visibility(),
                    policy);
            Content content = Content.create(new Content.NewContent(contentId, ctx.tenantId(), ctx.actorId(),
                    cmd.type(), cmd.boardId(), cmd.title(), new LinkedHashSet<>(cmd.topicIds()), cmd.media(),
                    cmd.body(), null, null, cmd.lostAndFound(), cmd.scheduledAt(), cmd.pollOptions(), threadRoot),
                    visibility, time, settings.get().reviewSla());
            applyMachineOutcome(content, scan);
            contents.insert(content.toRecord());
            savePartyFactsInTx(content, cmd.partyFacts());
            assignOwnerPersonaInTx(ctx, contentId, cmd.anonymous());
            idempotency.complete(scope, contentId.value());
            syncAfterWrite(ctx, content, null,
                    content.machineDecision() == MachineDecision.PASS ? "首次提交（机审通过自动发布）" : "首次提交",
                    false, pendingEvictions);
            alertIfHumanReview(content);
            metrics.contentPublish("success", cmd.anonymous());
            // 成长体系：发帖成功 +5。只对普通 POST 计（转发/投票/组局/失物招领不计积分）；
            // 重放在 replayOf 早退，不会重复加分。积分写在同一事务内，失败由适配器吞掉。
            if (cmd.type() == ContentType.POST) {
                growth.awardPoints(ctx.actorId(), "POST", "content:" + contentId.value());
            }
            return resultOf(content, policy.policyVersion(), false);
        } catch (RuntimeException ex) {
            idempotency.abandon(scope);
            metrics.contentPublish("failure", cmd.anonymous());
            throw ex;
        }
    }

    /**
     * 组局事实随发布落库（组局 v1）：与 contents.insert 同一工作单元——事实行缺失的 PARTY
     * 是完整性事故，不允许"内容发出去了、组局信息没了"的中间态。
     * 组局时间必须晚于当前时刻（服务端时钟裁决）；端口未装配显式 503，不伪装成功。
     */
    private void savePartyFactsInTx(Content content, com.feige.v2.content.domain.PartyFacts facts) {
        if (content.type() != ContentType.PARTY) {
            return;
        }
        com.feige.v2.content.port.PartyRepository parties = this.partyRepository;
        if (parties == null) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("组局能力未装配");
        }
        if (!facts.partyAt().isAfter(time.now())) {
            throw ErrorCode.VALIDATION_FAILED.of("组局时间必须晚于当前时刻");
        }
        // P0-4（2026-11-06）：报名截止不许落在过去——此前只校验 deadline <= partyAt，
        // "生而死局"（deadline < now < partyAt）能通过发布，所有人 join 恒 400。
        if (facts.signupDeadlineAt() != null && facts.signupDeadlineAt().isBefore(time.now())) {
            throw ErrorCode.VALIDATION_FAILED.of("报名截止必须晚于当前时刻");
        }
        parties.saveFacts(content.tenantId(), content.id(), facts);
    }

    /**
     * 帖主匿名 persona 随发布落库（V138，执行文档 D1/D4）：与 content insert 同一事务，
     * 在事务提交前完成——匿名行没有 persona 是完整性事故，发布必须整体失败。
     *
     * <p>种子 = HMAC(personaSecret, "persona:contentId:authorId")：同 (帖, 人) 确定性恒定，
     * 跨帖重随机（防跨帖关联）。帖主是本帖线程内第一个 persona，「已占用昵称冲突集」恒空，
     * attempt 0 恒安全（评论派生时才把帖主 alias 计入冲突集）。assign 幂等
     * （仅 anon_alias IS NULL 才写），重发布/匿名开关切换后复用原 persona。
     *
     * <p>fail-closed 分层：端口或密钥供给器未装配（纯内容单测切片）跳过分配，读侧按 D10
     * 以存量 pseudonymId 派生兜底，生产 bootstrap 两者必配；两者已装配但密钥为空 →
     * 显式 CAPABILITY_NOT_CONFIGURED 拒绝匿名发布，绝不"发了匿名帖但没有任何 persona"。
     * 非匿名发布完全不触碰本链路。
     */
    private void assignOwnerPersonaInTx(CommandContext ctx, PublicId contentId, boolean anonymous) {
        if (!anonymous) {
            return;
        }
        com.feige.v2.content.port.AnonymousPersonaPort ports = this.personas;
        java.util.function.Supplier<byte[]> secrets = this.personaSecrets;
        if (ports == null || secrets == null) {
            return;
        }
        byte[] secret = secrets.get();
        if (secret == null || secret.length == 0) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("匿名发布能力未配置（persona 派生密钥缺失）");
        }
        byte[] seed = com.feige.v2.kernel.anon.AnonymousPersonaGenerator.deriveSeed(
                secret, contentId.value(), ctx.actorId().value());
        ports.assign(contentId, com.feige.v2.kernel.anon.AnonymousPersonaGenerator.derive(seed, 0));
    }

    /**
     * 帖级"仅认证用户可见"（V69）：只有写入时已认证的作者可以选择——
     * 未认证账号发 VERIFIED_ONLY 等于给自己造一个谁都看不到的帖子，还在队列里占人工审核位。
     */
    private static void requireVerifiedVisibility(CommandContext ctx,
                                                  ContentVisibilitySnapshot.Visibility visibility) {
        if (visibility == ContentVisibilitySnapshot.Visibility.VERIFIED_ONLY
                && !ctx.verification().verified()) {
            throw ErrorCode.VALIDATION_FAILED.of("仅认证用户可见的内容必须由已认证用户发布");
        }
    }

    /**
     * 串文归属闸（V60 串文 v1）：追加帖是本作者对自己已发布 POST 的续写；对串中帖追加时
     * 归一到根（链永远一层扁平）。归属是写路径事实，不进 AccessPolicy。
     */
    private PublicId requireValidThreadTarget(CommandContext ctx, ContentType type, PublicId threadRootId) {
        if (threadRootId == null) {
            return null;
        }
        if (type != ContentType.POST) {
            throw ErrorCode.VALIDATION_FAILED.of("只有普通帖子可以加入串文");
        }
        Content target = load(threadRootId);
        ctx.tenant().requireSameTenant(target.tenantId());
        if (!target.authorId().equals(ctx.actorId())) {
            throw ErrorCode.ACCESS_DENIED.of("只能续写自己的串");
        }
        if (target.type() != ContentType.POST || !target.status().published()) {
            throw ErrorCode.VALIDATION_FAILED.of("串根必须是已发布的普通帖子");
        }
        return target.threadRootId() == null ? threadRootId : target.threadRootId();
    }

    /**
     * 串文读（契约 {@code listContentThread}）：任意一环进来看整条串的后续帖（根帖由详情自携）。
     * 先能读：读不到该环正文的人不允许借串枚举兄弟帖。
     */
    public CursorPage<ContentListItem> contentThread(ViewerAccess viewer, long tenantId, PublicId contentId,
                                                     String cursor, int limit) {
        Content content = load(contentId);
        ctxGuardTenant(viewer, content);
        requireAllowed(access.canRead(viewer, content, AccessPurpose.USER_READ, null), "内容当前不可读");
        PublicId root = content.threadRootId() == null ? contentId : content.threadRootId();
        return outlets.list(viewer, ContentListQuery.thread(content.tenantId(), root, cursor,
                settings.get().clampPageSize(limit)));
    }

    private void ctxGuardTenant(ViewerAccess viewer, Content content) {
        if (viewer.activeTenantId() != content.tenantId()) {
            throw ErrorCode.TENANT_MISMATCH.of("串文按浏览者租户收窄");
        }
    }

    /** 转发：先过源内容的策略，再固化转发者自己的可见性快照。 */
    public ContentOperationResult repost(CommandContext ctx, ContentCommands.Repost cmd) {
        if (actionDecisions != null) actionDecisions.require(ctx.tenant(), cmd.sourceContentId(), null, BusinessAction.FORUM_DETAIL);
        requirePostActions(ctx, cmd.sourceContentId(), ContentType.REPOST, cmd.anonymous(), cmd.media(), null);
        requirePostingEnabled();
        requireAnonymousPostingEnabled(cmd.anonymous());
        com.feige.v2.content.port.ContentSecurityScanPort.ScanResult scan =
                scanForPublish(ctx, ContentType.REPOST, null, cmd.note(), null);
        List<String> pendingEvictions = new ArrayList<>();
        ContentOperationResult result = unitOfWork.inTransaction(() -> repostInTx(ctx, cmd, scan, pendingEvictions));
        evictAfterCommit(pendingEvictions);
        return result;
    }

    private ContentOperationResult repostInTx(CommandContext ctx, ContentCommands.Repost cmd,
                                              com.feige.v2.content.port.ContentSecurityScanPort.ScanResult scan,
                                              List<String> pendingEvictions) {
        String action = "content.repost";
        String scope = ctx.scopedIdempotencyKey(action);
        ContentOperationResult replay = replayOf(scope, ctx, true);
        if (replay != null) {
            return replay;
        }
        com.feige.v2.content.port.IdempotentCommandRepository.State startState =
                idempotency.start(scope, ctx.actorId(), action);
        if (startState == com.feige.v2.content.port.IdempotentCommandRepository.State.REPLAY) {
            return replayOnRace(scope, ctx, true);
        }
        idempotency.requireProceed(startState);
        try {
            Content source = load(cmd.sourceContentId());
            if (source.tenantId() != ctx.tenantId() && !ctx.tenant().viewScopeAllowed(source.tenantId())) {
                throw new V2Exception(ErrorCode.TENANT_MISMATCH, "不允许跨校转发该内容");
            }
            AccessDecision decision = access.canInteract(
                    ctx.viewerAccess(currentPolicy(source.tenantId()).policyVersion()), source,
                    ContentInteractionAction.REPOST);
            if (!decision.allowed()) {
                // 读不到源正文的人不允许转发，否则转发附言会成为绕过认证的旁路。
                throw new V2Exception(decision.errorCodeOrDefault(), "源内容当前不可转发");
            }
            activeAuthor(ctx);
            requireVerifiedVisibility(ctx, cmd.visibility());
            requireActiveTopics(ctx.tenantId(), cmd.topicIds());
            requireActiveBoard(ctx, cmd.boardId());
            SchoolAccessPolicy policy = currentPolicy(ctx.tenantId());
            PublicId contentId = PublicId.random();
            requireUsable(ctx.tenantId(), ctx.actorId(), cmd.media());
            ContentVisibilitySnapshot visibility = snapshotFor(contentId, ctx, cmd.anonymous(), cmd.visibility(),
                    policy);
            Content content = Content.create(new Content.NewContent(contentId, ctx.tenantId(), ctx.actorId(),
                    ContentType.REPOST, cmd.boardId(), null, new LinkedHashSet<>(cmd.topicIds()), cmd.media(),
                    cmd.note(), cmd.sourceContentId(), cmd.note(), null, null, List.of()), visibility, time);
            applyMachineOutcome(content, scan);
            contents.insert(content.toRecord());
            idempotency.complete(scope, contentId.value());
            syncAfterWrite(ctx, content, null, "转发", false, pendingEvictions);
            alertIfHumanReview(content);
            return resultOf(content, policy.policyVersion(), false);
        } catch (RuntimeException ex) {
            idempotency.abandon(scope);
            throw ex;
        }
    }

    /** 草稿提交审核：同键重放不再扫描/迁移/发事件；机审事实仍在事务外取得。 */
    public ContentOperationResult submitForReview(CommandContext ctx, PublicId contentId) {
        Content current = load(contentId);
        ctx.tenant().requireSameTenant(current.tenantId());
        requireAllowed(access.canInteract(ctx.viewerAccess(currentPolicy(current.tenantId()).policyVersion()),
                current, ContentInteractionAction.EDIT), "只有作者可提交审核");
        String scope = ctx.scopedIdempotencyKey("content.submit:" + contentId.value());
        ContentOperationResult replay = replayOf(scope, ctx, true);
        if (replay != null) return replay;
        requireDraftForSubmit(current);
        com.feige.v2.content.port.ContentSecurityScanPort.ScanResult scan =
                scanForSubmit(ctx, current.persistedTitleForStorage(), current.persistedBodyForStorage());
        List<String> pendingEvictions = new ArrayList<>();
        ContentOperationResult result = unitOfWork.inTransaction(() -> submitForReviewInTx(
                ctx, contentId, current.revision(), scan, pendingEvictions));
        evictAfterCommit(pendingEvictions);
        return result;
    }

    private static void requireDraftForSubmit(Content content) {
        if (content.status() != ContentStatus.DRAFT) {
            throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of("仅草稿可重新提交审核");
        }
    }

    private ContentOperationResult submitForReviewInTx(CommandContext ctx, PublicId contentId,
                                                       long scannedRevision,
                                                       com.feige.v2.content.port.ContentSecurityScanPort.ScanResult scan,
                                                       List<String> pendingEvictions) {
        String action = "content.submit:" + contentId.value();
        String scope = ctx.scopedIdempotencyKey(action);
        ContentOperationResult replay = replayOf(scope, ctx, true);
        if (replay != null) return replay;
        IdempotentCommandRepository.State started = idempotency.start(scope, ctx.actorId(), action);
        if (started == IdempotentCommandRepository.State.REPLAY) return replayOnRace(scope, ctx, true);
        idempotency.requireProceed(started);
        try {
            Content content = load(contentId);
            ctx.tenant().requireSameTenant(content.tenantId());
            ViewerAccess viewer = ctx.viewerAccess(currentPolicy(content.tenantId()).policyVersion());
            requireAllowed(access.canInteract(viewer, content, ContentInteractionAction.EDIT), "只有作者可提交审核");
            requireDraftForSubmit(content);
            requireStoredPostActions(ctx, content, null);
            if (content.revision() != scannedRevision) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("内容已更新，请核对后重新提交审核");
            }
            ContentStatus before = content.status();
            long expectedLock = content.lockVersion();
            content.submitForReview(time, settings.get().reviewSla());
            applyMachineOutcome(content, scan);
            contents.update(content, expectedLock);
            idempotency.complete(scope, content.id().value());
            syncAfterWrite(ctx, content, before, "作者提交审核", false, pendingEvictions);
            return resultOf(content, currentPolicy(content.tenantId()).policyVersion(), false);
        } catch (RuntimeException ex) {
            idempotency.abandon(scope);
            throw ex;
        }
    }

    // ------------------------------------------------------------------ 编辑 / 删除

    public ContentOperationResult edit(CommandContext ctx, PublicId contentId, ContentCommands.Edit cmd) {
        return edit(ctx, contentId, cmd, null);
    }

    public ContentOperationResult edit(CommandContext ctx, PublicId contentId, ContentCommands.Edit cmd,
                                       Long expectedRevision) {
        // 编辑把已发布内容打回 UNDER_REVIEW 时机审必须重扫（V69 补口）：旧结论对应的是旧正文，
        // 带着上一轮的 machineDecision=PASS 进人工队列会误导审核员。扫描在事务外，与发布同口径。
        com.feige.v2.content.port.ContentSecurityScanPort.ScanResult scan =
                scanForEdit(ctx, cmd);
        List<String> pendingEvictions = new ArrayList<>();
        ContentOperationResult result = unitOfWork.inTransaction(() -> editInTx(ctx, contentId, cmd, expectedRevision, scan, pendingEvictions));
        evictAfterCommit(pendingEvictions);
        return result;
    }

    private com.feige.v2.content.port.ContentSecurityScanPort.ScanResult scanForEdit(
            CommandContext ctx, ContentCommands.Edit cmd) {
        String body = cmd.body();
        String title = cmd.title();
        // 部分更新语义：正文与标题都没动时文本事实不变，沿用既有机审结论。
        if ((body == null || body.isBlank()) && title == null) {
            return null;
        }
        String text = (title == null || title.isBlank() ? "" : title + '\n')
                + (body == null ? "" : body);
        if (text.isBlank()) {
            return null;
        }
        // 本地敏感词库（V82）先扫（与发布同口径）：编辑打回重扫同样不得绕过本地 fail-safe。
        com.feige.v2.content.port.SensitiveWordPort words = this.sensitiveWords;
        if (words != null) {
            java.util.Optional<String> localHit = words.firstHit(ctx.tenantId(), text);
            if (localHit.isPresent()) {
                return com.feige.v2.content.port.ContentSecurityScanPort.ScanResult.risky("local-sensitive-word");
            }
        }
        // 微信机审开关（2026-10-24 设置中心 content.machineReviewEnabled）：0 = 管理员显式关闭
        // 微信扫描（本地敏感词在上面已扫、命中照转人工）。默认 1 = V69 语义不变。
        if (settings.get().machineReviewEnabled() != 1) {
            return null;
        }
        com.feige.v2.content.port.ContentSecurityScanPort port = this.securityScan;
        if (port == null || !port.available()) {
            return null;
        }
        try {
            return port.scanText(ctx.tenantId(), ctx.actorId(), text);
        } catch (RuntimeException failure) {
            return com.feige.v2.content.port.ContentSecurityScanPort.ScanResult.error("scan-failed");
        }
    }

    private ContentOperationResult editInTx(CommandContext ctx, PublicId contentId, ContentCommands.Edit cmd,
                                             Long expectedRevision,
                                             com.feige.v2.content.port.ContentSecurityScanPort.ScanResult scan,
                                             List<String> pendingEvictions) {
        // 幂等动作名带上内容 ID：同一幂等键改投别的内容必须被识别为键复用。
        String action = "content.edit:" + contentId.value();
        String scope = ctx.scopedIdempotencyKey(action);
        ContentOperationResult replay = replayOf(scope, ctx, true);
        if (replay != null) {
            return replay;
        }
        com.feige.v2.content.port.IdempotentCommandRepository.State startState =
                idempotency.start(scope, ctx.actorId(), action);
        if (startState == com.feige.v2.content.port.IdempotentCommandRepository.State.REPLAY) {
            return replayOnRace(scope, ctx, true);
        }
        idempotency.requireProceed(startState);
        try {
            Content content = load(contentId);
            ctx.tenant().requireSameTenant(content.tenantId());
            ViewerAccess viewer = ctx.viewerAccess(currentPolicy(content.tenantId()).policyVersion());
            requireAllowed(access.canInteract(viewer, content, ContentInteractionAction.EDIT), "只有作者可编辑");
            if (content.status() != ContentStatus.DRAFT) requireStoredPostActions(ctx, content, cmd.media());
            if (expectedRevision != null && content.revision() != expectedRevision) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("内容已更新，请刷新后重新编辑");
            }
            if (cmd.media() != null) {
                requireUsable(content.tenantId(), ctx.actorId(), cmd.media());
            }
            if (cmd.topicIds() != null) {
                requireActiveTopics(content.tenantId(), cmd.topicIds());
            }
            ContentStatus before = content.status();
            long expectedLock = content.lockVersion();
            content.editContent(cmd.body(), cmd.media(), cmd.topicIds(), cmd.title(), time,
                    settings.get().reviewSla());
            // 打回审核才补记机审；草稿态编辑不进机审（applyMachineOutcome 内有 UNDER_REVIEW 守卫）。
            applyMachineOutcome(content, scan);
            contents.update(content, expectedLock);
            // 打回人工队列同样推管理端提醒（V82：编辑已发布内容会重新进审）。
            if (content.status() == ContentStatus.UNDER_REVIEW && before == ContentStatus.PUBLISHED) {
                alertIfHumanReview(content);
            }
            idempotency.complete(scope, content.id().value());
            syncAfterWrite(ctx, content, before, "作者编辑", true, pendingEvictions);
            return resultOf(content, currentPolicy(content.tenantId()).policyVersion(), false);
        } catch (RuntimeException ex) {
            idempotency.abandon(scope);
            throw ex;
        }
    }

    public ContentOperationResult delete(CommandContext ctx, PublicId contentId) {
        List<String> pendingEvictions = new ArrayList<>();
        ContentOperationResult result = unitOfWork.inTransaction(() -> deleteInTx(ctx, contentId, pendingEvictions));
        evictAfterCommit(pendingEvictions);
        return result;
    }

    private ContentOperationResult deleteInTx(CommandContext ctx, PublicId contentId, List<String> pendingEvictions) {
        String action = "content.delete:" + contentId.value();
        String scope = ctx.scopedIdempotencyKey(action);
        // 治理删除允许"操作者≠作者"（版主/平台管理员），重放校验认作用域占有者（P2-8）
        ContentOperationResult replay = replayOf(scope, ctx, false);
        if (replay != null) {
            return replay;
        }
        com.feige.v2.content.port.IdempotentCommandRepository.State startState =
                idempotency.start(scope, ctx.actorId(), action);
        if (startState == com.feige.v2.content.port.IdempotentCommandRepository.State.REPLAY) {
            return replayOnRace(scope, ctx, false);
        }
        idempotency.requireProceed(startState);
        try {
            Content content = load(contentId);
            ViewerAccess viewer = ctx.viewerAccess(currentPolicy(content.tenantId()).policyVersion());
            AccessDecision own = access.canInteract(viewer, content, ContentInteractionAction.EDIT);
            if (!own.allowed()) {
                requireAllowed(access.canInteract(viewer, content, ContentInteractionAction.MODERATE),
                        "只有作者或版主可删除");
            }
            // 权限通过后再卡租户：他校学生在上方 MODERATE 检查处即 ACCESS_DENIED；他校管理员过了权限闸，
            // 这里按 viewScope 判 TENANT_MISMATCH；平台管理员带 PLATFORM_SCOPE 可跨校处置。
            requireGovernanceTenant(ctx, content.tenantId());
            ContentStatus before = content.status();
            long expectedLock = content.lockVersion();
            content.softDelete(time, ctx.actorId());
            // GR-02 对冲回收：曾因发帖得过分的帖子被删除（作者自删或版主处置）时，按原值扣回
            // 作者的积分——「发一帖秒删净赚 5 分」的刷分面就此关闭。前置判定（曾得分才扣）防
            // 未得分（如已触日封顶）的删除把余额扣成负数；回收失败由端口实现吞掉，不回滚删除。
            growth.revokeAwardedPoints(content.authorId(), "POST", "content:" + content.id().value());
            contents.update(content, expectedLock);
            releaseMedia(content.tenantId(), content.authorId(), content.mediaRefs());
            retireMediaAfterDeletion(content);
            idempotency.complete(scope, content.id().value());
            pendingEvictions.addAll(contentEvictionKeys(content));
            notifications.evict(content.id(), currentPolicy(content.tenantId()).policyVersion());
            emitSearchDelete(content, ctx.traceId());
            emitStateChanged(content, before, content.status(), ctx.actorId(), ctx.traceId(), "删除");
            return resultOf(content, currentPolicy(content.tenantId()).policyVersion(), false);
        } catch (RuntimeException ex) {
            idempotency.abandon(scope);
            throw ex;
        }
    }

    /**
     * 失物招领标记归还：作者或版主可执行，归还事实本身是内容状态的一部分，
     * 因此同样要走状态写路径（CAS + 缓存失效 + 重索引）。
     */
    public ContentOperationResult markLostAndFoundResolved(CommandContext ctx, PublicId contentId) {
        List<String> pendingEvictions = new ArrayList<>();
        ContentOperationResult result = unitOfWork.inTransaction(() -> markLostAndFoundResolvedInTx(ctx, contentId, pendingEvictions));
        evictAfterCommit(pendingEvictions);
        return result;
    }

    private ContentOperationResult markLostAndFoundResolvedInTx(CommandContext ctx, PublicId contentId,
                                                                List<String> pendingEvictions) {
        Content content = load(contentId);
        ctx.tenant().requireSameTenant(content.tenantId());
        ViewerAccess viewer = ctx.viewerAccess(currentPolicy(content.tenantId()).policyVersion());
        AccessDecision own = access.canInteract(viewer, content, ContentInteractionAction.EDIT);
        if (!own.allowed()) {
            requireAllowed(access.canInteract(viewer, content, ContentInteractionAction.MODERATE),
                    "只有作者或版主可标记归还");
        }
        ContentStatus before = content.status();
        long expectedLock = content.lockVersion();
        content.resolveLostAndFound(ctx.actorId(), time);
        contents.update(content, expectedLock);
        syncAfterWrite(ctx, content, before, "失物招领标记归还", false, pendingEvictions);
        return resultOf(content, currentPolicy(content.tenantId()).policyVersion(), false);
    }

    // ------------------------------------------------------------------ 管理与审核

    /** 审核台查看全文的固定口径：进策略请求（ADMIN_REVIEW 必带审计理由），不重复落审计行——
     * 查看本身只是处置的前置，随后的治理动作才携带可追责理由并落 operation_audit。 */
    static final String REVIEW_VIEW_JUSTIFICATION = "管理端审核台查看全文（治理动作前置）";

    /**
     * 审核视角详情（论坛 P1-9 盲审收口）：走 {@code ADMIN_REVIEW} 用途的详情出口——
     * 管理员 + 校级作用域 + 审计理由三闸齐全才放行正文，其余读者照常按普通可见性判定。
     * 此前该出口无任何 REST 消费者，审核员只能看标题与计数就给通过/拒绝结论。
     */
    public ContentDetailView reviewDetail(ViewerAccess viewer, PublicId contentId) {
        return outlets.detail(viewer, contentId, AccessPurpose.ADMIN_REVIEW, REVIEW_VIEW_JUSTIFICATION);
    }

    /**
     * 治理视角读取原始内容（含真实 authorId）：仅供"揭示匿名作者"的审计动作使用。
     *
     * <p>闸与 {@link #moderate} 相同（版主/管理员 MODERATE 权限 + 治理租户范围），但不消费
     * 幂等键——本方法没有状态变更，PII 读取的追责由调用方落一条操作审计。
     */
    public GovernanceContent governanceContent(ViewerAccess viewer, PublicId contentId) {
        Content content = load(contentId);
        requireAllowed(access.canInteract(viewer, content, ContentInteractionAction.MODERATE),
                "该操作需要版主/管理员权限");
        if (!viewer.reviewScopeAllowed(content.tenantId())) {
            throw ErrorCode.TENANT_MISMATCH.of("目标内容不在当前治理范围内");
        }
        return new GovernanceContent(content.id(), content.authorId(), content.tenantId());
    }

    /** 治理视角的最小事实面：审核台揭示作者只需要内容/作者/租户三格，不外泄整条聚合。 */
    public record GovernanceContent(PublicId contentId, PublicId authorId, long tenantId) {
    }

    public ContentOperationResult moderate(CommandContext ctx, PublicId contentId, Moderation moderation,
                                           String reason) {
        List<String> pendingEvictions = new ArrayList<>();
        ContentOperationResult result = unitOfWork.inTransaction(() -> moderateInTx(ctx, contentId, moderation, reason, pendingEvictions));
        evictAfterCommit(pendingEvictions);
        return result;
    }

    private ContentOperationResult moderateInTx(CommandContext ctx, PublicId contentId, Moderation moderation,
                                           String reason, List<String> pendingEvictions) {
        if (reason == null || reason.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("管理动作必须记录理由，否则事件消费方无法解释状态来源");
        }
        Content content = load(contentId);
        ViewerAccess viewer = ctx.viewerAccess(currentPolicy(content.tenantId()).policyVersion());
        requireAllowed(access.canInteract(viewer, content, ContentInteractionAction.MODERATE),
                "该操作需要版主/管理员权限");
        // 权限通过后再卡租户：他校学生在上方 MODERATE 检查处即 ACCESS_DENIED；他校管理员过了权限闸，
        // 这里按 viewScope 判 TENANT_MISMATCH；平台管理员带 PLATFORM_SCOPE 可跨校治理。
        requireGovernanceTenant(ctx, content.tenantId());
        ContentStatus before = content.status();
        long expectedLock = content.lockVersion();
        switch (moderation) {
            case PIN -> content.pin(time);
            case UNPIN -> content.unpin(time);
            case COLLAPSE -> content.collapse(time);
            case EXPAND -> content.expand(time);
            case HIDE -> content.hide(time);
            case UNHIDE -> content.unhide(time, settings.get().reviewSla());
            case ARCHIVE -> content.archive(time);
            case FEATURED -> content.feature(time);
            case UNFEATURED -> content.unfeature(time);
        }
        contents.update(content, expectedLock);
        boolean statusChanged = before != content.status();
        syncAfterWrite(ctx, content, before, reason, statusChanged, pendingEvictions);
        // 管理动作触达作者（2026-11-01 PM 审查补链）：置顶/加精/折叠/隐藏/恢复五类会改变作者
        // 的作品状态或可见性，作者必须被告知（理由由 moderate() 的必填 reason 承载）。
        // 取消类（UNPIN/UNFEATURED/EXPAND）与 ARCHIVE 不触达：恢复原状/例行归档没有信息量。
        // 幂等在消费端：令牌 = 修订号+动作，同修订重放只落一条。
        switch (moderation) {
            case PIN, FEATURED, COLLAPSE, HIDE, UNHIDE -> emit(EventKind.CONTENT_MODERATED, content,
                    new ModeratedPayload(content.id().value(), content.revision(), moderation.name(),
                            reason, ctx.actorId().value(), time.now()), ctx.traceId());
            default -> { /* 见上：取消类不产生作者通知 */ }
        }
        return resultOf(content, currentPolicy(content.tenantId()).policyVersion(), false);
    }

    /** 审核结论：通过则发布，驳回回到草稿；两种结果都会失效缓存并重算索引。 */
    public ContentOperationResult review(CommandContext ctx, PublicId contentId, ContentCommands.Review review) {
        List<String> pendingEvictions = new ArrayList<>();
        ContentOperationResult result = unitOfWork.inTransaction(() -> reviewInTx(ctx, contentId, review, pendingEvictions));
        evictAfterCommit(pendingEvictions);
        return result;
    }

    private ContentOperationResult reviewInTx(CommandContext ctx, PublicId contentId, ContentCommands.Review review,
                                           List<String> pendingEvictions) {
        Content content = load(contentId);
        ViewerAccess viewer = ctx.viewerAccess(currentPolicy(content.tenantId()).policyVersion());
        requireAllowed(access.canInteract(viewer, content, ContentInteractionAction.MODERATE), "该操作需要审核权限");
        // 权限通过后再卡租户：他校学生在上方 MODERATE 检查处即 ACCESS_DENIED；他校管理员过了权限闸，
        // 这里按 viewScope 判 TENANT_MISMATCH；平台管理员带 PLATFORM_SCOPE 可跨校审核。
        requireGovernanceTenant(ctx, content.tenantId());
        SchoolAccessPolicy policy = currentPolicy(content.tenantId());
        ReviewRecord record = review.approved()
                ? ReviewRecord.approved(review.reviewerId(), time.now(), review.reason(), review.evidenceType(),
                policy.policyVersion())
                : ReviewRecord.rejected(review.reviewerId(), time.now(), review.reason(), review.evidenceType(),
                policy.policyVersion());
        ContentStatus before = content.status();
        long expectedLock = content.lockVersion();
        if (review.approved()) {
            content.approve(record, time);
        } else {
            content.reject(record, time);
        }
        contents.update(content, expectedLock);
        syncAfterWrite(ctx, content, before, review.reason(), true, pendingEvictions);
        // 审核结论计数：权限/CAS 冲突等"未下结论"路径在上面已抛错，不会走到这里。
        metrics.contentReview(review.approved() ? "approved" : "rejected");
        // 审核结果必须主动触达作者（此前只有作者中心里的状态，没有任何通知）；
        // 载荷不带作者 ID，消费端按 contentId 回查——匿名内容的真实作者不出事件总线。
        // notifyAuthor=false 时不发：管理员显式关闭由契约字段承载，不允许"收下但照发"。
        if (review.notifyAuthor()) {
            emit(EventKind.CONTENT_REVIEWED, content, new ReviewDecisionPayload(content.id().value(),
                    review.reviewerId().value(), review.approved(), review.reason(), content.revision(), time.now()),
                    ctx.traceId());
        }
        return resultOf(content, policy.policyVersion(), false);
    }

    // ------------------------------------------------------------------ 定时发布（过审持有模型）

    /**
     * 定时发布扫描的系统操作者：只出现在状态变更事件与缓存失效的"变更人"字段里，
     * 不参与任何访问判定（可见性结论全部来自策略快照与内容状态机）。
     */
    private static final PublicId SCHEDULED_PUBLISH_SYSTEM_ACTOR =
            PublicId.parse("01900000-0000-7000-8000-0000000000fe");

    /** 到期任务：调度器扫描面（跨租户），处理面见 {@link #applyScheduledPublish}。 */
    public record ScheduledPublishTask(PublicId contentId, long tenantId, java.time.Instant publishAt) {
    }

    /** 到期扫描（跨租户）：过审持有中且 publish_at 已到的内容，按 publish_at 升序限量。 */
    public List<ScheduledPublishTask> dueScheduledPublishes(int limit) {
        return contents.dueScheduledPublish(time.now(), limit).stream()
                .map(record -> new ScheduledPublishTask(record.id(), record.tenantId(), record.publishAt()))
                .toList();
    }

    /**
     * 定时发布到期整链（复核 + CAS + 索引/通知/缓存同步）一个工作单元。
     * 条件不满足（提前手动发布、驳回重提、人工已处理）时干净跳过返回空，
     * 绝不让调度器的迟到处理覆盖到新状态上（与交易超时扫描同口径）。
     */
    public java.util.Optional<Content> applyScheduledPublish(ScheduledPublishTask task, String traceId) {
        Objects.requireNonNull(task, "task");
        List<String> pendingEvictions = new ArrayList<>();
        java.util.Optional<Content> result = unitOfWork.inTransaction(() -> applyScheduledPublishInTx(task, traceId, pendingEvictions));
        evictAfterCommit(pendingEvictions);
        return result;
    }

    private java.util.Optional<Content> applyScheduledPublishInTx(ScheduledPublishTask task, String traceId,
                                                                  List<String> pendingEvictions) {
        Content content = load(task.contentId());
        if (content.tenantId() != task.tenantId()) {
            return java.util.Optional.empty();
        }
        ContentStatus before = content.status();
        long expectedLock = content.lockVersion();
        if (!content.scheduledPublishDue(time.now()) || !Objects.equals(content.publishAt(), task.publishAt())) {
            return java.util.Optional.empty();
        }
        CommandContext ctx;
        try {
            var author = scheduledAuthor == null ? scheduledAuthorFromPort(content)
                    : scheduledAuthor.apply(content.authorId(), content.tenantId());
            ctx = new CommandContext(author.actor(), author.verification(), author.verificationSchool(),
                    com.feige.v2.contracts.idempotency.IdempotencyKey.of("scheduled-publish-" + content.id().value()), traceId);
            activeAuthor(ctx);
            requirePostingEnabled();
            requireAnonymousPostingEnabled(content.visibility().anonymous());
            requireActiveBoard(ctx, content.boardId());
            requireVerifiedVisibility(ctx, content.visibility().visibility());
            requireStoredPostActions(ctx, content, null);
        } catch (V2Exception denied) {
            if (denied.httpStatus() >= 500 || denied.errorCode().retryable()) throw denied;
            content.returnScheduledPostToDraft(ReviewRecord.rejected(SCHEDULED_PUBLISH_SYSTEM_ACTOR,
                    time.now(), denied.detail(), ReviewRecord.EvidenceType.ACCESS_POLICY,
                    currentPolicy(content.tenantId()).policyVersion()), time);
            contents.update(content, expectedLock);
            pendingEvictions.addAll(contentEvictionKeys(content));
            emitStateChanged(content, before, content.status(), SCHEDULED_PUBLISH_SYSTEM_ACTOR, traceId, "定时发布资格复核未通过");
            return java.util.Optional.empty();
        }
        content.publishIfDue(time.now());
        contents.update(content, expectedLock);
        syncAfterWrite(ctx, content, before, "定时发布到期", false, pendingEvictions);
        return java.util.Optional.of(content);
    }

    private ScheduledAuthor scheduledAuthorFromPort(Content content) {
        var author = authors.findAuthor(content.authorId()).orElseThrow(() -> ErrorCode.ACCOUNT_DISABLED.of("作者账号已不可用"));
        return new ScheduledAuthor(ActiveTenant.of(content.tenantId(), content.authorId()), author.verification(),
                author.verification().verified() ? author.homeSchoolId() : null);
    }

    // ------------------------------------------------------------------ 列表（出口 2 的用例入口）

    public CursorPage<ContentListItem> profileFeed(ViewerAccess viewer, long tenantId, PublicId authorId,
                                                   String cursor, int limit) {
        return outlets.list(viewer, ContentListQuery.authorHome(tenantId,
                Objects.requireNonNull(authorId, "authorId"), cursor, settings.get().clampPageSize(limit)));
    }

    /**
     * 管理端用户时间线的帖子面（契约 {@code adminUserTimeline}）：按作者原生读、不做读者可见性
     * 过滤——审核视角要看到全部状态；架构门禁要求 web 层不直接触仓储，读路径由此出面。
     * limit 由调用方（控制器）先行收口，这里不叠加读者侧页长钳制。
     */
    public CursorPage<Content> adminAuthorTimeline(long tenantId, PublicId authorId, String cursor, int limit) {
        return contents.list(ContentListQuery.authorHome(tenantId,
                Objects.requireNonNull(authorId, "authorId"), cursor, limit));
    }

    /** 本人全文专用出口：可信租户与账号同时匹配；不可用资源统一404，避免枚举存在性。 */
    public ContentRecord myContent(long tenantId, PublicId authorId, PublicId contentId) {
        Objects.requireNonNull(authorId, "authorId");
        return contents.findRecordById(Objects.requireNonNull(contentId, "contentId"))
                .filter(record -> record.tenantId() == tenantId && record.authorId().equals(authorId))
                .filter(record -> record.status() != ContentStatus.DELETED)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("内容不存在"));
    }

    /**
     * 作者中心「我的帖子」：作者本人视角，含标题、正文摘要与审核结论（驳回原因）。
     *
     * <p>与 {@link #adminAuthorTimeline} 共用同一套 AUTHOR_HOME 候选，但返回 {@link ContentRecord}
     * ——内容聚合刻意不暴露正文，只有存储记录才有标题/正文/审核原因。DELETED 是软删终态，
     * 作者中心不再展示；其余状态（草稿/审核中/已发布/隐藏/归档）都要让作者看到。
     * 调用方必须传令牌里的 actorId，不能把 authorId 交给客户端。
     */
    public CursorPage<ContentRecord> myContents(long tenantId, PublicId authorId, String cursor, int limit) {
        Objects.requireNonNull(authorId, "authorId");
        int bounded = Math.min(Math.max(1, limit), 50);
        CursorPage<ContentRecord> page = contents.listRecords(ContentListQuery.authorHome(
                tenantId, authorId, cursor, bounded));
        return new CursorPage<>(page.items().stream()
                .filter(record -> record.status() != ContentStatus.DELETED)
                .toList(), page.nextCursor(), page.hasMore());
    }

    public CursorPage<ContentListItem> profileFeed(ViewerAccess viewer, long tenantId, PublicId authorId,
                                                   String cursor, int limit, ContentType kind) {
        return outlets.list(viewer, ContentListQuery.authorHome(tenantId,
                Objects.requireNonNull(authorId, "authorId"), cursor, settings.get().clampPageSize(limit), kind));
    }

    public CursorPage<ContentListItem> feed(ViewerAccess viewer, long tenantId, String cursor, int limit) {
        return outlets.list(viewer, ContentListQuery.feed(tenantId, cursor, settings.get().clampPageSize(limit)));
    }

    public CursorPage<ContentListItem> feed(ViewerAccess viewer, long tenantId, String cursor, int limit,
                                            ContentType kind) {
        return outlets.list(viewer, ContentListQuery.feed(tenantId, cursor, settings.get().clampPageSize(limit), kind));
    }

    /**
     * RECOMMEND 流（{@code GET /api/v2/feed?tab=RECOMMEND|SCHOOL}）：按设置中心
     * {@code feed.recommendMode} 路由——这是一个<b>真实生效</b>的开关（改设置即热切换）：
     * <ul>
     *   <li>{@code ON}：本校时间线（pinned 优先 + id 倒序）；个性化叠加的数据面重排为后续增量，
     *       当前与 OFF 同为时间线，但开关值经装配 Supplier 每次请求读取、非常量。</li>
     *   <li>{@code OFF}：纯时间线，显式关闭任何个性化叠加（与当前无个性化的数据面同形）。</li>
     *   <li>{@code COLD_START}：新账号无互动信号时回退到近 14 天热门流（热度分倒序），
     *       与 {@link #hotFeed} 同排序键，是该模式可观测的真实差异。</li>
     * </ul>
     */
    public CursorPage<ContentListItem> recommendFeed(ViewerAccess viewer, long tenantId, String cursor, int limit) {
        String mode = settings.get().recommendMode();
        if ("COLD_START".equals(mode)) {
            return hotFeed(viewer, tenantId, cursor, limit);
        }
        // ON / OFF 同为时间线：OFF 明确关闭个性化叠加位（当前数据面无个性化，故同形）。
        return feed(viewer, tenantId, cursor, limit);
    }

    /**
     * 学校热门流（{@code GET /api/v2/feed?tab=HOT}）：近 14 天已发布内容按实时互动热度分倒序。
     * 候选收窄与逐条策略判定与时间线同链——差别只在仓储排序键（热度分）与随项下发的 hotScore。
     */
    public CursorPage<ContentListItem> hotFeed(ViewerAccess viewer, long tenantId, String cursor, int limit) {
        return outlets.hotList(viewer, ContentListQuery.hot(tenantId, cursor, settings.get().clampPageSize(limit)));
    }

    public CursorPage<ContentListItem> followingFeed(ViewerAccess viewer, long tenantId, PublicId viewerId,
                                                     String cursor, int limit) {
        if (!viewer.actorId().equals(viewerId)) {
            throw ErrorCode.ACCESS_DENIED.of("following feed actor mismatch");
        }
        if (viewer.activeTenantId() != tenantId) {
            throw ErrorCode.TENANT_MISMATCH.of("following feed tenant mismatch");
        }
        return outlets.list(viewer, ContentListQuery.following(tenantId, viewerId, cursor,
                settings.get().clampPageSize(limit)));
    }

    /** 审核队列：必须带审计理由；非管理员拿到空页（候选被 canList 整条丢弃）。 */
    public CursorPage<ContentListItem> reviewQueue(ViewerAccess viewer, long tenantId, String cursor, int limit,
                                                   String reviewJustification) {
        ContentListQuery query = ContentListQuery.reviewQueue(tenantId, cursor, settings.get().clampPageSize(limit));
        CursorPage<Content> page = contents.list(query);
        ContentListAccess listAccess = access.canList(viewer,
                ContentListQueryContext.forReview(query, page.items(), reviewJustification));
        long policyVersion = currentPolicy(tenantId).policyVersion();
        List<ContentListItem> items = new ArrayList<>();
        for (Content content : listAccess.allowed()) {
            AccessDecision decision = listAccess.decisionOf(content.id());
            AuthorPresentation author = access.presentation(content.visibility(), decision, null);
            items.add(new ContentListItem(content.id(), content.type(), content.status(),
                    OutletProjection.project(ContentOutlet.DETAIL, decision,
                            content.summary(decision, settings.get().searchExcerptCodePoints()), author, policyVersion),
                    author, content.redactedTitle(decision), content.boardId(), content.createdAt(),
                    content.publishedAt(), content.pinned(), policyVersion, content.visibility().visibility(),
                    content.mediaRefs().stream().map(ref -> ref.mediaId().value()).toList(),
                    List.of(), null, null));
        }
        return new CursorPage<>(List.copyOf(items), page.nextCursor(), page.hasMore());
    }

    // 分享令牌全链已删除（论坛执行计划 D2 裁决）：签发/兑换/撤销零 REST/FE 调用，
    // 分享走微信原生 onShareAppMessage；令牌表（V6 share_grant）留库不 drop，将来
    // 需要"平台外分享"时连迁移一起重建。

    // ------------------------------------------------------------------ 策略变更（事件消费侧）

    /**
     * 学校策略版本变更后的失效与重算（单页；worker 按 nextCursor 驱动）。
     *
     * <p>可见性快照<b>不回写</b>：它记录"当时生效的策略版本"，改写历史会让审计无法复现。
     * 需要重算的是索引文档的 filter 字段与全部缓存投影；分享令牌一并作废——
     * 一条长有效期的链接不应跨越"学校突然开启认证"继续放行。
     */
    public PolicyChange handleAccessPolicyChange(long tenantId, long previousVersion, long newVersion,
                                                 String cursor, int limit) {
        PolicyChange change = unitOfWork.inTransaction(
                () -> handleAccessPolicyChangeInTx(tenantId, previousVersion, newVersion, cursor, limit));
        // 提交后再失效：事务内失效会让并发读者把尚未提交的旧快照重新写回缓存。
        access.invalidatePolicy(tenantId);
        return change;
    }

    private PolicyChange handleAccessPolicyChangeInTx(long tenantId, long previousVersion, long newVersion,
                                                 String cursor, int limit) {
        if (newVersion <= previousVersion) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "策略版本必须递增");
        }
        CursorPage<Content> stale = contents.listStalePolicyVersion(tenantId, newVersion, cursor,
                settings.get().clampPageSize(limit));
        List<PublicId> contentIds = stale.items().stream().map(Content::id).toList();
        List<PublicId> exposedAuthorIds = stale.items().stream()
                .map(content -> content.visibility().exposedAuthorId()).distinct().toList();
        List<String> evicted = keys.policyChangeKeys(tenantId, previousVersion, contentIds, exposedAuthorIds);
        cache.evict(evicted);
        List<PublicId> reindexed = new ArrayList<>();
        for (Content content : stale.items()) {
            emitSearchUpsert(content, null);
            reindexed.add(content.id());
        }
        return new PolicyChange(tenantId, previousVersion, newVersion, evicted.size(), reindexed,
                stale.nextCursor(), stale.hasMore());
    }

    /**
     * 读者认证状态变化后的定向失效（消费 {@code studentVerification.changed}）。
     *
     * @param previousClass                变化<b>前</b>的读者类别，决定哪些 key 里可能存着旧的高光投影
     * @param previouslyReadableContentIds 该读者此前有权读取的内容
     */
    public List<String> invalidateForViewer(long tenantId, PublicId viewerId, ViewerClass previousClass,
                                            List<PublicId> previouslyReadableContentIds) {
        long policyVersion = currentPolicy(tenantId).policyVersion();
        List<String> evicted = keys.viewerVerificationChangeKeys(tenantId, policyVersion, viewerId, previousClass,
                previouslyReadableContentIds);
        cache.evict(evicted);
        return evicted;
    }

    /** @param evictedKeys 已提交的失效 key 数量；nextCursor 供 worker 继续分页 */
    public record PolicyChange(long tenantId, long previousVersion, long newVersion, int evictedKeys,
                               List<PublicId> reindexedContentIds, String nextCursor, boolean hasMore) {

        public PolicyChange {
            reindexedContentIds = reindexedContentIds == null ? List.of() : List.copyOf(reindexedContentIds);
        }
    }

    // ------------------------------------------------------------------ 内部

    private ContentVisibilitySnapshot snapshotFor(PublicId contentId, CommandContext ctx, boolean anonymous,
                                                 ContentVisibilitySnapshot.Visibility visibility,
                                                 SchoolAccessPolicy policy) {
        // 认证学校取命令上下文（服务端签发）；作者事后掉认证不会改写这里。
        Long verificationSchool = ctx.verification().verified() ? ctx.verificationSchoolId() : null;
        // 别名一律预生成：作者之后在编辑里开启匿名时无需重新签发身份，也保证缓存 key 稳定。
        // 别名掺入帖级作用域（G6 防跨帖关联，V138）：同一用户跨帖 authorId 不同。
        PublicId pseudonym = authors.pseudonymForScope(ctx.actorId(), ctx.tenantId(), contentId);
        return new ContentVisibilitySnapshot(contentId, ctx.tenantId(), ctx.actorId(), ctx.verification(),
                verificationSchool, anonymous, pseudonym, visibility, policy.policyVersion());
    }

    private void activeAuthor(CommandContext ctx) {
        AuthorSnapshot author = authors.findAuthor(ctx.actorId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("作者不存在: " + ctx.actorId()));
        if (!author.active()) {
            throw new V2Exception(ErrorCode.ACCOUNT_DISABLED, "账号已停用，不能发布内容");
        }
        if (author.mutedNow(time.now())) {
            throw new V2Exception(ErrorCode.ACCOUNT_MUTED, author.mutedMessage(time.now()));
        }
        // 写入只允许落在自己学校（平台管理员除外）：内容学校一旦写错，策略就会用错闸门。
        if (!ctx.administrative() && author.homeSchoolId() != null && author.homeSchoolId() != ctx.tenantId()) {
            throw new V2Exception(ErrorCode.TENANT_MISMATCH, "账号归属学校与当前安全租户不一致");
        }
    }

    private SchoolAccessPolicy currentPolicy(long tenantId) {
        return policyRepository.currentPolicy(tenantId, time.now());
    }

    private Content load(PublicId contentId) {
        return contents.findById(contentId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("内容不存在: " + contentId));
    }

    private void requireAllowed(AccessDecision decision, String detail) {
        if (decision == null || !decision.allowed()) {
            throw new V2Exception(decision == null ? ErrorCode.ACCESS_DENIED : decision.errorCodeOrDefault(), detail);
        }
    }

    /**
     * 治理写（删除/置顶/折叠/隐藏/审核）的租户闸：权限已通过后调用。
     *
     * <p>与作者型写路径的 {@code requireSameTenant} 区别：治理动作允许带 {@code PLATFORM_SCOPE}
     * 的平台管理员跨校处置，但他校普通管理员（无 viewScope）仍须 TENANT_MISMATCH。他校学生
     * 在此之前已被 MODERATE 权限检查挡成 ACCESS_DENIED。
     */
    private void requireGovernanceTenant(CommandContext ctx, long tenantId) {
        if (tenantId != ctx.tenantId() && !ctx.tenant().viewScopeAllowed(tenantId)) {
            throw new V2Exception(ErrorCode.TENANT_MISMATCH,
                    "目标记录租户 " + tenantId + " 与当前租户 " + ctx.tenantId() + " 不一致");
        }
    }

    /**
     * 写后副作用：失效缓存 → 同步索引 → 发布事件。
     *
     * <p>顺序不能颠倒：先失效缓存，"事件消费与读取并发"的窗口里最多是多算一次，不会读到旧投影。
     *
     * @param before               迁移前状态，{@code null} 表示首次落库
     * @param announceIndexRemoval 内容退出索引时是否显式发删除事件（首次提交的内容不需要）
     */
    private void syncAfterWrite(CommandContext ctx, Content content, ContentStatus before, String reason,
                                boolean announceIndexRemoval, List<String> pendingEvictions) {
        // P2-6：不再就地失效——事务内失效会让并发读者把未提交旧快照回写缓存（与
        // handleAccessPolicyChange 的"提交后再失效"同口径）。key 集登记进收集器，
        // 由各用例公共入口在事务返回（=提交）后统一执行 evictAfterCommit。
        pendingEvictions.addAll(contentEvictionKeys(content));
        boolean becamePublished = before == null || !before.published();
        if (content.status().indexable()) {
            emitSearchUpsert(content, ctx.traceId());
            if (becamePublished) {
                emit(EventKind.CONTENT_PUBLISHED, content, new PublishedPayload(content.id().value(),
                        content.tenantId(), content.visibility().exposedAuthorId().value(), content.type().name(),
                        content.revision(), currentPolicy(content.tenantId()).policyVersion(), ctx.traceId()),
                        ctx.traceId());
                mirrorNotification(content);
                // 机审自动发布（含定时帖到点发布）同样要给作者一条"审核通过"结论：
                // 人工审核走 reviewInTx 自己的发出点，这里只补机器结论，避免两条通知。
                if (content.machineDecision() == MachineDecision.PASS) {
                    emit(EventKind.CONTENT_REVIEWED, content, new ReviewDecisionPayload(content.id().value(),
                            MACHINE_REVIEW_SYSTEM_ACTOR.value(), true,
                            "机审通过（自动发布）", content.revision(), time.now()), ctx.traceId());
                }
            }
        } else if (announceIndexRemoval) {
            emitSearchDelete(content, ctx.traceId());
        }
        emitStateChanged(content, before, content.status(), ctx.actorId(), ctx.traceId(), reason);
    }

    /**
     * 通知镜像：预览文本按"最严格的公开读者"（未登录访客）生成。
     *
     * <p>通知收件人各自权限不同，正文必须在投递时按收件人重新解析
     * （{@code ContentOutletService#notificationBody}），镜像里只允许出现所有人都能看到的那份文本。
     */
    private void mirrorNotification(Content content) {
        long policyVersion = currentPolicy(content.tenantId()).policyVersion();
        AccessDecision strictest = access.canRead(
                ViewerAccess.anonymous(content.tenantId(), policyVersion), content, AccessPurpose.USER_READ, null);
        notifications.mirror(new NotificationMirrorPort.MirroredContent(content.id(), content.tenantId(),
                policyVersion, content.visibility().exposedAuthorId(), content.status().name(),
                content.summary(strictest, settings.get().searchExcerptCodePoints()), time.now()));
    }

    /**
     * 没有材料就不要惊动媒体子系统。
     *
     * <p>文本帖、纯转发、失物招领的 {@code media()} 是空表；此时对象存储既没有被用到的东西，
     * 就不该因为"这个环境没接 OSS"而让发布/编辑/删除整条路径 503。
     * 拒绝式的 {@code UnconfiguredMediaAccessAdapter} 守的是"要用材料却没有材料能力"，
     * 不是"根本不用材料"——把两者混为一谈会让校园主场景（发一条文字动态）依赖一个它不需要的中间件。
     */
    private void requireUsable(long tenantId, PublicId actorId, List<MediaRef> refs) {
        if (!refs.isEmpty()) {
            media.requireUsable(tenantId, actorId, refs);
        }
    }

    private void releaseMedia(long tenantId, PublicId actorId, List<MediaRef> refs) {
        if (!refs.isEmpty()) {
            media.release(tenantId, actorId, refs);
        }
    }

    /**
     * 删帖级联退休（D5：进入回收期，不是销毁）。空媒体表不触碰端口——文字帖不该因为
     * 这个环境没接媒体上下文就删不掉。
     *
     * <p><b>尽力而为</b>：退休失败只留 WARN，不让它把已成立的删除整体带回。判据是"这张图的
     * 字节什么时候开始计时回收"，而用户的删除事实已经落库；把它和媒体侧的引用清点绑在
     * 一起，等于让内容可用性依赖一张二手图/证据表的扫描。留在原位的媒体此后没有任何自动出口
     * （媒体上下文目前没有面向用户的删除入口，见台账 P1-13 未闭部分），只能由后续卡收口。
     * 照 {@code MediaApplicationService} 里 EXIF 剥离旧对象删除失败"留待回收"的同一先例。
     */
    private void retireMediaAfterDeletion(Content content) {
        List<MediaRef> refs = content.mediaRefs();
        if (refs.isEmpty()) {
            return;
        }
        try {
            media.retireAfterContentDeletion(content.tenantId(), content.id(), refs);
        } catch (RuntimeException ex) {
            LOG.warn("删帖后媒体退休未执行（媒体仍在原位）: contentId={} tenantId={} refs={}",
                    content.id(), content.tenantId(), refs.size(), ex);
        }
    }

    /** P2-6：内容投影失效键集登记（不执行）——提交后由各用例公共入口统一 evict。 */
    private List<String> contentEvictionKeys(Content content) {
        return keys.policyChangeKeys(content.tenantId(),
                currentPolicy(content.tenantId()).policyVersion(), List.of(content.id()),
                List.of(content.visibility().exposedAuthorId()));
    }

    /** P2-6：提交后失效——只应在 unitOfWork.inTransaction 正常返回（=已提交）后调用。 */
    private void evictAfterCommit(List<String> keysToEvict) {
        if (!keysToEvict.isEmpty()) {
            cache.evict(keysToEvict);
        }
    }

    private void emitSearchUpsert(Content content, String traceId) {
        // 先落镜像（检索事实源，与业务同事务），再投递索引收敛事件；事件负载复用同一份文档，
        // 不再二次加载。此前只发事件、无人写镜像，ES 未接入的部署形态里搜索永远 200+空列表。
        SearchableContent document = outlets.indexDocument(content.id());
        outlets.indexMirrorUpsert(document);
        emit(EventKind.SEARCH_INDEX_UPSERT, content, document, traceId);
    }

    private void emitSearchDelete(Content content, String traceId) {
        // 与 upsert 对称：镜像先摘除（召回侧立刻不可见），再投递收敛事件。
        outlets.indexMirrorDelete(content.id());
        emit(EventKind.SEARCH_INDEX_DELETE, content, new IndexDeletePayload(content.id().value(), content.tenantId(),
                currentPolicy(content.tenantId()).policyVersion()), traceId);
    }

    private void emitStateChanged(Content content, ContentStatus from, ContentStatus to, PublicId actorId,
                                  String traceId, String reason) {
        emit(EventKind.CONTENT_STATE_CHANGED, content, new StateChangedPayload(content.id().value(),
                content.tenantId(), from == null ? "NEW" : from.name(), to.name(), content.revision(),
                currentPolicy(content.tenantId()).policyVersion(),
                publicActorFor(content, actorId), reason), traceId);
    }

    /**
     * 事件里的操作者标识必须是"公开身份"：匿名作者以自己的账号触发状态变更时，
     * 真实 userId 一旦进入扇出事件，所有下游读模型与通知都会永久带上它。
     * 审核人（非作者）的身份不属于同一人，保持原样以便追责。
     */
    private static String publicActorFor(Content content, PublicId actorId) {
        if (actorId == null) {
            return null;
        }
        if (content.visibility().anonymous() && actorId.equals(content.authorId())) {
            return content.visibility().authorPseudonymId().value();
        }
        return actorId.value();
    }

    private void emit(EventKind kind, Content content, Object payload, String traceId) {
        events.publish(DomainEventEnvelope.of(kind, PublicId.random().value(), content.id().value(),
                content.tenantId(), time.now(), traceId, payload));
    }

    private ContentOperationResult resultOf(Content content, long policyVersion, boolean replay) {
        return new ContentOperationResult(content.id(), content.status(), content.revision(), policyVersion,
                content.type().requiresReview() && !content.status().published(), replay,
                keys.detailKeyPattern(content.tenantId(), policyVersion, content.id()));
    }

    private ContentOperationResult replayOf(String scope, CommandContext ctx, boolean authorOwned) {
        Optional<String> existing = idempotency.existingResult(scope);
        if (existing.isEmpty()) {
            return null;
        }
        Content content = load(PublicId.parse(existing.get()));
        if (authorOwned && !content.authorId().equals(ctx.actorId())) {
            // 幂等键作用域已含 actorId；治理删除等"操作者≠作者"的用例传 authorOwned=false——
            // 重放校验认作用域占有者，不再拿"内容作者"当判据（P2-8：版主删除重放此前必失败）。
            throw new V2Exception(ErrorCode.IDEMPOTENT_KEY_REUSED, "幂等键复用于不同资源");
        }
        return resultOf(content, currentPolicy(content.tenantId()).policyVersion(), true);
    }

    /**
     * P2-7 REPLAY 竞态收口：existingResult 读空后、start 前对方 complete 的窗口里，start 会
     * 返回 REPLAY——此时按已存结果重放返回，绝不落入业务执行段（旧实现此处会重复发帖/转发/
     * 编辑）。重放读取仍为空（理论不可达）时响亮失败而不是静默重复执行。
     */
    private ContentOperationResult replayOnRace(String scope, CommandContext ctx, boolean authorOwned) {
        ContentOperationResult replayed = replayOf(scope, ctx, authorOwned);
        if (replayed != null) {
            return replayed;
        }
        throw ErrorCode.IDEMPOTENT_REPLAY.of("幂等键已由先前请求完成，重放读取失败");
    }

    public record PublishedPayload(String contentId, long tenantId, String exposedAuthorId, String contentType,
                                   long revision, long policyVersion, String traceId) {
    }

    public record StateChangedPayload(String contentId, long tenantId, String fromStatus, String toStatus,
                                      long revision, long policyVersion, String actorId, String reason) {
    }

    /** 审核结论事件：只给结论与原因，身份由消费端按 contentId 回查（匿名作者不出总线）。 */
    public record ReviewDecisionPayload(String contentId, String reviewerId, boolean approved,
                                        String reason, long revision, Instant decidedAt) {
    }

    /**
     * 管理动作事件载荷：动作/理由/操作者 + 修订号。身份（作者）由消费端按 contentId 回查——
     * 与审核结论事件同一口径，匿名内容的真实作者不出事件总线。
     */
    public record ModeratedPayload(String contentId, long revision, String moderation,
                                   String reason, String moderatorId, Instant occurredAt) {
    }

    public record IndexDeletePayload(String contentId, long tenantId, long policyVersion) {
    }
}
