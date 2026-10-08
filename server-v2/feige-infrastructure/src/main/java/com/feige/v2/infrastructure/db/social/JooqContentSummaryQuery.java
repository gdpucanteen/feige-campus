package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.SocialValues.id;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireColumn;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.util.Objects;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.ContentSummary;
import com.feige.v2.social.port.ContentAccessQueryPort;
import com.feige.v2.social.port.ContentSummaryQueryPort;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * 内容摘要读模型端口（{@link ContentSummaryQueryPort}）：
 * 摘要 = 访问判定（复用 {@link JooqSocialContentAccessQuery}，即内容侧唯一策略实现）+ 正文解密。
 * 拒绝时只给占位文案（并且不携带作者标识，见 ContentSummary 聚合的不变量校验）；
 * 放行时返回<b>全文</b>——端口契约禁止社交侧自行截断（每多一次截断就多一个口径出口）。
 *
 * <p>{@code body_ciphertext} 的 AAD 约定（{@code content:<id>:body}）在此集中定义。
 * 内容仓储组落地时如采用不同 AAD，只改 {@link #contentBodyAad(PublicId)} 一处。
 */
public final class JooqContentSummaryQuery implements ContentSummaryQueryPort {

    private static final Table<?> CONTENT = table(name("content"));

    private static final Field<byte[]> ID = field(name("content", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("content", "tenant_id"), Long.class);
    private static final Field<byte[]> AUTHOR_ID = field(name("content", "author_id"), byte[].class);
    private static final Field<Boolean> ANONYMOUS = field(name("content", "anonymous"), Boolean.class);
    private static final Field<byte[]> PSEUDONYM_ID = field(name("content", "author_pseudonym_id"), byte[].class);
    private static final Field<Long> POLICY_VERSION = field(name("content", "policy_version"), Long.class);
    private static final Field<byte[]> BODY_CIPHERTEXT = field(name("content", "body_ciphertext"), byte[].class);
    /**
     * 首图媒体（通知卡片缩略图）：position=0 的配图且媒体本体 APPROVED、未删。
     * 标量子查询而不是 JOIN，避免多行乘积破坏摘要单行语义；无配图返回 NULL。
     * 用原生 SQL 字段（name() 会被 jOOQ 当标识符加引号），content.id 引用外层表。
     */
    static final Field<byte[]> FIRST_MEDIA_ID = org.jooq.impl.DSL.field(
            "(select cm0.media_id from content_media cm0"
                    + " join media_object mo0 on mo0.id = cm0.media_id"
                    + " and mo0.deleted_at is null and mo0.moderation_state = 'APPROVED'"
                    + " where cm0.content_id = content.id and cm0.position = 0"
                    + " order by cm0.media_id asc limit 1)", byte[].class).as("first_media_id");

    private final DSLContext dsl;
    private final ContentAccessQueryPort access;
    private final AesGcmCipher cipher;

    public JooqContentSummaryQuery(DSLContext dsl, ContentAccessQueryPort access, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.access = Objects.requireNonNull(access, "access");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public ContentSummary summaryFor(ViewerAccess viewer, PublicId contentId) {
        Objects.requireNonNull(viewer, "viewer");
        Objects.requireNonNull(contentId, "contentId");
        // 端口契约：拒绝必须返回 deny 决策，不得返回 null 让调用方自定默认放行。
        AccessDecision decision = access.decideRead(viewer, contentId);
        Record row = dsl.select(ID, TENANT_ID, AUTHOR_ID, ANONYMOUS, PSEUDONYM_ID, POLICY_VERSION,
                        BODY_CIPHERTEXT, FIRST_MEDIA_ID)
                .from(CONTENT)
                .where(ID.eq(com.feige.v2.infrastructure.db.UuidBytes.toBytes(contentId.uuid())))
                .limit(1)
                .fetchOne();
        if (row == null) {
            // 行不存在与被拒同答：不向任何读者披露存在性。
            return new ContentSummary(contentId, viewer.activeTenantId(), access.policyVersionOf(
                    viewer.activeTenantId()), AccessDecision.MASKED_EXCERPT, null, false, true, false);
        }
        long tenantId = requireColumn(row.get(TENANT_ID), "tenant_id", "内容", contentId);
        boolean deleted = decision.denial() == ErrorCode.CONTENT_DELETED;
        if (!decision.allowed()) {
            return new ContentSummary(contentId, tenantId,
                    requireColumn(row.get(POLICY_VERSION), "policy_version", "内容", contentId),
                    decision.excerpt() == null ? AccessDecision.MASKED_EXCERPT : decision.excerpt(),
                    null, false, true, deleted);
        }
        boolean anonymous = Boolean.TRUE.equals(row.get(ANONYMOUS));
        PublicId exposedAuthorId = anonymous
                ? requireColumn(id(row.get(PSEUDONYM_ID)), "author_pseudonym_id", "内容", contentId)
                : requireColumn(id(row.get(AUTHOR_ID)), "author_id", "内容", contentId);
        String text = row.get(BODY_CIPHERTEXT) == null ? ""
                : cipher.decryptToText(row.get(BODY_CIPHERTEXT), contentBodyAad(contentId));
        return new ContentSummary(contentId, tenantId,
                requireColumn(row.get(POLICY_VERSION), "policy_version", "内容", contentId),
                text, exposedAuthorId, anonymous, false, false,
                row.get(FIRST_MEDIA_ID) == null ? null : id(row.get(FIRST_MEDIA_ID)));
    }

    /**
     * 内容正文密文的 AAD：社交侧读路径单点引用。
     * 内容仓储组（C1）落地时必须复用同一约定或显式修改此处并做数据迁移。
     */
    public static String contentBodyAad(PublicId contentId) {
        return "content:" + contentId.value() + ":body";
    }
}
