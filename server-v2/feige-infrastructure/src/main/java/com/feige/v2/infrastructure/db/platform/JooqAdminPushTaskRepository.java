package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.instant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.AdminPushTaskRepository;
import com.feige.v2.platform.push.AdminPushTask;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code admin_push_task}（V126）的 jOOQ 仓储。
 *
 * <p>状态迁移全部走 CAS：
 * <ul>
 *   <li>{@link #claimForRun}：WHERE state='PENDING' 才允许搬进 RUNNING——多副本同时领单，
 *       数据库唯一赢家；</li>
 *   <li>{@link #addOutcomeCounts}/{@link #finish}/{@link #requeue}：WHERE lease_token=? AND
 *       state='RUNNING'——租约持有者之外的任何写（含回收方）都拿不到这一行；</li>
 *   <li>三列统计用 {@code delivered_count = delivered_count + ?} 库侧累加：租约被回收后新
 *       持有者从行内当前值继续加，不冲掉前一手批次。</li>
 * </ul>
 */
public final class JooqAdminPushTaskRepository implements AdminPushTaskRepository {

    private static final Table<?> TASK = table(name("admin_push_task"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> REQUESTED_BY = field(name("requested_by"), byte[].class);
    private static final Field<String> TITLE = field(name("title"), String.class);
    private static final Field<String> BODY = field(name("body"), String.class);
    private static final Field<String> TARGET_TYPE = field(name("target_type"), String.class);
    private static final Field<String> TARGET_SCOPE = field(name("target_scope"), String.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<byte[]> CURSOR_ACCOUNT = field(name("cursor_account"), byte[].class);
    private static final Field<Long> TOTAL_TARGETS = field(name("total_targets"), Long.class);
    private static final Field<Long> DELIVERED = field(name("delivered_count"), Long.class);
    private static final Field<Long> SKIPPED = field(name("skipped_count"), Long.class);
    private static final Field<Long> FAILED = field(name("failed_count"), Long.class);
    private static final Field<String> LEASE_TOKEN = field(name("lease_token"), String.class);
    private static final Field<LocalDateTime> RUNNING_AT = field(name("running_at"), LocalDateTime.class);
    private static final Field<String> FAILURE_REASON = field(name("failure_reason"), String.class);
    private static final Field<LocalDateTime> STARTED_AT = field(name("started_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> FINISHED_AT = field(name("finished_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT = field(name("updated_at"), LocalDateTime.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, REQUESTED_BY, TITLE, BODY, TARGET_TYPE,
            TARGET_SCOPE, STATE, CURSOR_ACCOUNT, TOTAL_TARGETS, DELIVERED, SKIPPED, FAILED,
            LEASE_TOKEN, RUNNING_AT, FAILURE_REASON, STARTED_AT, FINISHED_AT, CREATED_AT, UPDATED_AT};

    private final DSLContext dsl;

    public JooqAdminPushTaskRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean insert(AdminPushTask task) {
        int rows = dsl.insertInto(TASK)
                .set(ID, bytes(task.id()))
                .set(TENANT_ID, task.tenantId())
                .set(REQUESTED_BY, bytes(task.requestedBy()))
                .set(TITLE, task.title())
                .set(BODY, task.body())
                .set(TARGET_TYPE, task.targetType())
                .set(TARGET_SCOPE, task.targetScopeJson())
                .set(STATE, task.state())
                .set(TOTAL_TARGETS, task.totalTargets())
                .set(CREATED_AT, utc(task.createdAt()))
                .set(UPDATED_AT, utc(task.createdAt()))
                .execute();
        return rows == 1;
    }

    @Override
    public Optional<AdminPushTask> findById(PublicId id) {
        return dsl.select(COLUMNS).from(TASK).where(ID.eq(bytes(id))).limit(1)
                .fetch(this::map).stream().findFirst();
    }

    @Override
    public List<AdminPushTask> listRecent(Long tenantId, int limit) {
        return dsl.select(COLUMNS).from(TASK)
                .where(tenantId == null ? org.jooq.impl.DSL.noCondition() : TENANT_ID.eq(tenantId))
                .orderBy(CREATED_AT.desc())
                .limit(limit)
                .fetch(this::map);
    }

    @Override
    public List<AdminPushTask> listByState(String state, int limit) {
        return dsl.select(COLUMNS).from(TASK)
                .where(STATE.eq(state))
                .orderBy(CREATED_AT.asc())
                .limit(limit)
                .fetch(this::map);
    }

    @Override
    public boolean claimForRun(PublicId taskId, String leaseToken, Instant now) {
        int rows = dsl.update(TASK)
                .set(STATE, AdminPushTask.STATE_RUNNING)
                .set(LEASE_TOKEN, leaseToken)
                .set(RUNNING_AT, utc(now))
                .set(STARTED_AT, utc(now))
                .set(UPDATED_AT, utc(now))
                .where(ID.eq(bytes(taskId)))
                .and(STATE.eq(AdminPushTask.STATE_PENDING))
                .execute();
        return rows == 1;
    }

    @Override
    public boolean addOutcomeCounts(PublicId taskId, String leaseToken,
                                    long deliveredDelta, long skippedDelta, long failedDelta,
                                    PublicId newCursor, Instant now) {
        int rows = dsl.update(TASK)
                .set(DELIVERED, DELIVERED.add(deliveredDelta))
                .set(SKIPPED, SKIPPED.add(skippedDelta))
                .set(FAILED, FAILED.add(failedDelta))
                .set(CURSOR_ACCOUNT, bytes(newCursor))
                .set(UPDATED_AT, utc(now))
                .where(ID.eq(bytes(taskId)))
                .and(LEASE_TOKEN.eq(leaseToken))
                .and(STATE.eq(AdminPushTask.STATE_RUNNING))
                .execute();
        return rows == 1;
    }

    @Override
    public boolean finish(PublicId taskId, String leaseToken, String state, String failureReason,
                          Instant now) {
        int rows = dsl.update(TASK)
                .set(STATE, state)
                .set(FAILURE_REASON, failureReason)
                .set(FINISHED_AT, utc(now))
                .set(UPDATED_AT, utc(now))
                .where(ID.eq(bytes(taskId)))
                .and(LEASE_TOKEN.eq(leaseToken))
                .and(STATE.eq(AdminPushTask.STATE_RUNNING))
                .execute();
        return rows == 1;
    }

    @Override
    public boolean requeue(PublicId taskId, String currentLeaseToken, Instant now) {
        int rows = dsl.update(TASK)
                .set(STATE, AdminPushTask.STATE_PENDING)
                .set(LEASE_TOKEN, (String) null)
                .set(RUNNING_AT, (LocalDateTime) null)
                .set(UPDATED_AT, utc(now))
                .where(ID.eq(bytes(taskId)))
                .and(LEASE_TOKEN.eq(currentLeaseToken))
                .and(STATE.eq(AdminPushTask.STATE_RUNNING))
                .execute();
        return rows == 1;
    }

    private AdminPushTask map(Record row) {
        PublicId taskId = requireColumn(id(row.get(ID)), "id", "AdminPushTask", null);
        return new AdminPushTask(taskId,
                row.get(TENANT_ID),
                requireColumn(id(row.get(REQUESTED_BY)), "requested_by", "AdminPushTask", taskId),
                requireColumn(row.get(TITLE), "title", "AdminPushTask", taskId),
                requireColumn(row.get(BODY), "body", "AdminPushTask", taskId),
                requireColumn(row.get(TARGET_TYPE), "target_type", "AdminPushTask", taskId),
                requireColumn(row.get(TARGET_SCOPE), "target_scope", "AdminPushTask", taskId),
                requireColumn(row.get(STATE), "state", "AdminPushTask", taskId),
                id(row.get(CURSOR_ACCOUNT)),
                row.get(TOTAL_TARGETS) == null ? 0 : row.get(TOTAL_TARGETS),
                row.get(DELIVERED) == null ? 0 : row.get(DELIVERED),
                row.get(SKIPPED) == null ? 0 : row.get(SKIPPED),
                row.get(FAILED) == null ? 0 : row.get(FAILED),
                row.get(LEASE_TOKEN),
                instant(row.get(RUNNING_AT)),
                row.get(FAILURE_REASON),
                instant(row.get(STARTED_AT)),
                instant(row.get(FINISHED_AT)),
                requireColumn(instant(row.get(CREATED_AT)), "created_at", "AdminPushTask", taskId));
    }
}
