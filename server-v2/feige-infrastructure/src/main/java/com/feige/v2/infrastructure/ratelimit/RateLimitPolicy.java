package com.feige.v2.infrastructure.ratelimit;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * 分层限流策略（附录 B Task 13）。
 *
 * <p>目的不是"挡住攻击"这么简单，而是让资金与管理类动作在弱网/重试风暴下不会被放大成重复请求；
 * 因此登录、短信、发帖、搜索、支付、退款、提现、管理操作各自独立分档，互不挤占。
 *
 * <p>算法是纯函数式令牌桶：状态由调用方（Redis 优先，{@code rate_limit_bucket} 表兜底）持有，
 * 本类不做 IO，因此可以在没有 Redis 的情况下穷举测试。
 */
public record RateLimitPolicy(String scope, int capacity, double refillPerSecond, int costPerRequest) {

    public RateLimitPolicy {
        Objects.requireNonNull(scope, "scope");
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity 必须 >= 1");
        }
        if (refillPerSecond <= 0) {
            throw new IllegalArgumentException("refillPerSecond 必须 > 0");
        }
        if (costPerRequest < 1) {
            throw new IllegalArgumentException("costPerRequest 必须 >= 1");
        }
    }

    /** 分层默认值：越靠近钱和权限，桶越小、补充越慢。 */
    public static List<RateLimitPolicy> defaults() {
        return List.of(
                // 登录档覆盖两条凭据校验入口（`POST /auth/login`、`POST /auth/mfa/verify`）：
                // 两者共享同一个桶是刻意的——"一次登录"本来就是登录 + 二次因子两步，
                // 而 nginx 的 v2_login_limit 也把这两条压在同一个 5r/m 的 zone 里，口径一致。
                // 5 次/分不是拍脑袋：BcryptPasswordAdapter 的 cost=12 实测 153ms/次（本机
                // spring-security-crypto 6.5.11），5 次/分 = 12.75ms/s 的 CPU，可忽略；
                // 而真正的防爆破闸是账号级持久失败计数（5 次锁 15 分钟），限流只是外围。
                new RateLimitPolicy("login", 5, 5.0 / 60, 1),
                // 图形验证码签发档（2026-10-18 新增）。取值依据是**单次签发的真实成本**，
                // 不是"登录量"：CaptchaService#issue 每次要跑一次 BCrypt cost=12（实测 153ms）
                // + PNG 渲染 + 落库，合计约 165ms CPU。所以本档同时是两个约束的交点：
                //   ① 安全侧：3/s × 165ms ≈ 50% 单核，把单 IP 的 DoS 上限从边缘 30r/s
                //      （≈5 核打满）压到半个核；
                //   ② 可用侧：校园共享出口下的峰值是"早高峰 30 分钟 500 人登录"≈0.3/s，
                //      极端 5 分钟集中 500 人≈1.7/s，3/s 有余量。
                // 为什么不用 login 档（5 次/分）：契约写死"任何一次校验尝试都会作废验证码，
                // 答错必须重新拉图"——密码输错 4 次就把图拉不出来了，那是可用性事故。
                // 残留风险（已登记为独立项，不是本轮遗漏）：3/s 仍占半个核，多 IP 协同攻击
                // 依旧能打满；根治要把验证码摘要从 BCrypt 换成密钥化 HMAC（成本降到 μs 级），
                // 那需要一枚新密钥，属部署侧配合的变更。
                new RateLimitPolicy("captcha", 90, 3.0, 1),
                // 找回密码档：challenge 与 confirm 共享一个预算，对应契约里"单张挑战 5 次错答
                // 即作废"的领域预算——两个阶段合计 5 次/分钟，重新发起挑战不能把额度还原。
                // 不复用 login 档是因为两者的桶若共享，找回流程会把登录额度吃掉一半。
                new RateLimitPolicy("auth-recovery", 5, 5.0 / 60, 1),
                // 微信无感登陆档（2026-10-30 新增）。此前 /auth/wechat/session 没有应用层档位：
                // 匿名可无限调用，每次触发一次微信 jscode2session 外呼（新客再加手机号解密与建号写库），
                // 既是"把本站当微信 API 免费代理"的外呼放大面，也是绕过 /auth/register 直接建号的入口。
                // 取值与 login 档相同（5 次/分），理由是**与边缘同速**：docker-v2/nginx 的 v2_login_limit
                // 早已把 /auth/wechat/session 纳入 5r/m 慢速档（D-FA-093），应用层再放宽成 2/s 会让这一档
                // 在 Compose 部署里永远轮不到先触发（C9 的"边缘更紧=档位永不生效"形状）；k8s 的 Ingress
                // 只有 30r/s 粗筛，应用层挂 5/分才真正兜住外呼放大与建号 spam。
                // 不复用 login 档：两者若共享桶，"开一次 App"会吃掉一半口令登录预算。
                new RateLimitPolicy("wechat-session", 5, 5.0 / 60, 1),
                // 注册档（2026-10-30 新增）。/auth/register 每次要跑一次 BCrypt cost=12（实测 153ms）
                // 并落账号/凭据/关系三写：匿名无限打约 6.5 次/秒即可打满单核，还能刷垃圾账号。
                // 60 容量 + 1/s 补充：开学集中注册一次突发可过 60 人，持续 1/s（约 15% 单核）兜住脚本。
                // 不并入 login 档：两者量级不同，共享桶会让注册高峰吃掉登录额度。
                new RateLimitPolicy("register", 60, 1.0, 1),
                // 私信发送档（2026-10-18 新增）。登录态按 actorId 计桶，不涉及校园 NAT。
                // 30 条/分钟 = 每 2 秒 1 条：正常对话（一条 10-20 字要打几秒）够用，
                // 而连续 30 条/分钟的稳定输出已经是刷屏。为什么不用 publish 档（10/min）：
                // 聊天不是发帖，两个人快速来回时 10 条/分钟会误伤；为什么不用 reaction 档
                // （60/min）：私信会推到对方通知面，成本比"点个赞"高一个量级。
                // 桶按 actorId 跨会话共享——同一用户开 5 个会话聊天，30 条/分钟是总量而非每会话。
                new RateLimitPolicy("dm-send", 30, 30.0 / 60, 1),
                new RateLimitPolicy("sms", 3, 3.0 / 60, 1),
                new RateLimitPolicy("student-verification", 5, 5.0 / 3600, 1),
                new RateLimitPolicy("publish", 10, 10.0 / 60, 1),
                new RateLimitPolicy("search", 60, 1.0, 1),
                new RateLimitPolicy("feed", 120, 2.0, 1),
                // 论坛互动档位（2026-10-12 补齐目录，2026-10-13 随 publish/feed/search 一并挂上规则）：
                // 此前目录里没有 comment/reaction/report，运维即便想在 ratelimit.rules 里挂档也"无档可挂"。
                // 档位值本身未经压测调优，按"发帖同量级"的保守估计出厂；若线上出现误伤，改档位值即可，不动规则。
                new RateLimitPolicy("comment", 20, 20.0 / 60, 1),
                new RateLimitPolicy("reaction", 60, 1.0, 1),
                new RateLimitPolicy("report", 10, 10.0 / 60, 1),
                new RateLimitPolicy("pay", 10, 10.0 / 60, 1),
                new RateLimitPolicy("refund", 5, 5.0 / 300, 1),
                new RateLimitPolicy("withdraw", 3, 3.0 / 600, 1),
                new RateLimitPolicy("admin-read", 120, 2.0, 1),
                new RateLimitPolicy("admin-write", 20, 20.0 / 60, 1),
                new RateLimitPolicy("admin-export", 2, 2.0 / 3600, 1),
                new RateLimitPolicy("ai", 20, 20.0 / 60, 1),
                new RateLimitPolicy("callback", 200, 5.0, 1));
    }

    public static RateLimitPolicy byScope(List<RateLimitPolicy> catalog, String scope) {
        return catalog.stream().filter(policy -> policy.scope().equals(scope)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未登记的限流档位: " + scope));
    }

    /** 桶 key 必须是 principal 的 HMAC，不能是手机号/IP 明文（PII 不得进日志与 key）。 */
    public String bucketKey(String principalHash, Long tenantId) {
        return scope + ":" + (tenantId == null ? "global" : Long.toHexString(tenantId)) + ":" + principalHash;
    }

    public TokenBucket emptyBucket(Instant now) {
        return new TokenBucket(capacity, refillPerSecond, capacity, now);
    }

    /**
     * 令牌桶状态。
     *
     * @param tokens 上次更新后可用令牌（可为小数，表示部分补充）
     */
    public record TokenBucket(int capacity, double refillPerSecond, double tokens, Instant updatedAt) {

        public TakeResult take(RateLimitPolicy policy, Instant now) {
            double elapsed = Math.max(0, Duration.between(updatedAt, now).toNanos() / 1_000_000_000.0);
            double refilled = Math.min(capacity, tokens + elapsed * refillPerSecond);
            if (refilled + 1e-9 < policy.costPerRequest()) {
                double missing = policy.costPerRequest() - refilled;
                long retrySeconds = (long) Math.ceil(missing / refillPerSecond);
                return new TakeResult(false, new TokenBucket(capacity, refillPerSecond, refilled, now),
                        Duration.ofSeconds(Math.max(1, retrySeconds)));
            }
            return new TakeResult(true,
                    new TokenBucket(capacity, refillPerSecond, refilled - policy.costPerRequest(), now),
                    Duration.ZERO);
        }
    }

    public record TakeResult(boolean allowed, TokenBucket state, Duration retryAfter) {

        /** 供 429 的 {@code Retry-After} 响应头使用。 */
        public long retryAfterSeconds() {
            return Math.max(1, retryAfter.toSeconds());
        }
    }
}
