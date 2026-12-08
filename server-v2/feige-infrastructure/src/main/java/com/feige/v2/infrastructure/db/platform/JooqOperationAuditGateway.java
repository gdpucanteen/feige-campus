package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.pageOf;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireInstant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.truncate;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.port.OperationAuditGateway;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code operation_audit} 的 jOOQ 网关（V2，<b>append-only</b>）。
 *
 * <p>审计行的结构性质：本类只有 {@link #append}（INSERT）与读路径，没有任何 UPDATE/DELETE
 * 语句——审计"永不被改写"靠的是 grep 可验证的类形状，不靠评审记忆。
 * 读写要点：
 * <ul>
 *   <li>{@code before/after} 摘要按端口契约"实现负责加密封存"落
 *       {@code *_summary_ciphertext}（AAD 绑 {@code operation_audit:&lt;id&gt;:before|after}）；</li>
 *   <li>{@code tenant_id} 可空 = 平台级跨校操作的表达方式（只有跨校统计那一类动作记 NULL，
 *       平台管理员的普通强操作仍记在他自己的租户下）；平台管理员的可见集因此是
 *       "本人租户行 ∪ 平台级行"，见 {@link #listVisibleToPlatformAdmin}；</li>
 *   <li>{@code target_id} 列是 VARCHAR(64) 的"UUIDv7 或稳定编码"，领域侧为 PublicId 时存
 *       {@code value()}；读取还原为 PublicId，手工编码（如 {@code school:100}）在领域类型里
 *       无处安放，读回为 {@code null}（记录在本类 javadoc 的形状差清单里）。</li>
 * </ul>
 */
public final class JooqOperationAuditGateway implements OperationAuditGateway {

    /**
     * 大写下划线动作码，最长 64（与 {@code operation_audit.action} 列宽同源）。
     * <b>只管本写入者</b>：身份/领域侧的 {@code JooqAuditTrail} 往同一张表写点号小写动作，
     * 那是另一套词汇（台账 §47 有实测清单：22 种码 / 30 处写入点，其中 28 处落这张表）。
     * 不要把这道闸提成表级校验——那会当场打断那 28 处静态写入点再加 4 处 {@code mfa.<动作名>}。
     */
    private static final Pattern ACTION_SHAPE = Pattern.compile("[A-Z][A-Z0-9_]{1,62}[0-9A-Z]");

    private static final Table<?> AUDIT = table(name("operation_audit"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> ACTOR_ID = field(name("actor_id"), byte[].class);
    private static final Field<String> ACTOR_ROLE = field(name("actor_role"), String.class);
    private static final Field<String> ACTION = field(name("action"), String.class);
    private static final Field<String> TARGET_TYPE = field(name("target_type"), String.class);
    private static final Field<String> TARGET_ID = field(name("target_id"), String.class);
    /**
     * 写侧必写、读侧必回的一格（V28）。
     *
     * <p>{@link #append} 写调用方传进来的 {@code entry.outcome()}——本端口的构造点全是"动作已生效"的收据
     * （端口注释写明），所以这里不再有常量；{@link #map} 把列值原样读回，<b>NULL 保持 NULL</b>：
     * 那是"V28 之前写入、结论不可考"，不是"放行"。下发端把 NULL 显式映成契约的 UNKNOWN。
     */
    private static final Field<String> OUTCOME = field(name("outcome"), String.class);
    private static final Field<byte[]> BEFORE_SUMMARY = field(name("before_summary_ciphertext"), byte[].class);
    private static final Field<byte[]> AFTER_SUMMARY = field(name("after_summary_ciphertext"), byte[].class);
    private static final Field<String> REASON = field(name("reason"), String.class);
    private static final Field<String> APPROVAL_REF = field(name("approval_ref"), String.class);
    private static final Field<String> TRACE_ID = field(name("trace_id"), String.class);
    private static final Field<String> IP_PREFIX = field(name("ip_prefix"), String.class);
    private static final Field<LocalDateTime> OCCURRED_AT = field(name("occurred_at"), LocalDateTime.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, ACTOR_ID, ACTOR_ROLE, ACTION, TARGET_TYPE,
            TARGET_ID, OUTCOME, BEFORE_SUMMARY, AFTER_SUMMARY, REASON, APPROVAL_REF, TRACE_ID, IP_PREFIX,
            OCCURRED_AT};

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqOperationAuditGateway(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public void append(OperationAuditEntry entry) {
        Objects.requireNonNull(entry, "entry");
        dsl.insertInto(AUDIT)
                .set(ID, bytes(entry.id()))
                .set(TENANT_ID, entry.tenantId())
                .set(ACTOR_ID, bytes(requireColumn(entry.actorId(), "actor_id", "OperationAudit", entry.id())))
                .set(ACTOR_ROLE, requireColumn(entry.actorRole(), "actor_role", "OperationAudit",
                        entry.id()).name())
                .set(ACTION, requireActionCode(entry))
                .set(TARGET_TYPE,
                        requireColumn(entry.targetType(), "target_type", "OperationAudit", entry.id()))
                .set(TARGET_ID, entry.targetId() == null ? null : entry.targetId().value())
                .set(OUTCOME, outcomeOf(entry))
                .set(BEFORE_SUMMARY, entry.beforeSummary() == null ? null
                        : cipher.encrypt(entry.beforeSummary(), aad(entry.id(), "before")))
                .set(AFTER_SUMMARY, entry.afterSummary() == null ? null
                        : cipher.encrypt(entry.afterSummary(), aad(entry.id(), "after")))
                .set(REASON, truncate(entry.reason(), 1024))
                .set(APPROVAL_REF, truncate(entry.approvalRef(), 128))
                .set(TRACE_ID, truncate(entry.traceId(), 64))
                .set(IP_PREFIX, truncate(entry.ipPrefix(), 64))
                .set(OCCURRED_AT, utc(requireColumn(entry.occurredAt(), "occurred_at",
                        "OperationAudit", entry.id())))
                .execute();
        // append-only：没有更新路径。失败让 INSERT 异常照抛，审计缺口必须可见。
    }

    @Override
    public CursorPage<OperationAuditEntry> listByActor(long tenantId, PublicId actorId, PublicId cursor,
                                                       int limit, AuditFilter filter) {
        return page(keyset(cursor)
                .and(TENANT_ID.eq(tenantId))
                .and(ACTOR_ID.eq(bytes(actorId)))
                .and(filteredBy(filter)), limit);
    }

    @Override
    public CursorPage<OperationAuditEntry> listVisibleToPlatformAdmin(PublicId actorId, long actorTenantId,
                                                                      PublicId cursor, int limit,
                                                                      AuditFilter filter) {
        // 操作者本人的动作行（记在他自己的租户下）∪ 平台级行（tenant_id IS NULL）。
        // 括号是语义的一部分：丢了括号，`a AND b OR c` 会把"所有平台级行"无视 actor 与筛选条件放行。
        return page(keyset(cursor)
                .and(ACTOR_ID.eq(bytes(actorId)))
                .and(TENANT_ID.eq(actorTenantId).or(TENANT_ID.isNull()))
                .and(filteredBy(filter)), limit);
    }

    @Override
    public CursorPage<OperationAuditEntry> listByTarget(long tenantId, String targetType, PublicId targetId,
                                                        PublicId cursor, int limit, AuditFilter filter) {
        return page(keyset(cursor)
                .and(TENANT_ID.eq(tenantId))
                .and(TARGET_TYPE.eq(targetType))
                .and(TARGET_ID.eq(targetId.value()))
                .and(filteredBy(filter)), limit);
    }

    @Override
    public CursorPage<OperationAuditEntry> listByTargetVisibleToPlatformAdmin(long actorTenantId, String targetType,
                                                                              PublicId targetId, PublicId cursor,
                                                                              int limit, AuditFilter filter) {
        // 与按操作者查同一可见性：本人租户行 ∪ 平台级行（tenant_id IS NULL）。
        return page(keyset(cursor)
                .and(TENANT_ID.eq(actorTenantId).or(TENANT_ID.isNull()))
                .and(TARGET_TYPE.eq(targetType))
                .and(TARGET_ID.eq(targetId.value()))
                .and(filteredBy(filter)), limit);
    }

    /**
     * 全局单行配置历史：按动作码取行，不按租户/操作者收窄（可见性由调用层权限键负责，见端口 javadoc）。
     *
     * <p>这里**必须倒序**（{@code ID.desc()}）：id 是 UUIDv7，按 id 升序就是"从最早一条开始"，
     * 而查看配置历史的第一个问题是"最近一次是谁改的"。游标随之改为 {@code ID.lt(cursor)}，
     * 所以不能复用升序的 {@link #page(Condition, int)}——它的 keyset 是 {@code gt}。
     */
    @Override
    public CursorPage<OperationAuditEntry> listByActionAcrossTenants(String action, String targetType,
                                                                   PublicId cursor, int limit) {
        Condition condition = (cursor == null
                ? org.jooq.impl.DSL.trueCondition()
                : ID.lessThan(bytes(cursor))).and(ACTION.eq(action));
        if (targetType != null && !targetType.isBlank()) {
            condition = condition.and(TARGET_TYPE.eq(targetType));
        }
        List<OperationAuditEntry> fetched = dsl.select(COLUMNS)
                .from(AUDIT)
                .where(condition)
                .orderBy(ID.desc())
                .limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, entry -> entry.id().value());
    }

    /** 契约声明的四个筛选项全部进 WHERE；不带条件时是恒真，不是"忘了拼"。 */
    private static Condition filteredBy(AuditFilter filter) {
        AuditFilter effective = filter == null ? AuditFilter.NONE : filter;
        Condition condition = org.jooq.impl.DSL.trueCondition();
        if (effective.hasAction()) {
            condition = condition.and(ACTION.eq(effective.action().trim()));
        }
        if (effective.from() != null) {
            condition = condition.and(OCCURRED_AT.ge(utc(effective.from())));
        }
        if (effective.to() != null) {
            condition = condition.and(OCCURRED_AT.lt(utc(effective.to())));
        }
        if (effective.hasStates()) {
            // 多个取值之间是 OR（"被拒的或结论不可考的"），与其它筛选项之间是 AND。
            // UNKNOWN 必须是 `outcome IS NULL`：V28 之前写入的那些行的这一列根本没有值，
            // 折成任何等值都会让它们既查不到、也在这份清单里彻底隐身。
            // 走 EnumSet 而不是直接遍历 Set.copyOf 的结果：后者迭代顺序不定，同一组筛选条件
            // 会拼出两种字面的 SQL，日志与用例都没法稳定对账。
            Condition states = org.jooq.impl.DSL.falseCondition();
            for (StateFilter state : java.util.EnumSet.copyOf(effective.states())) {
                states = states.or(switch (state) {
                    case APPLIED -> OUTCOME.eq(Outcome.ALLOWED.name());
                    case DENIED -> OUTCOME.eq(Outcome.DENIED.name());
                    case UNKNOWN -> OUTCOME.isNull();
                });
            }
            condition = condition.and(states);
        }
        return condition;
    }

    @Override
    public Optional<OperationAuditEntry> findById(PublicId id) {
        return dsl.select(COLUMNS)
                .from(AUDIT)
                .where(ID.eq(bytes(id)))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    private Condition keyset(PublicId cursor) {
        return cursor == null ? org.jooq.impl.DSL.trueCondition() : ID.greaterThan(bytes(cursor));
    }

    private CursorPage<OperationAuditEntry> page(Condition condition, int limit) {
        List<OperationAuditEntry> fetched = dsl.select(COLUMNS)
                .from(AUDIT)
                .where(condition)
                .orderBy(ID)
                .limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, entry -> entry.id().value());
    }

    private OperationAuditEntry map(Record row) {
        PublicId entryId = requireColumn(id(row.get(ID)), "id", "OperationAudit", null);
        return new OperationAuditEntry(entryId,
                row.get(TENANT_ID),
                requireColumn(id(row.get(ACTOR_ID)), "actor_id", "OperationAudit", entryId),
                parseRole(row.get(ACTOR_ROLE), entryId),
                requireColumn(row.get(ACTION), "action", "OperationAudit", entryId),
                requireColumn(row.get(TARGET_TYPE), "target_type", "OperationAudit", entryId),
                parseTargetId(row.get(TARGET_ID)),
                decryptSummary(row.get(BEFORE_SUMMARY), entryId, "before"),
                decryptSummary(row.get(AFTER_SUMMARY), entryId, "after"),
                row.get(REASON),
                row.get(APPROVAL_REF),
                row.get(TRACE_ID),
                row.get(IP_PREFIX),
                requireInstant(row.get(OCCURRED_AT), "occurred_at", "OperationAudit", entryId),
                parseOutcome(row.get(OUTCOME)));
    }

    private String decryptSummary(byte[] ciphertext, PublicId entryId, String stage) {
        return ciphertext == null ? null
                : new String(cipher.decrypt(ciphertext, aad(entryId, stage)), StandardCharsets.UTF_8);
    }

    /** 写侧：结论缺失就是 bug——本端口的每一行都该是"某个动作已生效"的收据。 */
    private static String outcomeOf(OperationAuditEntry entry) {
        Outcome outcome = requireColumn(entry.outcome(), "outcome", "OperationAudit", entry.id());
        return outcome.name();
    }

    /**
     * 读侧：列值读不认识的（手工写进来的、或以后新增的取值）降级成 {@code null} = "结论不可考"，
     * 而不是抛错——审计表没有"读不出来"这个选项（同 {@code requireActionCode} 只在写侧校的口径）。
     */
    private static Outcome parseOutcome(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return Outcome.valueOf(raw);
        } catch (IllegalArgumentException unrecognized) {
            return null;
        }
    }

    private static ActorRole parseRole(String raw, PublicId entryId) {
        try {
            return ActorRole.valueOf(requireColumn(raw, "actor_role", "OperationAudit", entryId));
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.INTERNAL_ERROR.of("审计行 " + entryId.value() + " 的 actor_role 非法: " + raw);
        }
    }

    /** 手工编码的 target_id（如 school:100）不是 PublicId：读回 null，原文留在库内可按行审计。 */
    private static PublicId parseTargetId(String raw) {
        return raw == null || !PublicId.isValid(raw) ? null : PublicId.parse(raw);
    }

    /**
     * 动作码的形状：大写下划线、总长不超过 {@code operation_audit.action} 的列宽（64）。
     *
     * <p>只在<b>写侧</b>校，读侧一律不校——历史行里躺着什么都得能查回来，审计表没有"读不出来"
     * 这个选项。收口的动机是本轮实测到的两类码：{@code CROSS_TENANT_导出}（混中文的码在按
     * action 精确匹配的审计查询里永远查不到，等于白记）和超列宽的码（MySQL 当场报错，
     * 于是"动作已生效、审计零行"）。取值域本身在
     * {@code AdminAuditService.SensitiveAction}，这里守的是形状，不重复那份清单。
     */
    private static String requireActionCode(OperationAuditEntry entry) {
        String action = requireColumn(entry.action(), "action", "OperationAudit", entry.id());
        if (!ACTION_SHAPE.matcher(action).matches()) {
            throw ErrorCode.INTERNAL_ERROR.of("OperationAudit " + entry.id().value()
                    + " 的动作码必须是大写下划线形式且不超过 64 字符，实际是: " + action);
        }
        return action;
    }

    private static String aad(PublicId id, String stage) {
        return "operation_audit:" + id.value() + ":" + stage;
    }
}
