package com.feige.v2.bootstrap.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Arrays;

import com.feige.v2.identity.domain.School;
import com.feige.v2.infrastructure.db.identity.JooqSchoolRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.testutil.V2TestSchemas;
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

/**
 * 域名后缀加密落库（真库）：V10 的 {@code domain_suffix_ciphertext} 列此前只有 fail-closed 守卫，
 * 2026-10-30 仓储接通 AES-256-GCM。本 IT 钉三件事：
 * <ol>
 *   <li>库里存的是密文——原始列字节里找不到明文后缀；</li>
 *   <li>读路径解密回明文（AAD 绑学校 ID）；</li>
 *   <li>update 换后缀后，列内容变化且读回新值，不会沿用旧密文。</li>
 * </ol>
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("学校域名后缀加密落库（真库）")
class SchoolDomainSuffixIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long SCHOOL = 910_001L;
    private static final byte[] CIPHER_KEY = "0123456789abcdef0123456789abcdef".getBytes();

    private static JdbcTemplate jdbc;
    private static JooqSchoolRepository schools;
    private static AesGcmCipher cipher;

    @BeforeAll
    static void wireAgainstRealDatabase() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        cipher = new AesGcmCipher(CIPHER_KEY);
        schools = new JooqSchoolRepository(V2TestSchemas.transactionalDsl(dataSource), cipher);
    }

    @Test
    @DisplayName("insert 只写密文、读回解密；update 换值后列内容变化")
    void suffixIsEncryptedAtRestAndDecryptedOnRead() {
        Instant now = Instant.parse("2026-10-30T00:00:00Z");
        schools.insert(School.open(SCHOOL, PublicId.random(), "加密示范大学", "edu.cn", now));

        byte[] stored = jdbc.queryForObject(
                "SELECT domain_suffix_ciphertext FROM school WHERE id = ?", byte[].class, SCHOOL);
        assertThat(stored).as("域名后缀必须落密文列").isNotNull();
        assertThat(new String(stored, java.nio.charset.StandardCharsets.UTF_8)).doesNotContain("edu.cn");
        String decrypted = new String(cipher.decrypt(stored, "school:" + SCHOOL + ":domain-suffix"),
                java.nio.charset.StandardCharsets.UTF_8);
        assertThat(decrypted).isEqualTo("edu.cn");

        assertThat(schools.findBySchoolId(SCHOOL).orElseThrow().domainSuffix())
                .as("仓储读路径必须解密回明文").isEqualTo("edu.cn");

        School loaded = schools.findBySchoolId(SCHOOL).orElseThrow();
        schools.update(new School(loaded.schoolId(), loaded.aggregateId(), loaded.name(), loaded.status(),
                "mail.edu.cn", loaded.createdAt(), now, loaded.version() + 1, loaded.memberSwitchPolicy(),
                loaded.latitude(), loaded.longitude()), loaded.version());

        byte[] updated = jdbc.queryForObject(
                "SELECT domain_suffix_ciphertext FROM school WHERE id = ?", byte[].class, SCHOOL);
        assertThat(Arrays.equals(updated, stored)).as("换后缀必须写新密文（IV 随机，密文也不同）").isFalse();
        assertThat(schools.findBySchoolId(SCHOOL).orElseThrow().domainSuffix()).isEqualTo("mail.edu.cn");
    }
}
