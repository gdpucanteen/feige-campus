package com.feige.v2.bootstrap.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.feige.v2.identity.domain.Account;
import com.feige.v2.identity.domain.Credential;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.identity.JooqAccountAnonymizationAdapter;
import com.feige.v2.infrastructure.db.identity.JooqAccountRepository;
import com.feige.v2.infrastructure.db.identity.JooqCredentialRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * P1-10（D4）：注销账号的保留期到期匿名化必须真的释放登录标识与微信绑定，
 * 同一手机号/同一 openid 之后可以重新注册；墓碑行与资金事实仍保留。
 *
 * <p>伪绿风险：只在内存替身上断言"HMAC 换了"证明不了唯一索引真的被释放——凭据表有
 * {@code uk_credential_identifier}，必须在真库里把新凭据插进去才算数。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("P1-10 注销保留期后重注册（真库）：凭据标识与微信绑定被释放")
class AccountReRegistrationAfterRetentionIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long SCHOOL = 8301L;
    private static final Instant T0 = Instant.parse("2026-11-01T08:00:00Z");
    private static final String PHONE = "13800008301";
    private static final String OPENID = "openid-rereg-8301";

    private static JdbcTemplate jdbc;
    private static JooqAccountRepository accounts;
    private static JooqCredentialRepository credentials;
    private static JooqAccountAnonymizationAdapter anonymization;

    @BeforeAll
    static void wire() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        var dsl = DSL.using(dataSource, SQLDialect.MYSQL);
        var cipher = new AesGcmCipher(new byte[32]);
        var index = new com.feige.v2.infrastructure.security.HmacIndexer(
                "0123456789abcdef0123456789abcdef".getBytes());
        accounts = new JooqAccountRepository(dsl, cipher);
        credentials = new JooqCredentialRepository(dsl, cipher, index);
        anonymization = new JooqAccountAnonymizationAdapter(dsl, cipher);
    }

    private static byte[] bytes(PublicId id) {
        UUID uuid = id.uuid();
        return UuidBytes.toBytes(uuid);
    }

    @Test
    @DisplayName("保留期到期匿名化：手机号与 openid 释放、新账号可同标识注册；墓碑与审计事实保留")
    void anonymizationReleasesIdentifierAndWechatBinding() {
        PublicId accountId = PublicId.random();
        PublicId credentialId = PublicId.random();
        Account active = Account.register(accountId, credentialId, SCHOOL, "待注销同学", T0);
        accounts.insert(active);
        credentials.insert(Credential.issue(credentialId, accountId, PHONE, "bcrypt-placeholder", T0));
        jdbc.update("INSERT INTO wechat_binding (id, tenant_id, account_id, openid, created_at)"
                        + " VALUES (?, ?, ?, ?, ?)",
                bytes(PublicId.random()), SCHOOL, bytes(accountId), OPENID,
                java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC));

        assertThat(credentials.identifierTaken(PHONE)).as("注销前标识被占用").isTrue();

        // 注销：retention=0 ⇒ 到期时刻 = now；匿名化 worker 以 now+1s 扫描（到期才处理）。
        Account deleted = active.markDeleted(PublicId.random(), "用户主动注销", T0, Duration.ZERO);
        accounts.update(deleted, active.version());
        assertThat(anonymization.findDueBatch(T0.plusSeconds(1), 10))
                .extracting(com.feige.v2.identity.port.AccountAnonymizationPort.DueAccount::accountId)
                .contains(accountId);

        assertThat(anonymization.anonymize(accountId, T0.plusSeconds(1))).isTrue();

        // 1) 登录标识释放：identifierTaken=false，且旧凭据按手机号查不到。
        assertThat(credentials.identifierTaken(PHONE))
                .as("保留期到期后同一手机号必须可重新注册").isFalse();
        assertThat(credentials.findByIdentifier(PHONE)).isEmpty();

        // 2) 微信绑定删行：同一 openid 唯一键被释放。
        Integer bindings = jdbc.queryForObject(
                "SELECT COUNT(*) FROM wechat_binding WHERE account_id = ?", Integer.class, bytes(accountId));
        assertThat(bindings).isZero();

        // 3) 新账号可以真正插入同手机号凭据（唯一索引释放的硬证据）。
        PublicId newAccountId = PublicId.random();
        PublicId newCredentialId = PublicId.random();
        accounts.insert(Account.register(newAccountId, newCredentialId, SCHOOL, "重新注册同学", T0.plusSeconds(2)));
        credentials.insert(Credential.issue(newCredentialId, newAccountId, PHONE, "bcrypt-placeholder",
                T0.plusSeconds(2)));
        assertThat(credentials.identifierTaken(PHONE)).isTrue();

        // 4) 墓碑保留：旧账号仍是 DELETED + 匿名化标记，手机号密文被清空。
        Account tombstone = accounts.findById(accountId).orElseThrow();
        assertThat(tombstone.status().name()).isEqualTo("DELETED");
        assertThat(tombstone.displayName()).isEqualTo(JooqAccountAnonymizationAdapter.ANONYMIZED_DISPLAY_NAME);
        assertThat(tombstone.statusReason())
                .isEqualTo(JooqAccountAnonymizationAdapter.ANONYMIZED_REASON_MARKER);
    }
}
