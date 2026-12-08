package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.Objects;

/**
 * 协议/政策文档（V109 {@code agreement_document}）：平台级 GLOBAL 行。
 *
 * <p>{@link Status} 三态机：
 * <ul>
 *   <li>{@code DRAFT}：草稿，仅管理端可见，可反复改写 title/content/version；</li>
 *   <li>{@code PUBLISHED}：已发布，C 端公开读接口回这一份；改写保存到独立草稿，
 *       待下次发布时才替换线上正文；</li>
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

    /** 系统内置协议的稳定 doc_key；自定义规则文章由服务端生成 ARTICLE_ 键。 */
    public static final String KEY_USER_AGREEMENT = "USER_AGREEMENT";
    public static final String KEY_PRIVACY_POLICY = "PRIVACY_POLICY";
    public static final String KEY_RIDER_AGREEMENT = "RIDER_AGREEMENT";
    public static final String KEY_MEMBERSHIP_AGREEMENT = "MEMBERSHIP_AGREEMENT";

    /*
     * 规则中心（V165）：协议之外的四类运营规则与两类公示，与协议共用同一张表、同一套
     * DRAFT→PUBLISHED→OFFLINE 状态机。分键而不是塞进 USER_AGREEMENT 的原因：
     *   - 平台规则需要单独版本号与单独生效时间（用户协议改版和版规改版不是同一件事）；
     *   - 举报/处罚话术要能引用"违反《社区公约》第 N 条"，需要一个稳定的文档标识；
     *   - 留证：监管检查时"规则是否公示、何时公示"要能按文档粒度回答。
     */

    /** 社区公约（论坛言行、版块规则的上位规则）。 */
    public static final String KEY_COMMUNITY_CONVENTION = "COMMUNITY_CONVENTION";
    /** 二手交易规则（发布、验货、发货、退款、禁售清单入口）。 */
    public static final String KEY_TRADING_RULES = "TRADING_RULES";
    /** 跑腿服务规则（下单、接单、超时、遗失、加价、保险）。 */
    public static final String KEY_ERRAND_RULES = "ERRAND_RULES";
    /** 纠纷处理规则（举证、时限、平台介入、处理结果与申诉）。 */
    public static final String KEY_DISPUTE_RULES = "DISPUTE_RULES";
    /** 未成年人保护规则（年龄门槛、监护人同意、青少年模式说明）。 */
    public static final String KEY_MINOR_PROTECTION = "MINOR_PROTECTION";
    /** 平台主体信息公示（经营者名称、统一社会信用代码、ICP/EDI、客服与投诉渠道）。 */
    public static final String KEY_PLATFORM_INFO = "PLATFORM_INFO";

    private final String docKey;
    private final String title;
    private final String content;
    private final String version;
    private final Status status;
    private final String updatedBy;
    private final Instant updatedAt;
    private final Instant createdAt;
    private final long editRevision;
    private final AgreementDirectory directory;

    public AgreementDocument(String docKey, String title, String content, String version,
                             Status status, String updatedBy, Instant updatedAt, Instant createdAt) {
        this(docKey, title, content, version, status, updatedBy, updatedAt, createdAt, 0L);
    }

    public AgreementDocument(String docKey, String title, String content, String version,
                             Status status, String updatedBy, Instant updatedAt, Instant createdAt,
                             long editRevision) {
        this(docKey, title, content, version, status, updatedBy, updatedAt, createdAt, editRevision,
                AgreementDirectory.DEFAULT);
    }

    public AgreementDocument(String docKey, String title, String content, String version,
                             Status status, String updatedBy, Instant updatedAt, Instant createdAt,
                             long editRevision, AgreementDirectory directory) {
        this.docKey = Objects.requireNonNull(docKey, "docKey");
        this.title = Objects.requireNonNull(title, "title");
        this.content = Objects.requireNonNull(content, "content");
        this.version = Objects.requireNonNull(version, "version");
        this.status = Objects.requireNonNull(status, "status");
        this.updatedBy = updatedBy;
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        if (editRevision < 0) throw new IllegalArgumentException("editRevision 不能为负数");
        this.editRevision = editRevision;
        this.directory = Objects.requireNonNull(directory, "directory");
    }

    public String docKey() { return docKey; }
    public String title() { return title; }
    public String content() { return content; }
    public String version() { return version; }
    public Status status() { return status; }
    public String updatedBy() { return updatedBy; }
    public Instant updatedAt() { return updatedAt; }
    public Instant createdAt() { return createdAt; }
    public long editRevision() { return editRevision; }
    public AgreementDirectory directory() { return directory; }

    /** 列表页用的瘦身形：不含 content（富文本可能数百 KB），减少管理端首屏负载。 */
    public Summary toSummary() {
        return new Summary(docKey, title, version, status, updatedBy, updatedAt, editRevision,
                false, null, directory);
    }

    /** 列表页行（不含正文）。 */
    public record Summary(String docKey, String title, String version, Status status,
                          String updatedBy, Instant updatedAt, long editRevision, boolean hasDraft,
                          Long draftEditRevision, AgreementDirectory directory) {
        public Summary(String docKey, String title, String version, Status status,
                       String updatedBy, Instant updatedAt, long editRevision, boolean hasDraft,
                       Long draftEditRevision) {
            this(docKey, title, version, status, updatedBy, updatedAt, editRevision, hasDraft, draftEditRevision,
                    AgreementDirectory.DEFAULT);
        }

        public Summary(String docKey, String title, String version, Status status,
                       String updatedBy, Instant updatedAt, long editRevision) {
            this(docKey, title, version, status, updatedBy, updatedAt, editRevision, false, null);
        }
        public Summary {
            Objects.requireNonNull(docKey, "docKey");
            Objects.requireNonNull(title, "title");
            Objects.requireNonNull(version, "version");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(updatedAt, "updatedAt");
            Objects.requireNonNull(directory, "directory");
            if (editRevision < 0) throw new IllegalArgumentException("editRevision 不能为负数");
            if (hasDraft != (draftEditRevision != null) || (draftEditRevision != null && draftEditRevision < 0)) {
                throw new IllegalArgumentException("hasDraft 与 draftEditRevision 不一致");
            }
        }
    }
}
