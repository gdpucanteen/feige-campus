package com.feige.v2.bootstrap.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import com.feige.v2.bootstrap.e2e.V2EndToEndFixture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * 限流在真进程上的端到端生效（W8-3 补充）。
 *
 * <p>单独成类有两个理由：
 * <ul>
 *   <li>档位 {@code login=5/min} 的桶按调用方归集（不是按账号），跟其它安全用例共用一个上下文
 *       会把隔壁用例的登录一起饿死——第一轮就是这么炸的；</li>
 *   <li>限流是"运维灰度启用"的动作（{@code rules} 缺省为空），它需要自己的装配证据：
 *       配了规则要真的拦得住，还要真的落 {@code rate_limit_bucket}。</li>
 * </ul>
 */
@DisplayName("安全 E2E：限流档位命中后 429 + Retry-After + 桶事实落库")
@TestPropertySource(properties = "feige.v2.ratelimit.enabled=true")
class V2RateLimitE2EIT extends V2EndToEndFixture {

    @DynamicPropertySource
    static void wireMiddleware(DynamicPropertyRegistry props) {
        registerMiddleware(props, Map.of(
                "feige.v2.ratelimit.rules[0].path-prefix", "/api/v2/auth/login",
                "feige.v2.ratelimit.rules[0].scope", "login"));
    }

    @Test
    @DisplayName("登录档位限流：5/分钟桶打满后返 429 + Retry-After，桶事实落 rate_limit_bucket")
    void loginRateLimitTripsWithRetryAfter() {
        String phone = newPhone();
        register(phone, SCHOOL_A);
        java.util.List<Integer> statuses = new java.util.ArrayList<>();
        for (int attempt = 0; attempt < 12; attempt++) {
            statuses.add(post("/api/v2/auth/login", null, newKey("rl"), body()
                    .put("identifier", phone).put("credential", "Wrong-Passw0rd-" + attempt)
                    .put("deviceId", "dev-rl").put("deviceFingerprint", "fp-rl")
                    .put("captchaId", "it-rl-captcha-id-0001").put("captchaCode", "0000")).status());
        }
        assertThat(statuses).as("12 次尝试里必须出现限流（档位 login=5/min），实际=%s", statuses).contains(429);
        // 正向对照：第一次尝试不该就被限流。少了这一句，"路由本身对谁都返 429"和
        // "桶打满后才拦"在这条用例里是同一种绿——而只有后者才是限流生效的证据。
        assertThat(statuses.get(0)).as("首笔必须还没被拦（实际=%s）", statuses.get(0)).isNotEqualTo(429);
        assertThat(statuses.stream().filter(s -> s == 429).count())
                .as("限流要发生在桶打满之后，而不是从第一笔就开始（实际=%s）", statuses)
                .isLessThan(statuses.size());

        Response limited = post("/api/v2/auth/login", null, newKey("rl"), body()
                .put("identifier", phone).put("credential", "Wrong-Passw0rd-x")
                .put("deviceId", "dev-rl").put("deviceFingerprint", "fp-rl")
                .put("captchaId", "it-rl-captcha-id-0001").put("captchaCode", "0000"));
        assertThat(limited.code()).isEqualTo("RATE_LIMITED");
        assertThat(limited.header("Retry-After")).as("429 必须带 Retry-After，否则客户端只能瞎猜")
                .isNotBlank();
        assertThat(count("SELECT COUNT(*) FROM rate_limit_bucket")).as("桶事实必须落库").isPositive();

        // 存储故障是 fail-open（放行），但命中档位时必须显式拒——这里同时钉住"公开面也被计量"：
        // 未登录请求的桶按调用方归集，所以它保护的是"同一来源刷登录"，不是"同一个账号刷登录"。
        assertThat(count("""
                SELECT COUNT(*) FROM rate_limit_bucket WHERE scope = 'login'
                """)).as("档位前缀必须进桶 key，否则不同档位共用一个桶").isPositive();
    }

    private long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0L : value;
    }
}

