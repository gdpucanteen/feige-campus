package com.feige.v2.bootstrap.e2e;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;

import javax.sql.DataSource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.feige.v2.bootstrap.FeigeV2Application;
import com.feige.v2.identity.domain.School;
import com.feige.v2.identity.domain.SchoolAccessPolicy;
import com.feige.v2.identity.port.SchoolAccessPolicyRepository;
import com.feige.v2.identity.port.SchoolRepository;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * W8 全栈 E2E 台架：<b>真进程 + 真 HTTP + 真 MySQL + 真 Redis</b>。
 *
 * <p>此前所有 {@code *IT} 都绕过 Spring 直接 {@code new} 适配器，交付层（闸门过滤器、验签过滤器、
 * 消息转换器、PublicId 绑定器、错误映射、Bean 装配）从未被一条自动化用例打穿过——而 §12.2 里
 * 一半的生产缺陷（无线上 PublicId 绑定器、未注册路径返 500、X-Client-Version 缺失返 426、
 * TenantId 线格式漂移、Bean 构造参数漂移）恰恰只在这一层暴露。本类把上下文真的起起来、
 * 请求真的从 socket 进去，作为该层回归的地基。
 *
 * <p>三条刻意的口径：
 * <ul>
 *   <li><b>不 mock 任何一环</b>：Flyway 迁移、jOOQ 仓储、Redis 缓存、幂等键、令牌签发全是真身；
 *       只有外部系统（微信/OSS/ES）保持 fail-closed，对它们断言的是"显式 503"而不是结果。</li>
 *   <li><b>中间件缺席就整类跳过</b>：{@code disabledWithoutDocker} 让无 Docker 环境报 skip 而不是
 *       假绿；skip 数由 {@code scripts/v2/run-e2e-suite.mjs} 把关，非 0 即整轮判红。</li>
 *   <li><b>调度器不抢跑</b>：outbox/资金 worker 的轮询间隔在本类里被钉成 1 小时，
 *       需要证明"循环真的活着"的用例在自己的类里显式改回短间隔——异步时序不进公共台架。</li>
 * </ul>
 */
@Tag("integration")
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = FeigeV2Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "feige.v2.cache.enabled=true",
        "feige.v2.events.transport=memory",
        "feige.v2.events.outbox.poll-interval=3600s",
        "feige.v2.events.jobs.poll-interval=3600s",
        "spring.rabbitmq.listener.simple.auto-startup=false",
        "logging.level.root=WARN",
        "logging.level.com.feige.v2=INFO",
})
public abstract class V2EndToEndFixture {

    /** 两所学校：跨租户越权与"按校各判一次"的隐私策略都要第二个租户才有对照面。 */
    protected static final long SCHOOL_A = 7301L;
    protected static final long SCHOOL_B = 7302L;
    protected static final String PASSWORD = "Correect-Horse-9";
    protected static final String CLIENT_VERSION = "2.0.0";
    /** 商户号路由（E2E 的充值用例需要）：正向与反向必须成对，半配置会直接起不来（MerchantRouting）。 */
    protected static final String MERCHANT_ID = "1900007301";

    @LocalServerPort
    protected int serverPort;

    @Autowired
    protected DataSource dataSource;

    @Autowired
    protected ObjectMapper json;

    @Autowired
    protected SchoolRepository schoolRepository;

    @Autowired
    protected SchoolAccessPolicyRepository schoolAccessPolicyRepository;

    @Autowired
    protected com.feige.v2.identity.port.TenantMembershipRepository membershipRepository;

    protected JdbcTemplate jdbc;
    protected HttpClient client;
    private String origin;

    /**
     * 由子类的 {@code @DynamicPropertySource} 调用：容器端口是运行期才知道的，
     * 而属性注册必须是静态方法，所以公共部分留在这里、注解留在具体测试类上
     * （不依赖"父类注解能不能被继承"这类实现细节）。
     */
    protected static void registerMiddleware(DynamicPropertyRegistry props, Map<String, Object> extra) {
        props.add("spring.datasource.url", V2E2EContainers::mysqlJdbcUrl);
        props.add("spring.datasource.username", () -> V2E2EContainers.MYSQL.getUsername());
        props.add("spring.datasource.password", () -> V2E2EContainers.MYSQL.getPassword());
        props.add("spring.data.redis.host", () -> V2E2EContainers.REDIS.getHost());
        props.add("spring.data.redis.port", () -> V2E2EContainers.REDIS.getFirstMappedPort());
        // 密钥：V2Secrets 在构造期自校验（≥32 字节、两串不同、AES 解码恰 32 字节），
        // 这里给的是"能过校验的测试专用值"，与 dev profile 的缺省值刻意不同——
        // 用缺省值会让"忘配密钥也能起"这类问题永远测不出来。
        props.add("feige.v2.security.jwt.access-secret", () -> "v2-e2e-access-secret-0123456789abcdef");
        props.add("feige.v2.security.jwt.refresh-secret", () -> "v2-e2e-refresh-secret-0123456789abcdef");
        props.add("feige.v2.security.crypto.school-encrypt-key",
                () -> "ZGV2LW9ubHktYWVzLTI1Ni1rZXktMzItYnl0ZXMhISE=");
        props.add("feige.v2.security.crypto.phone-hmac-key",
                () -> "ZGV2LW9ubHktcGhvbmUtaG1hYy1rZXktMzJieXRlcyE=");
        if (extra != null) {
            extra.forEach((key, value) -> props.add(key, () -> value));
        }
    }

    // ------------------------------------------------------------------ 生命周期

    @org.junit.jupiter.api.BeforeEach
    void openHttpClient() {
        if (jdbc == null) {
            jdbc = new JdbcTemplate(dataSource);
            client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(10))
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();
        }
        origin = "http://127.0.0.1:" + serverPort;
    }

    /**
     * 仓库内文件的绝对路径：surefire 的工作目录是模块目录（feige-bootstrap），
     * 而部署面文件在仓库根下。逐级向上找而不是写死 {@code ../../}，
     * 免得换模块或换 IDE 跑测试时路径悄悄指到别处。
     */
    protected static java.nio.file.Path repoFile(String relative) {
        java.nio.file.Path dir = java.nio.file.Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        for (int up = 0; up < 6 && dir != null; up++, dir = dir.getParent()) {
            java.nio.file.Path candidate = dir.resolve(relative);
            if (java.nio.file.Files.isReadable(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("仓库内找不到 " + relative + "（起于 "
                + System.getProperty("user.dir") + " 向上找 6 层）");
    }

    // ------------------------------------------------------------------ 种子数据

    /** 注册要求 school 行存在且 ACTIVE（IdentityApplicationService#register）；重复调用幂等。 */
    protected void seedSchool(long schoolId, String name) {
        if (schoolRepository.findBySchoolId(schoolId).isEmpty()) {
            schoolRepository.insert(School.open(schoolId, PublicId.random(), name, null, Instant.now()));
        }
        if (schoolAccessPolicyRepository.findBySchoolId(schoolId).isEmpty()) {
            schoolAccessPolicyRepository.insert(SchoolAccessPolicy.initial(schoolId, Instant.now()));
        }
    }

    // ------------------------------------------------------------------ HTTP 驱动

    /** 一次 HTTP 往返的结果：状态码 + 解析后的 JSON + 响应头。 */
    public record Response(int status, JsonNode body, HttpResponse<String> raw) {

        public boolean ok() {
            return status >= 200 && status < 300;
        }

        /** 错误信封的稳定码名（契约 {@code ApiErrorEnvelope.code}）。 */
        public String code() {
            return body.path("code").asText("");
        }

        public int number() {
            return body.path("number").asInt(-1);
        }

        public String traceId() {
            return body.path("traceId").asText("");
        }

        public String header(String name) {
            return raw.headers().firstValue(name).orElse(null);
        }

        public java.util.List<String> headerValues(String name) {
            return raw.headers().allValues(name);
        }
    }

    protected Response get(String path, String bearer) {
        return send("GET", path, bearer, null, null, CLIENT_VERSION);
    }

    protected Response post(String path, String bearer, String idempotencyKey, JsonNode body) {
        return send("POST", path, bearer, idempotencyKey, body, CLIENT_VERSION);
    }

    protected Response postRaw(String path, String bearer, String idempotencyKey, String body, String contentType) {
        return sendRaw("POST", path, bearer, idempotencyKey, body, contentType, CLIENT_VERSION);
    }

    protected Response put(String path, String bearer, String idempotencyKey, JsonNode body) {
        return send("PUT", path, bearer, idempotencyKey, body, CLIENT_VERSION);
    }

    protected Response delete(String path, String bearer, String idempotencyKey) {
        return send("DELETE", path, bearer, idempotencyKey, null, CLIENT_VERSION);
    }

    /** 带 X-Client-Version 的正常请求。 */
    protected Response send(String method, String path, String bearer, String idempotencyKey, JsonNode body,
                            String clientVersion) {
        return dispatch(method, path, bearer, idempotencyKey,
                body == null ? null : body.toString(), "application/json", clientVersion);
    }

    /** 非 JSON 正文（安全用例里的注入/XSS 探针按原文发，不让序列化替我"洗干净"）。 */
    protected Response sendRaw(String method, String path, String bearer, String idempotencyKey, String body,
                              String contentType, String clientVersion) {
        return dispatch(method, path, bearer, idempotencyKey, body, contentType, clientVersion, null);
    }

    /** 带 Origin 的原始请求：CSRF/CORS 口径要用浏览器同源语义打给真闸门。 */
    protected Response sendRawWithOrigin(String method, String path, String bearer, String idempotencyKey,
                                         String body, String contentType, String clientVersion, String origin) {
        return dispatch(method, path, bearer, idempotencyKey, body, contentType, clientVersion, origin);
    }

    /** 唯一入口：{@code clientVersion == null} 时<b>不发</b>该头（426 闸门用例就靠这个）。 */
    private Response dispatch(String method, String path, String bearer, String idempotencyKey, String body,
                              String contentType, String clientVersion) {
        return dispatch(method, path, bearer, idempotencyKey, body, contentType, clientVersion, null);
    }

    private Response dispatch(String method, String path, String bearer, String idempotencyKey, String body,
                              String contentType, String clientVersion, String originHeader) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(origin + path))
                .timeout(Duration.ofSeconds(30));
        if (clientVersion != null) {
            builder.header("X-Client-Version", clientVersion);
        }
        if (originHeader != null) {
            builder.header("Origin", originHeader);
        }
        if (bearer != null) {
            builder.header("Authorization", "Bearer " + bearer);
        }
        if (idempotencyKey != null) {
            builder.header("Idempotency-Key", idempotencyKey);
        }
        String payload = body == null ? "" : body;
        if (contentType != null && (body != null || "POST".equals(method) || "PUT".equals(method))) {
            builder.header("Content-Type", contentType);
        }
        // 通用 method 而不是逐个 case：405 用例要打 PATCH/TRACE 这类"路由没声明"的方法，
        // 台架每加一个方法就补一个分支，迟早会漏掉正要测的那一个。
        HttpRequest.BodyPublisher publisher = payload.isEmpty()
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(payload, UTF_8);
        builder.method(method, publisher);
        try {
            HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString(UTF_8));
            return new Response(response.statusCode(), parse(response.body()), response);
        } catch (IOException ex) {
            throw new IllegalStateException(method + " " + path + " 请求失败", ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(method + " " + path + " 被中断", ex);
        }
    }

    private JsonNode parse(String body) {
        if (body == null || body.isBlank()) {
            return json.createObjectNode();
        }
        try {
            return json.readTree(body);
        } catch (IOException ex) {
            // 非 JSON 响应体：保留原文，让断言失败时看得见到底返了什么
            ObjectNode wrapper = json.createObjectNode();
            wrapper.put("code", "__NOT_JSON__");
            wrapper.put("message", body);
            return wrapper;
        }
    }

    // ------------------------------------------------------------------ 业务积木

    protected ObjectNode body() {
        return json.createObjectNode();
    }

    /** 幂等键：8~64 位 [A-Za-z0-9-_]（V2Requests#idempotencyKey 的取值域）。 */
    protected String newKey(String purpose) {
        return purpose + "-" + randomHex(8);
    }

    protected static String randomHex(int bytes) {
        byte[] buffer = new byte[bytes];
        new SecureRandom().nextBytes(buffer);
        return HexFormat.of().formatHex(buffer);
    }

    /** 手机号按用例取唯一值：整套 E2E 共用一个库，撞号会让"账号计数"类断言互相污染。 */
    protected String newPhone() {
        return "139" + String.format("%08d", Math.abs(new SecureRandom().nextInt() % 100_000_000));
    }

    /** 注册 + 登录后的会话句柄；后续请求都从这里取令牌与账号 ID。 */
    public final class Session {
        public final String accountId;
        public final String accessToken;
        public final String refreshToken;
        public final String sessionId;
        public final String deviceId;
        public final String fingerprint;
        public final String phone;
        public final long tenantId;

        Session(String phone, String deviceId, JsonNode tokens, long tenantId) {
            this.phone = phone;
            this.deviceId = deviceId;
            this.fingerprint = "fp-" + deviceId;
            this.accessToken = tokens.path("accessToken").asText();
            this.refreshToken = tokens.path("refreshToken").asText();
            this.sessionId = tokens.path("session").path("id").asText(tokens.path("sessionId").asText(""));
            this.accountId = Optional.ofNullable(tokens.path("accountId").asText(null))
                    .filter(s -> !s.isBlank())
                    .orElseGet(() -> me().path("userId").asText());
            this.tenantId = tenantId;
        }

        public Response get(String path) {
            return V2EndToEndFixture.this.get(path, accessToken);
        }

        public Response post(String path, JsonNode body) {
            return V2EndToEndFixture.this.post(path, accessToken, newKey("idem"), body);
        }

        public Response postWith(String path, String idempotencyKey, JsonNode body) {
            return V2EndToEndFixture.this.post(path, accessToken, idempotencyKey, body);
        }

        public Response put(String path, JsonNode body) {
            return V2EndToEndFixture.this.put(path, accessToken, newKey("idem"), body);
        }

        public Response delete(String path) {
            return V2EndToEndFixture.this.delete(path, accessToken, newKey("idem"));
        }

        public JsonNode me() {
            Response response = V2EndToEndFixture.this.get("/api/v2/auth/me", accessToken);
            if (!response.ok()) {
                throw new IllegalStateException("GET /auth/me 失败: " + response.status() + " " + response.body());
            }
            return response.body();
        }

        /** 发一条文字动态并返回内容 ID（缺省会走审核态，但作者本人可读，E2E 不断言审核后的状态）。 */
        public String publishText(String text) {
            Response created = post("/api/v2/contents", body()
                    .put("kind", "POST")
                    .put("body", text));
            if (created.status() != 201) {
                throw new IllegalStateException("POST /contents 失败: " + created.status() + " " + created.body());
            }
            return created.body().path("id").asText();
        }
    }

    /** 注册（契约形状：phone/nickname/credential/homeSchoolId）；不承诺登录态。 */
    protected JsonNode register(String phone, long schoolId) {
        seedSchool(schoolId, "肥哥示范大学" + schoolId);
        Response response = post("/api/v2/auth/register", null, newKey("reg"), body()
                .put("phone", phone)
                .put("nickname", "E2E 学生")
                .put("credential", PASSWORD)
                .put("homeSchoolId", String.valueOf(schoolId)));
        if (response.status() != 201) {
            throw new IllegalStateException("注册失败 " + phone + ": " + response.status() + " " + response.body());
        }
        return response.body();
    }

    /** 登录并拿到会话；设备两件套是契约必填项（同设备才能刷新）。 */
    protected Session login(String phone, long schoolId) {
        String deviceId = "dev-" + randomHex(6);
        Response response = post("/api/v2/auth/login", null, newKey("login"), body()
                .put("identifier", phone)
                .put("credential", PASSWORD)
                .put("deviceId", deviceId)
                .put("deviceFingerprint", "fp-" + deviceId)
                .put("deviceName", "E2E 台架"));
        if (response.status() != 200) {
            throw new IllegalStateException("登录失败 " + phone + ": " + response.status() + " " + response.body());
        }
        return new Session(phone, deviceId, response.body(), schoolId);
    }

    /** 注册 + 登录一步到位。 */
    protected Session registerAndLogin(long schoolId) {
        String phone = newPhone();
        register(phone, schoolId);
        return login(phone, schoolId);
    }
}
