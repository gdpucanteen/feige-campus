package com.feige.v2.bootstrap.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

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

import com.feige.v2.infrastructure.db.social.JooqProfilePrivacySettingsAdapter;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.social.domain.ProfilePrivacySettings;
import com.feige.v2.social.domain.ProfilePrivacySettings.DirectMessagePolicy;
import com.feige.v2.social.port.ProfilePrivacySettingsPort;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * 隐私设置端口（V19 {@code profile_privacy_setting}）在真实 MySQL 上的验证。
 *
 * <p>这一层的四条风险全部只在真库里量得出来，内存替身按语句形状断言照不见：
 * <ol>
 *   <li><b>主键是"账号 + 学校"两列</b>：跨校读必须返回 empty。少带 {@code tenant_id} 谓词不是
 *       "多查一行"，而是把用户在 A 校关掉的私信准入带到 B 校；</li>
 *   <li><b>CAS 真的会输</b>：{@code UPDATE ... WHERE version = ?} 零行受影响必须落在
 *       {@code OPTIMISTIC_LOCK_CONFLICT} 上，而不是"看起来保存成功"。全量 upsert 少了这一步，
 *       两个并发 PUT 会互相覆盖对方没提交过的字段；</li>
 *   <li><b>首建撞行</b>：并发首建时后到的一方撞 1062，必须判冲突而不是当幂等重放——
 *       两边的合并基准不同，重放会返回一份谁都没提交过的设置；</li>
 *   <li><b>NOT NULL 与枚举取值域是数据库判的</b>：脏值（历史上手工修数据、别的环境同步来的行）
 *       必须响亮失败，而不是被 {@code switch} 的 default 分支当成"对所有人开放"。</li>
 * </ol>
 *
 * <p>写路径的用例刻意用<b>各自</b>的账号与租户，避免同一容器里互相污染被断言的集合；
 * 时间由注入的固定时钟给出，因此"存储侧盖章"这条契约是可以被逐字节核对的。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("隐私设置（真库）：每校一行 / CAS 会输 / 首建撞行 / 脏值响亮失败")
class ProfilePrivacyReadPathsIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 9851L;
    private static final long OTHER_TENANT = 9852L;
    /**
     * 时钟故意给到纳秒（`Clock.systemUTC()` 在本机就是亚微秒精度），断言用微秒值：
     * 列是 DATETIME(6)，写入侧不截断的话 PUT 响应回一个字符串、GET 回读另一个字符串，
     * 客户端把它当并发/缓存判据就会误判"设置被别处改过"。内存替身照不出这个差，只有真库能。
     */
    private static final Instant CLOCK_NANOS = Instant.parse("2026-03-01T08:30:00.123456789Z");
    private static final Instant STAMP_A = Instant.parse("2026-03-01T08:30:00.123456Z");

    private static JdbcTemplate jdbc;
    private static TimeProvider clock;
    private static ProfilePrivacySettingsPort port;

    @BeforeAll
    static void wire() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway 必须真的跑过（含 V19）").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        clock = TimeProvider.fixed(CLOCK_NANOS);
        port = new JooqProfilePrivacySettingsAdapter(DSL.using(dataSource, org.jooq.SQLDialect.MYSQL), clock);
    }

    @Test
    @DisplayName("首建落一行：版本 1、时间由存储侧盖章、六项原样读回")
    void firstSaveInsertsStampedRow() {
        PublicId account = PublicId.random();

        ProfilePrivacySettings saved = port.save(TENANT, account, settings(DirectMessagePolicy.FOLLOWERS_ONLY,
                true, false, false, true, false, null, null));

        assertThat(saved.version()).as("首建后返回的是落库后的版本而不是提交时的 null").isEqualTo(1L);
        assertThat(saved.updatedAt()).as("落库时间取注入时钟而不是调用方带来的值").isEqualTo(STAMP_A);

        ProfilePrivacySettings stored = port.find(TENANT, account).orElseThrow();
        assertThat(stored.updatedAt()).as("写入响应与回读必须是同一个字符串：客户端拿它当并发/缓存判据")
                .isEqualTo(saved.updatedAt());
        assertThat(stored.directMessagePolicy()).isEqualTo(DirectMessagePolicy.FOLLOWERS_ONLY);
        assertThat(stored.showFollowingList()).isTrue();
        assertThat(stored.showFavoritesList()).isFalse();
        assertThat(stored.showWalletEntry()).isFalse();
        assertThat(stored.allowSearchIndexing()).isTrue();
        assertThat(stored.showCampusBadge()).isFalse();
        assertThat(stored.updatedAt()).isEqualTo(STAMP_A);
        assertThat(jdbc.queryForObject("SELECT version FROM profile_privacy_setting WHERE account_id = ?"
                + " AND tenant_id = ?", Long.class, bytes(account), TENANT)).isEqualTo(1L);
    }

    @Test
    @DisplayName("CAS 只认刚读到的那一版：版本被别的前进过就判冲突，且不落任何一行改动")
    void staleVersionLosesTheRace() {
        PublicId account = PublicId.random();
        ProfilePrivacySettings first = port.save(TENANT, account, settings(DirectMessagePolicy.EVERYONE,
                true, true, true, true, true, null, null));

        ProfilePrivacySettings second = port.save(TENANT, account, settings(DirectMessagePolicy.NONE,
                true, true, true, true, true, first.updatedAt(), first.version()));
        assertThat(second.version()).as("第二次带对版本，正常前进到 2").isEqualTo(2L);

        assertThatThrownBy(() -> port.save(TENANT, account, settings(DirectMessagePolicy.VERIFIED_ONLY,
                false, false, false, false, false, first.updatedAt(), first.version())))
                .isInstanceOf(V2Exception.class)
                .extracting(failure -> ((V2Exception) failure).errorCode())
                .as("拿第一次那份基准版本再写一次：必须判冲突而不是静默覆盖")
                .isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);

        assertThat(port.find(TENANT, account).orElseThrow())
                .as("冲突的那一次不得留下半行改动——策略仍是第二次的 NONE")
                .isEqualTo(second);
    }

    @Test
    @DisplayName("并发首建：行已存在而提交方以为是首建，判冲突而不是把对方的设置压掉")
    void concurrentFirstBuildRefusesToOverwrite() {
        PublicId account = PublicId.random();
        port.save(TENANT, account, settings(DirectMessagePolicy.VERIFIED_ONLY, true, true, true, true, true,
                null, null));

        assertThatThrownBy(() -> port.save(TENANT, account, settings(DirectMessagePolicy.NONE,
                false, false, false, false, false, null, null)))
                .isInstanceOf(V2Exception.class)
                .extracting(failure -> ((V2Exception) failure).errorCode())
                .as("1062 在写路径上不是幂等重放：两边的合并基准不同")
                .isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);

        assertThat(port.find(TENANT, account).orElseThrow().directMessagePolicy())
                .as("先到的一方保留")
                .isEqualTo(DirectMessagePolicy.VERIFIED_ONLY);
    }

    @Test
    @DisplayName("每校一行：他校读不到，本校改不动他校那行")
    void settingsAreScopedPerTenant() {
        PublicId account = PublicId.random();
        port.save(TENANT, account, settings(DirectMessagePolicy.NONE, true, true, true, true, true, null, null));

        assertThat(port.find(OTHER_TENANT, account)).as("同一账号在另一所学校没有设置行 = 未配置").isEmpty();

        port.save(OTHER_TENANT, account, settings(DirectMessagePolicy.EVERYONE, false, false, false, false, false,
                null, null));

        assertThat(port.find(TENANT, account).orElseThrow().directMessagePolicy())
                .as("在 B 校写下 EVERYONE 不得改掉 A 校的 NONE")
                .isEqualTo(DirectMessagePolicy.NONE);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM profile_privacy_setting WHERE account_id = ?",
                Integer.class, bytes(account))).as("两校各一行，主键是账号 + 学校").isEqualTo(2);
    }

    @Test
    @DisplayName("库里的脏策略值响亮失败：不降级成 EVERYONE，也不让整页设置读成默认")
    void unknownPolicyValueFailsLoudly() {
        PublicId account = PublicId.random();
        port.save(TENANT, account, settings(DirectMessagePolicy.EVERYONE, true, true, true, true, true, null, null));
        jdbc.update("UPDATE profile_privacy_setting SET direct_message_policy = 'TELEPATHY'"
                + " WHERE account_id = ? AND tenant_id = ?", bytes(account), TENANT);

        assertThatThrownBy(() -> port.find(TENANT, account))
                .isInstanceOf(V2Exception.class)
                .extracting(failure -> ((V2Exception) failure).errorCode())
                .as("把未知值当 EVERYONE = 一次脏数据就把用户的私信对外全开")
                .isEqualTo(ErrorCode.INTERNAL_ERROR);
    }

    @Test
    @DisplayName("默认值不写进库里：无行时端口给 empty，由应用层统一出默认")
    void missingRowIsEmptyNotDefaults() {
        Optional<ProfilePrivacySettings> none = port.find(TENANT, PublicId.random());
        assertThat(none).as("端口不替应用层造默认值，否则两处默认会漂移").isEmpty();
    }

    // ------------------------------------------------------------------ 夹具

    private static ProfilePrivacySettings settings(DirectMessagePolicy policy, boolean following, boolean favorites,
                                                   boolean wallet, boolean search, boolean badge, Instant updatedAt,
                                                   Long version) {
        return new ProfilePrivacySettings(policy, following, favorites, wallet, search, badge, updatedAt, version);
    }

    private static byte[] bytes(PublicId id) {
        UUID uuid = id.uuid();
        ByteBuffer buffer = ByteBuffer.allocate(16);
        buffer.putLong(uuid.getMostSignificantBits());
        buffer.putLong(uuid.getLeastSignificantBits());
        return buffer.array();
    }
}
