package com.feige.v2.content.application;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.content.domain.AccessPolicyEngine;
import com.feige.v2.content.domain.AccessPolicyRequest;
import com.feige.v2.content.domain.AccessPurpose;
import com.feige.v2.content.domain.Content;
import com.feige.v2.content.domain.ContentInteractionAction;
import com.feige.v2.content.domain.ContentListQuery;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.content.domain.SchoolAccessPolicy;
import com.feige.v2.content.port.AccessPolicyRepository;
import com.feige.v2.content.port.AuthorQueryPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 内容访问策略：全系统<b>唯一</b>的"能不能看这段字节"决策入口。
 *
 * <p>详情、列表、搜索摘要、分享、评论列表、通知正文、WS 正文、AI 摘要八个出口都必须经由此类，
 * 任何新出口接入时的检查项只有一条：是否调用了这里的某个方法。
 *
 * <p>判定输入只有服务端组装的 {@link ViewerAccess} + {@link ContentVisibilitySnapshot}
 * + 学校 {@link SchoolAccessPolicy}；请求体里的同名字段一律不参与（适配器层不得把它们透传进来）。
 */
public final class ContentAccessPolicy {

    /** 与 {@code AuthorSnapshot.masked} 保持一致的脱敏展示名。 */
    public static final String MASKED_AUTHOR_HANDLE = "认证用户";

    /**
     * 策略快照缓存 TTL：策略变更有 {@code accessPolicy.changed} 事件驱动的显式失效，
     * TTL 只是"事件丢失/实例离线"时的兜底上界。取 5s 而不是分钟级：收紧策略的生效延迟
     * 也是安全边界的一部分。
     */
    private static final Duration POLICY_CACHE_TTL = Duration.ofSeconds(5);

    private final AccessPolicyRepository policyRepository;
    private final AuthorQueryPort authorPort;
    private final AccessPolicyEngine engine;
    private final TimeProvider time;
    private final Map<Long, CachedPolicy> policyCache = new ConcurrentHashMap<>();
    private V2Metrics metrics = V2Metrics.noop();

    public ContentAccessPolicy(AccessPolicyRepository policyRepository, AuthorQueryPort authorPort,
                               AccessPolicyEngine engine, TimeProvider time) {
        this.policyRepository = Objects.requireNonNull(policyRepository, "policyRepository");
        this.authorPort = Objects.requireNonNull(authorPort, "authorPort");
        this.engine = Objects.requireNonNull(engine, "engine");
        this.time = Objects.requireNonNull(time, "time");
    }

    public void setMetrics(V2Metrics metrics) {
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    /** 策略变更事件提前淘汰本副本的快照。 */
    public void invalidatePolicy(long tenantId) {
        policyCache.remove(tenantId);
    }

    // ------------------------------------------------------------------ 读取

    public AccessDecision canRead(ViewerAccess viewer, ContentVisibilitySnapshot snapshot) {
        return canRead(viewer, snapshot, AccessPurpose.USER_READ, null);
    }

    public AccessDecision canRead(ViewerAccess viewer, ContentVisibilitySnapshot snapshot,
                                  AccessPurpose purpose, String reviewJustification) {
        Objects.requireNonNull(viewer, "viewer");
        Objects.requireNonNull(snapshot, "snapshot");
        return engine.decide(newRequest(viewer, snapshot, purpose, reviewJustification));
    }

    /** 带聚合的读取：额外执行状态闸门（草稿/审核中/已隐藏/已删除不得当作公开内容）。 */
    public AccessDecision canRead(ViewerAccess viewer, Content content,
                                  AccessPurpose purpose, String reviewJustification) {
        Objects.requireNonNull(content, "content");
        Optional<AccessDecision> blocked = statusGate(viewer, content, purpose);
        if (blocked.isPresent()) {
            return blocked.get();
        }
        return canRead(viewer, content.visibility(), purpose, reviewJustification);
    }

    // ------------------------------------------------------------------ 列表

    public ContentListAccess canList(ViewerAccess viewer, ContentListQueryContext context) {
        Objects.requireNonNull(context, "context");
        Map<PublicId, AccessDecision> decisions = new LinkedHashMap<>();
        for (Content candidate : context.candidates()) {
            if (context.query().scope() == ContentListQuery.Scope.REVIEW_QUEUE) {
                // 审核队列走审核视角：必须管理员 + 审计理由 + 校级作用域，缺一即回落到普通读取判定并被拒。
                decisions.put(candidate.id(),
                        canRead(viewer, candidate, AccessPurpose.ADMIN_REVIEW, context.reviewJustification()));
                continue;
            }
            decisions.put(candidate.id(), canRead(viewer, candidate, AccessPurpose.USER_READ, null));
        }
        return ContentListAccess.of(context.candidates(), decisions);
    }

    // ------------------------------------------------------------------ 交互

    public AccessDecision canInteract(ViewerAccess viewer, ContentVisibilitySnapshot snapshot,
                                      ContentInteractionAction action) {
        return engine.decideInteraction(newRequest(viewer, snapshot, AccessPurpose.USER_READ, null), action);
    }

    public AccessDecision canInteract(ViewerAccess viewer, Content content, ContentInteractionAction action) {
        Objects.requireNonNull(content, "content");
        if (action == ContentInteractionAction.MODERATE) {
            // 管理动作不需要"能读正文"，只需要校级作用域正确，因此单独判定。
            return moderationDecision(viewer, content);
        }
        Optional<AccessDecision> blocked = statusGate(viewer, content, AccessPurpose.USER_READ);
        if (blocked.isPresent()) {
            return blocked.get();
        }
        return engine.decideInteraction(newRequest(viewer, content.visibility(), AccessPurpose.USER_READ, null), action);
    }

    // ------------------------------------------------------------------ 脱敏

    public AuthorPresentation mask(ContentVisibilitySnapshot snapshot, ViewerAccess viewer, String authorHandle) {
        AccessDecision decision = canRead(viewer, snapshot);
        return presentation(snapshot, decision, authorHandle);
    }

    public AuthorPresentation mask(Content content, ViewerAccess viewer, String authorHandle) {
        AccessDecision decision = canRead(viewer, content, AccessPurpose.USER_READ, null);
        return presentation(content.visibility(), decision, authorHandle);
    }

    /** 放行但要求脱敏（匿名内容）时也必须走别名，绝不能"允许读=返回真实 ID"。 */
    public AuthorPresentation presentation(ContentVisibilitySnapshot snapshot, AccessDecision decision,
                                          String authorHandle) {
        if (decision == null || !decision.allowed()) {
            return AuthorPresentation.undisclosed();
        }
        if (snapshot.anonymous() || decision.maskAuthor()) {
            return AuthorPresentation.of(snapshot.authorPseudonymId(), MASKED_AUTHOR_HANDLE, true,
                    snapshot.authorVerification());
        }
        return AuthorPresentation.of(snapshot.authorId(), authorHandle, false, snapshot.authorVerification());
    }

    // ------------------------------------------------------------------ 策略版本

    public SchoolAccessPolicy policyOf(long tenantId) {
        return refreshPolicy(tenantId, time.now());
    }

    public SchoolAccessPolicy policyOf(long tenantId, ViewerAccess viewer) {
        Instant now = time.now();
        CachedPolicy cached = policyCache.get(tenantId);
        if (cached != null && !cached.expired(now) && viewer.activeTenantId() == tenantId
                && cached.policy().sameVersionAs(viewer.policyVersion())) {
            metrics.accessPolicyCache("hit");
            return cached.policy();
        }
        return refreshPolicy(tenantId, now);
    }

    private SchoolAccessPolicy refreshPolicy(long tenantId, Instant now) {
        metrics.accessPolicyCache("miss");
        SchoolAccessPolicy fresh = policyRepository.currentPolicy(tenantId, now);
        return policyCache.compute(tenantId, (id, previous) ->
                previous != null && previous.policy().policyVersion() > fresh.policyVersion()
                        ? previous : new CachedPolicy(fresh, now)).policy();
    }

    private record CachedPolicy(SchoolAccessPolicy policy, Instant loadedAt) {

        boolean expired(Instant now) {
            return Duration.between(loadedAt, now).compareTo(POLICY_CACHE_TTL) >= 0;
        }
    }

    /**
     * 快照冻结的是写入当时的策略版本；版本漂移意味着索引/缓存需要重算，
     * 但<b>不</b>意味着可以用新版本回写快照（历史口径必须可复现）。
     */
    public boolean needsRecompute(ContentVisibilitySnapshot snapshot) {
        return !policyOf(snapshot.contentSchoolId()).sameVersionAs(snapshot.policyVersion());
    }

    // ------------------------------------------------------------------ 内部

    private AccessPolicyRequest newRequest(ViewerAccess viewer, ContentVisibilitySnapshot snapshot,
                                           AccessPurpose purpose, String reviewJustification) {
        SchoolAccessPolicy policy = policyOf(snapshot.contentSchoolId(), viewer);
        return new AccessPolicyRequest(policy, viewer, snapshot, purpose, reviewJustification,
                relationshipExists(viewer, snapshot));
    }

    /** FRIENDS_ONLY 的关系事实由服务端查询，绝不接受客户端提交的"我们是好友"。 */
    private boolean relationshipExists(ViewerAccess viewer, ContentVisibilitySnapshot snapshot) {
        if (snapshot.visibility() != ContentVisibilitySnapshot.Visibility.FRIENDS_ONLY) {
            return false;
        }
        if (viewer.anonymous()) {
            return false;
        }
        return authorPort.connected(viewer.actorId(), snapshot.authorId());
    }

    private Optional<AccessDecision> statusGate(ViewerAccess viewer, Content content, AccessPurpose purpose) {
        ContentStatus status = content.status();
        if (status.deleted()) {
            // 审核视角仍可追溯已删内容；用户侧统一按" gone"处理。
            return purpose == AccessPurpose.ADMIN_REVIEW && viewer.reviewScopeAllowed(content.tenantId())
                    ? Optional.empty()
                    : Optional.of(AccessDecision.deny(ErrorCode.CONTENT_DELETED));
        }
        if (status.published()) {
            return Optional.empty();
        }
        if ((purpose == AccessPurpose.ADMIN_REVIEW && viewer.reviewScopeAllowed(content.tenantId()))
                || requestIsAuthor(viewer, content)) {
            return Optional.empty();
        }
        return Optional.of(AccessDecision.deny(ErrorCode.CONTENT_VISIBILITY_DENIED));
    }

    private AccessDecision moderationDecision(ViewerAccess viewer, Content content) {
        if (!viewer.administrative()) {
            return AccessDecision.deny(ErrorCode.ACCESS_DENIED);
        }
        if (viewer.reviewScopeAllowed(content.tenantId())) {
            return AccessDecision.allow();
        }
        return AccessDecision.deny(ErrorCode.TENANT_MISMATCH);
    }

    private boolean requestIsAuthor(ViewerAccess viewer, Content content) {
        return !viewer.anonymous() && viewer.actorId().equals(content.authorId());
    }

    /** 供列表出口复用：把允许的候选按原顺序映射成公开标识。 */
    public List<PublicId> allowedIds(ContentListAccess access) {
        return access.allowed().stream().map(Content::id).toList();
    }
}
