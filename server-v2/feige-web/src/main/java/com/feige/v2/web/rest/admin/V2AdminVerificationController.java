package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.RequestContext;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.identity.application.StudentVerificationApplicationService.ChangePolicyCommand;
import com.feige.v2.identity.application.StudentVerificationApplicationService.ReviewCommand;
import com.feige.v2.identity.application.StudentVerificationApplicationService.ReviewDecision;
import com.feige.v2.identity.application.StudentVerificationApplicationService.ReviewQueueQuery;
import com.feige.v2.identity.application.StudentVerificationApplicationService.RevokeCommand;
import com.feige.v2.identity.domain.SchoolAccessPolicy;
import com.feige.v2.identity.domain.StudentVerification;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端认证审核与学校访问策略（契约 {@code /api/v2/admin/verifications*} 与
 * {@code /api/v2/admin/schools/{id}/access-policy}）。
 *
 * <p>Controller 只做三件事：绑定请求体、取 {@link ActiveTenant}/{@link RequestContext}、调 application
 * service。角色判定（canReviewVerification）、MFA 二次因子、同校校验全部在
 * {@link StudentVerificationApplicationService} 内完成；本类唯一的自设谓词是
 * {@link V2AdminRequests#requireSchoolInScope}——策略读取没有对应的租户感知服务入口，
 * 谓词直接取自服务端签发的 {@link ActiveTenant}，不读任何请求体字段。
 */
@RestController
@RequestMapping("/api/v2/admin")
public class V2AdminVerificationController {

    private final StudentVerificationApplicationService verifications;

    public V2AdminVerificationController(StudentVerificationApplicationService verifications) {
        this.verifications = verifications;
    }

    // ------------------------------------------------------------------ 认证队列

    @GetMapping("/verifications")
    public VerificationListView queue(@RequestParam(required = false) String cursor,
                                      @RequestParam(defaultValue = "20") int limit,
                                      @RequestParam(required = false) VerificationStatus status,
                                      HttpServletRequest request) {
        ActiveTenant reviewer = V2AdminRequests.administrator(request);
        ReviewQueueQuery query = new ReviewQueueQuery(status == null ? VerificationStatus.PENDING : status, null,
                parseCursor(cursor), limit);
        CursorPage<StudentVerification> page = verifications.reviewQueue(reviewer,
                V2Requests.context(request), query);
        return new VerificationListView(page.items().stream().map(V2AdminVerificationController::toView).toList(),
                page.nextCursor(), page.hasMore());
    }

    public record VerificationListView(List<VerificationView> items, String nextCursor, boolean hasMore) {
    }

    /**
     * {@code version} 是审核命令的乐观锁前提（契约请求体未携带，客户端必须从本视图回填），
     * 其余字段对齐契约 {@code StudentVerification}。
     */
    public record VerificationView(String id, String status, String studentNumberMasked, String tenantId,
                                   Instant submittedAt, Instant reviewedAt, String reviewerId, String reviewNote,
                                   String rejectReason, String revokeReason, long version) {
    }

    @PostMapping("/verifications/{id}/approve")
    public VerificationView approve(@PathVariable String id,
                                    @RequestBody @Valid ReviewRequest body,
                                    HttpServletRequest request) {
        return decide(id, ReviewDecision.APPROVE, body, request);
    }

    @PostMapping("/verifications/{id}/reject")
    public VerificationView reject(@PathVariable String id,
                                   @RequestBody @Valid RejectRequest body,
                                   HttpServletRequest request) {
        ActiveTenant reviewer = V2AdminRequests.administrator(request);
        String reason = body.reason().name() + (body.note() == null ? "" : ": " + body.note());
        StudentVerification decided = verifications.review(reviewer, V2Requests.context(request),
                new ReviewCommand(parseId(id), ReviewDecision.REJECT, reason, requireVersion(body.expectedVersion()),
                        body.otpCode()));
        return toView(decided);
    }

    @PostMapping("/verifications/{id}/revoke")
    public VerificationView revoke(@PathVariable String id,
                                   @RequestBody @Valid RevokeRequest body,
                                   HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        StudentVerification decided = verifications.revoke(admin, V2Requests.context(request),
                new RevokeCommand(parseId(id), body.reason().name() + (body.note() == null ? "" : ": " + body.note()),
                        requireVersion(body.expectedVersion()), body.otpCode()));
        return toView(decided);
    }

    private VerificationView decide(String id, ReviewDecision decision, ReviewRequest body,
                                    HttpServletRequest request) {
        ActiveTenant reviewer = V2AdminRequests.administrator(request);
        StudentVerification decided = verifications.review(reviewer, V2Requests.context(request),
                new ReviewCommand(parseId(id), decision, body.note(), requireVersion(body.expectedVersion()),
                        body.otpCode()));
        return toView(decided);
    }

    /** 乐观锁版本缺失即 400：放过去只会得到一次必然失败的 409。 */
    private static long requireVersion(Long expectedVersion) {
        if (expectedVersion == null) {
            throw ErrorCode.VALIDATION_FAILED.of("审核/撤销命令必须携带 expectedVersion（取自列表视图的 version 字段）");
        }
        return expectedVersion;
    }

    // ------------------------------------------------------------------ 学校访问策略

    @GetMapping("/schools/{schoolId}/access-policy")
    public AccessPolicyView accessPolicy(@PathVariable long schoolId, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        V2AdminRequests.requireSchoolInScope(admin, schoolId);
        return toView(verifications.requirePolicy(schoolId));
    }

    @PutMapping("/schools/{schoolId}/access-policy")
    public AccessPolicyView updateAccessPolicy(@PathVariable long schoolId,
                                               @RequestBody @Valid AccessPolicyUpdateRequest body,
                                               HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        V2AdminRequests.requireSchoolInScope(admin, schoolId);
        SchoolAccessPolicy updated = verifications.changePolicy(admin, V2Requests.context(request),
                new ChangePolicyCommand(schoolId, body.mode(),
                        body.mode() != SchoolAccessPolicyMode.OFF, body.reason(), body.otpCode()));
        return toView(updated);
    }

    public record AccessPolicyView(String tenantId, String mode, boolean studentVerificationEnabled,
                                   long policyVersion, String updatedBy, Instant updatedAt) {
    }

    public record AccessPolicyUpdateRequest(SchoolAccessPolicyMode mode, Boolean anonymousPublishAllowed,
                                            Boolean externalViewerAllowed, Long expectedVersion,
                                            @NotBlank @Size(max = 512) String reason, String otpCode) {
    }

    // ------------------------------------------------------------------ 请求体与视图映射

    /**
     * 审核请求：契约只声明 {@code note/expiresAt}，但领域命令需要乐观锁版本与 MFA 一次性口令，
     * 因此这里显式要求 {@code expectedVersion}（从列表视图回填）与可选 {@code otpCode}——
     * 缺版本的请求在进入领域前就被拒绝，而不是带着必然失败的 409 去撞状态机。
     */
    public record ReviewRequest(@NotBlank @Size(min = 2, max = 512) String note, String expiresAt,
                                Long expectedVersion, String otpCode) {
    }

    public record RejectRequest(RejectReason reason, @Size(max = 512) String note, Long expectedVersion,
                                String otpCode) {

        public enum RejectReason {
            MATERIAL_UNCLEAR, NOT_STUDENT_OF_SCHOOL, DUPLICATED, STALE_PROOF, OTHER
        }
    }

    public record RevokeRequest(RevokeReason reason, @Size(max = 512) String note, Long expectedVersion,
                                String otpCode) {

        public enum RevokeReason {
            GRADUATED, WITHDRAWN, VIOLATION, MISTAKE, OTHER
        }
    }

    private static VerificationView toView(StudentVerification v) {
        return new VerificationView(v.verificationId().value(), v.status().name(), v.maskedStudentNumber(),
                V2Wire.tenant(v.schoolId()), v.submittedAt(), v.reviewedAt(),
                v.reviewerId() == null ? null : v.reviewerId().value(), v.reviewReason(), null,
                v.revokeReason(), v.version());
    }

    private static AccessPolicyView toView(SchoolAccessPolicy policy) {
        return new AccessPolicyView(V2Wire.tenant(policy.schoolId()), policy.mode().name(), policy.studentVerificationEnabled(),
                policy.policyVersion(), policy.updatedBy() == null ? null : policy.updatedBy().value(),
                policy.updatedAt());
    }

    private static PublicId parseId(String raw) {
        try {
            return PublicId.parse(raw);
        } catch (IllegalArgumentException malformed) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("认证记录不存在");
        }
    }

    private static PublicId parseCursor(String raw) {
        return raw == null || raw.isBlank() ? null : parseId(raw);
    }
}
