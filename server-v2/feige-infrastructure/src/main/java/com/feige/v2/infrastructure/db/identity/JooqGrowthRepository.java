package com.feige.v2.infrastructure.db.identity;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

import com.feige.v2.identity.port.GrowthRepository;
import com.feige.v2.infrastructure.db.DuplicateKeys;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.tx.UnitOfWork;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

/**
 * 用户成长体系三张表的 jOOQ 实现。
 *
 * <p>动态表名字段（与 {@link JooqWechatBindingRepository} 同风格，不依赖 jOOQ 代码生成）：
 * {@code user_points} / {@code user_points_log} / {@code sign_in_record}。
 *
 * <p>跨表写（积分汇总 upsert + 流水插入）由 {@link UnitOfWork} 包裹成单事务；
 * 签到撞唯一键 {@code uk_signin_account_date} 即返回 {@code false}，不做先查后插。
 *
 * <p>注：原 {@code user_credit} 表的读写随 V115 整体下线。
 */
public final class JooqGrowthRepository implements GrowthRepository {

    private static final Table<?> USER_POINTS = table(name("user_points"));
    private static final Table<?> USER_POINTS_LOG = table(name("user_points_log"));
    private static final Table<?> SIGN_IN_RECORD = table(name("sign_in_record"));

    private static final Field<byte[]> POINTS_ACCOUNT_ID = field(name("user_points", "account_id"), byte[].class);
    private static final Field<Long> POINTS_TOTAL = field(name("user_points", "total_points"), Long.class);
    private static final Field<LocalDateTime> POINTS_UPDATED_AT =
            field(name("user_points", "updated_at"), LocalDateTime.class);

    private static final Field<byte[]> LOG_ID = field(name("user_points_log", "id"), byte[].class);
    private static final Field<byte[]> LOG_ACCOUNT_ID = field(name("user_points_log", "account_id"), byte[].class);
    private static final Field<Integer> LOG_DELTA = field(name("user_points_log", "delta"), Integer.class);
    private static final Field<String> LOG_REASON = field(name("user_points_log", "reason"), String.class);
    private static final Field<String> LOG_REF_TYPE = field(name("user_points_log", "ref_type"), String.class);
    private static final Field<LocalDateTime> LOG_CREATED_AT =
            field(name("user_points_log", "created_at"), LocalDateTime.class);

    private static final Field<byte[]> SIGN_ID = field(name("sign_in_record", "id"), byte[].class);
    private static final Field<byte[]> SIGN_ACCOUNT_ID = field(name("sign_in_record", "account_id"), byte[].class);
    private static final Field<LocalDate> SIGN_DATE = field(name("sign_in_record", "sign_date"), LocalDate.class);
    private static final Field<Integer> SIGN_STREAK = field(name("sign_in_record", "streak_days"), Integer.class);
    private static final Field<Integer> SIGN_POINTS = field(name("sign_in_record", "points_earned"), Integer.class);
    private static final Field<LocalDateTime> SIGN_CREATED_AT =
            field(name("sign_in_record", "created_at"), LocalDateTime.class);

    private final DSLContext dsl;
    private final UnitOfWork unitOfWork;

    public JooqGrowthRepository(DSLContext dsl, UnitOfWork unitOfWork) {
        this.dsl = java.util.Objects.requireNonNull(dsl, "dsl");
        this.unitOfWork = java.util.Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    @Override
    public PointsView findPoints(PublicId accountId) {
        Record row = dsl.select(POINTS_TOTAL, POINTS_UPDATED_AT).from(USER_POINTS)
                .where(POINTS_ACCOUNT_ID.eq(UuidBytes.toBytes(accountId.uuid())))
                .limit(1)
                .fetchOne();
        if (row == null) {
            return new PointsView(0L, null);
        }
        return new PointsView(
                Optional.ofNullable(row.get(POINTS_TOTAL)).orElse(0L),
                row.get(POINTS_UPDATED_AT));
    }

    @Override
    public void applyPointsDelta(PublicId accountId, long delta, String reason, String refType) {
        byte[] accountBytes = UuidBytes.toBytes(accountId.uuid());
        LocalDateTime now = now();
        // 业务事件键（V-01/GR-02）：正分且 refType 是业务事实定位（含 ':'）时组装，供
        // uk_points_business_event 库层幂等；签到/任务/管理调整/OFFSET 对冲行为 NULL 不受键约束。
        String businessEvent = delta > 0 && refType != null && refType.indexOf(':') >= 0
                ? reason + ":" + refType
                : null;
        unitOfWork.inTransaction(() -> {
            // 流水先插：业务事件行撞 uk = 同一事实已发过分（事件重放/双写），本次整单静默跳过
            // （汇总行不动，返回后调用方端口适配器照常吞掉——幂等吸收不是失败）。非业务行
            // （键 NULL）不受约束照常落。
            int inserted;
            var logInsert = dsl.insertInto(USER_POINTS_LOG)
                    .set(LOG_ID, UuidBytes.toBytes(PublicId.random().uuid()))
                    .set(LOG_ACCOUNT_ID, accountBytes)
                    .set(LOG_DELTA, (int) delta)
                    .set(LOG_REASON, reason)
                    .set(LOG_REF_TYPE, refType)
                    .set(LOG_CREATED_AT, now);
            if (businessEvent != null) {
                logInsert = logInsert.set(field(name("user_points_log", "business_event"), String.class),
                        businessEvent);
            }
            inserted = logInsert.onDuplicateKeyUpdate()
                    .set(LOG_ID, LOG_ID)
                    .execute();
            if (businessEvent != null && inserted == 0) {
                // 撞 uk_points_business_event：同一业务事实的第二笔正分请求被库层吸收——
                // 不动汇总行（否则重放会把 total 加两次），调用方拿到的仍是"成功"。
                return null;
            }
            // 汇总行 upsert：存在则累加，不存在则以 delta 为初值（首次加分）。
            dsl.insertInto(USER_POINTS)
                    .set(POINTS_ACCOUNT_ID, accountBytes)
                    .set(POINTS_TOTAL, delta)
                    .set(POINTS_UPDATED_AT, now)
                    .onDuplicateKeyUpdate()
                    .set(POINTS_TOTAL, POINTS_TOTAL.add(delta))
                    .set(POINTS_UPDATED_AT, now)
                    .execute();
            return null;
        });
    }

    @Override
    public boolean deductPointsIfSufficient(PublicId accountId, long cost, String reason, String refType) {
        if (cost <= 0) {
            throw new IllegalArgumentException("花费积分必须为正: " + cost);
        }
        byte[] accountBytes = UuidBytes.toBytes(accountId.uuid());
        LocalDateTime ts = now();
        return unitOfWork.inTransaction(() -> {
            // 余额裁决落在这条条件 UPDATE 上：并发两次兑换不会把汇总行扣成负数。
            int deducted = dsl.update(USER_POINTS)
                    .set(POINTS_TOTAL, POINTS_TOTAL.minus(cost))
                    .set(POINTS_UPDATED_AT, ts)
                    .where(POINTS_ACCOUNT_ID.eq(accountBytes))
                    .and(POINTS_TOTAL.ge(cost))
                    .execute();
            if (deducted != 1) {
                // 余额不足或从未有过汇总行：不写流水，调用方据此拒绝，不留下半截事实。
                return false;
            }
            dsl.insertInto(USER_POINTS_LOG)
                    .set(LOG_ID, UuidBytes.toBytes(PublicId.random().uuid()))
                    .set(LOG_ACCOUNT_ID, accountBytes)
                    .set(LOG_DELTA, (int) -cost)
                    .set(LOG_REASON, reason)
                    .set(LOG_REF_TYPE, refType)
                    .set(LOG_CREATED_AT, ts)
                    .execute();
            return true;
        });
    }

    @Override
    public PointsLogPage listPointsLog(PublicId accountId, UUID cursor, int limit) {
        byte[] accountBytes = UuidBytes.toBytes(accountId.uuid());
        List<org.jooq.Condition> conditions = new ArrayList<>();
        conditions.add(LOG_ACCOUNT_ID.eq(accountBytes));
        if (cursor != null) {
            // UUIDv7 时间有序：id < cursor 即更早的记录（倒序分页）。
            conditions.add(LOG_ID.lessThan(UuidBytes.toBytes(cursor)));
        }
        org.jooq.Result<? extends Record> rows = dsl.select(LOG_ID, LOG_DELTA, LOG_REASON, LOG_REF_TYPE, LOG_CREATED_AT)
                .from(USER_POINTS_LOG)
                .where(conditions)
                .orderBy(LOG_ID.desc())
                .limit(limit + 1)
                .fetch();

        boolean hasMore = rows.size() > limit;
        int take = Math.min(rows.size(), limit);
        List<PointsLogRow> result = new ArrayList<>(take);
        for (int i = 0; i < take; i++) {
            Record row = rows.get(i);
            result.add(new PointsLogRow(
                    UuidBytes.fromBytes(java.util.Objects.requireNonNull(row.get(LOG_ID), "log.id")),
                    Optional.ofNullable(row.get(LOG_DELTA)).orElse(0),
                    row.get(LOG_REASON),
                    row.get(LOG_REF_TYPE),
                    row.get(LOG_CREATED_AT)));
        }
        UUID nextCursor = null;
        if (hasMore && !result.isEmpty()) {
            nextCursor = result.get(result.size() - 1).id();
        }
        return new PointsLogPage(result, nextCursor, hasMore);
    }

    @Override
    public long countPointsLog(PublicId accountId, List<String> reasons,
                               java.time.Instant fromInclusive, java.time.Instant toExclusive) {
        if (reasons == null || reasons.isEmpty()) {
            return 0L;
        }
        Long total = dsl.select(org.jooq.impl.DSL.count())
                .from(USER_POINTS_LOG)
                .where(LOG_ACCOUNT_ID.eq(UuidBytes.toBytes(accountId.uuid())))
                .and(LOG_REASON.in(reasons))
                .and(LOG_CREATED_AT.ge(LocalDateTime.ofInstant(fromInclusive, ZoneOffset.UTC)))
                .and(LOG_CREATED_AT.lt(LocalDateTime.ofInstant(toExclusive, ZoneOffset.UTC)))
                .fetchOne(0, Long.class);
        return total == null ? 0L : total;
    }

    /** GR-02 对冲回收前置判定：按 (account, reason, refType) 精确等值数流水行。 */
    @Override
    public long countByRef(PublicId accountId, String reason, String refType) {
        if (refType == null || refType.isBlank()) {
            return 0L;
        }
        Long total = dsl.select(org.jooq.impl.DSL.count())
                .from(USER_POINTS_LOG)
                .where(LOG_ACCOUNT_ID.eq(UuidBytes.toBytes(accountId.uuid())))
                .and(LOG_REASON.eq(reason))
                .and(LOG_REF_TYPE.eq(refType))
                .fetchOne(0, Long.class);
        return total == null ? 0L : total;
    }

    @Override
    public Optional<SignInRow> latestSignIn(PublicId accountId) {
        Record row = dsl.select(SIGN_DATE, SIGN_STREAK, SIGN_POINTS, SIGN_CREATED_AT)
                .from(SIGN_IN_RECORD)
                .where(SIGN_ACCOUNT_ID.eq(UuidBytes.toBytes(accountId.uuid())))
                .orderBy(SIGN_DATE.desc(), SIGN_ID.desc())
                .limit(1)
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        return Optional.of(new SignInRow(
                row.get(SIGN_DATE),
                Optional.ofNullable(row.get(SIGN_STREAK)).orElse(1),
                Optional.ofNullable(row.get(SIGN_POINTS)).orElse(0),
                row.get(SIGN_CREATED_AT)));
    }

    @Override
    public boolean insertSignIn(PublicId accountId, LocalDate signDate, int streakDays, int pointsEarned) {
        try {
            return dsl.insertInto(SIGN_IN_RECORD)
                    .set(SIGN_ID, UuidBytes.toBytes(PublicId.random().uuid()))
                    .set(SIGN_ACCOUNT_ID, UuidBytes.toBytes(accountId.uuid()))
                    .set(SIGN_DATE, signDate)
                    .set(SIGN_STREAK, streakDays)
                    .set(SIGN_POINTS, pointsEarned)
                    .set(SIGN_CREATED_AT, now())
                    .execute() > 0;
        } catch (RuntimeException ex) {
            if (!DuplicateKeys.isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
    }

    @Override
    public List<SignInRow> recentSignIns(PublicId accountId, int limit) {
        org.jooq.Result<? extends Record> rows = dsl.select(SIGN_DATE, SIGN_STREAK, SIGN_POINTS, SIGN_CREATED_AT)
                .from(SIGN_IN_RECORD)
                .where(SIGN_ACCOUNT_ID.eq(UuidBytes.toBytes(accountId.uuid())))
                .orderBy(SIGN_DATE.desc(), SIGN_ID.desc())
                .limit(limit)
                .fetch();
        List<SignInRow> result = new ArrayList<>(rows.size());
        for (Record row : rows) {
            result.add(new SignInRow(
                    row.get(SIGN_DATE),
                    Optional.ofNullable(row.get(SIGN_STREAK)).orElse(1),
                    Optional.ofNullable(row.get(SIGN_POINTS)).orElse(0),
                    row.get(SIGN_CREATED_AT)));
        }
        return result;
    }
}
