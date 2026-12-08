package com.feige.v2.infrastructure.db.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;

import com.feige.v2.identity.port.AccountAnonymizationPort.DueAccount;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqAccountAnonymizationAdapter} 的 SQL 形状与绑定值断言（CP-03）。
 *
 * <p>与 {@code JooqAccountRepositoryTest} 同一套 RecordingDatabase 纪律：验证生成的语句
 * 形状与参数本身——匿名化谓词必须落库侧（条件更新入口闸，不能先查后改）、凭据 tombstone
 * 密文必须带行绑定 AAD、跳过表 business_key 必须与 SQL 侧 hex() 逐字同源。
 * 三值逻辑（NULL 与 {@code <>}）在 SQL 文本层断言其显式形状，方言行为归集成测试。
 */
@DisplayName("注销账号保留期匿名化适配器")
class JooqAccountAnonymizationAdapterTest {

    private static final Field<byte[]> ACCOUNT_ID = field(name("account", "id"), byte[].class);
    private static final Field<Long> HOME_SCHOOL = field(name("account", "home_school_id"), Long.class);
    private static final Field<byte[]> CREDENTIAL_ID = field(name("credential", "id"), byte[].class);
    private static final Field<String> CREDENTIAL_KIND = field(name("credential", "kind"), String.class);
    private static final Field<Integer> COUNT = field(name("count"), Integer.class);

    private static final Instant T0 = Instant.parse("2026-11-04T08:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final AesGcmCipher cipher = new AesGcmCipher(
            "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
    private final JooqAccountAnonymizationAdapter adapter = new JooqAccountAnonymizationAdapter(db.dsl(), cipher);

    @Test
    @DisplayName("到期扫描：谓词 = DELETED + retention_until 到点 + 未匿名化标记 + 不在跳过表，按到期序返回")
    void scanPredicateIsDeterministicAndExcludesSkipRows() {
        PublicId accountId = PublicId.random();
        db.enqueueRows(RecordingDatabase.fields(ACCOUNT_ID, HOME_SCHOOL),
                new Object[] {UuidBytes.toBytes(accountId.uuid()), 31L});

        List<DueAccount> due = adapter.findDueBatch(T0, 200);

        assertThat(due).hasSize(1);
        assertThat(due.get(0).accountId()).isEqualTo(accountId);
        assertThat(due.get(0).tenantId()).isEqualTo(31L);
        String sql = db.lastSql();
        assertThat(sql).containsIgnoringCase("from `account`");
        assertThat(sql).containsIgnoringCase("`account`.`status` = ?");
        assertThat(sql).containsIgnoringCase("`account`.`retention_until` <= ?");
        // 标记列可空：IS NULL OR <> 的显式三值逻辑处理必须在 SQL 里，不能依赖方言。
        assertThat(sql).containsIgnoringCase(
                "(`account`.`status_reason` is null or `account`.`status_reason` <> ?)");
        // 跳过行经相关子查询排除：business_key 与 markSkipped 写入的串逐字同源。
        assertThat(sql).containsIgnoringCase("not exists");
        assertThat(sql).containsIgnoringCase("concat('account-anonymize:', hex(`account`.`id`))");
        assertThat(sql).containsIgnoringCase("`durable_job`.`job_type` = ?");
        assertThat(sql).containsIgnoringCase("order by `account`.`retention_until`, `account`.`id`");
        assertThat(sql).containsIgnoringCase("limit ?");
        assertThat(db.lastBindings()).contains("DELETED", UTC_T0,
                JooqAccountAnonymizationAdapter.ANONYMIZED_REASON_MARKER,
                JooqAccountAnonymizationAdapter.SKIP_JOB_TYPE_VALUE);
    }

    @Test
    @DisplayName("home_school_id 为 NULL 的注销账号：tenantId 归一为 0（与聚合约定一致）")
    void nullHomeSchoolMapsToZeroTenant() {
        db.enqueueRows(RecordingDatabase.fields(ACCOUNT_ID, HOME_SCHOOL),
                new Object[] {UuidBytes.toBytes(PublicId.random().uuid()), null});

        List<DueAccount> due = adapter.findDueBatch(T0, 1);

        assertThat(due).hasSize(1);
        assertThat(due.get(0).tenantId()).isZero();
    }

    @Test
    @DisplayName("匿名化：入口闸是条件更新，凭据覆写带行 AAD，微信绑定/MFA 票据删行同一事务收尾")
    void anonymizeWritesAllFourTablesWithinOneTransaction() {
        PublicId accountId = PublicId.random();
        PublicId credentialId = PublicId.random();
        // 队列按语句序消费：先给入口闸 UPDATE 的"影响 1 行"，再给凭据 SELECT 的行
        // （带 result 的 MockResult 会让 DML 的 execute() 走结果集路径，入口闸读到 0）。
        db.enqueueUpdateCount(1);
        db.enqueueRows(RecordingDatabase.fields(CREDENTIAL_ID, CREDENTIAL_KIND),
                new Object[] {UuidBytes.toBytes(credentialId.uuid()), "PASSWORD"});

        boolean done = adapter.anonymize(accountId, T0);

        assertThat(done).isTrue();
        List<RecordingDatabase.Executed> executed = db.executed();
        // 语句序 = account 条件更新 → 凭据 SELECT → 凭据 UPDATE → wechat_binding DELETE
        // → mfa_enrollment_ticket DELETE，全部发生在同一事务 lambda 内。
        assertThat(executed).hasSize(5);
        RecordingDatabase.Executed accountUpdate = executed.get(0);
        assertThat(accountUpdate.sql()).containsIgnoringCase("update `account`");
        assertThat(accountUpdate.sql().toLowerCase()).contains("`phone_ciphertext` = ?");
        assertThat(accountUpdate.wherePart()).contains(
                "`account`.`id` = ?", "`account`.`status` = ?", "`account`.`retention_until` <= ?");
        String setPart = setPart(accountUpdate);
        assertThat(setPart).contains(
                "`account`.`display_name` = ?", "`account`.`phone_hmac_index` = ?",
                "`account`.`status_reason` = ?", "`account`.`mfa_secret_ref` = ?",
                "`account`.`muted_until` = ?", "`account`.`mute_reason` = ?",
                "`account`.`version` = (`account`.`version` + ?)");
        Object[] bindings = accountUpdate.bindings();
        assertThat(bindings[0]).isEqualTo(JooqAccountAnonymizationAdapter.ANONYMIZED_DISPLAY_NAME);
        assertThat(bindings[1]).isNull(); // phone_ciphertext 清空
        assertThat((String) bindings[2]).hasSize(64); // phone_hmac_index tombstone（CHAR(64) 恰满）
        assertThat(bindings[3]).isEqualTo(JooqAccountAnonymizationAdapter.ANONYMIZED_REASON_MARKER);
        // WHERE 段末尾四个绑定：账号主键、状态词、到期时刻、标记（与扫描谓词同源）。
        int whereStart = bindings.length - 4;
        assertThat(bindings[whereStart]).isEqualTo(UuidBytes.toBytes(accountId.uuid()));
        assertThat(bindings[whereStart + 1]).isEqualTo("DELETED");
        assertThat(bindings[whereStart + 2]).isEqualTo(UTC_T0);
        assertThat(bindings[whereStart + 3])
                .isEqualTo(JooqAccountAnonymizationAdapter.ANONYMIZED_REASON_MARKER);

        RecordingDatabase.Executed credentialUpdate = executed.get(2);
        assertThat(credentialUpdate.sql()).containsIgnoringCase("update `credential`");
        assertThat(credentialUpdate.wherePart()).contains(
                "`credential`.`id` = ?", "`credential`.`account_id` = ?");
        // identifier_ciphertext 必须是"可解密的占位密文"（AAD 绑该凭据行），换一行就解不开。
        byte[] sealed = (byte[]) credentialUpdate.bindings()[1];
        assertThat(sealed).isNotNull();
        assertThat(cipher.decryptToText(sealed, JooqCredentialRepository.identifierAad(credentialId)))
                .isEqualTo(JooqAccountAnonymizationAdapter.IDENTIFIER_CIPHERTEXT_MARKER);
        // digest 换成非 BCrypt 占位：PasswordVerifier#matches 对它恒为 false（格式非法被吞成不匹配）。
        assertThat(new String((byte[]) credentialUpdate.bindings()[0], StandardCharsets.UTF_8))
                .isEqualTo(JooqAccountAnonymizationAdapter.DIGEST_TOMBSTONE);
        assertThat((String) credentialUpdate.bindings()[2]).hasSize(64);

        assertThat(executed.get(3).sql()).containsIgnoringCase("delete from `wechat_binding`");
        assertThat(executed.get(3).wherePart()).contains("`wechat_binding`.`account_id` = ?");
        assertThat(executed.get(4).sql()).containsIgnoringCase("delete from `mfa_enrollment_ticket`");
        assertThat(executed.get(4).wherePart()).contains("`mfa_enrollment_ticket`.`account_id` = ?");
    }

    @Test
    @DisplayName("无凭据行的注销账号：凭据 SELECT 空批，其余语句照常推进")
    void anonymizeWithoutCredentialRowsStillCompletes() {
        db.enqueueUpdateCount(1);
        db.enqueueEmptySelect();

        boolean done = adapter.anonymize(PublicId.random(), T0);

        assertThat(done).isTrue();
        assertThat(db.statementCount()).isEqualTo(4);
    }

    @Test
    @DisplayName("幂等：入口闸 0 行推进（已匿名化/并发抢先）时整单放弃，后续表一条都不写")
    void zeroRowClaimAbortsRestOfTransaction() {
        db.enqueueUpdateCount(0);

        boolean done = adapter.anonymize(PublicId.random(), T0);

        assertThat(done).isFalse();
        assertThat(db.statementCount()).isEqualTo(1);
    }

    /** 与 RecordingDatabase#setPart 同口径，但针对任意一条语句（SET 与 WHERE 之间的片段）。 */
    private static String setPart(RecordingDatabase.Executed statement) {
        String sql = statement.normalised();
        int set = sql.indexOf(" set ");
        int where = sql.lastIndexOf(" where ");
        return set < 0 ? "" : sql.substring(set, where < 0 ? sql.length() : where);
    }

    @Test
    @DisplayName("tombstone 确定性：同账号同值（幂等二跑零变化）、跨账号/跨 kind 不同值、不编码手机号")
    void tombstonesAreDeterministicPerAccount() {
        PublicId first = PublicId.random();
        PublicId second = PublicId.random();

        assertThat(JooqAccountAnonymizationAdapter.phoneTombstone(first))
                .isEqualTo(JooqAccountAnonymizationAdapter.phoneTombstone(first))
                .isNotEqualTo(JooqAccountAnonymizationAdapter.phoneTombstone(second));
        assertThat(JooqAccountAnonymizationAdapter.credentialTombstone(first, "PASSWORD"))
                .isEqualTo(JooqAccountAnonymizationAdapter.credentialTombstone(first, "PASSWORD"))
                .isNotEqualTo(JooqAccountAnonymizationAdapter.credentialTombstone(first, "OAUTH"))
                .isNotEqualTo(JooqAccountAnonymizationAdapter.credentialTombstone(second, "PASSWORD"));
        // 派生串只含账号 UUID，与手机号无关：tombstone 不构成手机号的旁路字典。
        // 断言用完整 11 位号码：早先只查 "138" 前缀，64 位十六进制里随机撞出该子串的概率
        // 约 1.5%，2026-11-29 实测偶发红（与实现无关）。
        assertThat(JooqAccountAnonymizationAdapter.phoneTombstone(first))
                .doesNotContain("13800138000");
    }

    @Test
    @DisplayName("跳过表：BLOCKED 行写入 durable_job，business_key = 前缀 + 大写 HEX（与 SQL hex() 同源）")
    void skipRowIsWrittenAsBlockedDurableJob() {
        PublicId accountId = PublicId.random();

        boolean marked = adapter.markSkipped(accountId, "IllegalStateException: AAD 不匹配", T0);

        assertThat(marked).isTrue();
        String expectedKey = "account-anonymize:" + HexFormat.of().withUpperCase()
                .formatHex(UuidBytes.toBytes(accountId.uuid()));
        assertThat(db.lastSql()).containsIgnoringCase("insert into `durable_job`");
        Object[] bindings = db.lastBindings();
        assertThat(bindings).contains("ACCOUNT_ANONYMIZE_SKIP", expectedKey, "BLOCKED", UTC_T0);
    }

    @Test
    @DisplayName("跳过表撞唯一键（已登记过/并发副本抢先）：返回 false 不算失败")
    void duplicateSkipRowIsNotAFailure() {
        db.enqueueDuplicateKey("uk_job_business_key");

        boolean marked = adapter.markSkipped(PublicId.random(), "重复登记", T0);

        assertThat(marked).isFalse();
    }

    @Test
    @DisplayName("积压读数：与扫描同谓词但不含跳过表排除（跳过不是清完）")
    void backlogCountsSkipRowsToo() {
        db.enqueueRows(RecordingDatabase.fields(COUNT), new Object[] {7});

        long backlog = adapter.dueBacklog(T0);

        assertThat(backlog).isEqualTo(7L);
        String sql = db.lastSql();
        assertThat(sql).containsIgnoringCase("count(");
        assertThat(sql).containsIgnoringCase("`account`.`status` = ?");
        assertThat(sql).containsIgnoringCase(
                "(`account`.`status_reason` is null or `account`.`status_reason` <> ?)");
        assertThat(sql).doesNotContainIgnoringCase("not exists");
    }
}
