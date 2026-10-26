package com.feige.v2.web.rest;

import com.feige.v2.platform.operation.AgreementDocument;
import com.feige.v2.platform.operation.AgreementService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Objects;

/**
 * 协议/政策文档公开读（V109）：{@code GET /api/v2/agreements/{docKey}}。
 *
 * <p>免登录：路径登记在 {@code V2GatewayProperties.DEFAULT_PUBLIC_PATHS}（{@code /api/v2/agreements/}
 * 前缀）。只回 {@code PUBLISHED} 行；DRAFT/OFFLINE 或未登记的 docKey 一律 404——
 * 不向匿名调用者泄漏"这篇草稿存在"这一事实。
 *
 * <p>响应只含 title/version/content/updatedAt（不含 status、updatedBy、createdAt）：
 * C 端协议页只需要"展示这一份"，状态字段是管理端概念。
 */
@RestController
public class V2AgreementPublicController {

    private final AgreementService agreements;

    public V2AgreementPublicController(AgreementService agreements) {
        this.agreements = Objects.requireNonNull(agreements, "agreements");
    }

    @GetMapping("/api/v2/agreements/{docKey}")
    public AgreementPublicView getPublished(@PathVariable String docKey) {
        AgreementDocument doc = agreements.getPublished(docKey);
        // 公开读只回 PUBLISHED：status 恒为 PUBLISHED，但契约 AgreementDocument.required 含 status，
        // 这里按契约形状回（客户端可以用它做"这一版已发布"的本地断言）。
        return new AgreementPublicView(doc.docKey(), doc.title(), doc.content(), doc.version(),
                doc.status().name(), doc.updatedAt());
    }

    /** 契约 {@code AgreementDocument}（公开读形态：与管理端详情同形，但不含 updatedBy/createdAt）。 */
    public record AgreementPublicView(String docKey, String title, String content, String version,
                                      String status, Instant updatedAt) {
    }
}
