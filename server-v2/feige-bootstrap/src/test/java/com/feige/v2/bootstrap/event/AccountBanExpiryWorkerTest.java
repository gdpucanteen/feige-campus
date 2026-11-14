package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;

import com.feige.v2.identity.application.IdentityApplicationService;
import com.feige.v2.kernel.time.TimeProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 限时封禁到期解封循环：把同一枚时钟交给服务、失败不拖垮下一轮。 */
@DisplayName("限时封禁到期解封作业")
class AccountBanExpiryWorkerTest {

    private static final Instant NOW = Instant.parse("2026-11-09T04:00:00Z");

    private final IdentityApplicationService identity = mock(IdentityApplicationService.class);
    private final TimeProvider time = TimeProvider.fixed(NOW);
    private final AccountBanExpiryWorker worker = new AccountBanExpiryWorker(identity, time);

    @Test
    @DisplayName("tick 把 TimeProvider 的当前时刻原样交给解封用例")
    void tickPassesClockToService() {
        when(identity.liftExpiredBans(NOW)).thenReturn(2);

        worker.expireDueBans();

        verify(identity).liftExpiredBans(NOW);
    }

    @Test
    @DisplayName("运行期异常只记日志并返回 0：下一 tick 继续，不把整轮调度打死")
    void runtimeFailureIsSwallowed() {
        when(identity.liftExpiredBans(NOW)).thenThrow(new IllegalStateException("db down"));

        int lifted = worker.runOnce(NOW);

        assertThat(lifted).isZero();
        verify(identity).liftExpiredBans(NOW);
    }
}
