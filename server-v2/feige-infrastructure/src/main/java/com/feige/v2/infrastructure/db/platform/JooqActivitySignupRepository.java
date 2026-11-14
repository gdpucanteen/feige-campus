package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.instant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.pageOf;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireInstant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.utc;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;
import static org.jooq.impl.DSL.trueCondition;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.Activity;
import com.feige.v2.platform.operation.ActivitySignup;
import com.feige.v2.platform.port.ActivitySignupRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code activity_signup} 的 jOOQ 仓储（V94）。
 *
 * <p>本类的全部价值集中在 {@link #claimSeat}：名额裁决是一条单行条件 UPDATE，
 * 由 InnoDB 行锁保证原子。任何"先 COUNT 再 INSERT"的写法都是 TOCTOU 超卖，
 * 见 {@link ActivitySignupRepository} 的端口注释。形状断言见
 * {@code JooqActivitySignupRepositoryTest}——它钉住"占座必须带 {@code signed_up_count < capacity} 谓词"，
 * 防止有人把它改回应用层判断。
 */
public final class JooqActivitySignupRepository implements ActivitySignupRepository {

    private static final Table<?> SIGNUP = table(name("activity_signup"));
    private static final Table<?> ACTIVITY = table(name("activity"));

    private static final Field<byte[]> S_ID = field(name("id"), byte[].class);
    private static final Field<Long> S_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> S_ACTIVITY = field(name("activity_id"), byte[].class);
    private static final Field<byte[]> S_ACCOUNT = field(name("account_id"), byte[].class);
    private static final Field<String> S_STATE = field(name("state"), String.class);
    private static final Field<byte[]> S_PAYMENT = field(name("payment_order_id"), byte[].class);
    private static final Field<LocalDateTime> S_PAID_AT = field(name("paid_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> S_HOLD_EXPIRES = field(name("hold_expires_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> S_CHECKED_IN = field(name("checked_in_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> S_CREATED = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> S_UPDATED = field(name("updated_at"), LocalDateTime.class);
    private static final Field<Long> S_VERSION = field(name("version"), Long.class);

    private static final Field<?>[] S_COLUMNS = {S_ID, S_TENANT, S_ACTIVITY, S_ACCOUNT, S_STATE, S_PAYMENT,
            S_PAID_AT, S_HOLD_EXPIRES, S_CHECKED_IN, S_CREATED, S_UPDATED, S_VERSION};

    private static final Field<byte[]> A_ID = field(name("id"), byte[].class);
    private static final Field<Long> A_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<Integer> A_CAPACITY = field(name("capacity"), Integer.class);
    private static final Field<Integer> A_SIGNED_UP = field(name("signed_up_count"), Integer.class);
    private static final Field<String> A_STATE = field(name("state"), String.class);
    private static final Field<LocalDateTime> A_START = field(name("start_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> A_DEADLINE = field(name("signup_deadline_at"), LocalDateTime.class);

    private final DSLContext dsl;

    public JooqActivitySignupRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<ActivitySignup> find(PublicId activityId, PublicId accountId) {
        return dsl.select(S_COLUMNS)
                .from(SIGNUP)
                .where(S_ACTIVITY.eq(bytes(activityId)))
                .and(S_ACCOUNT.eq(bytes(accountId)))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<ActivitySignup> findById(PublicId signupId) {
        return dsl.select(S_COLUMNS)
                .from(SIGNUP)
                .where(S_ID.eq(bytes(signupId)))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public boolean insert(ActivitySignup signup) {
        Objects.requireNonNull(signup, "signup");
        try {
            dsl.insertInto(SIGNUP)
                    .set(S_ID, bytes(signup.id()))
                    .set(S_TENANT, signup.tenantId())
                    .set(S_ACTIVITY, bytes(signup.activityId()))
                    .set(S_ACCOUNT, bytes(signup.accountId()))
                    .set(S_STATE, signup.state())
                    .set(S_PAYMENT, bytes(signup.paymentOrderId()))
                    .set(S_PAID_AT, utc(signup.paidAt()))
                    .set(S_HOLD_EXPIRES, utc(signup.holdExpiresAt()))
                    .set(S_CHECKED_IN, utc(signup.checkedInAt()))
                    .set(S_CREATED, utc(signup.createdAt()))
                    .set(S_UPDATED, utc(signup.updatedAt()))
                    .set(S_VERSION, signup.version())
                    .execute();
            return true;
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // 撞 uk_activity_signup = 同一用户对同一活动的并发重复提交。返回 false 让服务层报 409，
            // 不在这里抛 CONFLICT：是否算冲突取决于调用方的事务边界（占座计数要靠回滚还回去）。
            return false;
        }
    }

    @Override
    public boolean updateState(ActivitySignup signup, long expectedVersion) {
        Objects.requireNonNull(signup, "signup");
        return dsl.update(SIGNUP)
                .set(S_STATE, signup.state())
                .set(S_PAYMENT, bytes(signup.paymentOrderId()))
                .set(S_PAID_AT, utc(signup.paidAt()))
                .set(S_HOLD_EXPIRES, utc(signup.holdExpiresAt()))
                .set(S_CHECKED_IN, utc(signup.checkedInAt()))
                .set(S_UPDATED, utc(signup.updatedAt()))
                .set(S_VERSION, signup.version())
                .where(S_ID.eq(bytes(signup.id())))
                .and(S_VERSION.eq(expectedVersion))
                .execute() == 1;
    }

    @Override
    public boolean claimSeat(PublicId activityId, long tenantId, Instant now) {
        Objects.requireNonNull(now, "now");
        int rows = dsl.update(ACTIVITY)
                .set(A_SIGNED_UP, A_SIGNED_UP.plus(1))
                .where(A_ID.eq(bytes(activityId)))
                .and(A_TENANT.eq(tenantId))
                .and(A_STATE.in(Activity.STATE_OPEN, Activity.STATE_FULL))
                // 报名截止 = coalesce(signup_deadline_at, start_at)，与 Activity#signupClosesAt 同源
                .and(coalesce(A_DEADLINE, A_START).greaterThan(utc(now)))
                // capacity = 0 表示不限名额：谓词必须是 "capacity = 0 OR 占座数 < capacity"，
                // 写成 "占座数 < capacity" 会让不限名额的活动永远抢不到座
                .and(A_CAPACITY.eq(Activity.UNLIMITED_CAPACITY).or(A_SIGNED_UP.lt(A_CAPACITY)))
                .execute();
        if (rows != 1) {
            return false;
        }
        // 状态收敛独立成一条语句，靠"事实派生"而不是靠 SET 子句的左到右求值顺序：
        // MySQL 的 SET 求值顺序是隐式约定，一旦有人调换赋值顺序，FULL 就会算错或算重
        dsl.update(ACTIVITY)
                .set(A_STATE, Activity.STATE_FULL)
                .where(A_ID.eq(bytes(activityId)))
                .and(A_STATE.eq(Activity.STATE_OPEN))
                .and(A_CAPACITY.gt(Activity.UNLIMITED_CAPACITY))
                .and(A_SIGNED_UP.ge(A_CAPACITY))
                .execute();
        return true;
    }

    @Override
    public boolean releaseSeat(PublicId activityId, long tenantId) {
        int rows = dsl.update(ACTIVITY)
                .set(A_SIGNED_UP, A_SIGNED_UP.minus(1))
                .where(A_ID.eq(bytes(activityId)))
                .and(A_TENANT.eq(tenantId))
                .and(A_SIGNED_UP.gt(0))
                .execute();
        if (rows != 1) {
            return false;
        }
        dsl.update(ACTIVITY)
                .set(A_STATE, Activity.STATE_OPEN)
                .where(A_ID.eq(bytes(activityId)))
                .and(A_STATE.eq(Activity.STATE_FULL))
                .and(A_CAPACITY.eq(Activity.UNLIMITED_CAPACITY).or(A_SIGNED_UP.lt(A_CAPACITY)))
                .execute();
        return true;
    }

    @Override
    public Optional<ActivitySignup> nextWaitlisted(PublicId activityId) {
        return dsl.select(S_COLUMNS)
                .from(SIGNUP)
                .where(S_ACTIVITY.eq(bytes(activityId)))
                .and(S_STATE.eq(ActivitySignup.WAITLISTED))
                // 递补按"重新排队时刻"而不是报名行 id：取消后重新报名沿用原 id，
                // 只按 id 会让刚回来的人插到全程等待者前面（反复取消/报名可刷位）。
                .orderBy(S_UPDATED, S_ID)
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public CursorPage<ActivitySignup> listMine(long tenantId, PublicId accountId, PublicId cursor, int limit) {
        List<ActivitySignup> fetched = dsl.select(S_COLUMNS)
                .from(SIGNUP)
                .where(S_TENANT.eq(tenantId))
                .and(S_ACCOUNT.eq(bytes(accountId)))
                .and(keyset(cursor))
                .orderBy(S_ID)
                .limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, signup -> signup.id().value());
    }

    @Override
    public CursorPage<ActivitySignup> listOfActivity(long tenantId, PublicId activityId, PublicId cursor, int limit) {
        List<ActivitySignup> fetched = dsl.select(S_COLUMNS)
                .from(SIGNUP)
                .where(S_TENANT.eq(tenantId))
                .and(S_ACTIVITY.eq(bytes(activityId)))
                .and(keyset(cursor))
                .orderBy(S_ID)
                .limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, signup -> signup.id().value());
    }

    @Override
    public List<ActivitySignup> findExpiredHolds(Instant now, int limit) {
        Objects.requireNonNull(now, "now");
        return dsl.select(S_COLUMNS)
                .from(SIGNUP)
                .where(S_STATE.eq(ActivitySignup.PENDING_PAYMENT))
                .and(S_HOLD_EXPIRES.le(utc(now)))
                .orderBy(S_ID)
                .limit(limit)
                .fetch(this::map);
    }

    @Override
    public SignupCounts countsOf(long tenantId, PublicId activityId) {
        List<? extends Record> rows = dsl.select(S_STATE.as("state"), count().as("total"))
                .from(SIGNUP)
                .where(S_TENANT.eq(tenantId))
                .and(S_ACTIVITY.eq(bytes(activityId)))
                .groupBy(S_STATE)
                .fetch();
        return new SignupCounts(
                countOf(rows, ActivitySignup.SIGNED_UP),
                countOf(rows, ActivitySignup.WAITLISTED),
                countOf(rows, ActivitySignup.CHECKED_IN),
                countOf(rows, ActivitySignup.CANCELLED),
                countOf(rows, ActivitySignup.EXPIRED),
                countOf(rows, ActivitySignup.PENDING_PAYMENT));
    }

    private static int countOf(List<? extends Record> rows, String state) {
        return rows.stream()
                .filter(row -> state.equals(row.get("state", String.class)))
                .map(row -> row.get("total", Integer.class))
                .findFirst()
                .orElse(0);
    }

    private static Condition keyset(PublicId cursor) {
        return cursor == null ? trueCondition() : S_ID.greaterThan(bytes(cursor));
    }

    private ActivitySignup map(Record row) {
        PublicId signupId = requireColumn(id(row.get(S_ID)), "id", "ActivitySignup", null);
        return new ActivitySignup(signupId,
                requireColumn(row.get(S_TENANT), "tenant_id", "ActivitySignup", signupId),
                requireColumn(id(row.get(S_ACTIVITY)), "activity_id", "ActivitySignup", signupId),
                requireColumn(id(row.get(S_ACCOUNT)), "account_id", "ActivitySignup", signupId),
                requireColumn(row.get(S_STATE), "state", "ActivitySignup", signupId),
                id(row.get(S_PAYMENT)),
                instant(row.get(S_PAID_AT)),
                instant(row.get(S_HOLD_EXPIRES)),
                instant(row.get(S_CHECKED_IN)),
                requireInstant(row.get(S_CREATED), "created_at", "ActivitySignup", signupId),
                requireInstant(row.get(S_UPDATED), "updated_at", "ActivitySignup", signupId),
                requireColumn(row.get(S_VERSION), "version", "ActivitySignup", signupId));
    }
}
