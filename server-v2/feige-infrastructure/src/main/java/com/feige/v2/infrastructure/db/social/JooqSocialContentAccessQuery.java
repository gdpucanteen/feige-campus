package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.SocialValues.id;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireColumn;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.content.application.ContentAccessPolicy;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.ContentInteractionVerb;
import com.feige.v2.social.port.ContentAccessQueryPort;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * 内容访问判定端口（{@link ContentAccessQueryPort}）的 infrastructure 适配：
 * 对 {@code content}（V1）<b>只读</b>，判定本身委托给 feige-content 的
 * {@link ContentAccessPolicy}——"谁能读认证用户内容"这条规则在全系统只有一份实现
 * （端口 javadoc 的硬约束；适配器绝不本地复写策略矩阵）。
 *
 * <p>状态闸门（草稿/审核中/隐藏对非作者不可读，删除一律 deny）是快照级判定：
 * {@code ContentAccessPolicy.canRead(viewer, snapshot)} 不带状态语义，适配器按
 * {@code state}/{@code deleted_at} 先行收口，作者本人放行的口径与
 * {@code ContentAccessPolicy#statusGate} 一致（作者永远可读自己的内容，删除除外）。
 */
public final class JooqSocialContentAccessQuery implements ContentAccessQueryPort {

    private static final Table<?> CONTENT = table(name("content"));

    private static final Field<byte[]> ID = field(name("content", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("content", "tenant_id"), Long.class);
    private static final Field<byte[]> AUTHOR_ID = field(name("content", "author_id"), byte[].class);
    private static final Field<String> STATE = field(name("content", "state"), String.class);
    private static final Field<Boolean> COLLAPSED = field(name("content", "collapsed"), Boolean.class);
    private static final Field<String> VISIBILITY = field(name("content", "visibility"), String.class);
    private static final Field<Boolean> ANONYMOUS = field(name("content", "anonymous"), Boolean.class);
    private static final Field<byte[]> PSEUDONYM_ID =
            field(name("content", "author_pseudonym_id"), byte[].class);
    /** 帖主匿名 persona 两列（V138）：读存量列，NULL/残缺时按 pseudonymId 派生兜底（D10）。 */
    private static final Field<String> ANON_ALIAS = field(name("content", "anon_alias"), String.class);
    private static final Field<String> ANON_AVATAR_KEY = field(name("content", "anon_avatar_key"), String.class);
    private static final Field<String> AUTHOR_VERIFICATION =
            field(name("content", "author_verification"), String.class);
    private static final Field<Long> AUTHOR_VERIFICATION_SCHOOL_ID =
            field(name("content", "author_verification_school_id"), Long.class);
    private static final Field<Long> POLICY_VERSION = field(name("content", "policy_version"), Long.class);
    private static final Field<Object> DELETED_AT = field(name("content", "deleted_at"));

    private final DSLContext dsl;
    private final ContentAccessPolicy policy;

    public JooqSocialContentAccessQuery(DSLContext dsl, ContentAccessPolicy policy) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.policy = Objects.requireNonNull(policy, "policy");
    }

    @Override
    public AccessDecision decideRead(ViewerAccess viewer, PublicId contentId) {
        ContentRow row = load(contentId);
        Optional<AccessDecision> blocked = statusGate(viewer, row);
        if (blocked.isPresent()) {
            return blocked.get();
        }
        return policy.canRead(viewer, snapshotOf(row));
    }

    @Override
    public AccessDecision decideInteract(ViewerAccess viewer, PublicId contentId, ContentInteractionVerb verb) {
        ContentRow row = load(contentId);
        Optional<AccessDecision> blocked = statusGate(viewer, row);
        if (blocked.isPresent()) {
            return blocked.get();
        }
        // 内容侧引擎要求"先能读"，交互动作复用同一结论（oracle 泄漏防护在引擎内）。
        return policy.canInteract(viewer, snapshotOf(row), actionOf(verb));
    }

    @Override
    public Optional<ContentGovernanceFact> governanceFactOf(PublicId contentId) {
        Objects.requireNonNull(contentId, "contentId");
        // 申诉受理的事实源：state + collapsed 两列直读。HIDDEN 判定用状态机词表（与内容侧同源），
        // 不在 SQL 里硬编码字符串。
        Record row = dsl.select(AUTHOR_ID, STATE, COLLAPSED).from(CONTENT)
                .where(ID.eq(com.feige.v2.infrastructure.db.UuidBytes.toBytes(contentId.uuid())))
                .limit(1)
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        PublicId authorId = requireColumn(id(row.get(AUTHOR_ID)), "author_id", "内容", contentId);
        ContentStatus status = ContentStatus.valueOf(
                requireColumn(row.get(STATE), "state", "内容", contentId));
        boolean collapsed = Boolean.TRUE.equals(row.get(COLLAPSED));
        return Optional.of(new ContentGovernanceFact(authorId, status == ContentStatus.HIDDEN, collapsed));
    }

    @Override
    public Optional<Long> tenantOf(PublicId contentId) {
        Record row = dsl.select(TENANT_ID).from(CONTENT)
                .where(ID.eq(com.feige.v2.infrastructure.db.UuidBytes.toBytes(contentId.uuid())))
                .limit(1)
                .fetchOne();
        return Optional.ofNullable(row).map(r -> r.get(TENANT_ID));
    }

    @Override
    public boolean deleted(PublicId contentId) {
        Record row = dsl.select(STATE, DELETED_AT).from(CONTENT)
                .where(ID.eq(com.feige.v2.infrastructure.db.UuidBytes.toBytes(contentId.uuid())))
                .limit(1)
                .fetchOne();
        if (row == null) {
            return false;
        }
        return ContentStatus.valueOf(requireColumn(row.get(STATE), "state", "内容", contentId)).deleted()
                || row.get(DELETED_AT) != null;
    }

    @Override
    public long policyVersionOf(long tenantId) {
        return policy.policyOf(tenantId).policyVersion();
    }

    @Override
    public Optional<PublicId> ownerForNotification(PublicId contentId) {
        // 仅服务端通知路由使用；绝不进入视图、事件负载或缓存 key。
        Record row = dsl.select(AUTHOR_ID).from(CONTENT)
                .where(ID.eq(com.feige.v2.infrastructure.db.UuidBytes.toBytes(contentId.uuid())))
                .limit(1)
                .fetchOne();
        return Optional.ofNullable(row).map(r -> id(row.get(AUTHOR_ID)));
    }

    @Override
    public Optional<PublicId> authorOf(long tenantId, PublicId contentId) {
        Objects.requireNonNull(contentId, "contentId");
        return dsl.select(AUTHOR_ID).from(CONTENT).where(ID.eq(SocialValues.bytes(contentId)))
                .and(TENANT_ID.eq(tenantId)).and(DELETED_AT.isNull())
                .fetchOptional(r -> id(r.get(AUTHOR_ID)));
    }

    @Override
    public Optional<ContentPersonaFact> personaFactOf(PublicId contentId) {
        Objects.requireNonNull(contentId, "contentId");
        // 评论 persona 解析的事实源（V138 §4.3）：单行直读内容行，匿名评论写路径才调用（非匿名零开销）。
        Record row = dsl.select(AUTHOR_ID, ANONYMOUS, ANON_ALIAS, ANON_AVATAR_KEY, PSEUDONYM_ID).from(CONTENT)
                .where(ID.eq(com.feige.v2.infrastructure.db.UuidBytes.toBytes(contentId.uuid())))
                .limit(1)
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        PublicId authorId = requireColumn(id(row.get(AUTHOR_ID)), "author_id", "内容", contentId);
        boolean anonymous = Boolean.TRUE.equals(row.get(ANONYMOUS));
        byte[] pseudonymBytes = row.get(PSEUDONYM_ID);
        // 与 db.content 的 JooqAnonymousPersonaAdapter 同口径三段兜底（D10）：固化列可用直读，
        // 列 NULL/残缺但 pseudonymId 在 → 确定性派生；否则 absent（不编造、不抛错打断评论写链）。
        Optional<com.feige.v2.kernel.anon.AnonymousPersona> persona = Optional.empty();
        if (anonymous) {
            String alias = row.get(ANON_ALIAS);
            String avatarKey = row.get(ANON_AVATAR_KEY);
            if (alias != null && !alias.isBlank()
                    && com.feige.v2.kernel.anon.AnonymousPersonaCatalog.isKnownAvatar(avatarKey)) {
                persona = Optional.of(new com.feige.v2.kernel.anon.AnonymousPersona(alias, avatarKey));
            } else if (pseudonymBytes != null) {
                persona = Optional.of(
                        com.feige.v2.kernel.anon.AnonymousPersonaGenerator.legacyDerive(pseudonymBytes));
            }
        }
        return Optional.of(new ContentPersonaFact(authorId, anonymous, persona));
    }

    // ------------------------------------------------------------------ 内部

    private Optional<AccessDecision> statusGate(ViewerAccess viewer, ContentRow row) {
        if (row.status.deleted()) {
            return Optional.of(AccessDecision.deny(ErrorCode.CONTENT_DELETED));
        }
        if (row.status.published()) {
            return Optional.empty();
        }
        boolean author = !viewer.anonymous() && viewer.actorId().equals(row.authorId);
        return author ? Optional.empty() : Optional.of(AccessDecision.deny(ErrorCode.CONTENT_VISIBILITY_DENIED));
    }

    private ContentVisibilitySnapshot snapshotOf(ContentRow row) {
        return new ContentVisibilitySnapshot(row.contentId, row.tenantId, row.authorId, row.authorVerification,
                row.verificationSchoolId, row.anonymous, row.pseudonymId, row.visibility, row.policyVersion);
    }

    private ContentRow load(PublicId contentId) {
        Objects.requireNonNull(contentId, "contentId");
        Record row = dsl.select(ID, TENANT_ID, AUTHOR_ID, STATE, VISIBILITY, ANONYMOUS, PSEUDONYM_ID,
                        AUTHOR_VERIFICATION, AUTHOR_VERIFICATION_SCHOOL_ID, POLICY_VERSION)
                .from(CONTENT)
                .where(ID.eq(com.feige.v2.infrastructure.db.UuidBytes.toBytes(contentId.uuid())))
                .limit(1)
                .fetchOne();
        if (row == null) {
            // 存在性不向无权读者披露：按"策略拒绝"收口而不是 404。
            throw ErrorCode.CONTENT_VISIBILITY_DENIED.of("内容不存在或不可读: " + contentId);
        }
        PublicId loadedId = requireColumn(id(row.get(ID)), "id", "内容", null);
        return new ContentRow(loadedId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "内容", loadedId),
                requireColumn(id(row.get(AUTHOR_ID)), "author_id", "内容", loadedId),
                ContentStatus.valueOf(requireColumn(row.get(STATE), "state", "内容", loadedId)),
                ContentVisibilitySnapshot.Visibility.valueOf(
                        requireColumn(row.get(VISIBILITY), "visibility", "内容", loadedId)),
                Boolean.TRUE.equals(row.get(ANONYMOUS)),
                id(row.get(PSEUDONYM_ID)),
                requireColumn(verificationOf(row.get(AUTHOR_VERIFICATION)), "author_verification", "内容", loadedId),
                row.get(AUTHOR_VERIFICATION_SCHOOL_ID),
                requireColumn(row.get(POLICY_VERSION), "policy_version", "内容", loadedId));
    }

    private static VerificationStatus verificationOf(String raw) {
        if (raw == null || raw.isBlank()) {
            throw ErrorCode.INTERNAL_ERROR.of("内容的 author_verification 列为空");
        }
        return VerificationStatus.fromStorage(raw);
    }

    private static com.feige.v2.content.domain.ContentInteractionAction actionOf(ContentInteractionVerb verb) {
        return switch (verb) {
            case READ -> com.feige.v2.content.domain.ContentInteractionAction.READ;
            case COMMENT -> com.feige.v2.content.domain.ContentInteractionAction.COMMENT;
            case REPLY -> com.feige.v2.content.domain.ContentInteractionAction.REPLY;
            case REACT -> com.feige.v2.content.domain.ContentInteractionAction.LIKE;
            case COLLECT -> com.feige.v2.content.domain.ContentInteractionAction.COLLECT;
            case REPOST -> com.feige.v2.content.domain.ContentInteractionAction.REPOST;
            case SHARE -> com.feige.v2.content.domain.ContentInteractionAction.SHARE;
            case REPORT -> com.feige.v2.content.domain.ContentInteractionAction.REPORT;
        };
    }

    private record ContentRow(PublicId contentId, long tenantId, PublicId authorId, ContentStatus status,
                              ContentVisibilitySnapshot.Visibility visibility, boolean anonymous,
                              PublicId pseudonymId, VerificationStatus authorVerification,
                              Long verificationSchoolId, long policyVersion) {
    }
}
