package com.feige.v2.identity;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.feige.v2.identity.application.IdentityApplicationService.LoginCommand;
import com.feige.v2.identity.domain.LoginLockPolicy;
import com.feige.v2.identity.domain.PrincipalLoginState;
import com.feige.v2.identity.port.LoginStateRepository;
import com.feige.v2.kernel.error.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.feige.v2.identity.IdentityHarness.SCHOOL_A;
import static com.feige.v2.identity.V2Assertions.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 登录锁定持久化（HANDOFF §2.1）在应用层的收口断言：
 * 失败计数落在 {@code principal_login_state}（经 {@code LoginStateRepository} 的条件更新），
 * 判定基于持久化状态，成功登录清零；凭据行 version 不再被登录失败触碰——
 * 旧实现每次失败 bump credential.version，并发时抛假 OPTIMISTIC_LOCK_CONFLICT。
 */
class LoginLockoutPersistenceTest {

    @Test
    @DisplayName("标准策略 5 次失败即锁定并落库：锁定期内口令正确也拒绝，审计记录锁定生效")
    void fiveFailuresLockTheAccountInPersistentState() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(SCHOOL_A);
        var accountId = harness.register("hunted", SCHOOL_A).accountId();

        for (int attempt = 1; attempt <= 5; attempt++) {
            int which = attempt;
            assertRejected(ErrorCode.AUTH_INVALID_CREDENTIALS, () -> harness.services.identity().login(
                    new LoginCommand("hunted", "Wrong-Pass-" + which, harness.device("dev-hunted"), null),
                    harness.trace("bad-" + which)));
        }

        PrincipalLoginState state = harness.loginStateStore.findByAccount(accountId).orElseThrow();
        assertThat(state.isLockedAt(harness.clock.now()))
                .as("第 5 次失败必须以持久化状态生效锁定")
                .isTrue();
        assertThat(state.lockedUntil()).isEqualTo(IdentityHarness.T0.plus(Duration.ofMinutes(15)));
        assertThat(state.failedAttempts())
                .as("锁定生效时计数清零：解锁后重新获得完整尝试预算")
                .isZero();
        assertThat(harness.audit.denied()).anySatisfy(fact ->
                assertThat(String.valueOf(fact)).contains("锁定生效"));

        // 锁定期内即使口令正确也拒绝；返回独立错误码 LOGIN_LOCKED，前端据此提示"请 N 分钟后重试"
        // 而不是让用户改密码。这是产品上显式放宽防枚举口径的取舍。
        assertRejected(ErrorCode.LOGIN_LOCKED, () -> harness.login("hunted"));
    }

    @Test
    @DisplayName("锁定过期后恢复：正确口令成功登录，且持久化失败状态被清零")
    void lockExpiryRestoresLoginAndSuccessClearsState() {
        IdentityHarness harness = IdentityHarness.withLock(3, Duration.ofMinutes(10));
        harness.seedSchool(SCHOOL_A);
        var accountId = harness.register("hunted", SCHOOL_A).accountId();

        for (int attempt = 1; attempt <= 3; attempt++) {
            int which = attempt;
            assertRejected(ErrorCode.AUTH_INVALID_CREDENTIALS, () -> harness.services.identity().login(
                    new LoginCommand("hunted", "Wrong-Pass-" + which, harness.device("dev-hunted"), null),
                    harness.trace("bad-" + which)));
        }
        // 锁定期内正确密码也拒绝，返回独立错误码 LOGIN_LOCKED。
        assertRejected(ErrorCode.LOGIN_LOCKED, () -> harness.login("hunted"));

        harness.advance(Duration.ofMinutes(10).plusSeconds(1));
        assertThat(harness.login("hunted").accountId()).isEqualTo(accountId);

        PrincipalLoginState cleared = harness.loginStateStore.findByAccount(accountId).orElseThrow();
        assertThat(cleared.isLockedAt(harness.clock.now())).isFalse();
        assertThat(cleared.lockedUntil()).as("成功登录必须清掉 locked_until").isNull();
        assertThat(cleared.failedAttempts()).as("成功登录必须清零失败计数").isZero();
    }

    @Test
    @DisplayName("成功登录重置失败预算：清零后重新累计，旧计数不再叠加")
    void successLoginResetsTheFailureBudget() {
        IdentityHarness harness = IdentityHarness.withLock(3, Duration.ofMinutes(10));
        harness.seedSchool(SCHOOL_A);
        var accountId = harness.register("stu", SCHOOL_A).accountId();

        harness.loginWithWrongPassword("stu");
        harness.loginWithWrongPassword("stu");
        assertThat(harness.loginStateStore.findByAccount(accountId).orElseThrow().failedAttempts()).isEqualTo(2);

        assertThat(harness.login("stu").accountId()).as("未达阈值前口令正确应放行").isEqualTo(accountId);
        assertThat(harness.loginStateStore.findByAccount(accountId).orElseThrow().failedAttempts()).isZero();

        // 清零后重新累计：2 次 < 3 不锁定，证明旧预算没有残留。
        harness.loginWithWrongPassword("stu");
        harness.loginWithWrongPassword("stu");
        assertThat(harness.login("stu").accountId())
                .as("新预算 2 次未达阈值：口令正确应放行")
                .isEqualTo(accountId);
        assertThat(harness.loginStateStore.findByAccount(accountId).orElseThrow().failedAttempts()).isZero();
    }

    @Test
    @DisplayName("失败路径不再触碰凭据行：version 恒为 1，并发失败只共享持久化预算，无假 409")
    void failuresNeverBumpCredentialVersion() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(SCHOOL_A);
        var accountId = harness.register("hunted", SCHOOL_A).accountId();

        for (int attempt = 1; attempt <= 5; attempt++) {
            int which = attempt;
            assertRejected(ErrorCode.AUTH_INVALID_CREDENTIALS, () -> harness.services.identity().login(
                    new LoginCommand("hunted", "Wrong-Pass-" + which, harness.device("dev-hunted"), null),
                    harness.trace("bad-" + which)));
        }
        // 第 6 次尝试已落在锁定期且口令仍错：必须与"登录名不存在"同码 401，不能泄露锁定态/账号存在性。
        assertRejected(ErrorCode.AUTH_INVALID_CREDENTIALS, () -> harness.services.identity().login(
                new LoginCommand("hunted", "Wrong-Pass-6", harness.device("dev-hunted"), null),
                harness.trace("bad-6")));

        assertThat(harness.credentialStore.findByAccountId(accountId).orElseThrow().version())
                .as("凭据 version 只属于真实凭据变更（改密），登录失败不得递增")
                .isEqualTo(1L);
    }

    @Test
    @DisplayName("并发失败共享同一持久化预算：CAS+重试收敛，零丢失、零乐观锁外泄")
    void concurrentFailuresShareOneBudgetWithoutCasLeaks() throws Exception {
        LoginStateRepository states = LoginStateRepository.inMemory();
        var accountId = com.feige.v2.kernel.id.PublicId.random();
        LoginLockPolicy policy = new LoginLockPolicy(50, Duration.ofMinutes(5));
        Instant now = IdentityHarness.T0;
        int threads = 8;
        int failuresPerThread = 5;

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new java.util.ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    for (int n = 0; n < failuresPerThread; n++) {
                        states.recordFailure(accountId, SCHOOL_A, policy, now);
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }

        PrincipalLoginState state = states.findByAccount(accountId).orElseThrow();
        assertThat(state.failedAttempts())
                .as("40 次并发失败必须全部计入同一行：CAS 落空走重读重试，不丢计数、不外泄冲突")
                .isEqualTo(threads * failuresPerThread);
    }
}
