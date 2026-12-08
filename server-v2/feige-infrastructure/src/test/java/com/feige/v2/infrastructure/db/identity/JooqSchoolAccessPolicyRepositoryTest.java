package com.feige.v2.infrastructure.db.identity;

import static com.feige.v2.infrastructure.db.identity.V2Rejections.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.identity.domain.SchoolAccessPolicy;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqSchoolAccessPolicyRepository} 的 SQL 与映射断言。
 *
 * <p>锁两件事：CAS 谓词用的是 {@code policy_version} 本身（不是另一列 row version），
 * 以及"没有显式策略"与"策略是 OFF"在读取上必须可区分。
 */
class JooqSchoolAccessPolicyRepositoryTest {

    private static final Field<Long> SCHOOL_ID = field(name("school_id"), Long.class);
    private static final Field<String> MODE = field(name("mode"), String.class);
    private static final Field<Boolean> ENABLED = field(name("student_verification_enabled"), Boolean.class);
    private static final Field<Long> POLICY_VERSION = field(name("policy_version"), Long.class);
    private static final Field<LocalDateTime> UPDATED_AT = field(name("updated_at"), LocalDateTime.class);
    private static final Field<byte[]> UPDATED_BY = field(name("updated_by"), byte[].class);
    private static final Field<String> CHANGE_REASON = field(name("change_reason"), String.class);
    private static final Field<?>[] ROW = {SCHOOL_ID, MODE, ENABLED, POLICY_VERSION, UPDATED_AT, UPDATED_BY,
            CHANGE_REASON};

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqSchoolAccessPolicyRepository repository = new JooqSchoolAccessPolicyRepository(db.dsl(), com.feige.v2.kernel.tx.UnitOfWork.passthrough());

    private static SchoolAccessPolicy policy(long schoolId, SchoolAccessPolicyMode mode, boolean enabled,
                                             long version, PublicId updatedBy) {
        return new SchoolAccessPolicy(schoolId, mode, enabled, version, T0, updatedBy, "开学季放开");
    }

    @Test
    @DisplayName("按学校读取：单表等值查询并还原枚举、布尔与版本")
    void findBySchoolIdMapsEveryColumn() {
        PublicId admin = PublicId.random();
        db.enqueueRows(ROW, new Object[] {11L, "VERIFIED_SAME_SCHOOL", true, 4L,
                LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC), UuidBytes.toBytes(admin.uuid()), "只让同校看"});

        SchoolAccessPolicy loaded = repository.findBySchoolId(11L).orElseThrow();

        assertThat(loaded.schoolId()).isEqualTo(11L);
        assertThat(loaded.mode()).isEqualTo(SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL);
        assertThat(loaded.studentVerificationEnabled()).isTrue();
        assertThat(loaded.effectiveMode()).isEqualTo(SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL);
        assertThat(loaded.policyVersion()).isEqualTo(4L);
        assertThat(loaded.updatedBy()).isEqualTo(admin);
        assertThat(loaded.updatedAt()).isEqualTo(T0);
        assertThat(db.lastSql()).containsIgnoringCase("from `school_access_policy`");
        assertThat(db.lastBindings()).as("第二个绑定值来自 limit 1，不是查询条件")
                .containsExactly(11L, 1L);
    }

    @Test
    @DisplayName("开关关掉时库里 mode 仍被原样读回：阅读沿用所存模式")
    void readsBackStoredModeEvenWhenSwitchIsOff() {
        db.enqueueRows(ROW, new Object[] {12L, "VERIFIED_ONLY", false, 2L,
                LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC), null, "临时停用"});

        SchoolAccessPolicy loaded = repository.findBySchoolId(12L).orElseThrow();

        assertThat(loaded.mode()).isEqualTo(SchoolAccessPolicyMode.VERIFIED_ONLY);
        assertThat(loaded.effectiveMode()).isEqualTo(SchoolAccessPolicyMode.VERIFIED_ONLY);
        assertThat(loaded.updatedBy()).isNull();
    }

    @Test
    @DisplayName("缺策略返回空而不是别人的默认值")
    void missingPolicyIsEmpty() {
        db.enqueueRows(ROW);

        assertThat(repository.findBySchoolId(13L)).isEmpty();
    }

    @Test
    @DisplayName("批量取策略：空集合不发 SQL，非空集合走 IN 并一次取完")
    void batchLookupAvoidsEmptyInClause() {
        assertThat(repository.findBySchoolIds(List.of())).isEmpty();
        assertThat(db.statementCount()).as("空集合不该打到数据库").isZero();

        db.enqueueRows(ROW,
                new Object[] {21L, "VERIFIED_ONLY", true, 1L, LocalDateTime.ofInstant(T0,
                        java.time.ZoneOffset.UTC), null, "初始默认策略"},
                new Object[] {22L, "OFF", false, 1L, LocalDateTime.ofInstant(T0,
                        java.time.ZoneOffset.UTC), null, "初始默认策略"});

        List<SchoolAccessPolicy> loaded = repository.findBySchoolIds(List.of(21L, 22L, 23L));

        assertThat(loaded).extracting(SchoolAccessPolicy::schoolId).containsExactly(21L, 22L);
        assertThat(db.lastSql()).containsIgnoringCase("in (?");
        assertThat(db.lastBindings()).containsExactly(21L, 22L, 23L);
    }

    @Test
    @DisplayName("insert 是 insert-only：撞主键返回 0 行时转成 CONFLICT，交给应用层重读")
    void insertIsInsertOnly() {
        db.enqueueDuplicateKey("PRIMARY");

        assertRejected(ErrorCode.CONFLICT, "13",
                () -> repository.insert(policy(13L, SchoolAccessPolicyMode.OFF, false, 1L, null)));

        assertThat(db.lastSql()).as("MySQL 方言下 ON CONFLICT DO NOTHING 渲染为 INSERT IGNORE")
                .containsIgnoringCase("insert into `school_access_policy`");
        assertThat(db.lastSql()).as("不得退化成 upsert：存在即不写，绝不覆盖别人的策略")
                .doesNotContainIgnoringCase("on duplicate key update");
    }

    @Test
    @DisplayName("insert 写入完整一行并把 policy_version 钉在 1")
    void insertWritesFullRow() {
        PublicId admin = PublicId.random();
        db.enqueueUpdateCount(1);
        db.enqueueUpdateCount(1);

        repository.insert(policy(14L, SchoolAccessPolicyMode.VERIFIED_ONLY, true, 1L, admin));

        assertThat(db.executed().getFirst().bindings()).containsExactly(14L, "VERIFIED_ONLY", true, 1L,
                LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC), UuidBytes.toBytes(admin.uuid()),
                "开学季放开");
    }

    @Test
    @DisplayName("insert 拒绝携带历史版本的聚合：新增不得造出已有版本的记录")
    void insertRejectsStaleAggregate() {
        assertThatThrownByIllegalState(() -> repository.insert(
                policy(15L, SchoolAccessPolicyMode.OFF, false, 6L, null)));
        assertThat(db.statementCount()).isZero();
    }

    @Test
    @DisplayName("CAS：SET policy_version = expected + 1，WHERE school_id = ? AND policy_version = ?")
    void updateBindsVersionPredicate() {
        db.enqueueUpdateCount(1);
        db.enqueueUpdateCount(1);
        PublicId admin = PublicId.random();

        repository.update(policy(16L, SchoolAccessPolicyMode.VERIFIED_ONLY, true, 6L, admin), 5L);

        String sql = db.executed().getFirst().normalised().toLowerCase(java.util.Locale.ROOT);
        assertThat(sql).startsWith("update `school_access_policy` set");
        assertThat(sql.substring(sql.indexOf(" where "))).as("版本谓词必须在 WHERE 里：同一条语句完成 CAS，不先查后改")
                .contains("`school_id` = ?").contains("`policy_version` = ?");
        assertThat(sql.substring(0,sql.indexOf(" where "))).as("版本自增写在 SET 里").contains("`policy_version` = ?");
        assertThat(sql).doesNotContain("select");
        // 绑定顺序即语义：版本自增写在 SET 末尾之前，谓词两个值收在尾部。
        assertThat(db.executed().getFirst().bindings()).containsExactly("VERIFIED_ONLY", true, 6L,
                LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC), UuidBytes.toBytes(admin.uuid()),
                "开学季放开", 16L, 5L);
    }

    @Test
    @DisplayName("零影响行数按乐观锁冲突处理，并点名聚合与学校")
    void updateThrowsOnCasConflict() {
        db.enqueueUpdateCount(0);

        assertRejected(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "学校访问策略 17",
                () -> repository.update(policy(17L, SchoolAccessPolicyMode.OFF, false, 3L, null), 2L));
    }

    @Test
    @DisplayName("版本不连续在发语句前就挡下：不能返回一个与行不一致的对象")
    void updateRejectsNonConsecutiveVersion() {
        db.enqueueUpdateCount(1);

        assertRejected(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "不连续",
                () -> repository.update(policy(18L, SchoolAccessPolicyMode.OFF, false, 9L, null), 2L));
        assertThat(db.statementCount()).isZero();
    }

    @Test
    @DisplayName("NULL 列撑不起非空不变量时报错点名列名，而不是抛 NullPointerException")
    void nullColumnFailsLoudly() {
        db.enqueueRows(ROW, new Object[] {19L, null, true, 1L,
                LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC), null, null});

        assertRejected(ErrorCode.INTERNAL_ERROR, "mode", () -> repository.findBySchoolId(19L));
    }

    @Test
    @DisplayName("原因文本超出列宽时截断写入，不让整笔事务因长度失败")
    void oversizedReasonIsTruncated() {
        db.enqueueUpdateCount(1);
        db.enqueueUpdateCount(1);
        String longReason = "为".repeat(JooqSchoolAccessPolicyRepository.REASON_WIDTH + 40);

        repository.insert(new SchoolAccessPolicy(20L, SchoolAccessPolicyMode.OFF, false, 1L, T0, null, longReason));

        assertThat((String) db.executed().getFirst().bindings()[6]).hasSize(JooqSchoolAccessPolicyRepository.REASON_WIDTH);
    }

    private static void assertThatThrownByIllegalState(ThrowingCallable call) {
        assertThat(toThrowable(call)).isInstanceOf(IllegalStateException.class);
    }

    private static Throwable toThrowable(ThrowingCallable call) {
        try {
            call.call();
            return null;
        } catch (Throwable thrown) {
            return thrown;
        }
    }
}
