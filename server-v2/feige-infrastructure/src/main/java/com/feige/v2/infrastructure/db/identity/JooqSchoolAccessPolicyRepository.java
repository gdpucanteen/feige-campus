package com.feige.v2.infrastructure.db.identity;

import static com.feige.v2.infrastructure.db.identity.IdentityValues.bytes;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.id;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.requireColumn;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.requireFreshVersion;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.requireInstant;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.requireNextVersion;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.truncate;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.identity.domain.SchoolAccessPolicy;
import com.feige.v2.identity.port.SchoolAccessPolicyRepository;
import com.feige.v2.kernel.error.ErrorCode;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code school_access_policy} 的 jOOQ 仓储（V9 新建表，主键就是 {@code school_id}）。
 *
 * <p>CAS 版本与缓存版本同源：乐观锁谓词用 {@code policy_version} 本身而不是额外的 row version
 * （端口 javadoc 明确要求）。{@link #update(SchoolAccessPolicy, long)} 的 WHERE 是
 * {@code school_id = ? AND policy_version = expected}，SET 写 {@code policy_version = expected + 1}
 * ——不写 {@code next.policyVersion()}，否则返回对象与行内容会各走一条时间线。
 *
 * <p>没有显式策略时 {@link #findBySchoolId(long)} 返回空是刻意的：应用层补一条
 * {@link SchoolAccessPolicy#initial} 落库，让"没配过"与"配成 OFF"在数据上等价。
 * 并发补写时本类抛 {@link ErrorCode#CONFLICT}（insert 是 insert-only，影响行数 0 即主键冲突），
 * 应用层的 catch 会重读一次——这里不能静默返回别人的旧行。
 *
 * <p>影响行数为 0 一律按 CAS 冲突处理：真实数据库里行版本才是权威，
 * 不做 SELECT-then-UPDATE（那是丢失更新竞态）。
 */
public final class JooqSchoolAccessPolicyRepository implements SchoolAccessPolicyRepository {

    private static final Table<?> POLICY = table(name("school_access_policy"));
    private static final Field<Long> SCHOOL_ID = field(name("school_id"), Long.class);
    private static final Field<String> MODE = field(name("mode"), String.class);
    private static final Field<Boolean> VERIFICATION_ENABLED =
            field(name("student_verification_enabled"), Boolean.class);
    private static final Field<Long> POLICY_VERSION = field(name("policy_version"), Long.class);
    private static final Field<java.time.LocalDateTime> UPDATED_AT =
            field(name("updated_at"), java.time.LocalDateTime.class);
    private static final Field<byte[]> UPDATED_BY = field(name("updated_by"), byte[].class);
    private static final Field<String> CHANGE_REASON = field(name("change_reason"), String.class);

    /**
     * 显式投影而不是 {@code selectFrom}：内联 {@code table(name(...))} 没有列元数据，
     * 用 {@code *} 读回来的值类型只能靠驱动猜，DATETIME(6) 会以 {@code java.sql.Timestamp} 出现，
     * 类型化 {@code Field<LocalDateTime>} 的读取就会 ClassCastException。声明列类型让 jOOQ 负责转换。
     */
    private static final Field<?>[] COLUMNS = {SCHOOL_ID, MODE, VERIFICATION_ENABLED, POLICY_VERSION, UPDATED_AT,
            UPDATED_BY, CHANGE_REASON};

    /** {@code change_reason} 列宽 VARCHAR(512)。 */
    static final int REASON_WIDTH = 512;

    private final DSLContext dsl;

    private final com.feige.v2.kernel.tx.UnitOfWork transactions;

    public JooqSchoolAccessPolicyRepository(DSLContext dsl) {
        this(dsl,new com.feige.v2.infrastructure.db.JooqUnitOfWork(dsl));
    }

    public JooqSchoolAccessPolicyRepository(DSLContext dsl, com.feige.v2.kernel.tx.UnitOfWork transactions) {
        this.transactions = transactions;
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<SchoolAccessPolicy> findBySchoolId(long schoolId) {
        return dsl.select(COLUMNS)
                .from(POLICY)
                .where(SCHOOL_ID.eq(schoolId))
                .limit(1)
                .fetch(JooqSchoolAccessPolicyRepository::map)
                .stream()
                .findFirst();
    }

    @Override
    public SchoolAccessPolicy lockForIntake(long schoolId) {
        return dsl.select(COLUMNS).from(POLICY).where(SCHOOL_ID.eq(schoolId)).forUpdate()
                .fetchOptional().map(JooqSchoolAccessPolicyRepository::map)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("学校访问策略不存在"));
    }

    @Override
    public List<SchoolAccessPolicy> findBySchoolIds(Collection<Long> schoolIds) {
        if (schoolIds == null || schoolIds.isEmpty()) {
            return List.of();
        }
        return dsl.select(COLUMNS).from(POLICY).where(SCHOOL_ID.in(schoolIds)).orderBy(SCHOOL_ID.asc())
                .fetch(JooqSchoolAccessPolicyRepository::map);
    }

    @Override
    public SchoolAccessPolicy insert(SchoolAccessPolicy policy) {
        return transactions.inTransaction(() -> {
            SchoolAccessPolicy inserted = insertRow(policy);
            JooqSchoolPolicyWorkflowRepository.archive(dsl,policy.schoolId(),"INITIAL_SCHOOL");
            return inserted;
        });
    }

    private SchoolAccessPolicy insertRow(SchoolAccessPolicy policy) {
        Objects.requireNonNull(policy, "policy");
        requireFreshVersion(policy.policyVersion(), "学校访问策略", policy.schoolId());
        try {
            dsl.insertInto(POLICY)
                    .set(SCHOOL_ID, policy.schoolId())
                    .set(MODE, policy.mode().name())
                    .set(VERIFICATION_ENABLED, policy.studentVerificationEnabled())
                    .set(POLICY_VERSION, policy.policyVersion())
                    .set(UPDATED_AT, utc(policy.updatedAt()))
                    .set(UPDATED_BY, bytes(policy.updatedBy()))
                    .set(CHANGE_REASON, truncate(policy.changeReason(), REASON_WIDTH))
                    .execute();
        } catch (RuntimeException ex) {
            // INSERT IGNORE 会把列宽溢出、非空违规这类真 bug 一起降级成 warning，
            // 表现出来就是"0 行受影响 → 已存在"。只有数据库明确判定的唯一键冲突才走下面的分类。
            if (!IdentityValues.isDuplicateKey(ex)) {
                throw ex;
            }
                throw ErrorCode.CONFLICT.of("学校 " + policy.schoolId() + " 的访问策略已存在（主键 school_id 冲突）");
        }
        return policy;
    }

    @Override
    public SchoolAccessPolicy update(SchoolAccessPolicy next, long expectedPolicyVersion) {
        return transactions.inTransaction(() -> {
            SchoolAccessPolicy updated = updateRow(next, expectedPolicyVersion);
            JooqSchoolPolicyWorkflowRepository.archive(dsl,next.schoolId(),"PUBLISHED");
            return updated;
        });
    }

    private SchoolAccessPolicy updateRow(SchoolAccessPolicy next, long expectedPolicyVersion) {
        Objects.requireNonNull(next, "next");
        requireNextVersion(next.policyVersion(), expectedPolicyVersion + 1, "学校访问策略", next.schoolId());
        int affected = dsl.update(POLICY)
                .set(MODE, next.mode().name())
                .set(VERIFICATION_ENABLED, next.studentVerificationEnabled())
                .set(POLICY_VERSION, expectedPolicyVersion + 1)
                .set(UPDATED_AT, utc(next.updatedAt()))
                .set(UPDATED_BY, bytes(next.updatedBy()))
                .set(CHANGE_REASON, truncate(next.changeReason(), REASON_WIDTH))
                .where(SCHOOL_ID.eq(next.schoolId()))
                .and(POLICY_VERSION.eq(expectedPolicyVersion))
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("学校访问策略 " + next.schoolId()
                    + " 乐观锁冲突：期望 policy_version=" + expectedPolicyVersion);
        }
        return next;
    }

    static SchoolAccessPolicy map(Record row) {
        Long schoolId = requireColumn(row.get(SCHOOL_ID), "school_id", "学校访问策略", null);
        String mode = requireColumn(row.get(MODE), "mode", "学校访问策略", schoolId);
        Long policyVersion = requireColumn(row.get(POLICY_VERSION), "policy_version", "学校访问策略", schoolId);
        return new SchoolAccessPolicy(schoolId,
                SchoolAccessPolicyMode.fromStorage(mode),
                Boolean.TRUE.equals(row.get(VERIFICATION_ENABLED)),
                policyVersion,
                requireInstant(row.get(UPDATED_AT), "updated_at", "学校访问策略", schoolId),
                id(row.get(UPDATED_BY)),
                row.get(CHANGE_REASON));
    }
}
