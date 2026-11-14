package com.feige.v2.bootstrap.event;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.identity.application.IdentityApplicationService;
import com.feige.v2.kernel.time.TimeProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 限时封禁到期自动解封循环。
 *
 * <p>只兑现"到期"这一个事实：{@code status=DISABLED 且 banned_until <= now} 的账号由
 * {@link IdentityApplicationService#liftExpiredBans(Instant)} 落成 ACTIVE 并写系统审计。
 * 登录/刷新等读路径已经用 {@code Account.effectiveStatus(now)} 立即放行，所以任务延迟不会
 * 让已到期的用户继续被拦；本任务只负责让管理端列表、审计与数据库状态对齐。
 *
 * <p>失败不中断整轮：下一 tick 再取；CAS 冲突在服务内跳过（说明别的写已经动过这一行）。
 */
@Component
public final class AccountBanExpiryWorker {

    private static final Logger log = LoggerFactory.getLogger(AccountBanExpiryWorker.class);

    private final IdentityApplicationService identity;
    private final TimeProvider time;

    public AccountBanExpiryWorker(IdentityApplicationService identity, TimeProvider time) {
        this.identity = Objects.requireNonNull(identity, "identity");
        this.time = Objects.requireNonNull(time, "time");
    }

    /** 固定延迟轮询（默认 60s 一轮，启动后 30s 首跑），上一轮完成才开始下一轮。 */
    @Scheduled(fixedDelayString = "${feige.v2.identity.ban-expiry.interval-ms:60000}",
            initialDelayString = "${feige.v2.identity.ban-expiry.initial-delay-ms:30000}")
    public void expireDueBans() {
        runOnce(time.now());
    }

    /** 可直驱的一轮（测试与运维手动触发）。@return 本轮实际解封的账号数。 */
    public int runOnce(Instant now) {
        try {
            int lifted = identity.liftExpiredBans(now);
            if (lifted > 0) {
                log.info("限时封禁到期自动解封：本轮处理 {} 个账号", lifted);
            }
            return lifted;
        } catch (RuntimeException ex) {
            log.error("限时封禁到期自动解封失败，下一轮重试", ex);
            return 0;
        }
    }
}
