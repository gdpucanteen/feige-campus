package com.feige.v2.infrastructure.db.identity;

import static com.feige.v2.infrastructure.db.identity.IdentityValues.requireColumn;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.requireFreshVersion;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.requireInstant;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.requireNextVersion;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.requireWidth;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.identity.domain.School;
import com.feige.v2.identity.domain.SchoolStatus;
import com.feige.v2.identity.port.SchoolRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;

/**
 * {@code school} 的 jOOQ 仓储：主键是 BIGINT 的数字租户 ID，聚合标识另有 {@code aggregate_id}（V9）。
 *
 * <p>两处"看起来该写却没写"是刻意的：
 * <ul>
 *   <li>{@code access_policy_mode}/{@code student_verification_enabled}/{@code policy_version} 三列是
 *       V9 注释里的"读模型冗余"，事实源在 {@code school_access_policy}。本类 insert 时留给列默认值、
 *       update 一律不碰——两处写同一个版本必然漂移，而缓存 key 只用 {@code policy_version} 一处。</li>
 *   <li>{@code code} 是 {@code NOT NULL UNIQUE} 但聚合没有对应字段（V1 遗留的跨环境 ETL 稳定编码）。
 *       insert 按 {@code S<schoolId>} 派生（数字租户 ID 跨环境稳定，派生值也就稳定），
 *       update 永不覆写，人工对齐过的编码不会被一次状态变更冲掉。</li>
 * </ul>
 *
 * <p><b>V10 补齐的两处落点</b>：
 * <ol>
 *   <li>{@code school.version} 列：{@link #update(School, long)} 的 CAS 谓词依赖它；缺列时按 INTERNAL_ERROR
 *       点名 V10，而不是返回一个假的 1。</li>
 *   <li>{@code domain_suffix_ciphertext}：域名后缀是"哪些邮箱属于本校"的事实，明文落库等于把招生规则
 *       交给所有读权限方。写侧 AES-256-GCM 加密（AAD {@code school:<schoolId>:domain-suffix}），
 *       读侧解密；密文损坏/换密钥按数据损坏上抛，不伪装成"未配置"。</li>
 * </ol>
 */
public final class JooqSchoolRepository implements SchoolRepository {

    private static final Table<?> SCHOOL = table(name("school"));
    private static final Field<Long> ID = field(name("id"), Long.class);
    private static final Field<String> CODE = field(name("code"), String.class);
    private static final Field<String> NAME = field(name("name"), String.class);
    private static final Field<String> STATUS = field(name("status"), String.class);
    private static final Field<byte[]> AGGREGATE_ID = field(name("aggregate_id"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT = field(name("updated_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    /** V10 补的列：域名后缀决定"哪些邮箱属于本校"，明文落库等于把招生规则交给任何读权限方。 */
    private static final Field<byte[]> DOMAIN_SUFFIX =
            field(name("domain_suffix_ciphertext"), byte[].class);
    /** V69 补的列：会员切校策略（ALLOWED/LOCKED），切校动作在 TenantApplicationService 执行它。 */
    private static final Field<String> MEMBER_SWITCH_POLICY =
            field(name("member_switch_policy"), String.class);
    /** V78 补的列：校区坐标（小程序就近校区检测）；NULL = 未配置，DECIMAL(9,6) 与聚合层同刻度。 */
    private static final Field<BigDecimal> LATITUDE = field(name("latitude"), BigDecimal.class);
    private static final Field<BigDecimal> LONGITUDE = field(name("longitude"), BigDecimal.class);


    /**
     * 显式投影：内联表没有列元数据，用 {@code *} 读回来的 DATETIME(6) 会以 {@code java.sql.Timestamp}
     * 出现，类型化读取就抛 ClassCastException。声明列类型让 jOOQ 负责转换。
     */
    private static final Field<?>[] COLUMNS = {ID, NAME, STATUS, AGGREGATE_ID, CREATED_AT, UPDATED_AT, VERSION,
            MEMBER_SWITCH_POLICY, LATITUDE, LONGITUDE, DOMAIN_SUFFIX};

    /** V1 的跨环境稳定编码前缀。 */
    static final String CODE_PREFIX = "S";

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqSchoolRepository(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public Optional<School> findBySchoolId(long schoolId) {
        return dsl.select(COLUMNS)
                .from(SCHOOL)
                .where(ID.eq(schoolId))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public List<School> findBySchoolIds(Collection<Long> schoolIds) {
        if (schoolIds == null || schoolIds.isEmpty()) {
            return List.of();
        }
        return dsl.select(COLUMNS).from(SCHOOL).where(ID.in(schoolIds)).orderBy(ID.asc()).fetch(this::map);
    }

    @Override
    public List<School> findAll() {
        return dsl.select(COLUMNS).from(SCHOOL).orderBy(ID.asc()).fetch(this::map);
    }

    @Override
    public long nextSchoolId() {
        Long max = dsl.select(DSL.max(ID)).from(SCHOOL).fetchOne(0, Long.class);
        return (max == null ? 0L : max) + 1;
    }

    @Override
    public School insert(School school) {
        Objects.requireNonNull(school, "school");
        requireFreshVersion(school.version(), "学校", school.schoolId());
        try {
            dsl.insertInto(SCHOOL)
                    .set(ID, school.schoolId())
                    .set(CODE, requireWidth(codeOf(school.schoolId()), 64, "code", "学校"))
                    .set(NAME, requireWidth(school.name(), 128, "name", "学校"))
                    .set(STATUS, school.status().name())
                    .set(AGGREGATE_ID, UuidBytes.toBytes(school.aggregateId().uuid()))
                    .set(CREATED_AT, utc(school.createdAt()))
                    .set(UPDATED_AT, utc(school.updatedAt()))
                    .set(VERSION, school.version())
                    .set(MEMBER_SWITCH_POLICY, school.memberSwitchPolicy().name())
                    .set(LATITUDE, school.latitude())
                    .set(LONGITUDE, school.longitude())
                    .set(DOMAIN_SUFFIX, encryptDomainSuffix(school))
                    .execute();
        } catch (RuntimeException ex) {
            // INSERT IGNORE 会把列宽溢出、非空违规这类真 bug 一起降级成 warning，
            // 表现出来就是"0 行受影响 → 已存在"。只有数据库明确判定的唯一键冲突才走下面的分类。
            if (!IdentityValues.isDuplicateKey(ex)) {
                throw ex;
            }
                throw ErrorCode.CONFLICT.of("学校 " + school.schoolId() + " 已存在（id 或 uk_school_aggregate 冲突）");
        }
        return school;
    }

    @Override
    public School update(School next, long expectedVersion) {
        Objects.requireNonNull(next, "next");
        requireNextVersion(next.version(), expectedVersion + 1, "学校", next.schoolId());
        int affected = dsl.update(SCHOOL)
                .set(NAME, requireWidth(next.name(), 128, "name", "学校"))
                .set(STATUS, next.status().name())
                .set(UPDATED_AT, utc(next.updatedAt()))
                .set(VERSION, expectedVersion + 1)
                .set(MEMBER_SWITCH_POLICY, next.memberSwitchPolicy().name())
                .set(LATITUDE, next.latitude())
                .set(LONGITUDE, next.longitude())
                .set(DOMAIN_SUFFIX, encryptDomainSuffix(next))
                .where(ID.eq(next.schoolId()))
                // code 不在 SET 里（见类注释）；版本谓词用列值本身，不 SELECT-then-UPDATE。
                .and(VERSION.eq(expectedVersion))
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("学校 " + next.schoolId()
                    + " 乐观锁冲突：期望 version=" + expectedVersion);
        }
        return next;
    }

    @Override
    public boolean exists(PublicId aggregateId) {
        Objects.requireNonNull(aggregateId, "aggregateId");
        return dsl.fetchExists(dsl.selectOne().from(SCHOOL)
                .where(AGGREGATE_ID.eq(UuidBytes.toBytes(aggregateId.uuid()))));
    }

    /** 派生规则必须是确定函数：同一 schoolId 在任何环境、任何时刻得到同一个 code。 */
    static String codeOf(long schoolId) {
        return CODE_PREFIX + schoolId;
    }

    private School map(Record row) {
        Long schoolId = requireColumn(row.get(ID), "id", "学校", null);
        byte[] aggregateId = requireColumn(row.get(AGGREGATE_ID), "aggregate_id", "学校", schoolId);
        String status = requireColumn(row.get(STATUS), "status", "学校", schoolId);
        String switchPolicy = row.get(MEMBER_SWITCH_POLICY);
        return new School(schoolId,
                PublicId.of(UuidBytes.fromBytes(aggregateId)),
                requireColumn(row.get(NAME), "name", "学校", schoolId),
                SchoolStatus.valueOf(status.trim().toUpperCase(Locale.ROOT)),
                decryptDomainSuffix(row.get(DOMAIN_SUFFIX), schoolId),
                requireInstant(row.get(CREATED_AT), "created_at", "学校", schoolId),
                requireInstant(row.get(UPDATED_AT), "updated_at", "学校", schoolId),
                readVersion(row, schoolId),
                switchPolicy == null || switchPolicy.isBlank() ? null
                        : School.MemberSwitchPolicy.valueOf(switchPolicy.trim().toUpperCase(Locale.ROOT)),
                row.get(LATITUDE),
                row.get(LONGITUDE));
    }

    private byte[] encryptDomainSuffix(School school) {
        String suffix = school.domainSuffix();
        if (suffix == null) {
            return null;
        }
        return cipher.encrypt(suffix.getBytes(StandardCharsets.UTF_8), domainSuffixAad(school.schoolId()));
    }

    private String decryptDomainSuffix(byte[] ciphertext, long schoolId) {
        if (ciphertext == null) {
            return null;
        }
        try {
            return new String(cipher.decrypt(ciphertext, domainSuffixAad(schoolId)), StandardCharsets.UTF_8);
        } catch (RuntimeException ex) {
            // 密钥轮换/密文被改：按数据损坏上抛。返回 null 会把"邮箱自动认证失效"伪造成"未配置"。
            throw ErrorCode.INTERNAL_ERROR.of("学校 " + schoolId
                    + " 的域名后缀密文无法解密（密钥轮换或密文损坏）");
        }
    }

    /** AAD 绑学校：与 V10 列注释的口径一致，密文搬不到别的学校行上解密。 */
    private static String domainSuffixAad(long schoolId) {
        return "school:" + schoolId + ":domain-suffix";
    }

    private static Long readVersion(Record row, long schoolId) {
        Long version = row.get(VERSION);
        if (version == null) {
            throw ErrorCode.INTERNAL_ERROR.of("学校 " + schoolId + " 的 version 列为 NULL："
                    + "V9 没有给 school 补行版本列，需要 V10 ALTER TABLE school ADD COLUMN version BIGINT"
                    + " NOT NULL DEFAULT 1 并回填");
        }
        return version;
    }
}
