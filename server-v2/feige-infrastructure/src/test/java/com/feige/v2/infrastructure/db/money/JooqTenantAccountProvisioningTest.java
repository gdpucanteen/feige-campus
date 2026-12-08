package com.feige.v2.infrastructure.db.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 建校区开户适配器（{@link JooqTenantAccountProvisioning}）的 SQL 形状与幂等判据。
 *
 * <p>这条路径和 {@code V97__seed_platform_revenue_account.sql} 必须是<b>同一个形状</b>：
 * 存量学校靠迁移补、新建学校靠这里补，两边一旦漂移就会出现"有的学校收入户读得出、有的读不出"。
 * 因此断言钉三件事：列与值（REVENUE/CNY/0/1）、id 的确定性派生（两处同一公式）、
 * 以及"重复开户撞主键按已开户吞掉、其余失败照抛"。
 */
class JooqTenantAccountProvisioningTest {

    private static final long TENANT = 9701L;
    private static final Instant T0 = Instant.parse("2026-10-23T00:00:00Z");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqTenantAccountProvisioning provisioning = new JooqTenantAccountProvisioning(db.dsl());

    @Test
    @DisplayName("开户 SQL：只写收入户那一行（kind/性质/币种/零余额/版本 1），id 与 V97 同一派生")
    void insertsTheSameShapeAsTheSeedMigration() {
        provisioning.provisionPlatformRevenue(TENANT, T0);

        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).startsWith("insert into `ledger_account`");
        assertThat(sql).contains("`tenant_id`").contains("`kind`").contains("`account_nature`")
                .contains("`currency`").contains("`balance_minor`").contains("`opened_at`");
        assertThat(sql).as("平台科目不挂个人").doesNotContain("`owner_id`");

        Object[] binds = db.lastBindings();
        // 绑定顺序 = .set() 顺序：id、租户、kind、币种、性质、余额、冻结额、版本、冻结、开户时刻
        assertThat(binds).hasSize(10);
        assertThat((byte[]) binds[0]).isEqualTo(com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                JooqTenantAccountProvisioning.accountIdOf(TENANT).uuid()));
        assertThat(binds[1]).isEqualTo(TENANT);
        assertThat(binds[2]).isEqualTo("PLATFORM_REVENUE");
        assertThat(binds[3]).isEqualTo("CNY");
        assertThat(binds[4]).isEqualTo("REVENUE");
        assertThat(binds[5]).isEqualTo(0L);
        assertThat(binds[6]).isEqualTo(0L);
        assertThat(binds[7]).isEqualTo(1L);
        assertThat(binds[8]).isEqualTo(false);
        assertThat(binds[9]).isEqualTo(LocalDateTime.ofInstant(T0, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("建校同时开户补贴负债科目：按租户确定性派生且初始余额为零")
    void provisionsPlatformSubsidyLiability() {
        provisioning.provisionPlatformSubsidy(TENANT, T0);

        Object[] binds = db.lastBindings();
        assertThat(binds).hasSize(10);
        assertThat((byte[]) binds[0]).isEqualTo(com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                JooqTenantAccountProvisioning.subsidyAccountIdOf(TENANT).uuid()));
        assertThat(binds[1]).isEqualTo(TENANT);
        assertThat(binds[2]).isEqualTo("PLATFORM_SUBSIDY");
        assertThat(binds[3]).isEqualTo("CNY");
        assertThat(binds[4]).isEqualTo("LIABILITY");
        assertThat(binds[5]).isEqualTo(0L);
        assertThat(binds[6]).isEqualTo(0L);
        assertThat(binds[7]).isEqualTo(1L);
        assertThat(binds[8]).isEqualTo(false);
        assertThat(binds[9]).isEqualTo(LocalDateTime.ofInstant(T0, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("id 派生是合法 UUIDv7 且按租户唯一：重复开户撞同一主键按已开户吞掉，其余失败照抛")
    void duplicateKeyIsIdempotentAndOtherFailuresPropagate() {
        String expected = String.format("00000000-0000-7000-8000-%012x", TENANT);
        assertThat(JooqTenantAccountProvisioning.accountIdOf(TENANT).value()).isEqualTo(expected);

        db.enqueueDuplicateKey("PRIMARY");
        provisioning.provisionPlatformRevenue(TENANT, T0);
        assertThat(db.statementCount()).as("重复开户不是错误，只发一条 INSERT").isEqualTo(1);

        db.enqueueFailure(new IllegalStateException("ledger_account table missing"));
        assertThatExceptionOfType(IllegalStateException.class)
                .as("非主键冲突失败必须抛给建校用例去回滚")
                .isThrownBy(() -> provisioning.provisionPlatformRevenue(TENANT, T0))
                .withMessageContaining("table missing");
    }

    @Test
    @DisplayName("租户 id 越界直接拒绝：派生不出合法 UUIDv7 的 id 不能偷偷截断")
    void rejectsTenantIdsThatCannotBeEncoded() {
        assertThatThrownBy(() -> provisioning.provisionPlatformRevenue(0L, T0))
                .isInstanceOf(V2Exception.class)
                .extracting(e -> ((V2Exception) e).errorCode()).isEqualTo(ErrorCode.TENANT_MISMATCH);
        assertThatThrownBy(() -> provisioning.provisionPlatformRevenue(1L << 48, T0))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("派生的 id 能被 PublicId 接受（版本位 7 / 变体位 8），否则读取侧会把它当坏数据")
    void derivedIdIsAValidPublicId() {
        PublicId id = JooqTenantAccountProvisioning.accountIdOf(TENANT);
        assertThat(id.uuid().version()).isEqualTo(7);
        assertThat(id.uuid().variant()).isEqualTo(2);
    }
}
