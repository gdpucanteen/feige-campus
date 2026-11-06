package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.conflictKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.conflictsOn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.instant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.pageOf;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireInstant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.truncate;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.moderation.ModerationItem;
import com.feige.v2.platform.port.ModerationQueueRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code moderation_queue_item} 的 jOOQ 仓储（V7 + V16 补列）。
 *
 * <p>两条硬约束的数据库侧落法：
 * <ul>
 *   <li><b>重复送审由唯一键挡下</b>：V16 的生成列 {@code open_dedup_key}（仅 OPEN 行非 NULL）
 *       + {@code uk_moderation_open} 表达"同一 (target_type, target_id, policy_code) 只允许一条
 *       OPEN 待办"；结案行键为 NULL，同一目标结案后可以再次送审。登记捕获显式 1062 后按键名分流：
 *       {@code uk_moderation_open} → 返回 {@code false}（调用方复用既有待办项），
 *       {@code PRIMARY} → 条目 id 被复用是调用方 bug，照抛 CONFLICT。</li>
 *   <li><b>审核决策可追溯</b>：{@code update} 只写 reviewer/decision/decided_at/reason/state/
 *       escalation_depth，机审结论（machine_decision）入队后不可改写；CAS 用
 *       {@code WHERE id=? AND version=?} —— 两名审核员同时处理同一条时后提交者影响行数为 0，
 *       必须失败重读，而不是把先提交者的结论覆盖掉。</li>
 *   <li><b>升级深度持久化</b>（V16 补列）：{@code escalatedBy()} 保持 OPEN 但深度 +1，
 *       "升级链最多一层"依赖重启后深度仍然可见。</li>
 * </ul>
 *
 * <p>待办队列排序：按 {@code id}（UUIDv7，BINARY(16) 大端 = 时间序）升序 FIFO，游标即本页
 * 最后一行的条目 id（键集翻页，全域禁用 offset）。"REVIEW 优先于人工兜底"由调用方表达：
 * 先取 {@code machineDecision=REVIEW} 的页，再取 BLOCK 的页——机审过滤参数正是为此设计；
 * 排序键若混入桶序，PublicId 游标就无法表达键集谓词，深翻页会漏行。
 */
public final class JooqModerationQueueRepository implements ModerationQueueRepository {

    private static final Table<?> QUEUE = table(name("moderation_queue_item"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<String> TARGET_TYPE = field(name("target_type"), String.class);
    private static final Field<byte[]> TARGET_ID = field(name("target_id"), byte[].class);
    private static final Field<String> POLICY_CODE = field(name("policy_code"), String.class);
    private static final Field<String> MACHINE_DECISION = field(name("machine_decision"), String.class);
    private static final Field<byte[]> REVIEWER_ID = field(name("reviewer_id"), byte[].class);
    private static final Field<String> DECISION = field(name("decision"), String.class);
    private static final Field<LocalDateTime> DECIDED_AT = field(name("decided_at"), LocalDateTime.class);
    private static final Field<String> REASON = field(name("reason"), String.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<Integer> ESCALATION_DEPTH = field(name("escalation_depth"), Integer.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, TARGET_TYPE, TARGET_ID, POLICY_CODE,
            MACHINE_DECISION, REVIEWER_ID, DECISION, DECIDED_AT, REASON, STATE, ESCALATION_DEPTH,
            CREATED_AT, VERSION};

    private static final int REASON_MAX = 512;
    private static final String UK_MODERATION_OPEN = "uk_moderation_open";

    private final DSLContext dsl;

    public JooqModerationQueueRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean insert(ModerationItem item) {
        Objects.requireNonNull(item, "item");
        try {
            dsl.insertInto(QUEUE)
                    .set(ID, bytes(item.id()))
                    .set(TENANT_ID, item.tenantId())
                    .set(TARGET_TYPE, item.targetType())
                    .set(TARGET_ID, bytes(item.targetId()))
                    .set(POLICY_CODE, item.policyCode())
                    .set(MACHINE_DECISION, item.machineDecision().name())
                    .set(REVIEWER_ID, bytes(item.reviewerId()))
                    .set(DECISION, item.decision() == null ? null : item.decision().name())
                    .set(DECIDED_AT, utc(item.decidedAt()))
                    .set(REASON, truncate(item.reason(), REASON_MAX))
                    .set(STATE, item.state())
                    .set(ESCALATION_DEPTH, item.escalationDepth())
                    .set(CREATED_AT, utc(item.createdAt()))
                    .set(VERSION, item.version())
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            if (conflictsOn(ex, UK_MODERATION_OPEN)) {
                return false;
            }
            // PRIMARY 冲突 = 条目 id 被复用，是调用方 bug，不能伪装成"已在队列中"
            throw ErrorCode.CONFLICT.of("审核条目 " + item.id() + " 主键重复："
                    + conflictKey(ex));
        }
        return true;
    }

    @Override
    public Optional<ModerationItem> findById(PublicId id) {
        Objects.requireNonNull(id, "id");
        return fetchOne(ID.eq(bytes(id)));
    }

    @Override
    public Optional<ModerationItem> findOpenByTarget(String targetType, PublicId targetId) {
        Objects.requireNonNull(targetType, "targetType");
        Objects.requireNonNull(targetId, "targetId");
        return fetchOne(TARGET_TYPE.eq(targetType).and(TARGET_ID.eq(bytes(targetId)))
                .and(STATE.eq(ModerationItem.STATE_OPEN)));
    }

    @Override
    public boolean update(ModerationItem item, long expectedVersion) {
        Objects.requireNonNull(item, "item");
        if (item.version() != expectedVersion + 1) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("ModerationItem " + item.id()
                    + " 乐观锁版本不连续：期望 " + (expectedVersion + 1) + "，实际 " + item.version());
        }
        return dsl.update(QUEUE)
                .set(REVIEWER_ID, bytes(item.reviewerId()))
                .set(DECISION, item.decision() == null ? null : item.decision().name())
                .set(DECIDED_AT, utc(item.decidedAt()))
                .set(REASON, truncate(item.reason(), REASON_MAX))
                .set(STATE, item.state())
                .set(ESCALATION_DEPTH, item.escalationDepth())
                .set(VERSION, expectedVersion + 1)
                .where(ID.eq(bytes(item.id())))
                .and(VERSION.eq(expectedVersion))
                .execute() == 1;
    }

    @Override
    public CursorPage<ModerationItem> listOpen(long tenantId, ModerationItem.Machine machineDecision,
                                               PublicId cursor, int limit) {
        return pageOpen(TENANT_ID.eq(tenantId).and(STATE.eq(ModerationItem.STATE_OPEN)),
                machineDecision, cursor, limit);
    }

    @Override
    public CursorPage<ModerationItem> listOpenByTargetType(long tenantId, String targetType,
                                                           ModerationItem.Machine machineDecision,
                                                           PublicId cursor, int limit) {
        Objects.requireNonNull(targetType, "targetType");
        // targetType 谓词必须进 SQL：见端口 javadoc——内存过滤会让非目标类型挤占页大小并跳过目标行。
        return pageOpen(TENANT_ID.eq(tenantId)
                        .and(STATE.eq(ModerationItem.STATE_OPEN))
                        .and(TARGET_TYPE.eq(targetType)),
                machineDecision, cursor, limit);
    }

    /** 待办页的公共形状：机审过滤 + 键集游标 + FIFO 排序 + 多取一行判有无下一页。 */
    private CursorPage<ModerationItem> pageOpen(Condition base, ModerationItem.Machine machineDecision,
                                                PublicId cursor, int limit) {
        Condition condition = base;
        if (machineDecision != null) {
            condition = condition.and(MACHINE_DECISION.eq(machineDecision.name()));
        }
        if (cursor != null) {
            condition = condition.and(ID.gt(bytes(cursor)));
        }
        List<ModerationItem> fetched = dsl.select(COLUMNS)
                .from(QUEUE)
                .where(condition)
                .orderBy(ID.asc())
                .limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, item -> item.id().value());
    }

    @Override
    public long countOpen(long tenantId) {
        Long counted = dsl.selectCount()
                .from(QUEUE)
                .where(TENANT_ID.eq(tenantId).and(STATE.eq(ModerationItem.STATE_OPEN)))
                .fetchOne(0, Long.class);
        return counted == null ? 0L : counted;
    }

    @Override
    public List<ModerationItem> historyOf(String targetType, PublicId targetId, int limit) {
        Objects.requireNonNull(targetType, "targetType");
        Objects.requireNonNull(targetId, "targetId");
        return dsl.select(COLUMNS)
                .from(QUEUE)
                .where(TARGET_TYPE.eq(targetType).and(TARGET_ID.eq(bytes(targetId))))
                .orderBy(CREATED_AT.desc(), ID.desc())
                .limit(limit)
                .fetch(this::map);
    }

    private Optional<ModerationItem> fetchOne(Condition condition) {
        return dsl.select(COLUMNS)
                .from(QUEUE)
                .where(condition)
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    private ModerationItem map(Record row) {
        PublicId itemId = requireColumn(id(row.get(ID)), "id", "ModerationItem", null);
        String decision = row.get(DECISION);
        return new ModerationItem(itemId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "ModerationItem", itemId),
                requireColumn(row.get(TARGET_TYPE), "target_type", "ModerationItem", itemId),
                requireColumn(id(row.get(TARGET_ID)), "target_id", "ModerationItem", itemId),
                requireColumn(row.get(POLICY_CODE), "policy_code", "ModerationItem", itemId),
                ModerationItem.Machine.valueOf(requireColumn(row.get(MACHINE_DECISION), "machine_decision",
                        "ModerationItem", itemId)),
                id(row.get(REVIEWER_ID)),
                decision == null ? null : ModerationItem.Human.valueOf(decision),
                instant(row.get(DECIDED_AT)),
                row.get(REASON),
                requireColumn(row.get(STATE), "state", "ModerationItem", itemId),
                row.get(ESCALATION_DEPTH) == null ? 0 : row.get(ESCALATION_DEPTH),
                requireInstant(row.get(CREATED_AT), "created_at", "ModerationItem", itemId),
                requireColumn(row.get(VERSION), "version", "ModerationItem", itemId));
    }
}
