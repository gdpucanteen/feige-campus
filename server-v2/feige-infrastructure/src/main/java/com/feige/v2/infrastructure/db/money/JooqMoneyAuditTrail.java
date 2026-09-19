package com.feige.v2.infrastructure.db.money;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.money.port.AuditTrailPort;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * 资金上下文审计落库：{@code security_event}（append-only，V2 基线表）。
 *
 * <p>为什么不是 {@code operation_audit}：该表 {@code actor_id NOT NULL} 且必须有
 * {@code actor_role}，而资金审计事实几乎全部由 worker/渠道回调触发
 * （{@link AuditFact#system}，{@code actorId=null}），五个应用服务的全部调用点都走
 * {@code AuditFact.system}——硬塞进 operation_audit 要么伪造角色列，要么写不进去。
 * {@code security_event} 的 {@code kind}（=action）+ {@code account_id}（=actorId，可空）
 * + 加密 {@code detail_ciphertext} + {@code tenant_id}/{@code trace_id} 恰好覆盖
 * 资金审计的查询面（按动作 + 时间窗排查），列宽 {@code kind VARCHAR(48)} 对资金动作
 * （最长 {@code PAYMENT_LATE_CALLBACK_COMPENSATED}=33）足够。
 *
 * <p>资源标识（resourceType/resourceId/outcome）拼入加密 detail：单条资金审计行不承担
 * 按资源检索的职责（资源事实在 payment_order / refund_order / compensation_case 各自有表），
 * 审计行只回答"这个动作何时由谁对什么做过、结论是什么"。detail 一律 AES-GCM 加密：
 * 回调拒绝、补偿裁决的详情常带渠道交易号与金额。
 *
 * <p>与业务写同事务：本适配器与各资金仓储共享同一 {@link DSLContext}，
 * {@code ThreadLocalTransactionProvider} 保证同线程语句进入同一事务——
 * "审计写失败不得吞掉"由事务回滚一并满足。
 */
public final class JooqMoneyAuditTrail implements AuditTrailPort {

    private static final Table<?> SECURITY_EVENT = table(name("security_event"));

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<String> KIND = field(name("kind"), String.class);
    private static final Field<byte[]> ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<byte[]> DETAIL = field(name("detail_ciphertext"), byte[].class);
    private static final Field<String> TRACE_ID = field(name("trace_id"), String.class);
    private static final Field<LocalDateTime> OCCURRED_AT = field(name("occurred_at"), LocalDateTime.class);

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqMoneyAuditTrail(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public void record(AuditFact fact) {
        Objects.requireNonNull(fact, "fact");
        String auditId = fact.auditId().value();
        dsl.insertInto(SECURITY_EVENT)
                .set(ID, UuidBytes.toBytes(auditId))
                .set(TENANT_ID, fact.tenantId())
                .set(KIND, truncate(fact.action(), 48))
                .set(ACCOUNT_ID, fact.actorId() == null ? null : UuidBytes.toBytes(fact.actorId().uuid()))
                .set(DETAIL, cipher.encrypt(pack(fact), aad(auditId)))
                .set(TRACE_ID, truncate(fact.traceId(), 64))
                .set(OCCURRED_AT, utc(fact.occurredAt()))
                .execute();
    }

    /** 加密前的明文拼装：字段定界符用分号 + 等号，动作详情本身已由端口契约限长 500。 */
    private static String pack(AuditFact fact) {
        StringBuilder packed = new StringBuilder(192);
        packed.append("actor=").append(fact.actorId() == null ? "system" : fact.actorId().value());
        packed.append(";resource=").append(fact.resourceType()).append(':').append(fact.resourceId().value());
        packed.append(";outcome=").append(fact.outcome());
        if (fact.detail() != null && !fact.detail().isBlank()) {
            packed.append(";detail=").append(fact.detail());
        }
        return truncate(packed.toString(), 1024);
    }

    /** 超长直接截断而不是抛错：审计写入失败绝不能把业务事务带下水（与 JooqAuditTrail 同款守则）。 */
    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String aad(String auditId) {
        return "money-audit:" + auditId;
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
