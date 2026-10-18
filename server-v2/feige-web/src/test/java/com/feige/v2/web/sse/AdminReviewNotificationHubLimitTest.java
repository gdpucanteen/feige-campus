package com.feige.v2.web.sse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.security.V2Principal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * SSE 订阅上限（安全批次）：每租户/每管理员两条硬上限，超限 429；
 * 摘除（complete/heartbeat 清理）必须把配额还回来，否则僵尸连接会把上限占死。
 */
@DisplayName("人工审核 SSE：订阅上限与配额回收")
class AdminReviewNotificationHubLimitTest {

    private static final Instant T0 = Instant.parse("2026-10-18T00:00:00Z");
    private static final PublicId ADMIN_A = PublicId.random();
    private static final PublicId ADMIN_B = PublicId.random();

    private AdminReviewNotificationHub hub;

    @AfterEach
    void tearDown() {
        if (hub != null) {
            hub.clearAll();
        }
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("每管理员上限：同一账号第 N+1 条订阅 429，换一个管理员仍可订阅")
    void limitsSubscriptionsPerPrincipal() {
        hub = new AdminReviewNotificationHub(Runnable::run, 10, 2);
        signIn(ADMIN_A);

        hub.subscribe(101L);
        hub.subscribe(101L);
        assertThat(hub.subscriberCount(101L, ADMIN_A)).isEqualTo(2);

        assertThatThrownBy(() -> hub.subscribe(101L))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.RATE_LIMITED);

        // 同租户的另一位管理员不受影响：上限按主体算，不是按租户共享。
        signIn(ADMIN_B);
        hub.subscribe(101L);
        assertThat(hub.subscriberCount(101L, ADMIN_B)).isEqualTo(1);
    }

    @Test
    @DisplayName("每租户上限：不同管理员合计打满后第 N+1 条 429（租户隔离，另一个租户仍可用）")
    void limitsSubscriptionsPerTenant() {
        hub = new AdminReviewNotificationHub(Runnable::run, 2, 10);

        signIn(ADMIN_A);
        hub.subscribe(101L);
        signIn(ADMIN_B);
        hub.subscribe(101L);

        assertThatThrownBy(() -> hub.subscribe(101L))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.RATE_LIMITED);
        // 上限按租户：另一个租户不受 101 校打满的影响。
        hub.subscribe(202L);
    }

    @Test
    @DisplayName("配额回收：clearAll 后计数归零，可重新订阅到上限")
    void removalReturnsQuota() {
        hub = new AdminReviewNotificationHub(Runnable::run, 10, 1);
        signIn(ADMIN_A);
        hub.subscribe(101L);
        assertThatThrownBy(() -> hub.subscribe(101L)).isInstanceOf(V2Exception.class);

        hub.clearAll();
        assertThat(hub.subscriberCount(101L, ADMIN_A)).isZero();
        hub.subscribe(101L);
        assertThat(hub.subscriberCount(101L, ADMIN_A)).isEqualTo(1);
    }

    private static void signIn(PublicId actorId) {
        ActiveTenant tenant = new ActiveTenant(actorId, 101L, 101L, ActorRole.SCHOOL_ADMIN, 1L, null);
        SecurityContextHolder.getContext().setAuthentication(new V2Principal(tenant,
                new TokenClaims("token-" + actorId.value(), actorId, PublicId.random(), 101L, 1L, 101L,
                        ActorRole.SCHOOL_ADMIN, T0, T0.plusSeconds(900))));
    }
}
