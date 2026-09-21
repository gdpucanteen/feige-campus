package com.feige.v2.identity;

import static com.feige.v2.identity.IdentityHarness.SCHOOL_A;
import static com.feige.v2.identity.V2Assertions.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.identity.application.IdentityApplicationService.DeviceSessionView;
import com.feige.v2.identity.application.IdentityApplicationService.LoginResult;
import com.feige.v2.identity.application.RequestContext;
import com.feige.v2.identity.domain.RevocationReason;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * GET 单个设备会话的用例语义（契约 {@code getAuthSession} 只有 401/404 两个错误分支）：
 * 本人可查（含已撤销项），他人会话与不存在的会话必须同答 404，不得用 403 泄漏会话存在性。
 */
@DisplayName("Task4 单个设备会话查询")
class DeviceSessionQueryTest {

    private IdentityHarness harness;
    private LoginResult alice;
    private RequestContext aliceCtx;

    @BeforeEach
    void seed() {
        harness = IdentityHarness.create();
        harness.seedSchool(SCHOOL_A);
        harness.register("alice", SCHOOL_A);
        alice = harness.login("alice");
        aliceCtx = harness.authenticate(alice).toContext("alice-ctx");
    }

    @Test
    @DisplayName("本人查询返回全字段：会话标识、设备、代次、租户、current 与 active")
    void returnsEveryFieldForOwnSession() {
        DeviceSessionView view = harness.services.identity()
                .getDeviceSession(harness.actorOf(alice), aliceCtx, alice.tokens().sessionId());

        assertThat(view.sessionId()).isEqualTo(alice.tokens().sessionId());
        assertThat(view.familyId()).isEqualTo(alice.tokens().sessionFamilyId());
        assertThat(view.deviceId()).isEqualTo("dev-alice");
        assertThat(view.deviceLabel()).isEqualTo("dev-alice");
        assertThat(view.generation()).isEqualTo(1);
        assertThat(view.tenantId()).isEqualTo(SCHOOL_A);
        assertThat(view.current()).as("context 里的 sessionId 就是本会话").isTrue();
        assertThat(view.active()).isTrue();
        assertThat(view.issuedAt()).isEqualTo(IdentityHarness.T0);
        assertThat(view.expiresAt()).isAfter(IdentityHarness.T0);
        assertThat(view.revokedReason()).isNull();
    }

    @Test
    @DisplayName("他人会话与不存在的会话同样 404：不得用 403 确认会话存在性")
    void foreignAndMissingSessionsAreIndistinguishable() {
        harness.register("bob", SCHOOL_A);
        LoginResult bob = harness.login("bob");

        assertRejected(ErrorCode.RESOURCE_NOT_FOUND, () -> harness.services.identity()
                .getDeviceSession(harness.actorOf(alice), aliceCtx, bob.tokens().sessionId()));
        assertRejected(ErrorCode.RESOURCE_NOT_FOUND, () -> harness.services.identity()
                .getDeviceSession(harness.actorOf(alice), aliceCtx, PublicId.random()));

        // 同一请求下本人会话仍可查：404 是按归属判定，不是整体降级。
        assertThat(harness.services.identity()
                .getDeviceSession(harness.actorOf(alice), aliceCtx, alice.tokens().sessionId()))
                .isNotNull();
    }

    @Test
    @DisplayName("已撤销会话仍可查但 active=false，并带出撤销原因（与列表口径一致）")
    void revokedSessionStaysVisibleWithReason() {
        var actor = harness.actorOf(alice);
        harness.services.identity().revokeDeviceSession(actor, aliceCtx, alice.tokens().sessionId());

        DeviceSessionView view = harness.services.identity()
                .getDeviceSession(actor, aliceCtx, alice.tokens().sessionId());

        assertThat(view.active()).isFalse();
        assertThat(view.current()).as("current 只表达“是不是请求所用的那个会话”，与存活无关").isTrue();
        assertThat(view.revokedReason()).isEqualTo(RevocationReason.LOGOUT);
    }

    @Test
    @DisplayName("缺失会话标识直接校验失败，不触发仓储查询")
    void nullSessionIdIsRejected() {
        assertRejected(ErrorCode.VALIDATION_FAILED, () -> harness.services.identity()
                .getDeviceSession(harness.actorOf(alice), aliceCtx, null));
    }

    /**
     * {@code revokeAuthSession} 在契约里与查询一样只有 401/404。这条原本不是这样：它有一条
     * "代他人吊销"的分支，而那条分支把 otpCode 写死成 null 去打二次因子闸——非管理员先被
     * {@code isAdmin} 守卫拦掉（实测拿到 {@code ACCESS_DENIED}，消息是"SESSION_REVOCATION 属
     * 高风险动作，非管理员不得进入二次因子判定"），管理员则缺码 {@code AUTH_MFA_REQUIRED}：
     * 谁都过不去，两句拒绝话术都指向错误的原因，还把会话存在性泄漏给了一次误点。
     */
    @Test
    @DisplayName("撤销守同一条归属口径：他人会话与不存在的会话都 404，且一条都不被撤销")
    void revokingForeignSessionIsFourOhFourAndChangesNothing() {
        harness.register("bob", SCHOOL_A);
        LoginResult bob = harness.login("bob");

        assertRejected(ErrorCode.RESOURCE_NOT_FOUND, () -> harness.services.identity()
                .revokeDeviceSession(harness.actorOf(alice), aliceCtx, bob.tokens().sessionId()));
        assertRejected(ErrorCode.RESOURCE_NOT_FOUND, () -> harness.services.identity()
                .revokeDeviceSession(harness.actorOf(alice), aliceCtx, PublicId.random()));

        assertThat(harness.sessionStore.findByAccount(bob.accountId()))
                .as("被误点的别人会话必须原封不动")
                .isNotEmpty()
                .allSatisfy(session -> assertThat(session.status().usable()).isTrue());

        assertThat(harness.services.identity()
                .revokeDeviceSession(harness.actorOf(alice), aliceCtx, alice.tokens().sessionId()))
                .as("404 只是归属判定，本人那条仍可撤销")
                .isPositive();
    }
}
