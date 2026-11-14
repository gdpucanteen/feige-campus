package com.feige.v2.identity;

import static com.feige.v2.identity.IdentityHarness.SCHOOL_A;
import static com.feige.v2.identity.IdentityHarness.VALID_OTP;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.IdentityApplicationService.BanCommand;
import com.feige.v2.identity.domain.AccountStatus;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;

/**
 * 管理端限时封禁的应用层闭环：契约 durationMinutes → BanCommand → banned_until 列 →
 * 到期读路径放行 → 批量任务落 ACTIVE + 系统审计。
 *
 * <p>与 {@code AccountBanExpiryTest}（纯聚合）互补：这里走真链路，证明管理端填的分钟数
 * 没有被静默丢弃、到期自动解封也确实落库留痕。
 */
@DisplayName("限时封禁：管理端时长真落库、到期真解封")
class TimedBanApplicationTest {

    private IdentityHarness harness;
    private IdentityHarness.ManagedAdmin admin;

    @BeforeEach
    void setUp() {
        harness = new IdentityHarness();
        harness.seedSchool(SCHOOL_A);
        admin = harness.managedAdmin("ban-admin", SCHOOL_A, ActorRole.SCHOOL_ADMIN);
    }

    @Test
    @DisplayName("durationMinutes=60：banned_until=now+60min，封禁期内登录被拒")
    void timedBanPersistsExpiryAndBlocksLogin() {
        String phone = "13800121001";
        harness.register(phone, SCHOOL_A);
        PublicId victimId = harness.login(phone).accountId();
        Instant now = harness.clock.now();

        var banned = harness.services.identity().banAccount(admin.tenant(), admin.context(),
                new BanCommand(victimId, "刷屏", VALID_OTP, 60));

        assertThat(banned.status()).isEqualTo(AccountStatus.DISABLED);
        assertThat(banned.bannedUntil()).isEqualTo(now.plus(Duration.ofMinutes(60)));
        assertThat(harness.accountStore.findById(victimId).orElseThrow().bannedUntil())
                .as("durationMinutes 必须写进仓储，而不是只在返回值里")
                .isEqualTo(now.plus(Duration.ofMinutes(60)));

        assertThatThrownBy(() -> harness.login(phone))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode())
                        .isEqualTo(ErrorCode.ACCOUNT_DISABLED));

        var banFact = harness.audit.withAction("identity.account.ban").get(0);
        assertThat(banFact.toString()).contains("至 " + now.plus(Duration.ofMinutes(60)));
    }

    @Test
    @DisplayName("到期后：登录立即放行，批量任务把 DISABLED 落回 ACTIVE 并写系统审计")
    void expirySweepLiftsBanAndAudits() {
        String phone = "13800121002";
        harness.register(phone, SCHOOL_A);
        PublicId victimId = harness.login(phone).accountId();

        harness.services.identity().banAccount(admin.tenant(), admin.context(),
                new BanCommand(victimId, "刷屏", VALID_OTP, 60));
        harness.clock.advance(Duration.ofMinutes(61));

        // 任务尚未跑，读路径已经按 effectiveStatus 放行——不能被"任务延迟"继续拦。
        assertThat(harness.login(phone).accountId()).isEqualTo(victimId);
        assertThat(harness.accountStore.findById(victimId).orElseThrow().status())
                .as("读路径放行不等于状态列已落库")
                .isEqualTo(AccountStatus.DISABLED);

        int lifted = harness.services.identity().liftExpiredBans(harness.clock.now());
        assertThat(lifted).isEqualTo(1);
        var liftedAccount = harness.accountStore.findById(victimId).orElseThrow();
        assertThat(liftedAccount.status()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(liftedAccount.bannedUntil()).isNull();
        assertThat(harness.audit.withAction("identity.account.ban.expire")).hasSize(1);
    }

    @Test
    @DisplayName("durationMinutes 缺省/0 = 永久封禁：banned_until 为 NULL，批量任务不会误放")
    void permanentBanStaysDisabled() {
        String phone = "13800121003";
        harness.register(phone, SCHOOL_A);
        PublicId victimId = harness.login(phone).accountId();

        var banned = harness.services.identity().banAccount(admin.tenant(), admin.context(),
                new BanCommand(victimId, "诈骗", VALID_OTP, 0));
        assertThat(banned.bannedUntil()).isNull();

        harness.clock.advance(Duration.ofDays(3650));
        assertThat(harness.services.identity().liftExpiredBans(harness.clock.now())).isZero();
        assertThat(harness.accountStore.findById(victimId).orElseThrow().status())
                .isEqualTo(AccountStatus.DISABLED);
        var fact = harness.audit.withAction("identity.account.ban").get(0);
        assertThat(fact.toString()).contains("永久封禁");
    }

    @Test
    @DisplayName("时长越界 400：5256000 分钟是上限，超出不静默截断")
    void durationOutOfRangeRejected() {
        assertThatThrownBy(() -> harness.services.identity().banAccount(admin.tenant(), admin.context(),
                new BanCommand(PublicId.random(), "刷屏", VALID_OTP, 5_256_001)))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
    }
}
