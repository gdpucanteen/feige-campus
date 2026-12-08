package com.feige.v2.web.rest;

import com.feige.v2.platform.operation.AgreementDocument;
import com.feige.v2.platform.operation.AgreementDirectory;
import com.feige.v2.platform.operation.AgreementDocumentPage;
import com.feige.v2.platform.operation.AgreementService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * 协议/政策文档公开读（V109）：{@code GET /api/v2/agreements/{docKey}}；
 * V-20 同意闭环追加 {@code GET /api/v2/agreements/consents-required}。
 *
 * <p>免登录：路径登记在 {@code V2GatewayProperties.DEFAULT_PUBLIC_PATHS}（{@code /api/v2/agreements/}
 * 前缀）。只回 {@code PUBLISHED} 行；DRAFT/OFFLINE 或未登记的 docKey 一律 404——
 * 不向匿名调用者泄漏"这篇草稿存在"这一事实。
 *
 * <p>详情响应只含 title/version/content/updatedAt（不含 status、updatedBy、createdAt）：
 * C 端协议页只需要"展示这一份"，状态字段是管理端概念。
 */
@RestController
public class V2AgreementPublicController {

    private final AgreementService agreements;

    public V2AgreementPublicController(AgreementService agreements) {
        this.agreements = Objects.requireNonNull(agreements, "agreements");
    }

    /** 已发布协议/规则目录；稳定键游标分页，不含正文和管理信息。 */
    @GetMapping("/api/v2/agreements")
    public AgreementPublicListView listPublished(@RequestParam(required = false) String cursor,
                                                  @RequestParam(required = false) String category,
                                                  @RequestParam(defaultValue = "50") int limit) {
        AgreementDocumentPage page = agreements.listPublished(cursor, limit, category);
        return new AgreementPublicListView(page.items().stream()
                .map(summary -> new AgreementPublicSummaryView(summary.docKey(), summary.title(),
                        summary.version(), summary.updatedAt(), summary.directory()))
                .toList(), page.nextCursor(), page.hasMore());
    }

    @GetMapping("/api/v2/agreements/{docKey}")
    public AgreementPublicView getPublished(@PathVariable String docKey, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        AgreementDocument doc = agreements.getPublished(docKey);
        // 公开读只回 PUBLISHED：status 恒为 PUBLISHED，但契约 AgreementDocument.required 含 status，
        // 这里按契约形状回（客户端可以用它做"这一版已发布"的本地断言）。
        return new AgreementPublicView(doc.docKey(), doc.title(), doc.content(), doc.version(),
                doc.status().name(), doc.updatedAt(), doc.editRevision(), doc.directory());
    }

    /**
     * 注册流程必须同意的协议及其当前 PUBLISHED 版本（V-20 同意闭环，免登录——注册页拿到
     * 令牌前就要渲染勾选区）。
     *
     * <p>键集与顺序由服务端固定（USER_AGREEMENT → PRIVACY_POLICY，与 identity 侧注册校验
     * 的必同意集同一字符串约定），不是请求参数；某条未发布（DRAFT/OFFLINE）时该条目
     * <b>缺席</b>而不是 404——客户端如实呈现空态即可，不伪造版本。有界清单：键集封死，
     * 一次拉全、不翻页。版本是注册 consents 的唯一取值来源（客户端不得自造）。
     */
    @GetMapping("/api/v2/agreements/consents-required")
    public List<ConsentRequiredView> consentsRequired() {
        return REGISTRATION_REQUIRED_KEYS.stream()
                .flatMap(key -> agreements.findPublishedSummary(key).stream()
                        .map(summary -> new ConsentRequiredView(summary.docKey(), summary.version(),
                                summary.title(), agreementPageUrl(summary.docKey()))))
                .toList();
    }

    /** 注册必须同意的两条；与 identity 侧 {@code ConsentRules.REGISTRATION_REQUIRED} 同一口径。 */
    private static final List<String> REGISTRATION_REQUIRED_KEYS = List.of(
            AgreementDocument.KEY_USER_AGREEMENT,
            AgreementDocument.KEY_PRIVACY_POLICY);

    /** 协议正文页路径：小程序与 H5 共用同一 v2 页面（docKey 由该页经公开读接口拉正文）。 */
    private static String agreementPageUrl(String docKey) {
        return "/v2/pages/agreement/index?docKey=" + docKey;
    }

    /** 契约 {@code AgreementDocument}（公开读形态：与管理端详情同形，但不含 updatedBy/createdAt）。 */
    public record AgreementPublicView(String docKey, String title, String content, String version,
                                      String status, Instant updatedAt, long editRevision, AgreementDirectory directory) {
    }

    public record AgreementPublicListView(List<AgreementPublicSummaryView> items, String nextCursor, boolean hasMore) {
    }

    public record AgreementPublicSummaryView(String docKey, String title, String version, Instant updatedAt,
                                             AgreementDirectory directory) {
    }

    /** 契约 {@code ConsentRequiredDocument}：勾选区渲染名（name）+ 正文页路径（url）+ 随注册提交的版本。 */
    public record ConsentRequiredView(String docKey, String version, String name, String url) {
    }
}
