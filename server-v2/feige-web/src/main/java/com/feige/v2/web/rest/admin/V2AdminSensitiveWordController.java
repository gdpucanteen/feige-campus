package com.feige.v2.web.rest.admin;

import java.util.List;
import java.util.Objects;

import com.feige.v2.content.application.SensitiveWordService;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端本地敏感词库（V82 fail-safe 内容过滤）：{@code /api/v2/admin/sensitive-words}。
 *
 * <p>词表是发布链路本地判定的直接输入：命中即转人工、绝不自动发布。每个学校管自己的词
 * （tenant 谓词一律取自 {@link ActiveTenant}，请求里没有任何租户入参），角色口径是
 * 校级管理员档（{@link V2AdminRequests#schoolAdministrator}）——内容版主不在此档，
 * 过滤词表的变更权比审核处置权更靠近线上行为。
 *
 * <p>全部写动作落 {@code operation_audit}（SENSITIVE_WORD_ADD / SENSITIVE_WORD_REMOVE，
 * {@code requiresApproval=false}——词表变更不触碰资金，理由是唯一的闸）。批量添加按
 * "一次请求 = 一行审计"登记：targetId 留空，明细进 after_summary。审计理由宽度与
 * {@link AdminAuditService#REASON_MINIMUM} 同源，请求校验先行，动作生效之后才有审计行
 * （避免"动作已生效、回执却 400 且无审计行"的那一格）。
 */
@RestController
@RequestMapping("/api/v2/admin/sensitive-words")
public class V2AdminSensitiveWordController {

    /** 审计理由的契约宽度：与 {@code AdminSensitiveWordStateRequest.reason} 同源。 */
    private static final int REASON_MAX = 512;

    private final SensitiveWordService words;
    private final AdminAuditService adminAudit;

    public V2AdminSensitiveWordController(SensitiveWordService words, AdminAuditService adminAudit) {
        this.words = Objects.requireNonNull(words, "words");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
    }

    /** 词表列表（单页有界 ≤200，enabled 可选过滤）。 */
    @GetMapping
    public SensitiveWordListView list(@RequestParam(required = false) Boolean enabled,
                                      @RequestParam(defaultValue = "200") int limit,
                                      HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.schoolAdministrator(request);
        return new SensitiveWordListView(words.list(actor.tenantId(), enabled, limit));
    }

    /** 批量添加（请求内 + 库内去重，重复词如实回告）；整批落一行审计。 */
    @PostMapping
    public SensitiveWordAddResultView add(@RequestBody @Valid SensitiveWordAddRequest body,
                                          HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.schoolAdministrator(request);
        SensitiveWordService.AddResult result = words.addWords(actor.tenantId(), body.words());
        String summary = "新增 " + result.added().size() + " 个敏感词";
        if (!result.added().isEmpty()) {
            summary += ": " + joinWords(result.added().stream().map(SensitiveWordService.WordView::word).toList());
        }
        if (!result.duplicateWords().isEmpty()) {
            summary += "；重复跳过 " + result.duplicateWords().size() + " 个: "
                    + joinWords(result.duplicateWords());
        }
        adminAudit.record(actor, AdminAuditService.SensitiveAction.SENSITIVE_WORD_ADD,
                "sensitive_word", null, body.reason(), null, null, summary,
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new SensitiveWordAddResultView(result.added(), result.duplicateWords());
    }

    /** 启用/停用（版本 CAS，409=并发冲突）；停用把词移出生效池，词行留档可追溯。 */
    @PostMapping("/{id}/state")
    public SensitiveWordService.WordView setState(@PathVariable String id,
                                            @RequestBody @Valid SensitiveWordStateRequest body,
                                            HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.schoolAdministrator(request);
        PublicId wordId = parseId(id);
        SensitiveWordService.WordView row = words.setEnabled(actor.tenantId(), wordId, body.enabled(),
                body.expectedRevision());
        // 语义映射：启用 = 词回到生效池（ADD），停用 = 词移出生效池（REMOVE）——
        // 审计目录只有这两枚码，按"对线上过滤行为的影响方向"归档。
        adminAudit.record(actor,
                body.enabled() ? AdminAuditService.SensitiveAction.SENSITIVE_WORD_ADD
                        : AdminAuditService.SensitiveAction.SENSITIVE_WORD_REMOVE,
                "sensitive_word", wordId, body.reason(), null,
                "enabled=" + !body.enabled() + " v" + body.expectedRevision(),
                "enabled=" + body.enabled() + " v" + row.revision() + " word=" + row.word(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return row;
    }

    /** 删除一个词（连词表行一并移除）；理由必填（审计），行不存在 404。 */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable String id,
                       @RequestParam("reason") String reason,
                       HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.schoolAdministrator(request);
        PublicId wordId = parseId(id);
        // 审计行要在动作生效后仍可读出"删的是什么"：先取行视图（404 在这里发生），再删，再登记。
        SensitiveWordService.WordView row = words.find(actor.tenantId(), wordId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("敏感词不存在: " + id));
        words.remove(actor.tenantId(), wordId);
        adminAudit.record(actor, AdminAuditService.SensitiveAction.SENSITIVE_WORD_REMOVE,
                "sensitive_word", wordId, reason, null,
                "enabled=" + row.enabled() + " word=" + row.word(), "已删除",
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
    }

    // ------------------------------------------------------------------ 契约形状

    /** 批量添加请求：词数与词长同契约（2~64 字 × 200 个），理由必填（审计）。 */
    public record SensitiveWordAddRequest(
            @NotEmpty @Size(max = 200) List<@NotBlank @Size(min = 2, max = 64) String> words,
            @NotBlank @Size(min = 2, max = REASON_MAX) String reason) {
    }

    /** 启停请求：expectedRevision 版本 CAS（不一致 409），理由必填（审计）。 */
    public record SensitiveWordStateRequest(@NotNull Boolean enabled,
                                            @NotNull Long expectedRevision,
                                            @NotBlank @Size(min = 2, max = REASON_MAX) String reason) {
    }

    /** 行视图直接复用应用服务投影（{@code WordView}）：id/word/enabled/revision/createdAt/updatedAt。 */
    public record SensitiveWordListView(List<SensitiveWordService.WordView> items) {
    }

    public record SensitiveWordAddResultView(List<SensitiveWordService.WordView> items,
                                             List<String> duplicateWords) {
    }

    // ------------------------------------------------------------------ 私有

    private static PublicId parseId(String raw) {
        try {
            return PublicId.parse(raw);
        } catch (RuntimeException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("敏感词 ID 形状非法");
        }
    }

    private static String joinWords(List<String> words) {
        // 审计摘要只拼词表内容（管理配置，非用户正文），超长截断。
        String joined = String.join("、", words);
        return joined.length() <= 300 ? joined : joined.substring(0, 300) + "…";
    }
}
