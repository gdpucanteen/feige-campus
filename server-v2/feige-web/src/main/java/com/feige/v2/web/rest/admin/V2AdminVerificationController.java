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
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.AdminAuditService.SensitiveAction;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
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
 *
 * <p><b>四个改变他人身份/全校门槛的动作都要落 {@code operation_audit}</b>（通过、驳回、撤销、改策略）。
 * 身份侧另有一张审计表（{@code AuditTrailPort} 写的 auth 审计，记的是"账号上发生了什么"），
 * 那张表量不到的是"哪个管理员、用什么理由、从哪个 IP 做的"——运营核查走的是
 * {@code GET /admin/audit-logs}，缺这一行就等于这四条强操作在管理端审计里不存在。
 * 顺序是"领域动作成功 → 写审计行 → 出回执"，与内容/订单/账号三条动作流同一形状；
 * 回执里没有 {@code auditLogId} 这个分量（契约 {@code StudentVerification}/{@code AccessPolicy}
 * 的响应形状不含它，E 段漂移预算为 0），所以行的可追溯性由 action + targetId 承载。
 */
@RestController
@RequestMapping("/api/v2/admin")
public class V2AdminVerificationController {

    /** 审计行的目标类型：与管理端别的动作流同源，取的是 schema 目录里的表名。 */
    private static final String TARGET_VERIFICATION = "student_verification";
    private static final String TARGET_ACCESS_POLICY = "school_access_policy";

    private final StudentVerificationApplicationService verifications;
    private final AdminAuditService adminAudit;

    public V2AdminVerificationController(StudentVerificationApplicationService verifications,
                                         AdminAuditService adminAudit) {
        this.verifications = verifications;
        this.adminAudit = adminAudit;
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
     * V69 增格 {@code hasEvidence}：审核台据此决定要不要渲染"查看凭证原图"入口——
     * 历史行/免材料通道（EDU_EMAIL/OFFLINE_COUNTER）没有这一格的事实。
     */
    public record VerificationView(String id, String status, String studentNumberMasked, String verificationType,
                                   String tenantId,
                                   Instant submittedAt, Instant reviewDeadlineAt, Instant reviewedAt,
                                   String reviewerId, String reviewNote,
                                   String rejectReason, String revokeReason, long version, boolean hasEvidence,
                                   Instant expiresAt) {
    }

    /**
     * 凭证原图签名 URL（契约 {@code GET /admin/verifications/{id}/evidence-url}，V69）：
     * 真正的读闸在 {@code EvidenceAccessRule}——只有本校有审核权的管理员（及显式平台范围）
     * 能拿到短时签名 URL；每次签发先落一行 ALLOWED 审计（谁在何时看了谁的材料）。
     * {@code url} 是 bearer 凭证，只在本响应出现，绝不进日志。
     */
    @GetMapping("/verifications/{id}/evidence-url")
    public EvidenceUrlView evidenceUrl(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant reviewer = V2AdminRequests.administrator(request);
        var signed = verifications.openEvidence(reviewer, V2Requests.context(request),
                new com.feige.v2.identity.application.StudentVerificationApplicationService.EvidenceQueryCommand(
                        parseId(id), "ADMIN_REVIEW"))
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("该认证记录没有可读的凭证材料"));
        return new EvidenceUrlView(signed.url(), signed.expiresAt());
    }

    public record EvidenceUrlView(String url, Instant expiresAt) {
    }

    @PostMapping("/verifications/{id}/approve")
    public VerificationView approve(@PathVariable String id,
                                    @RequestBody @Valid ReviewRequest body,
                                    HttpServletRequest request) {
        ActiveTenant reviewer = V2AdminRequests.administrator(request);
        StudentVerification decided = verifications.review(reviewer, V2Requests.context(request),
                new ReviewCommand(parseId(id), ReviewDecision.APPROVE, body.note(),
                        requireVersion(body.expectedVersion()), body.otpCode(),
                        AdminDateOnly.endOfDay(body.expiresAt())));
        adminAudit.record(reviewer, SensitiveAction.VERIFICATION_APPROVE, TARGET_VERIFICATION,
                decided.verificationId(), body.note(), null, null,
                "认证状态 " + decided.status() + (decided.expiresAt() == null ? ""
                        : "；有效期至 " + decided.expiresAt()),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return toView(decided);
    }

    @PostMapping("/verifications/{id}/reject")
    public VerificationView reject(@PathVariable String id,
                                   @RequestBody @Valid RejectRequest body,
                                   HttpServletRequest request) {
        ActiveTenant reviewer = V2AdminRequests.administrator(request);
        String reason = decisionReason(body.reason(), body.note());
        StudentVerification decided = verifications.review(reviewer, V2Requests.context(request),
                new ReviewCommand(parseId(id), ReviewDecision.REJECT, reason, requireVersion(body.expectedVersion()),
                        body.otpCode()));
        adminAudit.record(reviewer, SensitiveAction.VERIFICATION_REJECT, TARGET_VERIFICATION,
                decided.verificationId(), reason, null, null, "认证状态 " + decided.status(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return toView(decided);
    }

    @PostMapping("/verifications/{id}/revoke")
    public VerificationView revoke(@PathVariable String id,
                                   @RequestBody @Valid RevokeRequest body,
                                   HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        String reason = decisionReason(body.reason(), body.note());
        StudentVerification decided = verifications.revoke(admin, V2Requests.context(request),
                new RevokeCommand(parseId(id), reason, requireVersion(body.expectedVersion()), body.otpCode()));
        adminAudit.record(admin, SensitiveAction.VERIFICATION_REVOKE, TARGET_VERIFICATION,
                decided.verificationId(), reason, null, null, "认证状态 " + decided.status(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return toView(decided);
    }

    /** 驳回/撤销的理由是"枚举码 + 可选备注"拼出来的：审计行与领域命令必须收到同一串，不能各拼一次。 */
    private static String decisionReason(Enum<?> reason, String note) {
        return note == null || note.isBlank() ? reason.name() : reason.name() + ": " + note;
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
        // 策略没有 PublicId（主键是学校的 BIGINT）：targetId 留空，学校与版本写进 after_summary，
        // 免得为了填这一格把学校 id 铸成一个假 UUID。
        adminAudit.record(admin, SensitiveAction.SCHOOL_ACCESS_POLICY_CHANGE, TARGET_ACCESS_POLICY, null,
                body.reason(), null, null,
                "学校 " + schoolId + " 模式 " + updated.mode() + " v" + updated.policyVersion(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return toView(updated);
    }

    public record AccessPolicyView(String tenantId, String mode, boolean studentVerificationEnabled,
                                   long policyVersion, String updatedBy, Instant updatedAt) {
    }

    /**
     * 契约 {@code SchoolAccessPolicyUpdateRequest}。
     *
     * <p>本操作真正的输入只有三格：{@code mode}、{@code reason}、{@code otpCode}。
     * {@code expectedVersion} 保留声明只为不制造新的漂移——{@code ChangePolicyCommand} 没有这一格，
     * {@code changePolicy} 是从库里读出行再按 {@code before.policyVersion()} CAS，客户端传什么都不参与判定。
     *
     * <p><b>2026-10-12 删除了两个幽灵分量</b>：曾经声明的 {@code anonymousPublishAllowed} /
     * {@code externalViewerAllowed} 在身份域 {@code SchoolAccessPolicy} 记录里根本不存在——
     * 请求体收下后无人读取、响应侧 {@code AccessPolicyView} 也从不下发。留着的效果是给管理端两个
     * "点得动、提交 200、什么都没变"的开关，比不给更糟。既然契约侧已删除（客户端按生成类型
     * 就编不出来），这里也一并删掉：谁再发这两个字段，按全局 fail-on-unknown-properties 收 400，
     * 比静默丢弃更容易定位。登记与取舍见 docs/operations/V2-OPERATIONS.md §1.7。
     */
    public record AccessPolicyUpdateRequest(@NotNull SchoolAccessPolicyMode mode, Long expectedVersion,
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
        return new VerificationView(v.verificationId().value(),
                AdminStateVocabulary.requireEmitted("StudentVerification.status", v.status().name(), v.verificationId()),
                v.maskedStudentNumber(),
                AdminStateVocabulary.emitOrOmit("StudentVerification.verificationType",
                        v.verificationType() == null ? null : v.verificationType().name()),
                V2Wire.tenant(v.schoolId()), v.submittedAt(), v.reviewDeadlineAt(), v.reviewedAt(),
                v.reviewerId() == null ? null : v.reviewerId().value(), v.reviewReason(), null,
                v.revokeReason(), v.version(), v.evidenceRef() != null, v.expiresAt());
    }

    private static AccessPolicyView toView(SchoolAccessPolicy policy) {
        return new AccessPolicyView(V2Wire.tenant(policy.schoolId()),
                AdminStateVocabulary.requireEmitted("SchoolAccessPolicy.mode", policy.mode().name()),
                policy.studentVerificationEnabled(),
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
