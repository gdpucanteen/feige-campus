package com.feige.v2.social.port;

import java.time.Duration;
import java.time.Instant;

/**
 * IM 保留策略来源：销毁 worker 逐租户读取"该校当前生效"的保留天数与销毁开关。
 *
 * <p>为什么单开一个端口：{@link ImRetentionPort} 是数据面（扫批次、清正文、落销毁审计），
 * 策略面（多少天、是否销毁）由设置域持有。销毁循环若把 90 天写死，管理端把设置改成 30 天也只是
 * "库里存了个数字"——这正是 V-63 之前的真实状态。端口把两者分开，worker 只依赖本接口，
 * 不直接依赖任何设置域类型，实现放在装配层（{@code V2CommerceConfiguration}）。
 *
 * <p>读取失败必须抛出而不是回退默认：退到 90 天会让"管理员改成 30 天"在故障窗口里静默失效，
 * 与 fail-closed 口径冲突。worker 按租户隔离异常，单校读取失败不会影响其它租户。
 */
public interface ImRetentionPolicyPort {

    /** 该租户当前生效的 IM 保留策略。 */
    Policy policyFor(long tenantId);

    /** 普通论坛私聊不读取二手交易的保留期设置。 */
    default Policy forumPolicyFor(long tenantId) {
        return Policy.DEFAULT;
    }

    /** 保留天数 + 到期是否自动销毁。 */
    record Policy(int retentionDays, boolean destroyEnabled) {

        /** 未配置过的租户沿用的文档默认口径：90 天、到期销毁。 */
        public static final Policy DEFAULT = new Policy(90, true);

        public Policy {
            if (retentionDays < 1) {
                throw new IllegalArgumentException("IM retentionDays 必须为正: " + retentionDays);
            }
        }

        /** 由"现在"推出该策略下的销毁截止时间（早于它且未销毁的消息视为到期）。 */
        public Instant cutoff(Instant now) {
            return now.minus(Duration.ofDays(retentionDays));
        }
    }
}
