package com.feige.v2.bootstrap.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

import com.feige.v2.bootstrap.e2e.V2EndToEndFixture;
import org.junit.jupiter.api.BeforeEach;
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
@TestPropertySource(properties = {
        "feige.v2.ratelimit.enabled=true",
        // Tomcat RemoteIpValve 默认把 127.0.0.0/8 也当"可信代理"——测试客户端恰好来自 loopback，
        // 不覆写这条就只能证明"loopback 发的 XFF 被信"，测不出"公网客户端伪造 XFF 被忽略"。
        // 把可信代理收窄到不会命中测试客户端的网段，模拟"直连公网来源"。
        "server.tomcat.remoteip.internal-proxies=10\\.0\\.0\\.0"
})
class V2RateLimitE2EIT extends V2EndToEndFixture {

    @DynamicPropertySource
    static void wireMiddleware(DynamicPropertyRegistry props) {
        registerMiddleware(props, Map.of(
                "feige.v2.ratelimit.rules[0].path-prefix", "/api/v2/auth/login",
                "feige.v2.ratelimit.rules[0].scope", "login",
                "feige.v2.ratelimit.rules[1].path-prefix", "/api/v2/auth/wechat/session",
                "feige.v2.ratelimit.rules[1].scope", "wechat-session"));
    }

    /** 每个用例从空桶开始：两条用例共用同一来源 IP（loopback）与 login 档位，不隔离会互相打满。 */
    @BeforeEach
    void clearRateLimitBuckets() {
        jdbc.update("DELETE FROM rate_limit_bucket");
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

    @Test
    @DisplayName("伪造 X-Forwarded-For 不能换桶规避限流（native 只信可信代理；旧 framework 会按伪造 IP 分桶）")
    void spoofedForwardedForCannotEscapeTheBucket() throws Exception {
        String phone = newPhone();
        // 先把"真实来源"的桶打满（与上面同一档 login=5/min；上面用例可能已把它打满，这里重复打满不影响断言）
        for (int attempt = 0; attempt < 12; attempt++) {
            post("/api/v2/auth/login", null, newKey("rl-spoof"), body()
                    .put("identifier", phone).put("credential", "Wrong-Passw0rd-spoof-" + attempt)
                    .put("deviceId", "dev-rl-spoof").put("deviceFingerprint", "fp-rl-spoof")
                    .put("captchaId", "it-rl-captcha-id-0001").put("captchaCode", "0000"));
        }

        // 同一来源、换一个伪造 XFF：framework 策略会把 203.0.113.250 当成新客户端 → 新桶 → 不会被 429；
        // native 策略只对可信代理采信 XFF，直连测试客户端的伪造值被忽略 → 仍是同一个桶 → 429。
        String payload = "{\"identifier\":\"" + phone + "\",\"credential\":\"Wrong-Passw0rd-spoof\","
                + "\"deviceId\":\"dev-rl-spoof\",\"deviceFingerprint\":\"fp-rl-spoof\","
                + "\"captchaId\":\"it-rl-captcha-id-0001\",\"captchaCode\":\"0000\"}";
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + serverPort + "/api/v2/auth/login"))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .header("X-Client-Version", CLIENT_VERSION)
                .header("X-Forwarded-For", "203.0.113.250")
                .header("X-Real-IP", "203.0.113.250")
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();
        HttpResponse<String> response = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build()
                .send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode())
                .as("伪造 XFF 后若不再是 429，说明后端采信了不可信代理的 X-Forwarded-For（换桶成功）；"
                        + "body=%s", response.body())
                .isEqualTo(429);
        assertThat(response.body()).contains("RATE_LIMITED");
    }

    @Test
    @DisplayName("微信无感登陆档：5/分钟桶打满后 429，且桶事实落在 wechat-session 档（新挂端点真在链路上）")
    void wechatSessionRuleActuallyTrips() {
        java.util.List<Integer> statuses = new java.util.ArrayList<>();
        for (int attempt = 0; attempt < 12; attempt++) {
            statuses.add(post("/api/v2/auth/wechat/session", null, newKey("rl-wx"), body()
                    .put("jsCode", "it-rl-wx-code-" + attempt)
                    .put("deviceId", "dev-rl-wx").put("deviceFingerprint", "fp-rl-wx")).status());
        }
        int firstLimited = statuses.indexOf(429);
        assertThat(firstLimited).as("容量 5 ⇒ 首次 429 必须不早于第 6 笔；实际首次下标=%d，全部=%s",
                firstLimited, statuses).isGreaterThanOrEqualTo(5);
        assertThat(statuses.get(0)).as("首笔必须还没被拦（否则是路由恒 429，不是限流）").isNotEqualTo(429);
        assertThat(count("SELECT COUNT(*) FROM rate_limit_bucket WHERE scope = 'wechat-session'"))
                .as("新规则必须真的把'微信无感登陆'档写进桶表，否则它只是配置里的一行字").isPositive();
    }

    private long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0L : value;
    }
}

