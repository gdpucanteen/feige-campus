package com.feige.v2.web.rest.identity;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.RequestContext;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.identity.application.StudentVerificationApplicationService.ApplicationReceipt;
import com.feige.v2.identity.application.StudentVerificationApplicationService.ApplyCommand;
import com.feige.v2.identity.domain.StudentNumber;
import com.feige.v2.identity.domain.VerificationSource;
import com.feige.v2.identity.domain.VerificationType;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 学生认证的用户侧入口（契约 {@code /api/v2/verifications} 三条）。
 *
 * <p>账号与学校谓词全部来自令牌（{@link ActiveTenant#actorId()} / {@link ActiveTenant#tenantId()}）：
 * 这三条路由没有任何参数能指向"别人"。翻别人的记录是审核队列的职责
 * （{@code /api/v2/admin/verifications}，那里有角色门禁与读审计）。
 *
 * <p>提交必须带 {@code Idempotency-Key}：域内以"账号+动作"作用域的幂等日志区分"重复点击"与
 * "新的一页申请"。缺键时两次点击会各自走完学号冲突检查，客户端拿到的错误码因此不稳定。
 */
@RestController
@RequestMapping("/api/v2/verifications")
public class V2VerificationController {

    private static final int MAX_PAGE = 100;

    /** 新提交可用的两种方式：都要上传材料，因此来源固定为 {@code MANUAL_REVIEW}（ApplyCommand 的不变量）。 */
    /** 自助提交的四种方式：都要求上传材料（ApplyCommand 的 MANUAL_REVIEW 不变量），来源固定人工审核。 */
    private static final List<VerificationType> SELF_SERVICE_TYPES =
            List.of(VerificationType.STUDENT_CARD, VerificationType.CAMPUS_CARD,
                    VerificationType.ENROLLMENT_PROOF, VerificationType.ACADEMIC_NETWORK);

    private final StudentVerificationApplicationService verifications;

    public V2VerificationController(StudentVerificationApplicationService verifications) {
        this.verifications = verifications;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public VerificationView submit(@RequestBody @Valid SubmitRequest body, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        RequestContext ctx = V2Requests.context(request);
        if (!ctx.hasIdempotencyKey()) {
            throw ErrorCode.VALIDATION_FAILED.of("提交认证必须携带 " + V2Requests.IDEMPOTENCY_HEADER + " 头");
        }
        if (!SELF_SERVICE_TYPES.contains(body.verificationType())) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("认证方式 " + body.verificationType()
                    + " 没有自助签发通道，仅支持 " + SELF_SERVICE_TYPES);
        }
        ApplicationReceipt receipt = verifications.apply(actor, ctx, new ApplyCommand(
                new StudentNumber(body.studentNumber()), body.verificationType(), VerificationSource.MANUAL_REVIEW));
        return new VerificationView(receipt.verificationId().value(), receipt.status().name(), null,
                body.verificationType().name(), V2Wire.tenant(actor.tenantId()), null,
                receipt.reviewDeadlineAt() == null ? null : receipt.reviewDeadlineAt().toString(),
                null, null, null, null, null, receipt.uploadUrl(),
                receipt.uploadExpiresAt() == null ? null : receipt.uploadExpiresAt().toString(),
                receipt.replayed(), receipt.version(), receipt.evidenceProgress().name(), receipt.evidenceVersion(), null, null, null);
    }

    @GetMapping
    public VerificationListView listMine(@RequestParam(required = false) VerificationStatus status,
                                        @RequestParam(required = false) String cursor,
                                        @RequestParam(defaultValue = "20") int limit,
                                        HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        CursorPage<com.feige.v2.identity.domain.StudentVerification> page = verifications.historyFor(actor,
                V2Requests.context(request), status, cursor, Math.min(Math.max(limit, 1), MAX_PAGE));
        return new VerificationListView(page.items().stream().map(this::toView).toList(),
                page.nextCursor(), page.hasMore());
    }

    @GetMapping("/me")
    public VerificationView mine(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        return verifications.latestFor(actor)
                .map(this::toView)
                // 从未提交过：回 UNVERIFIED 占位而不是 404，认证页据此决定"去提交"还是"看进度"。
                .orElseGet(() -> new VerificationView(null, VerificationStatus.UNVERIFIED.name(), null, null,
                        V2Wire.tenant(actor.tenantId()), null, null, null, null, null, null, null, null, null,
                        null, 0L, "MISSING", 0L, null, null, null));
    }

    /**
     * 重签材料上传位（契约 {@code POST /api/v2/verifications/{id}/evidence-upload-url}）。
     *
     * <p>修"submit 返回的一次性 uploadUrl 离开页面即永久丢失、过期无法补传"的缺口：
     * 仅本人、仅 PENDING（含按 effectiveStatus 判定的守卫，见应用服务），重签不改变认证状态。
     * 对象存储未装配（{@code feige.v2.storage.enabled=false}）时按既定口径 503
     * {@code CAPABILITY_NOT_CONFIGURED}——绝不用一个假装成功的空 URL 顶替。
     */
    @PostMapping("/{id}/evidence-upload-url")
    public VerificationUploadUrlView reissueEvidenceUploadUrl(@PathVariable String id, @RequestBody @Valid UploadIntent body, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        ApplicationReceipt receipt = verifications.reissueEvidenceUpload(actor, V2Requests.context(request),
                requireId(id), body.expectedVersion(), body.evidenceVersion());
        return new VerificationUploadUrlView(receipt.uploadUrl(),
                receipt.uploadExpiresAt() == null ? null : receipt.uploadExpiresAt().toString(), receipt.version(), receipt.evidenceVersion(), receipt.evidenceProgress().name());
    }

    /** 契约 {@code VerificationEvidenceUploadUrl}：重签后的上传位。 */
    public record UploadIntent(@NotNull Long expectedVersion, Long evidenceVersion) { }

    public record VerificationUploadUrlView(String uploadUrl, String uploadExpiresAt, long version, long evidenceVersion, String evidenceProgress) {
    }

    /**
     * 同源代理写入（H5）：契约 {@code POST /api/v2/verifications/{id}/evidence-bytes}。
     *
     * <p>浏览器直传对象存储预签名地址会被 H5 页面 CSP（{@code connect-src 'self'}）拦下，
     * 由服务端经同源连接代写。守卫与 {@code evidence-upload-url} 一致（本人 + PENDING），
     * 写入后材料即出现在既有槽位，无需额外"完成"调用。
     *
     * <p>请求体按流封顶（{@code Resource}）：{@code byte[]} 会让 Spring 先把整个请求体读进堆，
     * 服务层的大小上限轮不到执行（CT-D2），证据材料有 20MB 上限，见
     * {@link StudentVerificationApplicationService#MAX_PROXIED_EVIDENCE_BYTES}。
     */
    @PostMapping(value = "/{id}/evidence-bytes", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void storeEvidenceBytes(@PathVariable String id, @RequestParam long evidenceVersion, @RequestBody Resource payload,
                                   HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        try (InputStream body = payload.getInputStream()) {
            verifications.storeProxiedEvidence(actor, V2Requests.context(request), requireId(id), evidenceVersion, body);
        } catch (IOException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("读取上传内容失败: " + ex.getMessage());
        }
    }

    @PostMapping("/{id}/evidence/{evidenceVersion}/confirm")
    public VerificationView confirm(@PathVariable String id, @PathVariable long evidenceVersion,
                                    @RequestBody @Valid ConfirmRequest body, HttpServletRequest request) {
        return toView(verifications.confirmEvidence(V2Requests.tenant(request), V2Requests.context(request),
                requireId(id), evidenceVersion, body.expectedVersion()));
    }

    public record ConfirmRequest(@NotNull Long expectedVersion) { }

    private static PublicId requireId(String raw) {
        if (!com.feige.v2.kernel.id.PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return com.feige.v2.kernel.id.PublicId.parse(raw);
    }

    public record SubmitRequest(@NotNull @Size(min = 4, max = 32) String studentNumber,
                                @NotNull VerificationType verificationType) {
    }

    public record VerificationListView(List<VerificationView> items, String nextCursor, boolean hasMore) {
    }

    /**
     * 契约 {@code StudentVerification}。刻意不多不少：college/major/入学年/预计毕业在 V2 schema 里
     * 没有对应列（契约已同步删除），提交回执里没有的复核字段一律留空由 Jackson 的 non_null 省略。
     */
    public record VerificationView(String id, String status, String studentNumberMasked, String verificationType,
                                   String tenantId, String submittedAt, String reviewDeadlineAt, String reviewedAt,
                                   String reviewerId, String reviewNote, String rejectReason, String expiresAt,
                                   String uploadUrl, String uploadExpiresAt, Boolean replayed, long version, String evidenceProgress,
                                   long evidenceVersion, Long currentEvidenceVersion, Long reviewedEvidenceVersion, String revokeReason) {
    }

    private VerificationView toView(com.feige.v2.identity.domain.StudentVerification v) {
        boolean rejected = v.status() == VerificationStatus.REJECTED;
        return new VerificationView(v.verificationId().value(), v.effectiveStatus(verifications.now()).name(), v.maskedStudentNumber(),
                v.verificationType().name(), V2Wire.tenant(v.schoolId()), text(v.submittedAt()),
                text(v.reviewDeadlineAt()), text(v.reviewedAt()),
                v.reviewerId() == null ? null : v.reviewerId().value(),
                rejected ? null : v.reviewReason(), rejected ? v.reviewReason() : null, text(v.expiresAt()),
                null, null, null, v.version(), v.material().progress().name(), v.material().latestVersion(),
                v.material().currentVersion(), v.material().reviewedVersion(), v.revokeReason());
    }

    private static String text(java.time.Instant value) {
        return value == null ? null : value.toString();
    }
}
