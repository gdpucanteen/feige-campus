package com.feige.v2.platform.port;

import java.time.Instant;

/**
 * 限流桶存储端口（附录B Task 13：Redis 优先，{@code rate_limit_bucket} 表兜底；当前接线的是表兜底这一层）。
 *
 * <p>语义是令牌桶：同一 {@code (scope, principalHash)} 桶按配置的容量与补充速率扣减令牌，
 * 实现方必须保证并发取用是原子的（CAS 或单条 UPDATE），否则两个并发请求会同时读到"还有余额"
 * 而双双放行，重试风暴就绕过了限流器。
 *
 * <p>键里的 {@code principalHash} 必须是主体的 HMAC 摘要，不得是手机号/IP 明文——
 * 这个字符串会进库、进慢日志、进 429 的排障现场。
 *
 * <p>异常契约：
 * <ul>
 *   <li>{@code scope} 未在档位目录登记 → {@link IllegalArgumentException}，调用方应当作装配错误
 *       显式失败（响铃），而不是静默放行；</li>
 *   <li>同一桶键的 CAS 竞争在有限重试内仍无法落账 → 返回拒绝（竞争本身就是"这个主体正在并发打桶"
 *       的直接证据，按超限处理是安全侧）；</li>
 *   <li>存储本身不可用 → 抛 {@link RuntimeException}，由调用方决定 fail-open 或 fail-closed。</li>
 * </ul>
 */
public interface RateLimitStore {

    /**
     * 尝试为一次请求扣减 1 个令牌。
     *
     * @param scope         档位名（login/sms/publish/pay/...，与基础设施的档位目录一致）
     * @param principalHash 主体的 HMAC-SHA256 摘要（64 位十六进制），不得为明文标识
     * @param tenantId      当前安全租户；仅用于分档展示，不参与桶的唯一键（按主体计数）
     * @param now           当前时刻；由调用方注入以便测试与多节点时钟一致性审查
     */
    RateLimitDecision tryAcquire(String scope, String principalHash, Long tenantId, Instant now);
}
