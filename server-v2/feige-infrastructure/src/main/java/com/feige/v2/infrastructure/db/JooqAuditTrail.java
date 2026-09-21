package com.feige.v2.infrastructure.db;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;

import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * 审计落库：{@code operation_audit}（有登录态的管理动作）与 {@code security_event}（系统执行者）。
 *
 * <p>映射规则不是偷懒，而是表结构决定的：{@code operation_audit.actor_id NOT NULL}，
 * 定时任务/迁移脚本这类没有 {@code actorId} 的执行者写不进去，只能落 {@code security_event}
 * 并保留可读的执行者标签——否则审计里会出现"没人做过这件事"。
 *
 * <p>{@code reason} 明文入库（列宽 1024，端口契约已禁止写入口令/令牌/材料 URL），
 * 但 {@code detail} 侧一律加密：安全事件的详情常带请求头、IP、设备指纹。
 *
 * <p>{@code outcome}（V28）是这条映射里唯一"端口承诺了、表里曾经没有"的一格：{@code AuditFact} 一直带
 * {@code ALLOWED/DENIED}，而 {@code operation_audit} 到 V27 为止没有这一列，于是 {@code deny} 与 {@code allow}
 * 写进去是同一个形状。现在两个值都会真的落库——{@code AdminMfaService} 的 {@code mfa.<动作名>}
 * 同一个码既写拒绝又写通过，靠 reason 文案分不开。
 */
public final class JooqAuditTrail implements AuditTrailPort {

    private static final Table<?> OPERATION_AUDIT = table(name("operation_audit"));
    private static final Table<?> SECURITY_EVENT = table(name("security_event"));

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> ACTOR_ID = field(name("actor_id"), byte[].class);
    private static final Field<String> ACTOR_ROLE = field(name("actor_role"), String.class);
    private static final Field<String> ACTION = field(name("action"), String.class);
    private static final Field<String> TARGET_TYPE = field(name("target_type"), String.class);
    private static final Field<String> TARGET_ID = field(name("target_id"), String.class);
    private static final Field<String> OUTCOME = field(name("outcome"), String.class);
    private static final Field<String> REASON = field(name("reason"), String.class);
    private static final Field<String> TRACE_ID = field(name("trace_id"), String.class);
    private static final Field<LocalDateTime> OCCURRED_AT = field(name("occurred_at"), LocalDateTime.class);
    private static final Field<String> KIND = field(name("kind"), String.class);
    private static final Field<byte[]> ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<byte[]> DETAIL = field(name("detail_ciphertext"), byte[].class);

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqAuditTrail(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public void record(Fact fact) {
        switch (fact) {
            case AuditFact audit -> insertOperation(audit);
            case SystemActorFact system -> insertSecurityEvent(system);
        }
    }

    private void insertOperation(AuditFact fact) {
        String auditId = PublicId.random().value();
        dsl.insertInto(OPERATION_AUDIT)
                .set(ID, UuidBytes.toBytes(auditId))
                .set(TENANT_ID, fact.tenantId())
                .set(ACTOR_ID, UuidBytes.toBytes(fact.actorId().uuid()))
                .set(ACTOR_ROLE, fact.role().name())
                .set(ACTION, fact.action())
                .set(TARGET_TYPE, fact.targetType())
                .set(TARGET_ID, truncate(fact.targetId(), 64))
                .set(OUTCOME, fact.outcome().name())
                .set(REASON, truncate(fact.reason(), 1024))
                .set(TRACE_ID, truncate(fact.traceId(), 64))
                .set(OCCURRED_AT, utc(fact.occurredAt()))
                .execute();
    }

    private void insertSecurityEvent(SystemActorFact fact) {
        String eventId = PublicId.random().value();
        String detail = "actor=" + fact.actorLabel()
                + ";targetType=" + fact.targetType()
                + ";targetId=" + fact.targetId()
                + ";outcome=" + fact.outcome().name();
        dsl.insertInto(SECURITY_EVENT)
                .set(ID, UuidBytes.toBytes(eventId))
                .set(TENANT_ID, fact.tenantId())
                .set(KIND, truncate(fact.action(), 48))
                .set(DETAIL, cipher.encrypt(detail, aad(eventId)))
                .set(TRACE_ID, truncate(fact.traceId(), 64))
                .set(OCCURRED_AT, utc(fact.occurredAt()))
                .execute();
    }

    /** 超长直接截断而不是抛错：审计写入失败绝不能把业务事务带下水。 */
    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String aad(String eventId) {
        return "security-event:" + eventId;
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    /** 供无登录态且拿不到 {@link SystemActorFact} 的兜底路径使用：只记安全事件，不假装是管理动作。 */
    public void recordSecurityKind(String kind, Long tenantId, PublicId accountId, String detail, Instant now,
                                   String traceId) {
        String eventId = PublicId.random().value();
        var step = dsl.insertInto(SECURITY_EVENT)
                .set(ID, UuidBytes.toBytes(eventId))
                .set(KIND, Objects.requireNonNull(kind, "kind"))
                .set(OCCURRED_AT, utc(Objects.requireNonNull(now, "now")))
                .set(TRACE_ID, truncate(traceId, 64));
        if (tenantId != null) {
            step = step.set(TENANT_ID, tenantId);
        }
        if (accountId != null) {
            step = step.set(ACCOUNT_ID, UuidBytes.toBytes(accountId.uuid()));
        }
        if (detail != null) {
            step = step.set(DETAIL, cipher.encrypt(detail, aad(eventId)));
        }
        step.execute();
    }

}
