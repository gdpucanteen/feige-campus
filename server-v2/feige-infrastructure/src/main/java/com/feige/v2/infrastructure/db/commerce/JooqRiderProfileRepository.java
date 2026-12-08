package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.pageOf;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireFreshVersion;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireNextVersion;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.splitCsv;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.writeCsv;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.RiderProfile;
import com.feige.v2.commerce.domain.errand.RiderQualification;
import com.feige.v2.commerce.domain.errand.RiderSelfService;
import com.feige.v2.commerce.port.RiderProfileRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code errand_rider_profile} 的自助侧仓储。
 *
 * <p><b>一行两半区，写路径只碰自助半区</b>。{@link #insert} 把资质半区写死成
 * {@code qualification_level='BASIC'} / {@code approved_at=NULL} / {@code suspended_until=NULL}
 * 并且根本不 SET {@code allowed_zone}/{@code active_from}/{@code active_to}/{@code approved_by}；
 * {@link #compareAndSet} 的 SET 清单里同样没有这些列。端口签名（{@link RiderSelfService}
 * 里没有那些字段）加上这两条 SQL 约束，就是"骑手不能自提资质等级"的完整实现——
 * 不依赖任何一处在 Java 里"记得别写"。
 *
 * <p><b>派生态守卫</b>：{@code state} 不入库，但 CAS 仍然按调用方读到的那一版状态收窄 WHERE
 * （未审批 = {@code approved_at IS NULL}；可接单 = 已审批且停用期已过；停用 = 停用期未过）。
 * 于是"我读到的是待审档案"之后管理员点了审批，这一条自助写入会失败而不是把过期判断带进新值。
 * 时间比较用调用方传入的 {@code stateEvaluatedAt}，与读取时判状态用的是<b>同一个时刻</b>——
 * 用 SQL 的 NOW() 会让守卫在跨时区/跨实例时钟漂移下与内存判定不一致。
 */
public final class JooqRiderProfileRepository implements RiderProfileRepository {

    private static final Table<?> PROFILES = table(name("errand_rider_profile"));

    /** 契约 20 项 × 64 字 + 分隔符 = 1299，V18 列宽 1300。 */
    private static final int SERVICE_AREAS_WIDTH = 1300;
    private static final int TERMS_VERSION_WIDTH = 32;

    private static final Field<byte[]> ACCOUNT_ID =
            field(name("errand_rider_profile", "account_id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("errand_rider_profile", "tenant_id"), Long.class);
    private static final Field<String> QUALIFICATION =
            field(name("errand_rider_profile", "qualification_level"), String.class);
    private static final Field<String> SERVICE_AREAS =
            field(name("errand_rider_profile", "service_areas"), String.class);
    private static final Field<String> VEHICLE_TYPE =
            field(name("errand_rider_profile", "vehicle_type"), String.class);
    private static final Field<Boolean> ONLINE = field(name("errand_rider_profile", "online"), Boolean.class);
    private static final Field<String> TERMS_VERSION =
            field(name("errand_rider_profile", "terms_version"), String.class);
    private static final Field<java.time.LocalDateTime> SELF_UPDATED_AT =
            field(name("errand_rider_profile", "self_updated_at"), java.time.LocalDateTime.class);
    private static final Field<String> ALLOWED_ZONE =
            field(name("errand_rider_profile", "allowed_zone"), String.class);
    private static final Field<LocalTime> ACTIVE_FROM =
            field(name("errand_rider_profile", "active_from"), LocalTime.class);
    private static final Field<LocalTime> ACTIVE_TO =
            field(name("errand_rider_profile", "active_to"), LocalTime.class);
    private static final Field<java.time.LocalDateTime> APPROVED_AT =
            field(name("errand_rider_profile", "approved_at"), java.time.LocalDateTime.class);
    private static final Field<byte[]> APPROVED_BY =
            field(name("errand_rider_profile", "approved_by"), byte[].class);
    private static final Field<java.time.LocalDateTime> SUSPENDED_UNTIL =
            field(name("errand_rider_profile", "suspended_until"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> DENIED_AT =
            field(name("errand_rider_profile", "denied_at"), java.time.LocalDateTime.class);
    private static final Field<byte[]> DENIED_BY =
            field(name("errand_rider_profile", "denied_by"), byte[].class);
    private static final Field<String> DENIED_REASON =
            field(name("errand_rider_profile", "denied_reason"), String.class);
    /** V91：规则培训考试通过时刻（NULL=未通过）。 */
    private static final Field<java.time.LocalDateTime> TRAINING_PASSED_AT =
            field(name("errand_rider_profile", "training_passed_at"), java.time.LocalDateTime.class);
    private static final Field<String> TRAINING_EXAM_VERSION =
            field(name("errand_rider_profile", "training_exam_version"), String.class);
    private static final Field<Integer> TRAINING_EXAM_SCORE =
            field(name("errand_rider_profile", "training_exam_score"), Integer.class);
    private static final Field<String> TRAINING_EXAM_ANSWERS =
            field(name("errand_rider_profile", "training_exam_answers_json"), String.class);
    private static final Field<java.time.LocalDateTime> TRAINING_EXAM_ATTEMPTED_AT =
            field(name("errand_rider_profile", "training_exam_attempted_at"), java.time.LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("errand_rider_profile", "version"), Long.class);

    /** 显式类型化投影：星号读回来的 DATETIME(6)/TIME 会被推成 Timestamp，类型化字段直接 ClassCastException。 */
    private static final Field<?>[] COLUMNS = {ACCOUNT_ID, TENANT_ID, QUALIFICATION, SERVICE_AREAS, VEHICLE_TYPE,
            ONLINE, TERMS_VERSION, SELF_UPDATED_AT, ALLOWED_ZONE, ACTIVE_FROM, ACTIVE_TO, APPROVED_AT, APPROVED_BY,
            SUSPENDED_UNTIL, DENIED_AT, DENIED_BY, DENIED_REASON, VERSION};

    private final DSLContext dsl;

    public JooqRiderProfileRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<RiderProfile> findByRider(long tenantId, PublicId riderId) {
        Objects.requireNonNull(riderId, "riderId");
        // 租户谓词在 SQL 里：读回来再比会让"别的学校有这份档案"成为可探测差异。
        return dsl.select(COLUMNS)
                .from(PROFILES)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(riderId.uuid())).and(TENANT_ID.eq(tenantId)))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public boolean insert(RiderSelfService selfService) {
        Objects.requireNonNull(selfService, "selfService");
        requireFreshVersion(selfService.version(), "骑手档案", selfService.riderId());
        requireWidth(selfService);
        try {
            dsl.insertInto(PROFILES)
                    .set(ACCOUNT_ID, UuidBytes.toBytes(selfService.riderId().uuid()))
                    .set(TENANT_ID, selfService.tenantId())
                    // 平台半区由 SQL 钉死：最低资质、未审批、未停用。自助建档不可能给自己审批。
                    .set(QUALIFICATION, RiderQualification.Level.BASIC.name())
                    .set(SERVICE_AREAS, serviceAreasCsv(selfService))
                    .set(VEHICLE_TYPE, nameOf(selfService.vehicleType()))
                    .set(ONLINE, selfService.online())
                    .set(TERMS_VERSION, selfService.acceptedTermsVersion())
                    .set(SELF_UPDATED_AT, utc(selfService.updatedAt()))
                    .set(VERSION, selfService.version())
                    .execute();
        } catch (RuntimeException ex) {
            // 只有数据库判定的 1062 才是"档案行已存在"；其余（非空违规、外键缺失、列宽溢出）照抛。
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
        return true;
    }

    @Override
    public boolean compareAndSet(RiderSelfService next, RiderProfile.State expectedState, long expectVersion,
                                 Instant stateEvaluatedAt) {
        Objects.requireNonNull(next, "next");
        Objects.requireNonNull(expectedState, "expectedState");
        Objects.requireNonNull(stateEvaluatedAt, "stateEvaluatedAt");
        requireNextVersion(next.version(), expectVersion + 1, "骑手档案", next.riderId());
        requireWidth(next);
        int affected = dsl.update(PROFILES)
                .set(SERVICE_AREAS, serviceAreasCsv(next))
                .set(VEHICLE_TYPE, nameOf(next.vehicleType()))
                .set(ONLINE, next.online())
                .set(TERMS_VERSION, next.acceptedTermsVersion())
                .set(SELF_UPDATED_AT, utc(next.updatedAt()))
                .set(VERSION, expectVersion + 1)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(next.riderId().uuid())))
                .and(TENANT_ID.eq(next.tenantId()))
                .and(VERSION.eq(expectVersion))
                .and(stateGuard(expectedState, stateEvaluatedAt))
                .execute();
        return affected > 0;
    }

    @Override
    public CursorPage<RiderProfile> findAdminPage(long tenantId, RiderProfile.State state,
                                                  Instant stateEvaluatedAt, String cursor, int limit) {
        Condition predicate = TENANT_ID.eq(tenantId);
        if (state != null) {
            predicate = predicate.and(stateGuard(state, stateEvaluatedAt));
        }
        Condition condition = cursor == null || cursor.isBlank()
                ? predicate
                : predicate.and(ACCOUNT_ID.gt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        java.util.List<RiderProfile> fetched = dsl.select(COLUMNS)
                .from(PROFILES)
                .where(condition)
                .orderBy(ACCOUNT_ID.asc())
                .limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, profile -> profile.riderId().value());
    }

    // ------------------------------------------------------------------ 平台半区写路径（P0-1）

    @Override
    public boolean setApproval(long tenantId, PublicId riderId, PublicId approvedBy, Instant approvedAt,
                               long expectVersion) {
        Objects.requireNonNull(riderId, "riderId");
        Objects.requireNonNull(approvedBy, "approvedBy");
        Objects.requireNonNull(approvedAt, "approvedAt");
        requireNextVersion(expectVersion + 1, expectVersion + 1, "骑手档案", riderId);
        int affected = dsl.update(PROFILES)
                .set(APPROVED_AT, utc(approvedAt))
                .set(APPROVED_BY, UuidBytes.toBytes(approvedBy.uuid()))
                .set(VERSION, expectVersion + 1)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(riderId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .and(VERSION.eq(expectVersion))
                // 幂等守卫：已审批的行不再受影响。重复审批返回 false，由调用方翻译成"已审批"冲突。
                .and(APPROVED_AT.isNull())
                .execute();
        return affected > 0;
    }

    @Override
    public boolean setSuspension(long tenantId, PublicId riderId, Instant suspendedUntil, long expectVersion) {
        Objects.requireNonNull(riderId, "riderId");
        requireNextVersion(expectVersion + 1, expectVersion + 1, "骑手档案", riderId);
        int affected = dsl.update(PROFILES)
                .set(SUSPENDED_UNTIL, suspendedUntil == null ? null : utc(suspendedUntil))
                .set(VERSION, expectVersion + 1)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(riderId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .and(VERSION.eq(expectVersion))
                // 停用只对已审批档案有意义：见端口 javadoc（待审档案的停用事实谁也看不见）
                .and(APPROVED_AT.isNotNull())
                .execute();
        return affected > 0;
    }

    /**
     * P1-13：调整资质等级。这是 {@code qualification_level} 在生产链路上除建档之外的
     * <b>唯一</b>写入点——在此之前该列恒为 BASIC，{@code requiredRiderTier >= 2} 的订单
     * 因此永久无人可接，而发布者只看到"没人接我的单"。
     *
     * <p>谓词带 {@code approved_at IS NOT NULL} 与 {@code version}：未审批档案先审批，
     * 并发两次调整只有一次能影响行。刻意<b>不</b>动 {@code self_updated_at}——那一列记的是
     * 骑手自助事实的变动时刻，平台侧调整等级不是骑手自己改的，混在一起会让
     * "档案最近被谁动过"这件事故后说不清。
     */
    @Override
    public boolean setQualification(long tenantId, PublicId riderId, RiderQualification.Level level,
                                    long expectVersion) {
        Objects.requireNonNull(riderId, "riderId");
        Objects.requireNonNull(level, "level");
        requireNextVersion(expectVersion + 1, expectVersion + 1, "骑手档案", riderId);
        int affected = dsl.update(PROFILES)
                .set(QUALIFICATION, level.name())
                .set(VERSION, expectVersion + 1)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(riderId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .and(VERSION.eq(expectVersion))
                // 等级只对已审批骑手有意义：与 setSuspension 同一口径
                .and(APPROVED_AT.isNotNull())
                .execute();
        return affected > 0;
    }

    @Override
    public boolean setServiceWindow(long tenantId, PublicId riderId, LocalTime activeFrom, LocalTime activeTo,
                                    long expectVersion) {
        Objects.requireNonNull(riderId, "riderId");
        requireNextVersion(expectVersion + 1, expectVersion + 1, "骑手档案", riderId);
        // 两端皆空 = 取消限制（写 NULL 两列），不是"删不掉"：取消时段与配置时段同一条路。
        int affected = dsl.update(PROFILES)
                .set(ACTIVE_FROM, activeFrom)
                .set(ACTIVE_TO, activeTo)
                .set(VERSION, expectVersion + 1)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(riderId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .and(VERSION.eq(expectVersion))
                // 与 setSuspension/setQualification 同一口径：待审档案先审批
                .and(APPROVED_AT.isNotNull())
                .execute();
        return affected > 0;
    }

    @Override
    public boolean setAllowedZone(long tenantId, PublicId riderId, String allowedZone, long expectVersion) {
        Objects.requireNonNull(riderId, "riderId");
        requireNextVersion(expectVersion + 1, expectVersion + 1, "骑手档案", riderId);
        // null/空串一律落 NULL：空串在可空列上等价于缺席，但读侧得判两种形态才是真不限制，
        // 所以在写入侧就归一成一种（NULL），"取消限制"与"从未配置"在库里是同一种事实。
        String zone = allowedZone == null || allowedZone.isBlank() ? null : allowedZone.trim();
        int affected = dsl.update(PROFILES)
                .set(ALLOWED_ZONE, zone)
                .set(VERSION, expectVersion + 1)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(riderId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .and(VERSION.eq(expectVersion))
                .and(APPROVED_AT.isNotNull())
                .execute();
        return affected > 0;
    }

    @Override
    public boolean setDenial(long tenantId, PublicId riderId, PublicId deniedBy, String deniedReason,
                             Instant deniedAt, long expectVersion) {
        Objects.requireNonNull(riderId, "riderId");
        Objects.requireNonNull(deniedBy, "deniedBy");
        Objects.requireNonNull(deniedReason, "deniedReason");
        Objects.requireNonNull(deniedAt, "deniedAt");
        requireNextVersion(expectVersion + 1, expectVersion + 1, "骑手档案", riderId);
        int affected = dsl.update(PROFILES)
                .set(DENIED_AT, utc(deniedAt))
                .set(DENIED_BY, UuidBytes.toBytes(deniedBy.uuid()))
                .set(DENIED_REASON, deniedReason)
                .set(VERSION, expectVersion + 1)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(riderId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .and(VERSION.eq(expectVersion))
                // 驳回只对未审批档案有意义（已审批走停用）；已驳回的行再驳回是空操作（返回 false）。
                .and(APPROVED_AT.isNull())
                .and(DENIED_AT.isNull())
                .execute();
        return affected > 0;
    }

    @Override
    public boolean clearDenial(long tenantId, PublicId riderId, Instant clearedAt, long expectVersion) {
        Objects.requireNonNull(riderId, "riderId");
        Objects.requireNonNull(clearedAt, "clearedAt");
        requireNextVersion(expectVersion + 1, expectVersion + 1, "骑手档案", riderId);
        int affected = dsl.update(PROFILES)
                .set(DENIED_AT, (java.time.LocalDateTime) null)
                .set(DENIED_BY, (byte[]) null)
                .set(DENIED_REASON, (String) null)
                .set(VERSION, expectVersion + 1)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(riderId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .and(VERSION.eq(expectVersion))
                // 只有在"当前处于驳回态"时才归零：未驳回档案调本方法本就 0 行，幂等安全。
                .and(DENIED_AT.isNotNull())
                .execute();
        return affected > 0;
    }

    // ------------------------------------------------------------------ 规则培训考试（V91）

    @Override
    public Optional<Instant> findTrainingPassedAt(long tenantId, PublicId riderId) {
        Objects.requireNonNull(riderId, "riderId");
        java.time.LocalDateTime passed = dsl.select(TRAINING_PASSED_AT)
                .from(PROFILES)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(riderId.uuid())).and(TENANT_ID.eq(tenantId)))
                .limit(1)
                .fetchOne(TRAINING_PASSED_AT);
        return passed == null ? Optional.empty() : Optional.of(CommerceValues.instant(passed));
    }

    @Override
    public Optional<Instant> recordTrainingAttempt(long tenantId, PublicId riderId, String examVersion, int score,
                                                   String answerFactsJson, Instant attemptedAt, boolean passed) {
        Objects.requireNonNull(riderId, "riderId");
        Objects.requireNonNull(examVersion, "examVersion");
        Objects.requireNonNull(answerFactsJson, "answerFactsJson");
        Objects.requireNonNull(attemptedAt, "attemptedAt");
        // 失败作答也保留本次版本、分数和答案，training_passed_at 仍为 NULL。
        // 已通过档案不再覆盖首次及格答案快照，更新影响 0 行后返回原通过时刻。
        int affected = dsl.update(PROFILES)
                .set(TRAINING_PASSED_AT, passed ? utc(attemptedAt) : null)
                .set(TRAINING_EXAM_VERSION, examVersion)
                .set(TRAINING_EXAM_SCORE, score)
                .set(TRAINING_EXAM_ANSWERS, answerFactsJson)
                .set(TRAINING_EXAM_ATTEMPTED_AT, utc(attemptedAt))
                .set(VERSION, VERSION.add(1))
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(riderId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .and(TRAINING_PASSED_AT.isNull())
                .execute();
        if (affected > 0) return passed ? Optional.of(attemptedAt) : Optional.empty();
        return findTrainingPassedAt(tenantId, riderId);
    }

    // ------------------------------------------------------------------ 内部

    /** 派生态到平台列条件的翻译：这就是"state 不入库、但仍然是并发条件"的落点。 */
    private static Condition stateGuard(RiderProfile.State expectedState, Instant evaluatedAt) {
        java.time.LocalDateTime at = utc(evaluatedAt);
        return switch (expectedState) {
            case DENIED -> APPROVED_AT.isNull().and(DENIED_AT.isNotNull());
            case PENDING -> APPROVED_AT.isNull().and(DENIED_AT.isNull());
            case ACTIVE -> APPROVED_AT.isNotNull().and(SUSPENDED_UNTIL.isNull().or(SUSPENDED_UNTIL.le(at)));
            case SUSPENDED -> APPROVED_AT.isNotNull().and(SUSPENDED_UNTIL.gt(at));
        };
    }

    private RiderProfile map(Record row) {
        PublicId riderId = requireColumn(id(row.get(ACCOUNT_ID)), "account_id", "骑手档案", null);
        long version = requireColumn(row.get(VERSION), "version", "骑手档案", riderId);
        RiderSelfService selfService = new RiderSelfService(riderId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "骑手档案", riderId),
                splitCsv(row.get(SERVICE_AREAS)),
                vehicleTypeOf(row.get(VEHICLE_TYPE), riderId),
                Boolean.TRUE.equals(row.get(ONLINE)),
                row.get(TERMS_VERSION),
                CommerceValues.requireInstant(row.get(SELF_UPDATED_AT), "self_updated_at", "骑手档案", riderId),
                version);
        RiderQualification qualification = new RiderQualification(
                levelOf(row.get(QUALIFICATION), riderId),
                row.get(ALLOWED_ZONE),
                row.get(ACTIVE_FROM),
                row.get(ACTIVE_TO),
                row.get(APPROVED_AT) == null ? null : CommerceValues.instant(row.get(APPROVED_AT)),
                id(row.get(APPROVED_BY)),
                row.get(SUSPENDED_UNTIL) == null ? null : CommerceValues.instant(row.get(SUSPENDED_UNTIL)),
                row.get(DENIED_AT) == null ? null : CommerceValues.instant(row.get(DENIED_AT)),
                id(row.get(DENIED_BY)),
                row.get(DENIED_REASON));
        return new RiderProfile(selfService, qualification);
    }

    private void requireWidth(RiderSelfService selfService) {
        CommerceValues.requireWidth(serviceAreasCsv(selfService), SERVICE_AREAS_WIDTH, "service_areas", "骑手档案");
        CommerceValues.requireWidth(selfService.acceptedTermsVersion(), TERMS_VERSION_WIDTH, "terms_version",
                "骑手档案");
    }

    private static String serviceAreasCsv(RiderSelfService selfService) {
        return writeCsv(selfService.serviceAreas());
    }

    private static String nameOf(RiderSelfService.VehicleType vehicleType) {
        return vehicleType == null ? null : vehicleType.name();
    }

    /** {@code vehicle_type} 可空：NULL 是"骑手还没选"，与"选了某个值"是两个答案，不能合并。 */
    private static RiderSelfService.VehicleType vehicleTypeOf(String raw, PublicId riderId) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return RiderSelfService.VehicleType.valueOf(raw);
        } catch (IllegalArgumentException unknown) {
            throw ErrorCode.INTERNAL_ERROR.of("骑手档案 " + riderId + " 的 vehicle_type 取值 " + unknown(raw),
                    unknown);
        }
    }

    private static RiderQualification.Level levelOf(String raw, PublicId riderId) {
        if (raw == null || raw.isBlank()) {
            throw ErrorCode.INTERNAL_ERROR.of("骑手档案 " + riderId + " 的 qualification_level 为 NULL，"
                    + "无法满足聚合非空不变量（需要数据修复）");
        }
        try {
            return RiderQualification.Level.valueOf(raw);
        } catch (IllegalArgumentException unknown) {
            throw ErrorCode.INTERNAL_ERROR.of("骑手档案 " + riderId + " 的 qualification_level 取值 " + unknown(raw),
                    unknown);
        }
    }

    /** 把非法取值原样带进消息，但拒绝换行——错误文本会进日志。 */
    private static String unknown(String raw) {
        return raw.replace('\n', ' ').replace('\r', ' ');
    }
}
