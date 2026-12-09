package com.feige.v2.bootstrap.e2e;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import tools.jackson.core.JacksonException;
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

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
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
@SpringBootTest(classes = {FeigeV2Application.class, V2E2EObjectStorageDouble.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "feige.v2.cache.enabled=true",
        "feige.v2.events.transport=memory",
        "feige.v2.events.outbox.poll-interval=3600s",
        "feige.v2.events.jobs.poll-interval=3600s",
        // 台架读不出图片里的 4 位码（明文不出服务是设计结果），验证码闸在此显式关闭、
        // 登录体带哑值字段过契约校验；生产/staging 默认强制（feige.v2.identity.captcha-required 缺省 true）。
        "feige.v2.identity.captcha-required=false",
        // 台架整程共享一个 Spring 上下文与同一张真库桶表，几十个账号连续 login 会把 ID-F1 的
        // login 档（5/min，防爆破）打空——后续所有类的登录级联 429，40+ 条用例集体起不来。
        // 限流行为本身由 feige-web 的 RateLimitFilterTest/RateLimitShippedRulesTest 覆盖，
        // 台架不测它，这里显式关掉（与 captcha 同级的测试开关，生产不受影响）。
        "feige.v2.ratelimit.enabled=false",
        "spring.rabbitmq.listener.simple.auto-startup=false",
        // 本台架按设计不依赖 broker（transport=memory，Rabbit 容器懒启动给 V2EventBackedE2EIT 专用），
        // 但 V2EventOperationsConfiguration 无条件要一个 ConnectionFactory —— Boot 因此注册了 rabbit
        // 健康指示器，而 application.yml 的 readiness 分组（L8 切换窗口判据）把 rabbit 列为成员，
        // 于是"无 broker"在这里被判成 DOWN，/actuator/health/readiness 恒 503。
        // 生产形态不受影响：真部署有 broker，rabbit 探针照常在名单里。
        "management.endpoint.health.group.readiness.include=readinessState,db,redis",
        "logging.level.root=WARN",
        "logging.level.com.feige.v2=INFO",
})
public abstract class V2EndToEndFixture {

    /** 两所学校：跨租户越权与"按校各判一次"的隐私策略都要第二个租户才有对照面。 */
    protected static final long SCHOOL_A = 7301L;
    protected static final long SCHOOL_B = 7302L;
    /**
     * 第三所学校，只服务"改学校策略"的用例：访问策略是**整校生效**的长期事实，
     * 写在 A/B 上会改变同容器复用的其它台架用例看到的门槛（哪怕用例末尾改回去，
     * policy_version 也已经推进了）。独占一所，收紧动作就不会外溢。
     * <p>C 给二次因子用例，D 给认证闸门用例——两条用例各自收紧一次，互不依赖执行顺序。
     */
    protected static final long SCHOOL_C = 7303L;
    protected static final long SCHOOL_D = 7304L;
    /** E/F 服务"两种收紧模式互为对照"那条用例：需要两所各自有管理员与认证记录的学校。 */
    protected static final long SCHOOL_E = 7305L;
    protected static final long SCHOOL_F = 7306L;
    protected static final String PASSWORD = "Correect-Horse-9";
    protected static final String CLIENT_VERSION = "2.0.0";
    /** 商户号路由（E2E 的充值用例需要）：正向与反向必须成对，半配置会直接起不来（MerchantRouting）。 */
    protected static final String MERCHANT_ID = "1900007301";

    @LocalServerPort
    protected int serverPort;

    @Autowired
    protected DataSource dataSource;

    @Autowired
    protected JsonMapper json;

    @Autowired
    protected SchoolRepository schoolRepository;

    @Autowired
    protected SchoolAccessPolicyRepository schoolAccessPolicyRepository;

    @Autowired
    protected com.feige.v2.identity.port.TenantMembershipRepository membershipRepository;

    @Autowired
    protected com.feige.v2.identity.port.TenantAccountProvisioningPort tenantAccountProvisioning;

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
            // 测试世界按 V69 前的存量口径种 ALLOWED：切校锁定是按校区 opt-in 的策略
            // （管理端 LOCKED + TenantApplicationService 的角色闸），不是全局默认；
            // 该闸的端到端行为由身份域单测与 V72 权限面分别钉住。
            schoolRepository.insert(School.open(schoolId, PublicId.random(), name, null,
                    School.MemberSwitchPolicy.ALLOWED, Instant.now()));
        }
        var tenantAccounts = new com.feige.v2.infrastructure.db.money.JooqTenantAccountProvisioning(
                org.jooq.impl.DSL.using(dataSource, org.jooq.SQLDialect.MYSQL));
        tenantAccounts.provisionPlatformRevenue(schoolId, Instant.now());
        tenantAccounts.provisionPlatformSubsidy(schoolId, Instant.now());
        if (schoolAccessPolicyRepository.findBySchoolId(schoolId).isEmpty()) {
            schoolAccessPolicyRepository.insert(SchoolAccessPolicy.initial(schoolId, Instant.now()));
        }
        // This helper persists a school row directly, bypassing CampusAdminService#createSchool.
        // Mirror the production account-provisioning side effect so E2E settings and subsidy
        // flows observe the same revenue and subsidy ledger accounts as a normally created school.
        tenantAccountProvisioning.provisionPlatformRevenue(schoolId, Instant.now());
        tenantAccountProvisioning.provisionPlatformSubsidy(schoolId, Instant.now());
    }

    /** Build the strict PUT payload from the admin settings read view without response-only fields. */
    protected ObjectNode secondhandSettingsUpdate(Session admin, String reason) {
        return secondhandSettingsUpdate(admin.get("/api/v2/admin/secondhand/settings"), reason);
    }

    protected ObjectNode secondhandSettingsUpdate(Response current, String reason) {
        org.assertj.core.api.Assertions.assertThat(current.status())
                .as("read secondhand settings: %s", current.body()).isEqualTo(200);
        ObjectNode update = (ObjectNode) current.body().deepCopy();
        update.put("expectedVersion", update.remove("version").asLong()).put("reason", reason);
        update.remove("updatedAt");
        update.remove("currency");
        update.remove("campaignSubsidyBudgets");
        update.remove("confirmedPlatformRevenueAvailableMinor");
        JsonNode disclosureCategories = update.path("categoryDisclosureTemplates").path("categories");
        if (disclosureCategories.isArray()) {
            disclosureCategories.forEach(category -> {
                if (category instanceof ObjectNode categoryPayload) categoryPayload.remove("version");
            });
        }
        return update;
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
        } catch (JacksonException ex) {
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

        public Session refresh() {
            Response rotated = V2EndToEndFixture.this.post("/api/v2/auth/refresh", null, newKey("refresh"),
                    body().put("refreshToken", refreshToken).put("deviceId", deviceId)
                            .put("deviceFingerprint", fingerprint));
            if (rotated.status() != 200 || rotated.body().path("accessToken").asText().isBlank()
                    || rotated.body().path("refreshToken").asText().isBlank()) {
                throw new IllegalStateException("测试会话刷新失败: HTTP " + rotated.status());
            }
            return new Session(phone, deviceId, rotated.body(), tenantId);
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

        public Response putWith(String path, String idempotencyKey, JsonNode body) {
            return V2EndToEndFixture.this.put(path, accessToken, idempotencyKey, body);
        }

        public Response delete(String path) {
            return V2EndToEndFixture.this.delete(path, accessToken, newKey("idem"));
        }

        public Response deleteWith(String path, String idempotencyKey) {
            return V2EndToEndFixture.this.delete(path, accessToken, idempotencyKey);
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
            return publish(text, null);
        }

        /**
         * 指定可见性的发布。{@code visibility} 传 null 即让服务端取缺省（SCHOOL_ONLY）——
         * 想测"跨校已认证读者"这一格必须显式给 {@code PUBLIC}，否则先被可见性范围闸门拒，
         * 认证策略根本没机会被评估。
         */
        public String publish(String text, String visibility) {
            ObjectNode command = body().put("kind", "POST").put("body", text);
            if (visibility != null) {
                command.put("visibility", visibility);
            }
            Response created = post("/api/v2/contents", command);
            if (created.status() != 201) {
                throw new IllegalStateException("POST /contents 失败: " + created.status() + " " + created.body());
            }
            return created.body().path("id").asText();
        }
    }

    /** 注册（契约形状：phone/nickname/credential/homeSchoolId + V-20 consents）；不承诺登录态。 */
    protected JsonNode register(String phone, long schoolId) {
        seedSchool(schoolId, "肥哥示范大学" + schoolId);
        seedPublishedAgreements();
        Response response = post("/api/v2/auth/register", null, newKey("reg"), body()
                .put("phone", phone)
                .put("nickname", "E2E 学生")
                .put("credential", PASSWORD)
                .put("homeSchoolId", String.valueOf(schoolId))
                .set("consents", tools.jackson.databind.node.JsonNodeFactory.instance.arrayNode()
                        .add(body().put("docKey", "USER_AGREEMENT").put("version", E2E_AGREEMENT_VERSION))
                        .add(body().put("docKey", "PRIVACY_POLICY").put("version", E2E_AGREEMENT_VERSION))));
        if (response.status() != 201) {
            throw new IllegalStateException("注册失败 " + phone + ": " + response.status() + " " + response.body());
        }
        return response.body();
    }

    /** E2E 台架的协议发布版本：种子三份协议是 DRAFT，注册同意校验需要 PUBLISHED 行。 */
    public static final String E2E_AGREEMENT_VERSION = "v1.0";

    /**
     * 把注册必同意的两份协议发布到 {@link #E2E_AGREEMENT_VERSION}（幂等）：V109 种子是 DRAFT，
     * V-20 起注册校验「提交版本 = 当前 PUBLISHED 版本」，不发布则一切注册链路的 E2E 都 400。
     */
    protected void seedPublishedAgreements() {
        jdbc.update("UPDATE agreement_document SET status='PUBLISHED', version=?, updated_at=UTC_TIMESTAMP(6) "
                + "WHERE doc_key IN ('USER_AGREEMENT','PRIVACY_POLICY') AND (status<>'PUBLISHED' OR version<>?)",
                E2E_AGREEMENT_VERSION, E2E_AGREEMENT_VERSION);
    }

    /** 登录并拿到会话；设备两件套是契约必填项（同设备才能刷新）。 */
    protected Session login(String phone, long schoolId) {
        String deviceId = "dev-" + randomHex(6);
        Response response = post("/api/v2/auth/login", null, newKey("login"), body()
                .put("identifier", phone)
                .put("credential", PASSWORD)
                .put("deviceId", deviceId)
                .put("deviceFingerprint", "fp-" + deviceId)
                .put("deviceName", "E2E 台架")
                // 契约必填的验证码两件套：闸已在台架配置中显式关闭，哑值只为过请求体校验。
                .put("captchaId", "it-e2e-captcha-id-0001")
                .put("captchaCode", "0000"));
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

    /**
     * 注册 + 微信绑定 + 登录：JSAPI 收银台下单必须带付款人 openid（V104 payer_channel_id），
     * 未绑定会在渠道外呼前被 503 拒绝。充值/支付类 E2E 必须建在"已绑定微信"的用户上，
     * 否则测到的是"没有付款人"这条前置拒绝，而不是资金链路本身。
     */
    protected Session registerAndLoginWithWechatPayer(long schoolId) {
        String phone = newPhone();
        String accountId = register(phone, schoolId).path("accountId").asText();
        jdbc.update("INSERT INTO wechat_binding (id, tenant_id, account_id, openid, created_at) "
                        + "VALUES (?, ?, ?, ?, NOW(6))",
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(java.util.UUID.randomUUID()), schoolId,
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(java.util.UUID.fromString(accountId)),
                "e2e-openid-" + accountId);
        return login(phone, schoolId);
    }

    /**
     * 关闭评论防注水三键（冷却间隔/每日上限）——走管理端真实保存链路，缓存同步失效。
     *
     * <p>并发/往返用例测的是行数与线程计数，不是限流策略；不关会把"被 429 拦下"误读成并发缺陷。
     */
    protected void disableCommentFloodGatesForTest() {
        // 必须用平台管理员：forum_setting 是 GLOBAL 单行（无 tenant_id 列），W3-F-P1-001 修复后
        // SCHOOL_ADMIN 不再持有 forum.settings——校级管理员能写这一行就等于能让全校停提现/停登录。
        Session admin = registerAndLoginPlatformAdmin(SCHOOL_A);
        Response current = admin.get("/api/v2/admin/forum/settings");
        if (!current.ok()) {
            throw new IllegalStateException("读取论坛设置失败: " + current.status() + " " + current.body());
        }
        Response saved = admin.put("/api/v2/admin/forum/settings", body()
                .put("expectedVersion", current.body().path("version").asLong())
                .put("reason", "E2E 台架：关闭评论防注水，聚焦并发/往返判据")
                .set("overrides", body()
                        .put("social.commentIntervalSeconds", 0)
                        .put("social.commentDailyLimit", 0)));
        if (saved.status() != 200) {
            throw new IllegalStateException("关闭评论防注水失败: " + saved.status() + " " + saved.body());
        }
    }

    /**
     * 注册一个**本校管理员**并登录——V2 的 E2E 里拿到管理端身份的唯一真路。
     *
     * <p>为什么不能"签一个带 admin 角色的 JWT"：角色不是 claim 说了算，
     * {@code TenantApplicationService#authenticate} 每次请求都回读 {@code tenant_membership}
     * （{@code V2AuthenticationFilter} 只把 bearer 换成上下文），所以纯自签的令牌查不到成员关系。
     * V2 也没有管理员登录入口、迁移里没有管理员种子行（只有 DDL），因此这里注册普通账号、
     * 把那行关系就地升成 SCHOOL_ADMIN、再正常登录。
     *
     * <p>刻意不用 PLATFORM_ADMIN：{@code MembershipSelection#select} 会过滤 platform-wide 关系，
     * 用它会导致登录这一步直接失败。
     */
    protected Session registerAndLoginAdmin(long schoolId) {
        String phone = newPhone();
        String accountId = register(phone, schoolId).path("accountId").asText();
        int rows = jdbc.update("UPDATE tenant_membership SET role='SCHOOL_ADMIN' "
                        + "WHERE account_id = ? AND tenant_id = ? AND revoked_at IS NULL",
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(java.util.UUID.fromString(accountId)), schoolId);
        if (rows != 1) {
            throw new IllegalStateException("升管理员未命中唯一成员关系行（rows=" + rows + "，账号=" + accountId + "）");
        }
        return login(phone, schoolId);
    }

    /**
     * 注册一个**平台管理员**并登录——用于写 GLOBAL 单行的 {@code forum_setting}（无 tenant_id，
     * 一行管全平台）。先改角色再登录，令牌回读时才能看到平台级权限。
     */
    protected Session registerAndLoginPlatformAdmin(long schoolId) {
        String phone = newPhone();
        String accountId = register(phone, schoolId).path("accountId").asText();
        int rows = jdbc.update("UPDATE tenant_membership SET role='PLATFORM_ADMIN' "
                        + "WHERE account_id = ? AND tenant_id = ? AND revoked_at IS NULL",
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(java.util.UUID.fromString(accountId)), schoolId);
        if (rows != 1) {
            throw new IllegalStateException("升平台管理员未命中唯一成员关系行（rows=" + rows + "，账号=" + accountId + "）");
        }
        return login(phone, schoolId);
    }

    /**
     * 用真管理端审核动作把内容推到 PUBLISHED。
     *
     * <p>台架此前只会造出 UNDER_REVIEW 的内容（{@code ContentType.POST.requiresReview()=true}），
     * 于是"非作者来读"永远先被**状态**闸门拒——任何想验证**可见性/认证**闸门的用例都会因此
     * 测到一件没发生的事（§39.3 那颗 P0-1 就是这么被误导的）。要测后者，必须先批准。
     */
    protected void approveAsAdmin(Session admin, String contentId, String reason) {
        Response receipt = post("/api/v2/admin/contents", admin.accessToken, newKey("mod"),
                body().put("contentId", contentId).put("action", "APPROVE").put("reason", reason));
        if (receipt.status() / 100 != 2) {
            throw new IllegalStateException("管理端审核通过失败 " + contentId + ": "
                    + receipt.status() + " " + receipt.body());
        }
    }

    /** 发布 + 管理端批准：造出一条**真 PUBLISHED** 的内容，让可见性/认证闸门第一次站到状态闸门之后。 */
    protected String publishApprovedText(Session author, Session admin, String text) {
        return publishApprovedText(author, admin, text, null);
    }

    /** 同上，但显式指定可见性（{@code PUBLIC} 才能把读者送到认证闸门上而不是可见性闸门上）。 */
    protected String publishApprovedText(Session author, Session admin, String text, String visibility) {
        String contentId = author.publish(text, visibility);
        approveAsAdmin(admin, contentId, "E2E 台架批准");
        return contentId;
    }

    // ------------------------------------------------------------------ 管理员二次因子（TOTP）

    /**
     * 给这个管理员会话绑上 TOTP，并返回一个"每取一次前进一个时间步"的发码器。
     *
     * <p>为什么每个管理端写用例都绕不开它：V2 的四类高风险动作（改学校访问策略、审认证、
     * 强制退款、封禁账号）在业务写之前一律过 {@code AdminMfaService#requireSecondFactor}，
     * 未绑定就是 403 {@code AUTH_MFA_REQUIRED}。此前 §39 把 P0-6 记成"台架没有管理端身份"，
     * 真卡点是这一层而不是令牌签发。
     *
     * <p>发码走台架自己那 20 行 RFC 6238（{@link #totp}），<b>不</b>复用
     * {@code infrastructure.security.Totp}：客户端拿服务端实现自证会把两边的共同缺陷一起掩盖掉。
     */
    protected TotpCodes bindTotp(Session admin) {
        // 绑定 MFA 需要当前口令二次证明（防令牌被盗后绑定攻击者 TOTP）。
        Response challenge = post("/api/v2/auth/mfa/enroll", admin.accessToken, newKey("mfa-enroll"),
                body().put("method", "TOTP").put("currentPassword", PASSWORD));
        if (!challenge.ok()) {
            throw new IllegalStateException("MFA 领绑定票据失败: " + challenge.status() + " " + challenge.body());
        }
        TotpCodes codes = new TotpCodes(queryParam(challenge.body().path("provisioningUri").asText(), "secret"));
        Response bound = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            bound = post("/api/v2/auth/mfa/verify", admin.accessToken, newKey("mfa-confirm"),
                    body().put("method", "TOTP")
                            .put("challengeId", challenge.body().path("challengeId").asText())
                            .put("code", codes.next()));
            if (bound.ok()) {
                return codes;
            }
            if (!"AUTH_MFA_INVALID".equals(bound.body().path("code").asText())) {
                throw new IllegalStateException("MFA 确认绑定失败: " + bound.status() + " " + bound.body());
            }
        }
        throw new IllegalStateException("MFA 确认绑定连续 3 次被拒: " + bound.status() + " " + bound.body());
    }

    /**
     * 收紧一所学校的访问策略（真管理端 PUT，因此必然过一次二次因子）。
     *
     */
    protected JsonNode changeAccessPolicy(Session admin, long schoolId, String mode, String reason,
                                          TotpCodes adminCodes) {
        long version = admin.get("/api/v2/admin/schools/" + schoolId + "/access-policy").body().required("policyVersion").asLong();
        Response updated = put("/api/v2/admin/schools/" + schoolId + "/access-policy", admin.accessToken,
                newKey("policy"), body().put("mode", mode).put("studentVerificationEnabled", true).put("expectedVersion", version).put("reason", reason).put("otpCode", adminCodes.next()));
        if (!updated.ok()) {
            throw new IllegalStateException("改学校策略失败 school=" + schoolId + " mode=" + mode + ": "
                    + updated.status() + " " + updated.body());
        }
        return updated.body();
    }

    // ------------------------------------------------------------------ 学生认证（提交 + 批准）

    /**
     * 学生自助提交认证、管理员批准，全程真 HTTP。返回认证记录 ID。
     *
     * <p>被替身顶掉的只有对象存储那一次调用（见 {@link V2E2EObjectStorageDouble}）：
     * 认证材料端口在当前装配里是**拒绝式**实现，所以自助提交在真环境恒 503
     * {@code CAPABILITY_NOT_CONFIGURED}——这条事实由
     * {@code V2EvidencePortFailClosedTest} 钉住，本方法的存在不意味着线上能自助认证。
     */
    protected String submitAndApproveVerification(Session student, Session admin, TotpCodes adminCodes) {
        Response submitted = post("/api/v2/verifications", student.accessToken, newKey("ver-apply"),
                body().put("studentNumber", "E2E" + randomHex(8).toUpperCase(java.util.Locale.ROOT))
                        .put("verificationType", "STUDENT_CARD"));
        if (submitted.status() != 201) {
            throw new IllegalStateException("提交学生认证失败: " + submitted.status() + " " + submitted.body());
        }
        String verificationId = submitted.body().path("id").asText();

        long evidenceVersion = submitted.body().path("evidenceVersion").asLong();
        byte[] png = java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jLz8AAAAASUVORK5CYII=");
        String uploadPath = "/api/v2/verifications/" + verificationId + "/evidence-bytes?evidenceVersion=" + evidenceVersion;
        var upload = HttpRequest.newBuilder(URI.create(origin + uploadPath))
                .header("Authorization", "Bearer " + student.accessToken)
                .header("X-Client-Version", CLIENT_VERSION).header("Idempotency-Key", newKey("ver-bytes"))
                .header("Content-Type", "application/octet-stream").POST(HttpRequest.BodyPublishers.ofByteArray(png)).build();
        try {
            if (client.send(upload, HttpResponse.BodyHandlers.discarding()).statusCode() != 204) {
                throw new IllegalStateException("上传认证材料失败");
            }
        } catch (java.io.IOException ex) { throw new java.io.UncheckedIOException(ex); }
        catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new IllegalStateException(ex); }
        Response confirmed = post("/api/v2/verifications/" + verificationId + "/evidence/" + evidenceVersion + "/confirm",
                student.accessToken, newKey("ver-confirm"), body().put("expectedVersion", submitted.body().path("version").asLong()));
        if (!confirmed.ok()) throw new IllegalStateException("确认材料失败: " + confirmed.status());
        Response preview = get("/api/v2/admin/verifications/" + verificationId + "/evidence-url?evidenceVersion=" + evidenceVersion, admin.accessToken);
        if (!preview.ok()) throw new IllegalStateException("材料预览失败: " + preview.status());

        // expectedVersion 只能从管理端列表回填（契约请求体不含它，见 V2AdminVerificationController#requireVersion）
        Response queue = get("/api/v2/admin/verifications?status=PENDING&limit=100", admin.accessToken);
        if (!queue.ok()) {
            throw new IllegalStateException("读审核队列失败: " + queue.status() + " " + queue.body());
        }
        long expectedVersion = -1L;
        for (JsonNode item : queue.body().path("items")) {
            if (verificationId.equals(item.path("id").asText())) {
                expectedVersion = item.path("version").asLong(-1L);
            }
        }
        if (expectedVersion < 0) {
            throw new IllegalStateException("刚提交的认证 " + verificationId + " 不在 PENDING 队列里："
                    + queue.body().path("items"));
        }
        Response approved = post("/api/v2/admin/verifications/" + verificationId + "/approve",
                admin.accessToken, newKey("ver-approve"),
                body().put("note", "E2E 台架批准").put("expectedVersion", expectedVersion)
                        .put("expectedEvidenceVersion", evidenceVersion).put("reviewEvidenceToken", preview.body().path("reviewEvidenceToken").asText())
                        .put("otpCode", adminCodes.next()));
        if (!approved.ok()) {
            throw new IllegalStateException("批准认证失败: " + approved.status() + " " + approved.body());
        }
        if (!"VERIFIED".equals(approved.body().path("status").asText())) {
            throw new IllegalStateException("批准后状态不是 VERIFIED: " + approved.body());
        }
        return verificationId;
    }

    // ------------------------------------------------------------------ TOTP 客户端（台架自带）

    /** 一次性口令发放器：服务侧按时间步 CAS 记账，同一步的码只能用一次，所以每次取都前进一格。 */
    protected static final class TotpCodes {

        private static final long STEP_SECONDS = 30;
        private static final long CLOCK_TOLERANCE_STEPS = 1;

        private final byte[] secret;
        private long nextStep;

        TotpCodes(String base32Secret) {
            this.secret = base32Decode(base32Secret);
        }

        /** 下一个可用码。服务端容许当前步前后各一步，使用当前步可降低请求跨过边界后过期的概率。 */
        String next() {
            return codeAt(0);
        }

        /**
         * 取"相对可用窗口偏移 {@code offset} 步"的码（offset=0 即下一个未用过的可用码）。
         * 用来构造一个**必然无效**的口令（{@link #unusableCode()}），而不是猜一个数字撞窗口。
         */
        String codeAt(int offset) {
            long current = Math.floorDiv(System.currentTimeMillis() / 1000L, STEP_SECONDS);
            long step = Math.max(nextStep, current) + offset;
            if (offset != 0) {
                // 只借窗口内的另两格做"负例"，不推进发放器的高水位，否则会把正例的可用步吃掉。
                return totp(secret, step);
            }
            if (step > current + CLOCK_TOLERANCE_STEPS) {
                long deadline = System.currentTimeMillis() + (STEP_SECONDS + 5) * 1000L;
                while (Math.floorDiv(System.currentTimeMillis() / 1000L, STEP_SECONDS) < step - CLOCK_TOLERANCE_STEPS) {
                    if (System.currentTimeMillis() > deadline) {
                        throw new IllegalStateException("等待 TOTP 时间步 " + step + " 超时（墙钟异常？）");
                    }
                    try {
                        Thread.sleep(200);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("等待 TOTP 时间步被中断", ex);
                    }
                }
            }
            nextStep = step + 1;
            return totp(secret, step);
        }

        /**
         * 一个确定通不过的码：偏移 +5 步落在 ±1 容差之外。
         * 比"随手写死 000000"可靠——后者有百万分之一的概率正好撞进当前窗口，那是一条会偶发红用例。
         */
        String unusableCode() {
            return codeAt(5);
        }
    }

    /** RFC 6238 派生码（HMAC-SHA1 / 30 秒 / 6 位）：与常见认证器应用同参数，故意另写一份。 */
    private static String totp(byte[] secret, long step) {
        byte[] counter = new byte[8];
        for (int i = 7; i >= 0; i--) {
            counter[i] = (byte) (step & 0xFF);
            step >>>= 8;
        }
        byte[] hash;
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA1");
            mac.init(new javax.crypto.spec.SecretKeySpec(secret, "HmacSHA1"));
            hash = mac.doFinal(counter);
        } catch (java.security.GeneralSecurityException ex) {
            throw new IllegalStateException("台架算 TOTP 失败", ex);
        }
        int offset = hash[hash.length - 1] & 0x0F;
        int binary = ((hash[offset] & 0x7F) << 24) | ((hash[offset + 1] & 0xFF) << 16)
                | ((hash[offset + 2] & 0xFF) << 8) | (hash[offset + 3] & 0xFF);
        return String.format(java.util.Locale.ROOT, "%06d", binary % 1_000_000);
    }

    private static final String BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    /** RFC 4648 Base32 解码（provisioning URI 里的密钥就是这形状）。 */
    private static byte[] base32Decode(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalStateException("Base32 串为空，provisioning URI 形状与预期不符");
        }
        int buffer = 0;
        int bits = 0;
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        for (char c : text.trim().toUpperCase(java.util.Locale.ROOT).toCharArray()) {
            if (c == '=') {
                break;
            }
            int value = BASE32.indexOf(c);
            if (value < 0) {
                throw new IllegalStateException("Base32 含非法字符 " + c + "（" + text + "）");
            }
            buffer = (buffer << 5) | value;
            bits += 5;
            if (bits >= 8) {
                out.write((buffer >>> (bits - 8)) & 0xFF);
                bits -= 8;
            }
        }
        return out.toByteArray();
    }

    private static String queryParam(String uri, String name) {
        int start = uri.indexOf('?' + name.charAt(0));
        int marker = uri.indexOf("?" + name + "=", start < 0 ? 0 : start);
        if (marker < 0) {
            marker = uri.indexOf("&" + name + "=");
        }
        if (marker < 0) {
            throw new IllegalStateException("URI 里没有参数 " + name + ": " + uri);
        }
        int from = marker + name.length() + 2;
        int end = uri.indexOf('&', from);
        return end < 0 ? uri.substring(from) : uri.substring(from, end);
    }
}
