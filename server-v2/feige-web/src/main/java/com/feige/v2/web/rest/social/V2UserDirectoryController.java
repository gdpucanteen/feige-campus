package com.feige.v2.web.rest.social;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.application.ReportApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.domain.Report;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.port.SocialActorQueryPort;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户目录（契约 {@code searchUsers}，GET /api/v2/users）：新消息发起页按昵称前缀选人。
 *
 * <p>只读、本校、ACTIVE、排除本人；命中即公开昵称（display_name），不携带真实身份之外的任何事实。
 * 搜索没有可泄漏的隐私面（昵称本来就在关注列表/内容署名等出口公开），因此不挂隐私端口；
 * 私信准入仍在建会话时强制（{@code open} 的 requireDirectMessageAllowed），搜到 ≠ 能发。
 */
@RestController
@RequestMapping("/api/v2")
public class V2UserDirectoryController {

    private final SocialActorQueryPort actors;
    private final com.feige.v2.social.application.UserBlockApplicationService blocks;
    private final com.feige.v2.contracts.access.ActionDecisionPort actions;
    private final ReportApplicationService reports;
    private final com.feige.v2.identity.application.StudentVerificationApplicationService profiles;

    public V2UserDirectoryController(SocialActorQueryPort actors, ReportApplicationService reports,
                                     com.feige.v2.identity.application.StudentVerificationApplicationService profiles,
                                     com.feige.v2.contracts.access.ActionDecisionPort actions,
                                     com.feige.v2.social.application.UserBlockApplicationService blocks) {
        this.blocks = blocks;
        this.actions = actions;
        this.actors = actors;
        this.reports = reports;
        this.profiles = profiles;
    }

    @GetMapping("/users")
    public UserSummaryListResponse search(@RequestParam String query,
                                          @RequestParam(required = false) String cursor,
                                          @RequestParam(defaultValue = "20") int limit,
                                          HttpServletRequest request) {
        var actor = V2Requests.tenant(request);
        String prefix = query == null ? "" : query.strip();
        actions.require(actor, null, null, com.feige.v2.contracts.access.BusinessAction.DIRECTORY_SEARCH);
        if (prefix.isEmpty() || prefix.length() > 64) {
            throw ErrorCode.VALIDATION_FAILED.of("搜索前缀长度必须在 1~64 之间");
        }
        int bounded = Math.min(Math.max(1, limit), 100);
        CursorPage<AuthorSnapshot> page = actors.searchByDisplayName(actor.tenantId(), prefix,
                actor.actorId(), blankToNull(cursor), bounded);
        return new UserSummaryListResponse(page.items().stream()
                .map(snapshot -> new UserSummaryView(snapshot.authorId().value(), snapshot.handle())).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 契约 {@code reportUser}（POST /users/{id}/reports）：用户举报。
     *
     * <p>受理、去重、阈值折叠由 {@code ReportApplicationService.file} 完成（USER 目标的
     * "看得见目标"判定 = 目标真实存在）；reason 词汇差与内容举报同一张映射表
     * （ADVERTISEMENT→SPAM，PORN/VIOLENCE/POLITICAL→ILLEGAL）。
     */
    @PostMapping("/users/{id}/reports")
    @ResponseStatus(HttpStatus.CREATED)
    public ReportReceiptView reportUser(@PathVariable String id,
                                        @RequestBody @Valid ReportCreateRequest body,
                                        HttpServletRequest request) {
        var actor = V2Requests.tenant(request);
        var key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("举报必须携带 Idempotency-Key 头");
        }
        PublicId targetId = requireUserId(id);
        var snapshot = profiles.snapshotFor(actor.actorId(), actor.tenantId());
        SocialCommandContext ctx = new SocialCommandContext(actor, snapshot.status(),
                snapshot.verificationSchoolId(), key, snapshot.policyVersion(), TraceIdFilter.of(request));
        Report filed = reports.file(ctx, targetId, ReactionTargetType.USER, reasonOf(body.reason()),
                body.detail()).report();
        return new ReportReceiptView(filed.reportId().value(), statusOf(filed.status()), filed.createdAt());
    }

    /**
     * 契约 {@code getPublicUserProfile}（GET /users/{id}/profile）：读者视角的公开主页资料。
     *
     * <p>只回昵称、认证态、账号是否可用；不复用管理端档案，也不把手机号/学号/学校 ID 带出去。
     * 目标不存在、已注销或跨校统一 404：跨校若回 403 会暴露“这个 ID 在别校存在”。
     */
    @GetMapping("/users/{id}/profile")
    public PublicUserProfileView profile(@PathVariable String id, HttpServletRequest request) {
        var actor = V2Requests.tenant(request);
        PublicId targetId = requireUserId(id);
        actions.require(actor, targetId, null, com.feige.v2.contracts.access.BusinessAction.PROFILE_PUBLIC_READ);
        if (blocks.blockedBetween(actor.tenantId(), actor.actorId(), targetId)) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("用户不存在");
        }
        AuthorSnapshot snapshot = actors.findActor(targetId)
                .filter(target -> target.homeSchoolId() != null
                        && target.homeSchoolId().longValue() == actor.tenantId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("用户不存在"));
        return new PublicUserProfileView(snapshot.authorId().value(), snapshot.handle(),
                snapshot.verification().name(),
                snapshot.verification() == VerificationStatus.VERIFIED,
                snapshot.disabled());
    }

    /** 契约 {@code UserSummaryListResponse}。 */
    public record UserSummaryListResponse(List<UserSummaryView> items, String nextCursor, boolean hasMore) {
    }

    /** 契约 {@code UserSummary}。 */
    public record UserSummaryView(String userId, String handle) {
    }

    /** 契约 {@code PublicUserProfile}。 */
    public record PublicUserProfileView(String userId, String handle, String verification,
                                        boolean verified, boolean disabled) {
    }

    /** 契约 {@code ReportCreateRequest}（与内容举报同一取值域）。 */
    public record ReportCreateRequest(@NotNull ReportReason reason, @Size(max = 1_000) String detail) {
    }

    /** 契约 {@code ReportCreateRequest.reason} 的取值集合。 */
    public enum ReportReason {
        PORN, VIOLENCE, POLITICAL, ADVERTISEMENT, HARASSMENT, PRIVACY_LEAK, FRAUD, OTHER
    }

    /** 契约 {@code ReportReceipt}。 */
    public record ReportReceiptView(String reportId, String status, Instant createdAt) {
    }

    /** 契约举报理由 → 领域理由（与内容举报同一映射口径）。 */
    private static Report.Reason reasonOf(ReportReason reason) {
        return switch (reason) {
            case ADVERTISEMENT -> Report.Reason.SPAM;
            case HARASSMENT -> Report.Reason.HARASSMENT;
            case PRIVACY_LEAK -> Report.Reason.PRIVACY_LEAK;
            case FRAUD -> Report.Reason.FRAUD;
            case OTHER -> Report.Reason.OTHER;
            case PORN, VIOLENCE, POLITICAL -> Report.Reason.ILLEGAL;
        };
    }

    /** 领域举报状态 → 契约 {@code ReportReceipt.status}（PENDING→RECEIVED、FOLDED→IN_REVIEW）。 */
    private static String statusOf(Report.Status status) {
        return switch (status) {
            case PENDING -> "RECEIVED";
            case FOLDED -> "IN_REVIEW";
            case UPHELD -> "RESOLVED";
            case REJECTED -> "DISMISSED";
        };
    }

    private static PublicId requireUserId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }
}
