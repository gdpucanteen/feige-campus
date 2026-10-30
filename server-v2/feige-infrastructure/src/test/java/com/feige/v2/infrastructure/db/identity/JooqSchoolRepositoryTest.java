package com.feige.v2.infrastructure.db.identity;

import static com.feige.v2.infrastructure.db.identity.V2Rejections.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import com.feige.v2.identity.domain.School;
import com.feige.v2.identity.domain.SchoolStatus;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqSchoolRepository} 的 SQL 与映射断言：数字租户 ID 与 {@code aggregate_id} 各归各，
 * 派生 code 稳定，缺列必须报出可定位的错误。
 */
class JooqSchoolRepositoryTest {

    private static final Field<Long> ID = field(name("id"), Long.class);
    private static final Field<String> NAME = field(name("name"), String.class);
    private static final Field<String> STATUS = field(name("status"), String.class);
    private static final Field<byte[]> AGGREGATE_ID = field(name("aggregate_id"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT = field(name("updated_at"), LocalDateTime.class);
    private static final Field<String> MEMBER_SWITCH_POLICY =
            field(name("member_switch_policy"), String.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    private static final Field<String> CODE = field(name("code"), String.class);
    private static final Field<BigDecimal> LATITUDE = field(name("latitude"), BigDecimal.class);
    private static final Field<BigDecimal> LONGITUDE = field(name("longitude"), BigDecimal.class);
    private static final Field<byte[]> DOMAIN_SUFFIX = field(name("domain_suffix_ciphertext"), byte[].class);

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    private static final byte[] CIPHER_KEY = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);

    /** 正常一行：带 V10 才有的 version 列、V69 的切校策略列与 V78 的坐标列。 */
    private static final Field<?>[] ROW = {ID, NAME, STATUS, AGGREGATE_ID, CREATED_AT, UPDATED_AT, VERSION,
            MEMBER_SWITCH_POLICY, LATITUDE, LONGITUDE, DOMAIN_SUFFIX};

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final AesGcmCipher cipher = new AesGcmCipher(CIPHER_KEY);
    private final JooqSchoolRepository repository = new JooqSchoolRepository(db.dsl(), cipher);

    private static School school(long schoolId, PublicId aggregateId, SchoolStatus status, String suffix) {
        return new School(schoolId, aggregateId, "肥哥大学", status, suffix, T0, T0, 1L, null, null, null);
    }

    @Test
    @DisplayName("按数字租户 ID 读取：id 与 aggregate_id 各回各位，状态与版本来自列值")
    void findBySchoolIdMapsRow() {
        PublicId aggregateId = PublicId.random();
        db.enqueueRows(ROW, new Object[] {41L, "肥哥大学", "ACTIVE", UuidBytes.toBytes(aggregateId.uuid()),
                UTC_T0, UTC_T0, 3L, null, null, null, null});

        School loaded = repository.findBySchoolId(41L).orElseThrow();

        assertThat(loaded.schoolId()).isEqualTo(41L);
        assertThat(loaded.aggregateId()).isEqualTo(aggregateId);
        assertThat(loaded.status()).isEqualTo(SchoolStatus.ACTIVE);
        assertThat(loaded.active()).isTrue();
        assertThat(loaded.version()).isEqualTo(3L);
        assertThat(loaded.createdAt()).isEqualTo(T0);
        assertThat(db.lastBindings()).containsExactly(41L, 1L);
    }

    @Test
    @DisplayName("批量读取按 id 排序且空集合不打库")
    void batchReadAvoidsNPlusOne() {
        assertThat(repository.findBySchoolIds(List.of())).isEmpty();
        assertThat(db.statementCount()).isZero();

        PublicId first = PublicId.random();
        PublicId second = PublicId.random();
        db.enqueueRows(ROW,
                new Object[] {51L, "A 校", "ACTIVE", UuidBytes.toBytes(first.uuid()), UTC_T0, UTC_T0, 1L, null,
                        null, null, null},
                new Object[] {52L, "B 校", "ARCHIVED", UuidBytes.toBytes(second.uuid()), UTC_T0, UTC_T0, 2L, null,
                        null, null, null});

        List<School> loaded = repository.findBySchoolIds(List.of(52L, 51L));

        assertThat(loaded).extracting(School::schoolId).containsExactly(51L, 52L);
        assertThat(loaded.get(1).status()).isEqualTo(SchoolStatus.ARCHIVED);
        assertThat(loaded.get(1).active()).isFalse();
        // 归档校只读：requireAcceptsWrites 是端口侧唯一的写入门禁，这里确认它真的会拦。
        V2Rejections.assertRejected(ErrorCode.TENANT_DISABLED, "不接受写入", loaded.get(1)::requireAcceptsWrites);
    }

    @Test
    @DisplayName("V9 没给 school 补 version 列：版本读不出时报错点名 V10，而不是返回一个假的 1")
    void nullVersionColumnFailsLoudly() {
        PublicId aggregateId = PublicId.random();
        db.enqueueRows(ROW, new Object[] {42L, "肥哥大学", "ACTIVE", UuidBytes.toBytes(aggregateId.uuid()), UTC_T0,
                UTC_T0, null, null, null, null, null});

        assertRejected(ErrorCode.INTERNAL_ERROR, "V10", () -> repository.findBySchoolId(42L));
    }

    @Test
    @DisplayName("insert 派生稳定 code 并写 aggregate_id；撞主键转 CONFLICT")
    void insertDerivesStableCode() {
        PublicId aggregateId = PublicId.random();
        db.enqueueUpdateCount(1);

        repository.insert(school(43L, aggregateId, SchoolStatus.ACTIVE, null));

        assertThat(db.lastSql()).containsIgnoringCase("insert into `school`");
        assertThat(java.util.Arrays.copyOfRange(db.lastBindings(), 0, 11)).containsExactly(43L, "S43", "肥哥大学", "ACTIVE",
                UuidBytes.toBytes(aggregateId.uuid()), UTC_T0, UTC_T0, 1L, "ALLOWED", null, null);
        assertThat(db.lastBindings()[11]).as("未配置域名后缀时写 NULL，不写空串密文").isNull();
    }

    @Test
    @DisplayName("insert 撞唯一键：0 行时报 CONFLICT 并点名学校")
    void insertIsInsertOnly() {
        db.enqueueDuplicateKey("uk_school_aggregate");

        assertRejected(ErrorCode.CONFLICT, "44",
                () -> repository.insert(school(44L, PublicId.random(), SchoolStatus.ACTIVE, null)));
    }

    @Test
    @DisplayName("域名后缀只落密文：insert/update 绑定里没有明文，AAD 绑定学校 ID")
    void domainSuffixIsEncryptedOnWrite() {
        PublicId aggregateId = PublicId.random();
        db.enqueueUpdateCount(1);

        repository.insert(school(45L, aggregateId, SchoolStatus.ACTIVE, "edu.cn"));

        byte[] inserted = (byte[]) db.lastBindings()[11];
        assertThat(new String(inserted, StandardCharsets.UTF_8)).doesNotContain("edu.cn");
        assertThat(new String(cipher.decrypt(inserted, "school:45:domain-suffix"), StandardCharsets.UTF_8))
                .isEqualTo("edu.cn");

        db.enqueueUpdateCount(1);
        repository.update(new School(45L, aggregateId, "肥哥大学", SchoolStatus.ACTIVE, "mail.edu.cn",
                T0, T0, 2L, null, null, null), 1L);

        byte[] updated = (byte[]) db.lastBindings()[7];
        assertThat(new String(updated, StandardCharsets.UTF_8)).doesNotContain("mail.edu.cn");
        assertThat(new String(cipher.decrypt(updated, "school:45:domain-suffix"), StandardCharsets.UTF_8))
                .isEqualTo("mail.edu.cn");
    }

    @Test
    @DisplayName("域名后缀读回解密；换学校 AAD 或篡改密文按数据损坏报错，不伪装成未配置")
    void domainSuffixIsDecryptedOnReadAndFailsLoudly() {
        PublicId aggregateId = PublicId.random();
        byte[] ciphertext = cipher.encrypt("edu.cn".getBytes(StandardCharsets.UTF_8), "school:46:domain-suffix");
        db.enqueueRows(ROW, new Object[] {46L, "肥哥大学", "ACTIVE", UuidBytes.toBytes(aggregateId.uuid()),
                UTC_T0, UTC_T0, 1L, null, null, null, ciphertext});

        assertThat(repository.findBySchoolId(46L).orElseThrow().domainSuffix()).isEqualTo("edu.cn");

        byte[] wrongAad = cipher.encrypt("edu.cn".getBytes(StandardCharsets.UTF_8), "school:99:domain-suffix");
        db.enqueueRows(ROW, new Object[] {46L, "肥哥大学", "ACTIVE", UuidBytes.toBytes(aggregateId.uuid()),
                UTC_T0, UTC_T0, 1L, null, null, null, wrongAad});
        assertRejected(ErrorCode.INTERNAL_ERROR, "无法解密", () -> repository.findBySchoolId(46L));

        byte[] tampered = ciphertext.clone();
        tampered[tampered.length - 1] ^= 0x01;
        db.enqueueRows(ROW, new Object[] {46L, "肥哥大学", "ACTIVE", UuidBytes.toBytes(aggregateId.uuid()),
                UTC_T0, UTC_T0, 1L, null, null, null, tampered});
        assertRejected(ErrorCode.INTERNAL_ERROR, "无法解密", () -> repository.findBySchoolId(46L));
    }

    @Test
    @DisplayName("update：SET 不含 code（ETL 侧人工对齐过），CAS 谓词绑 id 与期望版本")
    void updateKeepsCodeUntouched() {
        PublicId aggregateId = PublicId.random();
        db.enqueueUpdateCount(1);

        repository.update(new School(46L, aggregateId, "更名的学校", SchoolStatus.DISABLED, null, T0, T0, 3L, null,
                null, null), 2L);

        assertThat(db.setPart()).doesNotContain("`code`").doesNotContain("`aggregate_id`")
                .contains("`status` = ?").contains("`version` = ?");
        assertThat(db.wherePart()).contains("`id` = ?").contains("`version` = ?");
        assertThat(db.lastBindings()).containsExactly("更名的学校", "DISABLED", UTC_T0, 3L, "ALLOWED", null, null,
                null, 46L, 2L);
    }

    @Test
    @DisplayName("零影响行数按乐观锁冲突处理")
    void updateThrowsOnCasConflict() {
        db.enqueueUpdateCount(0);
        PublicId aggregateId = PublicId.random();

        assertRejected(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "学校 47",
                () -> repository.update(new School(47L, aggregateId, "肥哥大学", SchoolStatus.ACTIVE, null, T0, T0,
                        2L, null, null, null), 1L));
    }

    @Test
    @DisplayName("exists 只按 aggregate_id 判定，不暴露数字主键")
    void existsUsesAggregateId() {
        PublicId aggregateId = PublicId.random();
        db.enqueueExists(true);

        assertThat(repository.exists(aggregateId)).isTrue();

        assertThat(db.lastSql()).containsIgnoringCase("`aggregate_id` = ?");
        assertThat(db.lastBindings()).containsExactly(UuidBytes.toBytes(aggregateId.uuid()));
    }

    @Test
    @DisplayName("code 派生是确定函数：同一 schoolId 永远得到同一编码")
    void codeIsDeterministic() {
        assertThat(JooqSchoolRepository.codeOf(1L)).isEqualTo("S1");
        assertThat(JooqSchoolRepository.codeOf(97L)).isEqualTo(JooqSchoolRepository.codeOf(97L));
        assertThat(JooqSchoolRepository.codeOf(97L)).isNotEqualTo(JooqSchoolRepository.codeOf(98L));
    }

    @Test
    @DisplayName("必填列为 NULL 时报错点名列名")
    void nullRequiredColumnFailsLoudly() {
        PublicId aggregateId = PublicId.random();
        db.enqueueRows(ROW, new Object[] {48L, "肥哥大学", null, UuidBytes.toBytes(aggregateId.uuid()), UTC_T0,
                UTC_T0, 1L, null, null, null, null});

        assertRejected(ErrorCode.INTERNAL_ERROR, "status", () -> repository.findBySchoolId(48L));
    }

    @Test
    @DisplayName("V78 坐标列随读写往返：insert/update 写进绑定，读回按 DECIMAL(9,6) 同刻度带出")
    void coordinatesRoundTrip() {
        PublicId aggregateId = PublicId.random();
        db.enqueueUpdateCount(1);
        School withCoordinates = School.open(49L, aggregateId, "坐标大学", null,
                School.MemberSwitchPolicy.LOCKED, new BigDecimal("30.5"), new BigDecimal("-114.0879"), T0);

        repository.insert(withCoordinates);

        // 聚合层归一到 DECIMAL(9,6) 同刻度：绑定里是 30.500000 / -114.087900，不是浮点字面量。
        assertThat(db.lastBindings()).containsExactly(49L, "S49", "坐标大学", "ACTIVE",
                UuidBytes.toBytes(aggregateId.uuid()), UTC_T0, UTC_T0, 1L, "LOCKED",
                new BigDecimal("30.500000"), new BigDecimal("-114.087900"), null);

        db.enqueueRows(ROW, new Object[] {49L, "坐标大学", "ACTIVE", UuidBytes.toBytes(aggregateId.uuid()),
                UTC_T0, UTC_T0, 1L, "LOCKED", new BigDecimal("30.500000"), new BigDecimal("-114.087900"), null});

        School loaded = repository.findBySchoolId(49L).orElseThrow();

        assertThat(loaded.latitude()).isEqualByComparingTo("30.5");
        assertThat(loaded.longitude()).isEqualByComparingTo("-114.0879");

        // 越界坐标在聚合边界就被拒（VALIDATION_FAILED），到不了 SQL。
        V2Rejections.assertRejected(ErrorCode.VALIDATION_FAILED, "纬度",
                () -> School.open(50L, PublicId.random(), "越界大学", null,
                        School.MemberSwitchPolicy.LOCKED, new BigDecimal("90.000001"), null, T0));
        V2Rejections.assertRejected(ErrorCode.VALIDATION_FAILED, "经度",
                () -> School.open(50L, PublicId.random(), "越界大学", null,
                        School.MemberSwitchPolicy.LOCKED, null, new BigDecimal("180.5"), T0));
    }
}
