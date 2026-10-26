package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.Objects;

/**
 * 协议/政策文档（V109 {@code agreement_document}）：平台级 GLOBAL 行。
 *
 * <p>{@link Status} 三态机：
 * <ul>
 *   <li>{@code DRAFT}：草稿，仅管理端可见，可反复改写 title/content/version；</li>
 *   <li>{@code PUBLISHED}：已发布，C 端公开读接口回这一份；行内字段冻结，
 *       要改必须先 {@code OFFLINE} 再 {@code PUBLISHED}（或改 DRAFT 后重新发布）；</li>
 *   <li>{@code OFFLINE}：已下线，C 端 404；可再次发布回到 {@code PUBLISHED}。</li>
 * </ul>
 *
 * <p>{@code version} 是对外展示的文案版本号（如 {@code v1.0}），不是乐观锁——
 * 每次更新由管理员显式指定，便于用户在登录弹窗里看到"协议已更新至 vN.N"。
 */
public final class AgreementDocument {

    /** 文档状态机值域；与 {@code agreement_document.status} 列的 ck 约束逐项对齐。 */
    public enum Status {
        DRAFT,
        PUBLISHED,
        OFFLINE
    }

    /** 已登记的 doc_key 值域；新增键必须先改表注释与公开路径口径。 */
    public static final String KEY_USER_AGREEMENT = "USER_AGREEMENT";
    public static final String KEY_PRIVACY_POLICY = "PRIVACY_POLICY";
    public static final String KEY_RIDER_AGREEMENT = "RIDER_AGREEMENT";
    public static final String KEY_MEMBERSHIP_AGREEMENT = "MEMBERSHIP_AGREEMENT";

    private final String docKey;
    private final String title;
    private final String content;
    private final String version;
    private final Status status;
    private final String updatedBy;
    private final Instant updatedAt;
    private final Instant createdAt;

    public AgreementDocument(String docKey, String title, String content, String version,
                             Status status, String updatedBy, Instant updatedAt, Instant createdAt) {
        this.docKey = Objects.requireNonNull(docKey, "docKey");
        this.title = Objects.requireNonNull(title, "title");
        this.content = Objects.requireNonNull(content, "content");
        this.version = Objects.requireNonNull(version, "version");
        this.status = Objects.requireNonNull(status, "status");
        this.updatedBy = updatedBy;
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
    }

    public String docKey() { return docKey; }
    public String title() { return title; }
    public String content() { return content; }
    public String version() { return version; }
    public Status status() { return status; }
    public String updatedBy() { return updatedBy; }
    public Instant updatedAt() { return updatedAt; }
    public Instant createdAt() { return createdAt; }

    /** 列表页用的瘦身形：不含 content（富文本可能数百 KB），减少管理端首屏负载。 */
    public Summary toSummary() {
        return new Summary(docKey, title, version, status, updatedBy, updatedAt);
    }

    /** 列表页行（不含正文）。 */
    public record Summary(String docKey, String title, String version, Status status,
                          String updatedBy, Instant updatedAt) {
        public Summary {
            Objects.requireNonNull(docKey, "docKey");
            Objects.requireNonNull(title, "title");
            Objects.requireNonNull(version, "version");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(updatedAt, "updatedAt");
        }
    }
}
