package com.feige.v2.web.rest.admin;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.identity.port.IdempotentRequestLog;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.AgreementDocument;
import com.feige.v2.platform.operation.AgreementDocumentPage;
import com.feige.v2.platform.operation.AgreementDirectory;
import com.feige.v2.platform.operation.AgreementPublishedRevision;
import com.feige.v2.platform.operation.AgreementRevisionPage;
import com.feige.v2.platform.operation.AgreementActionPolicy;
import com.feige.v2.platform.operation.AgreementActionPolicyService;
import com.feige.v2.platform.operation.AgreementService;
import com.feige.v2.web.error.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/**
 * 协议/政策文档管理端（V109）：列表、详情、改写、发布、下线。
 *
 * <p>权限：读取走 {@link V2AdminRequests#administrator}，全局协议写入仅限平台管理员；状态机
 * 合法性由 {@link AgreementService} 守门（线上版改写保存为独立草稿）。
 *
 * <p>审计顺序与内容审核同一口径：领域动作成功 → 写 {@code operation_audit} → 出回执。
 * 理由必填（{@code AdminAuditService.REASON_MINIMUM} = 2 字），docKey 走 afterSummary
 * （targetId 是 PublicId，doc_key 是字符串枚举，不强行塞 UUID）。
 */
@RestController
@RequestMapping("/api/v2/admin")
public class V2AdminAgreementController {

    private static final int REASON_MAX = 200;
    private final AgreementService agreements;
    private final AdminAuditService adminAudit;
    private final UnitOfWork unitOfWork;
    private final IdempotentRequestLog idempotency;
    private final AgreementActionPolicyService actionPolicies;
    private com.feige.v2.web.rest.AgreementArchiveRendering agreementRendering;

    @Autowired
    void setAgreementRendering(com.feige.v2.web.rest.AgreementArchiveRendering agreementRendering) {
        this.agreementRendering = agreementRendering;
    }

    @Autowired
    public V2AdminAgreementController(AgreementService agreements, AdminAuditService adminAudit,
                                      UnitOfWork unitOfWork, IdempotentRequestLog idempotency,
                                      AgreementActionPolicyService actionPolicies) {
        this.agreements = Objects.requireNonNull(agreements, "agreements");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.actionPolicies = actionPolicies;
    }

    public V2AdminAgreementController(AgreementService agreements, AdminAuditService adminAudit,
                                      UnitOfWork unitOfWork, IdempotentRequestLog idempotency) {
        this(agreements, adminAudit, unitOfWork, idempotency, null);
    }

    /** 列表：内置协议及自定义规则文章的瘦身行，按稳定键字典序游标分页。 */
    @GetMapping("/agreements")
    public AgreementListResponse list(@RequestParam(required = false) String cursor,
                                      @RequestParam(defaultValue = "50") int limit,
                                      HttpServletRequest request) {
        V2AdminRequests.administrator(request);
        AgreementDocumentPage page = agreements.listAll(cursor, limit);
        List<AgreementSummaryView> items = page.items().stream()
                .map(s -> new AgreementSummaryView(
                        AdminStateVocabulary.requireAgreementDocKey(s.docKey()),
                        s.title(),
                        s.version(),
                        AdminStateVocabulary.requireEmitted("AgreementDocumentSummary.status", s.status().name()),
                        s.updatedBy(),
                        s.updatedAt(),
                        s.editRevision(), s.hasDraft(), s.draftEditRevision(), s.directory()))
                .toList();
        return new AgreementListResponse(items, page.nextCursor(), page.hasMore());
    }

    @PostMapping("/agreements")
    public AgreementDocumentView create(@RequestBody @Valid AgreementCreateRequest body,
                                        HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requirePlatformAdmin(admin);
        IdempotencyKey key = com.feige.v2.web.security.V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("创建规则文章必须携带 Idempotency-Key 头");
        }
        String scopedKey = key.scopedTo(admin.tenantId() + ":" + admin.actorId().value(), "agreements.create");
        AgreementDirectory directory = body.directory() == null ? AgreementDirectory.DEFAULT : body.directory().toValue();
        String fingerprint = directory.equals(AgreementDirectory.DEFAULT)
                ? fingerprint(body.title(), body.content(), body.version(), body.reason())
                : fingerprint(body.title(), body.content(), body.version(), body.reason(), directory.summary(),
                        directory.category(), Integer.toString(directory.displayOrder()),
                        Boolean.toString(directory.pinned()), Boolean.toString(directory.listed()));
        AgreementDocumentView replay = replayCreateIfPresent(scopedKey, fingerprint);
        if (replay != null) return replay;
        if (!idempotency.tryReserve(scopedKey, fingerprint, Instant.now())) {
            replay = replayCreateIfPresent(scopedKey, fingerprint);
            if (replay != null) return replay;
            throw ErrorCode.IDEMPOTENT_REPLAY.of("同一幂等键的规则文章创建正在处理，请稍后重试");
        }
        try {
            return unitOfWork.inTransaction(() -> {
                AgreementDocument created = agreements.createArticle(body.title(), body.content(),
                        body.version(), admin.actorId().value(), directory);
                AgreementDocumentView result = toView(created);
                adminAudit.record(admin, AdminAuditService.SensitiveAction.AGREEMENT_CREATE,
                        "agreement_document", null, body.reason(), null, null,
                        "docKey=" + created.docKey() + " status=" + created.status()
                                + " version=" + created.version(),
                        V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
                idempotency.complete(scopedKey, fingerprint, AgreementCreateReceiptCodec.encode(result), Instant.now());
                return result;
            });
        } catch (RuntimeException failure) {
            idempotency.abandon(scopedKey);
            throw failure;
        }
    }

    private AgreementDocumentView replayCreateIfPresent(String scopedKey, String fingerprint) {
        IdempotentRequestLog.RecordedResult existing = idempotency.find(scopedKey).orElse(null);
        if (existing == null) return null;
        if (!existing.requestFingerprint().equals(fingerprint)) {
            throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键被不同请求体复用");
        }
        if (existing.resultRef() == null) {
            throw ErrorCode.IDEMPOTENT_REPLAY.of("同一幂等键的规则文章创建正在处理，请稍后重试");
        }
        try {
            return AgreementCreateReceiptCodec.decode(existing.resultRef());
        } catch (RuntimeException malformedSnapshot) {
            throw ErrorCode.INTERNAL_ERROR.of("规则文章创建幂等回执无法读取", malformedSnapshot);
        }
    }

    private static String fingerprint(String... parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            StringBuilder canonical = new StringBuilder();
            for (String part : parts) {
                String value = part == null ? "" : part;
                canonical.append(value.length()).append(':').append(value);
            }
            return HexFormat.of().formatHex(digest.digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw ErrorCode.INTERNAL_ERROR.of("SHA-256 不可用", impossible);
        }
    }

    /** 详情：含正文（富文本 HTML）；doc_key 未登记或行不存在 404。 */
    @GetMapping("/agreements/{docKey}")
    public AgreementDocumentView detail(@PathVariable String docKey, HttpServletRequest request) {
        V2AdminRequests.administrator(request);
        return toView(agreements.getByKey(docKey));
    }

    @GetMapping("/agreements/{docKey}/revisions")
    public AgreementRevisionListResponse revisions(@PathVariable String docKey,
                                                   @RequestParam(required = false) String cursor,
                                                   HttpServletRequest request) {
        V2AdminRequests.administrator(request);
        AgreementRevisionPage page = agreements.listPublishedRevisions(docKey, cursor);
        return new AgreementRevisionListResponse(page.items().stream()
                .map(row -> new AgreementRevisionSummaryView(row.revisionId(),
                        row.version(), row.title(), row.publishedBy(), row.publishedAt()))
                .toList(), page.nextCursor(), page.hasMore());
    }

    @GetMapping("/agreements/{docKey}/revisions/{revisionId}")
    public AgreementRevisionView revision(@PathVariable String docKey, @PathVariable String revisionId,
                                          HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        V2AdminRequests.administrator(request);
        AgreementPublishedRevision row = agreements.getPublishedRevision(docKey, revisionId);
        String previewContent = agreementRendering == null ? null : agreementRendering.render(row.revisionId(), row.content());
        return new AgreementRevisionView(row.revisionId(), row.version(),
                row.title(), row.content(), row.publishedBy(), row.publishedAt(),
                row.content().equals(previewContent) ? null : previewContent, row.directory());
    }

    /**
     * 改写标题/正文/版本。PUBLISHED 行保存为独立草稿，公开正文保持不变。
     * 审计动作 {@code AGREEMENT_UPDATE}，理由必填。
     */
    @PutMapping("/agreements/{docKey}")
    public AgreementDocumentView update(@PathVariable String docKey,
                                        @RequestBody @Valid AgreementUpdateRequest body,
                                        HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requirePlatformAdmin(admin);
        return unitOfWork.inTransaction(() -> {
            AgreementDocument updated = agreements.update(docKey, body.title(), body.content(),
                    body.version(), body.editRevision(), admin.actorId().value(),
                    body.directory() == null ? null : body.directory().toValue());
            adminAudit.record(admin, AdminAuditService.SensitiveAction.AGREEMENT_UPDATE,
                    "agreement_document", null, body.reason(), null, null,
                    "docKey=" + docKey + " status=" + updated.status() + " version=" + updated.version(),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return toView(updated);
        });
    }

    /** 发布：草稿或下线文档 → PUBLISHED。审计动作 {@code AGREEMENT_PUBLISH}。 */
    @PostMapping("/agreements/{docKey}/publish")
    public AgreementDocumentView publish(@PathVariable String docKey,
                                         @RequestBody @Valid AgreementStateChangeRequest body,
                                         HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requirePlatformAdmin(admin);
        return unitOfWork.inTransaction(() -> {
            AgreementDocument updated = agreements.publish(docKey, body.editRevision(), admin.actorId().value());
            adminAudit.record(admin, AdminAuditService.SensitiveAction.AGREEMENT_PUBLISH,
                    "agreement_document", null, body.reason(), null, null,
                    "docKey=" + docKey + " status=" + updated.status() + " version=" + updated.version(),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return toView(updated);
        });
    }

    /** 下线：PUBLISHED → OFFLINE。审计动作 {@code AGREEMENT_OFFLINE}。 */
    @PostMapping("/agreements/{docKey}/offline")
    public AgreementDocumentView offline(@PathVariable String docKey,
                                         @RequestBody @Valid AgreementOfflineRequest body,
                                         HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requirePlatformAdmin(admin);
        return unitOfWork.inTransaction(() -> {
            AgreementDocument updated = body.replacementDocKey() == null
                    ? agreements.offline(docKey, body.editRevision(), admin.actorId().value())
                    : agreements.offline(docKey, body.editRevision(), admin.actorId().value(), body.replacementDocKey());
            adminAudit.record(admin, AdminAuditService.SensitiveAction.AGREEMENT_OFFLINE,
                    "agreement_document", null, body.reason(), null, null,
                    "docKey=" + docKey + " status=" + updated.status() + " version=" + updated.version()
                            + (body.replacementDocKey() == null ? "" : " replacementDocKey=" + body.replacementDocKey()),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return toView(updated);
        });
    }

    @GetMapping("/agreements/actions/{actionKey}")
    public AgreementActionPolicyView getActionPolicy(@PathVariable String actionKey,
                                                      HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requirePlatformAdmin(admin);
        AgreementActionPolicy policy = requireActionPolicies().get(actionKey);
        return toActionPolicyView(policy);
    }

    @PutMapping("/agreements/actions/{actionKey}")
    public AgreementActionPolicyView updateActionPolicy(@PathVariable String actionKey,
            @RequestBody @Valid AgreementActionPolicyUpdateRequest body, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requirePlatformAdmin(admin);
        IdempotencyKey key = com.feige.v2.web.security.V2Requests.idempotencyKey(request);
        if (key == null) throw ErrorCode.VALIDATION_FAILED.of("适用条款配置必须携带 Idempotency-Key 头");
        String scopedKey = key.scopedTo(admin.tenantId() + ":" + admin.actorId().value(),
                "agreements.action-policy.update");
        String fingerprint = fingerprint(actionKey, Long.toString(body.editRevision()),
                body.clauses().stream().map(clause -> clause.docKey() + ":" + clause.explicitConsentRequired())
                        .collect(java.util.stream.Collectors.joining("|")), body.reason());
        AgreementActionPolicyView replay = replayActionPolicyIfPresent(scopedKey, fingerprint);
        if (replay != null) return replay;
        if (!idempotency.tryReserve(scopedKey, fingerprint, Instant.now())) {
            replay = replayActionPolicyIfPresent(scopedKey, fingerprint);
            if (replay != null) return replay;
            throw ErrorCode.IDEMPOTENT_REPLAY.of("同一适用条款配置正在处理，请稍后以同一键重试");
        }
        try {
            return unitOfWork.inTransaction(() -> {
                AgreementActionPolicy updated = requireActionPolicies().replace(actionKey, body.editRevision(),
                        body.clauses().stream().map(clause -> new AgreementActionPolicy.Clause(
                                clause.docKey(), clause.explicitConsentRequired())).toList(), admin.actorId().value());
                adminAudit.record(admin, AdminAuditService.SensitiveAction.AGREEMENT_ACTION_POLICY_UPDATE,
                        "agreement_action_policy", null, body.reason(), null, null,
                            "actionKey=" + actionKey + " editRevision=" + updated.editRevision()
                                + " clauseCount=" + updated.clauses().size(),
                        V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
                AgreementActionPolicyView result = toActionPolicyView(updated);
                idempotency.complete(scopedKey, fingerprint,
                        AgreementActionPolicyReceiptCodec.encode(result), Instant.now());
                return result;
            });
        } catch (RuntimeException failure) {
            idempotency.abandon(scopedKey);
            throw failure;
        }
    }

    private AgreementActionPolicyView replayActionPolicyIfPresent(String scopedKey, String fingerprint) {
        IdempotentRequestLog.RecordedResult existing = idempotency.find(scopedKey).orElse(null);
        if (existing == null) return null;
        if (!existing.requestFingerprint().equals(fingerprint)) {
            throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键被不同适用条款配置复用");
        }
        if (existing.resultRef() == null) {
            throw ErrorCode.IDEMPOTENT_REPLAY.of("同一适用条款配置正在处理，请稍后以同一键重试");
        }
        try {
            return AgreementActionPolicyReceiptCodec.decode(existing.resultRef());
        } catch (RuntimeException malformedSnapshot) {
            throw ErrorCode.INTERNAL_ERROR.of("适用条款配置幂等回执无法读取", malformedSnapshot);
        }
    }

    private AgreementActionPolicyService requireActionPolicies() {
        if (actionPolicies == null) throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("适用条款策略未装配");
        return actionPolicies;
    }

    private static AgreementActionPolicyView toActionPolicyView(AgreementActionPolicy policy) {
        return new AgreementActionPolicyView(AdminStateVocabulary.requireEmitted(
                "AgreementActionPolicy.actionKey", policy.actionKey()), policy.editRevision(),
                policy.clauses().stream().map(clause -> new AgreementActionClauseView(
                        clause.docKey(), clause.explicitConsentRequired())).toList(),
                policy.updatedBy(), policy.updatedAt());
    }

    // ------------------------------------------------------------------ 契约形状

    /** 列表响应：不含正文。 */
    public record AgreementListResponse(List<AgreementSummaryView> items, String nextCursor, boolean hasMore) {
        public AgreementListResponse {
            items = List.copyOf(items);
        }
    }

    public record AgreementActionPolicyView(String actionKey, long editRevision,
            List<AgreementActionClauseView> clauses, String updatedBy, Instant updatedAt) {
        public AgreementActionPolicyView {
            clauses = List.copyOf(clauses);
        }
    }

    public record AgreementActionClauseView(String docKey, boolean explicitConsentRequired) { }

    public record AgreementActionPolicyUpdateRequest(@NotNull @Min(0) Long editRevision,
            @NotNull @Size(max = 20) List<@NotNull @Valid AgreementActionClauseRequest> clauses,
            @NotBlank @Size(min = 2, max = REASON_MAX) String reason) {
    }

    public record AgreementActionClauseRequest(
            @jakarta.validation.constraints.Pattern(regexp = "^[A-Z][A-Z0-9_-]{0,63}$") @NotBlank String docKey,
            @NotNull Boolean explicitConsentRequired) { }

    public record AgreementRevisionListResponse(List<AgreementRevisionSummaryView> items,
                                                String nextCursor, boolean hasMore) {
        public AgreementRevisionListResponse {
            items = List.copyOf(items);
        }
    }

    public record AgreementRevisionSummaryView(String revisionId, String version,
                                               String title, String operator, Instant publishedAt) {
    }

    public record AgreementRevisionView(String revisionId, String version,
                                        String title, String content, String publishedBy,
                                        Instant publishedAt, String previewContent, AgreementDirectory directory) {
    }

    /**
     * 列表行：docKey/title/version/status/operator/updatedAt（与契约 AgreementDocumentSummary 同形）。
     *
     * <p>故意与 {@link AgreementDocumentView} 差一格：列表行用 {@code operator} 而详情行用
     * {@code updatedBy}——H 段出参闸靠字段集定位"这一处发射的是哪一张行"，差一格才不歧义。
     */
    public record AgreementSummaryView(String docKey, String title, String version, String status,
                                       String operator, Instant updatedAt, long editRevision,
                                       boolean hasDraft, Long draftEditRevision, AgreementDirectory directory) {
    }

    /** 详情响应（含正文富文本）。 */
    public record AgreementDocumentView(String docKey, String title, String content, String version,
                                        String status, String updatedBy, Instant updatedAt,
                                       Instant createdAt, long editRevision, AgreementDirectory directory) {
    }

    /** 改写请求：title/content/version + 变更理由（审计用）。 */
    public record AgreementUpdateRequest(
            @NotBlank @Size(max = 128) String title,
            @NotBlank String content,
            @NotBlank @Size(max = 32) String version,
            @NotNull @Min(0) Long editRevision,
            @NotBlank @Size(min = 2, max = REASON_MAX) String reason,
            @Valid AgreementDirectoryInput directory) {
        public AgreementUpdateRequest(String title, String content, String version, Long editRevision, String reason) {
            this(title, content, version, editRevision, reason, null);
        }
    }

    public record AgreementCreateRequest(
            @NotBlank @Size(max = 128) String title,
            @NotBlank String content,
            @NotBlank @Size(max = 32) String version,
            @NotBlank @Size(min = 2, max = REASON_MAX) String reason,
            @Valid AgreementDirectoryInput directory) {
        public AgreementCreateRequest(String title, String content, String version, String reason) {
            this(title, content, version, reason, null);
        }
    }

    public record AgreementDirectoryInput(
            @NotNull @Size(max = 280) String summary,
            @NotNull @Size(max = 48) String category,
            @NotNull @Min(0) @Max(9999) Integer displayOrder,
            @NotNull Boolean pinned,
            @NotNull Boolean listed) {
        AgreementDirectory toValue() {
            return new AgreementDirectory(summary, category, displayOrder, pinned, listed);
        }
    }

    /** 发布/下线请求：携带管理列表所见修订号和审计理由。 */
    public record AgreementStateChangeRequest(
            @NotNull @Min(0) Long editRevision,
            @NotBlank @Size(min = 2, max = REASON_MAX) String reason) {
    }

    public record AgreementOfflineRequest(
            @NotNull @Min(0) Long editRevision,
            @NotBlank @Size(min = 2, max = REASON_MAX) String reason,
            @jakarta.validation.constraints.Pattern(regexp = "^[A-Z][A-Z0-9_-]{0,63}$") String replacementDocKey) {
    }

    private static void requirePlatformAdmin(ActiveTenant admin) {
        if (!admin.isPlatformAdmin()) {
            throw ErrorCode.ACCESS_DENIED.of("全平台协议发布和下线仅限平台管理员");
        }
    }

    private static AgreementDocumentView toView(AgreementDocument doc) {
        if (doc.status() == null) {
            throw ErrorCode.INTERNAL_ERROR.of("协议文档状态缺失: " + doc.docKey());
        }
        return new AgreementDocumentView(
                AdminStateVocabulary.requireAgreementDocKey(doc.docKey()),
                doc.title(),
                doc.content(),
                doc.version(),
                AdminStateVocabulary.requireEmitted("AgreementDocument.status", doc.status().name()),
                doc.updatedBy(),
                doc.updatedAt(),
                doc.createdAt(),
                doc.editRevision(),
                doc.directory());
    }
}
