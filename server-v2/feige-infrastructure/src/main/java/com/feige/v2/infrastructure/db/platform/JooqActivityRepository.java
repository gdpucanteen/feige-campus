package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.duplicateKeyDetail;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.instant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.pageOf;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireInstant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.Activity;
import com.feige.v2.platform.port.ActivityRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code activity} 的 jOOQ 仓储（V7）。
 *
 * <p>活动正文 {@code body_ciphertext} 加密落库（AAD 绑定行 id，与 ad_slot/announcement 同一做法）；
 * {@code activity_signup} 的计数走单独的报名事实表（管理端行视图的 signedUpCount 从这里数），
 * 本类只提供主档读写。
 */
public final class JooqActivityRepository implements ActivityRepository {

    private static final Table<?> ACTIVITY = table(name("activity"));
    private static final Table<?> ACTIVITY_SIGNUP = table(name("activity_signup"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<String> TITLE = field(name("title"), String.class);
    private static final Field<byte[]> BODY = field(name("body_ciphertext"), byte[].class);
    private static final Field<String> LOCATION = field(name("location"), String.class);
    private static final Field<byte[]> COVER = field(name("cover_media_id"), byte[].class);
    private static final Field<String> KIND = field(name("kind"), String.class);
    private static final Field<Integer> CAPACITY = field(name("capacity"), Integer.class);
    private static final Field<Integer> WAITLIST = field(name("waitlist_capacity"), Integer.class);
    private static final Field<Integer> SIGNED_UP = field(name("signed_up_count"), Integer.class);
    private static final Field<Long> FEE_MINOR = field(name("fee_minor"), Long.class);
    private static final Field<String> CURRENCY = field(name("currency"), String.class);
    private static final Field<LocalDateTime> START_AT = field(name("start_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> END_AT = field(name("end_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> DEADLINE = field(name("signup_deadline_at"), LocalDateTime.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    private static final Field<LocalDateTime> SETTLED_AT = field(name("settled_at"), LocalDateTime.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, TITLE, BODY, LOCATION, COVER, KIND, CAPACITY, WAITLIST,
            SIGNED_UP, FEE_MINOR, CURRENCY, START_AT, END_AT, DEADLINE, STATE, VERSION, SETTLED_AT};

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqActivityRepository(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public boolean insert(Activity activity) {
        Objects.requireNonNull(activity, "activity");
        try {
            dsl.insertInto(ACTIVITY)
                    .set(ID, bytes(activity.id()))
                    .set(TENANT_ID, activity.tenantId())
                    .set(TITLE, activity.title())
                    .set(BODY, activity.description() == null ? null
                            : cipher.encrypt(activity.description().getBytes(StandardCharsets.UTF_8), aad(activity.id())))
                    .set(LOCATION, activity.location())
                    .set(COVER, bytes(activity.coverMediaId()))
                    .set(KIND, activity.kind())
                    .set(CAPACITY, activity.capacity())
                    .set(WAITLIST, activity.waitlistCapacity())
                    .set(SIGNED_UP, activity.signedUpCount())
                    .set(FEE_MINOR, activity.fee().minor())
                    .set(CURRENCY, activity.fee().currency())
                    .set(START_AT, utc(activity.startsAt()))
                    .set(END_AT, utc(activity.endsAt()))
                    .set(DEADLINE, utc(activity.signupDeadlineAt()))
                    .set(STATE, activity.state())
                    .set(VERSION, activity.version())
                    .set(SETTLED_AT, utc(activity.settledAt()))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            throw ErrorCode.CONFLICT.of("活动 id 冲突: " + duplicateKeyDetail(ex));
        }
        return true;
    }

    @Override
    public boolean updateCopy(Activity activity, long expectedVersion) {
        Objects.requireNonNull(activity, "activity");
        int updated = dsl.update(ACTIVITY)
                .set(TITLE, activity.title())
                .set(BODY, activity.description() == null ? null
                        : cipher.encrypt(activity.description().getBytes(StandardCharsets.UTF_8), aad(activity.id())))
                .set(LOCATION, activity.location())
                .set(COVER, bytes(activity.coverMediaId()))
                .set(VERSION, expectedVersion + 1)
                .where(ID.eq(bytes(activity.id())).and(VERSION.eq(expectedVersion)))
                .execute();
        return updated == 1;
    }

    @Override
    public boolean updateState(Activity activity, long expectedVersion) {
        Objects.requireNonNull(activity, "activity");
        int updated = dsl.update(ACTIVITY)
                .set(STATE, activity.state())
                .set(SETTLED_AT, utc(activity.settledAt()))
                .set(VERSION, expectedVersion + 1)
                .where(ID.eq(bytes(activity.id())).and(VERSION.eq(expectedVersion)))
                .execute();
        return updated == 1;
    }

    @Override
    public Optional<Activity> findById(PublicId id) {
        return dsl.select(COLUMNS)
                .from(ACTIVITY)
                .where(ID.eq(bytes(id)))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public long countSignedUp(PublicId activityId) {
        Number count = dsl.selectCount()
                .from(ACTIVITY_SIGNUP)
                .where(field(name("activity_id"), byte[].class).eq(bytes(activityId)))
                .and(field(name("state"), String.class).ne("CANCELLED"))
                .fetchOne(0, Number.class);
        return count == null ? 0L : count.longValue();
    }

    @Override
    public CursorPage<Activity> listVisible(long tenantId, PublicId cursor, int limit) {
        // 可见集合固定在适配器里而不是交给调用方传参：把"活动对不对用户可见"做成请求参数，
        // 等于让某次漏传条件的查询把 DRAFT/CANCELLED 推到客户端（与二手 browse 同一口径）。
        Condition condition = keyset(cursor)
                .and(TENANT_ID.eq(tenantId))
                .and(STATE.in(java.util.List.of(Activity.STATE_OPEN, Activity.STATE_FULL,
                        Activity.STATE_CLOSED, Activity.STATE_SETTLED)));
        java.util.List<Activity> fetched = dsl.select(COLUMNS)
                .from(ACTIVITY)
                .where(condition)
                .orderBy(ID)
                .limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, activity -> activity.id().value());
    }

    @Override
    public int closeExpired(java.time.Instant now, int limit) {
        Objects.requireNonNull(now, "now");
        // 谓词与 Activity#signupClosesAt 同源：coalesce(signup_deadline_at, start_at)。
        // 只碰 OPEN/FULL——DRAFT/CANCELLED/SETTLED 不该被"过期"改写（取消是事实，不是过期）。
        // ORDER BY + LIMIT 圈定每批行数，避免一次清扫把整表行锁住；多副本并发跑时
        // 后到的副本在 state 谓词上改不到同一行，返回 0 属正常。
        return dsl.update(ACTIVITY)
                .set(STATE, Activity.STATE_CLOSED)
                .where(STATE.in(Activity.STATE_OPEN, Activity.STATE_FULL))
                .and(org.jooq.impl.DSL.coalesce(DEADLINE, START_AT).lessOrEqual(utc(now)))
                .orderBy(ID)
                .limit(limit)
                .execute();
    }

    private Condition keyset(PublicId cursor) {
        return cursor == null ? org.jooq.impl.DSL.trueCondition() : ID.greaterThan(bytes(cursor));
    }

    private Activity map(Record row) {
        PublicId activityId = requireColumn(id(row.get(ID)), "id", "Activity", null);
        byte[] body = row.get(BODY);
        Long feeMinor = requireColumn(row.get(FEE_MINOR), "fee_minor", "Activity", activityId);
        return new Activity(activityId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "Activity", activityId),
                requireColumn(row.get(TITLE), "title", "Activity", activityId),
                body == null ? null : new String(cipher.decrypt(body, aad(activityId)), StandardCharsets.UTF_8),
                row.get(LOCATION),
                requireColumn(row.get(KIND), "kind", "Activity", activityId),
                requireColumn(row.get(CAPACITY), "capacity", "Activity", activityId),
                requireColumn(row.get(WAITLIST), "waitlist_capacity", "Activity", activityId),
                requireColumn(row.get(SIGNED_UP), "signed_up_count", "Activity", activityId),
                Money.ofMinor(feeMinor, requireColumn(row.get(CURRENCY), "currency", "Activity", activityId)),
                requireInstant(row.get(START_AT), "start_at", "Activity", activityId),
                requireInstant(row.get(END_AT), "end_at", "Activity", activityId),
                instant(row.get(DEADLINE)),
                requireColumn(row.get(STATE), "state", "Activity", activityId),
                requireColumn(row.get(VERSION), "version", "Activity", activityId),
                id(row.get(COVER)),
                instant(row.get(SETTLED_AT)));
    }

    private static String aad(PublicId id) {
        return "activity:" + id.value() + ":body";
    }
}
