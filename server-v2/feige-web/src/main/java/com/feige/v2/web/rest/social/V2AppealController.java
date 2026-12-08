package com.feige.v2.web.rest.social;

import java.util.Objects;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.application.AppealApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 内容治理申诉（W2-I-P1-002 收口）：契约 POST /api/v2/appeals、GET /api/v2/appeals/mine。
 * 域规则全部在 AppealApplicationService 内裁决；本类只做契约形状与上下文组装。
 */
@RestController
@RequestMapping("/api/v2/appeals")
public class V2AppealController {

    private final AppealApplicationService appeals;
    private final StudentVerificationApplicationService profiles;

    public V2AppealController(AppealApplicationService appeals,
                              StudentVerificationApplicationService profiles) {
        this.appeals = Objects.requireNonNull(appeals, "appeals");
        this.profiles = profiles;
    }

    /** 提交申诉（契约 {@code createAppeal}）：写路径，幂等键必填（弱网重试同键返回首次结果）。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AppealView create(@RequestBody @Valid AppealCreateRequest body, HttpServletRequest request) {
        SocialCommandContext ctx = commandContext(request);
        var filed = appeals.file(ctx, body.targetType(), requireId(body.targetId()), body.reason());
        return toWire(AppealApplicationService.viewOf(filed.appeal()), filed.created());
    }

    /** 我的申诉列表（契约 {@code listMyAppeals}）：归属只取签名账号，游标分页。
     *  读端点（2026-11-19 修复）：不再收"命令上下文"——GET 无幂等键，此前 NPE→500。 */
    @GetMapping("/mine")
    public AppealListResponse mine(@RequestParam(required = false) String cursor,
                                   @RequestParam(defaultValue = "20") int limit,
                                   HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        CursorPage<AppealApplicationService.AppealView> page =
                appeals.listMine(actor.tenantId(), actor.actorId(), blankToNull(cursor), limit);
        return new AppealListResponse(page.items().stream()
                .map(view -> toWire(view, null)).toList(),
                page.nextCursor(), page.hasMore());
    }

    // ---------------------------------------------------------------- 契约形状

    /** 契约 {@code AppealCreateRequest}。 */
    public record AppealCreateRequest(
            @NotBlank @Pattern(regexp = "CONTENT|COMMENT") String targetType,
            @NotBlank String targetId,
            @NotBlank @Size(max = 500) String reason) {
    }

    /** 契约 {@code Appeal}。 */
    public record AppealView(String id, String targetType, String targetId, String appellantId,
                             String originalState, String reason, String status,
                             java.time.Instant decidedAt, String decisionReason,
                             java.time.Instant dueAt, java.time.Instant createdAt, Boolean created) {
    }

    /** 契约 {@code AppealListResponse}。 */
    public record AppealListResponse(java.util.List<AppealView> items, String nextCursor, boolean hasMore) {
    }

    // ---------------------------------------------------------------- 私有

    private static AppealView toWire(AppealApplicationService.AppealView view, Boolean created) {
        return new AppealView(view.appealId().value(), view.targetType(), view.targetId().value(),
                view.appellantId().value(), view.originalState(), view.reason(), view.status(),
                view.decidedAt().orElse(null), view.decisionReason().orElse(null),
                view.dueAt(), view.createdAt(), created);
    }

    private SocialCommandContext commandContext(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("提交申诉必须携带 Idempotency-Key 头");
        }
        return socialContext(actor, key, request);
    }

    private SocialCommandContext socialContext(ActiveTenant actor, IdempotencyKey key,
                                               HttpServletRequest request) {
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(actor.actorId(), actor.tenantId());
        return new SocialCommandContext(actor, snapshot.status(), snapshot.verificationSchoolId(), key,
                snapshot.policyVersion(), TraceIdFilter.of(request));
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("targetId 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }
}