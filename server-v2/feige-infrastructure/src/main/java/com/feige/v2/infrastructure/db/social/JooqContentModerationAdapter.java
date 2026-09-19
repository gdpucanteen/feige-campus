package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.SocialValues.bytes;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.Objects;

import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.infrastructure.db.JooqAuditTrail;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.port.ContentModerationPort;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * 内容治理动作端口（{@link ContentModerationPort}）的适配：举报联动折叠/隐藏内容。
 *
 * <p>落在内容自己的事实表上（{@code content} 状态列 + {@code content_report} 举报链路校验），
 * 不新建审核表：举报链路的"审计痕迹"就是 {@code content_report} 行本身，治理动作另落
 * {@code security_event}（经 {@link JooqAuditTrail} 的安全事件通道——折叠是策略结果，
 * 执行者不是登录态用户，这与 {@code operation_audit.actor_id NOT NULL} 的分工一致）。
 *
 * <p>状态映射与幂等（CAS + 版本，查影响行数）：
 * <ul>
 *   <li>V1 内容状态机没有独立的 COLLAPSED 态，折叠与治理隐藏共用 {@code HIDDEN}；
 *       {@code requestExpand} 把它 CAS 回 {@code PUBLISHED}。</li>
 *   <li>折叠/隐藏只在 {@code state='PUBLISHED'} 且未删除、且内容与举报同租户时生效，写
 *       {@code version = version + 1}；重复请求影响 0 行，返回 false——
 *       "同一 reportId 重复请求只生效一次"由此成立（终态即无操作，不会误伤）。</li>
 *   <li>撤销折叠要求举报行存在且 target 指向该内容（"同一举报链路"），举报被驳回后的
 *       解除折叠正是通过这条校验放行（举报行还在，无论其状态是 REJECTED 还是 FOLDED）。</li>
 * </ul>
 */
public final class JooqContentModerationAdapter implements ContentModerationPort {

    private static final Table<?> CONTENT = table(name("content"));
    private static final Table<?> REPORT = table(name("content_report"));

    private static final Field<byte[]> CONTENT_ID = field(name("content", "id"), byte[].class);
    private static final Field<Long> CONTENT_TENANT_ID = field(name("content", "tenant_id"), Long.class);
    private static final Field<String> CONTENT_STATE = field(name("content", "state"), String.class);
    private static final Field<Object> CONTENT_DELETED_AT = field(name("content", "deleted_at"));
    private static final Field<Long> CONTENT_VERSION = field(name("content", "version"), Long.class);

    private static final Field<byte[]> REPORT_ID = field(name("content_report", "id"), byte[].class);
    private static final Field<Long> REPORT_TENANT_ID = field(name("content_report", "tenant_id"), Long.class);
    private static final Field<byte[]> REPORT_TARGET_ID = field(name("content_report", "target_id"), byte[].class);
    private static final Field<String> REPORT_TARGET_TYPE = field(name("content_report", "target_type"), String.class);

    static final String AUDIT_KIND_COLLAPSE = "social.content-moderation.collapse";
    static final String AUDIT_KIND_HIDE = "social.content-moderation.hide";
    static final String AUDIT_KIND_EXPAND = "social.content-moderation.expand";

    private final DSLContext dsl;
    private final JooqAuditTrail auditTrail;
    private final com.feige.v2.kernel.time.TimeProvider time;

    public JooqContentModerationAdapter(DSLContext dsl, JooqAuditTrail auditTrail,
                                        com.feige.v2.kernel.time.TimeProvider time) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.auditTrail = Objects.requireNonNull(auditTrail, "auditTrail");
        this.time = Objects.requireNonNull(time, "time");
    }

    @Override
    public boolean requestCollapse(PublicId contentId, PublicId reportId, PublicId actorId, String reason) {
        return moderate(contentId, reportId, actorId, reason, ContentStatus.PUBLISHED, ContentStatus.HIDDEN,
                AUDIT_KIND_COLLAPSE);
    }

    @Override
    public boolean requestHide(PublicId contentId, PublicId reportId, PublicId actorId, String reason) {
        return moderate(contentId, reportId, actorId, reason, ContentStatus.PUBLISHED, ContentStatus.HIDDEN,
                AUDIT_KIND_HIDE);
    }

    @Override
    public boolean requestExpand(PublicId contentId, PublicId reportId, PublicId actorId, String reason) {
        // "同一举报链路内"校验在 moderate 内先行（举报行存在且指向该内容），不满足时绝不动内容状态。
        return moderate(contentId, reportId, actorId, reason, ContentStatus.HIDDEN, ContentStatus.PUBLISHED,
                AUDIT_KIND_EXPAND);
    }

    /** 返回 false 都代表"没有生效"（已折叠/已删除/跨租户/不存在），不代表"稍后重试会生效"。 */
    private boolean moderate(PublicId contentId, PublicId reportId, PublicId actorId, String reason,
                             ContentStatus expected, ContentStatus target, String auditKind) {
        Long tenantId = reportTenant(reportId);
        if (tenantId == null || !reportLinks(reportId, contentId)) {
            return false;
        }
        int affected = dsl.update(CONTENT)
                .set(CONTENT_STATE, target.name())
                .set(CONTENT_VERSION, CONTENT_VERSION.add(1L))
                .where(CONTENT_ID.eq(bytes(contentId)))
                .and(CONTENT_TENANT_ID.eq(tenantId))
                .and(CONTENT_STATE.eq(expected.name()))
                .and(CONTENT_DELETED_AT.isNull())
                .execute();
        if (affected == 0) {
            return false;
        }
        auditTrail.recordSecurityKind(auditKind, tenantId, actorId,
                "contentId=" + contentId.value()
                        + ";reportId=" + reportId.value()
                        + ";reason=" + SocialValues.truncate(reason, 256),
                time.now(), null);
        return true;
    }

    private Long reportTenant(PublicId reportId) {
        Record row = dsl.select(REPORT_TENANT_ID).from(REPORT)
                .where(REPORT_ID.eq(bytes(reportId)))
                .limit(1)
                .fetchOne();
        return row == null ? null : row.get(REPORT_TENANT_ID);
    }

    private boolean reportLinks(PublicId reportId, PublicId contentId) {
        return dsl.fetchExists(dsl.selectOne().from(REPORT)
                .where(REPORT_ID.eq(bytes(reportId)))
                .and(REPORT_TARGET_ID.eq(bytes(contentId)))
                .and(REPORT_TARGET_TYPE.eq(com.feige.v2.social.domain.ReactionTargetType.CONTENT.name())));
    }

    /** 供测试核对：DATETIME(6) 绑定统一走 SocialValues 的 UTC 口径。 */
    static LocalDateTime utcAnchor(java.time.Instant instant) {
        return SocialValues.utc(instant);
    }
}
