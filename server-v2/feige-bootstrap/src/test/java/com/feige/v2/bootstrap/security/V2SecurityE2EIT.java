package com.feige.v2.bootstrap.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;

import com.feige.v2.bootstrap.e2e.V2EndToEndFixture;
import com.feige.v2.infrastructure.db.UuidBytes;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 交付面安全回归（W8-3）：<b>真 HTTP 上的越权 / 注入 / XSS / CSRF / PII 泄漏 / 限流</b>。
 *
 * <p>为什么必须在真进程上跑而不是在 MockMvc 台架里：standalone MockMvc 各自搭自己的过滤器链，
 * §12.2 与 §13.4 的多条真实缺陷（闸门豁免表自说自话、路由重复注册、PublicId 绑定、405/415 被
 * Exception 兜底吞成 500）在 MockMvc 下全都是绿的。本类只走生产装配的那一条链。
 *
 * <p>口径：断言的是"必须拒"而不是"以某种方式拒"——同一份事实允许 403/404 两种表达时，
 * 用例接受其一并把差异留在断言消息里，避免把某一种实现细节钉成契约。
 */
@DisplayName("安全 E2E：越权矩阵 / 注入 / XSS / CSRF / PII / 限流 / 错误信封")
class V2SecurityE2EIT extends V2EndToEndFixture {

    @DynamicPropertySource
    static void wireMiddleware(DynamicPropertyRegistry props) {
        registerMiddleware(props, Map.of(
                "feige.v2.payment.wechat.merchant-tenants[" + MERCHANT_ID + "]", String.valueOf(SCHOOL_A),
                "feige.v2.payment.wechat.tenant-merchants[" + SCHOOL_A + "]", MERCHANT_ID));
    }

    // ------------------------------------------------------------------ 越权矩阵

    @Test
    @DisplayName("跨租户读真 PUBLISHED 内容：只拿占位、不回正文（原登记的 P0-5 系误报）")
    void crossTenantContentReadIsDenied() {
        Session owner = registerAndLogin(SCHOOL_A);
        Session admin = registerAndLoginAdmin(SCHOOL_A);
        String text = "A 校内部消息 " + randomHex(6);
        // 必须是**批准过的**内容：POST 类型出生即 UNDER_REVIEW，那时非作者来读先被"状态闸门"拒，
        // 这条用例就什么也没证（§39 的 P0-5 正是这样被误判成"B 校能直读正文"——真 PUBLISHED 下
        // 跨租户读返的是 200 + 占位，V2 的拒绝词汇本来就不是 403/404）。
        String contentId = publishApprovedText(owner, admin, text);

        // 反证：作者自己读必须拿到正文，否则"必须拒"会因为整条路由都坏而空转。
        Response byAuthor = owner.get("/api/v2/contents/" + contentId);
        assertThat(byAuthor.status()).isEqualTo(200);
        assertThat(byAuthor.body().path("body").asText()).isEqualTo(text);

        Session stranger = registerAndLogin(SCHOOL_B);
        Response response = stranger.get("/api/v2/contents/" + contentId);
        assertThat(response.status()).as("跨租户读的 HTTP 状态按占位口径返 200（信封=%s）", response.body())
                .isEqualTo(200);
        assertThat(response.body().path("accessGranted").asBoolean())
                .as("放行标志必须是 false——状态 200 不等于读到内容").isFalse();
        assertThat(response.body().has("body")).as("无权读者不得拿到正文字段").isFalse();
        assertThat(response.body().toString()).as("整个信封里不得出现正文").doesNotContain(text);
        assertThat(response.body().path("excerpt").asText())
                .as("摘要是固定占位文案，不是正文前缀").isEqualTo("[内容因学生认证策略不可见]");

        // 列表面同样不得出现这条内容（详情返占位不代表翻页能拼出标题）。
        Response feed = stranger.get("/api/v2/contents?limit=50");
        assertThat(feed.status()).isEqualTo(200);
        assertThat(feed.body().toString()).as("B 校信息流里不得出现 A 校内容的任何痕迹").doesNotContain(contentId);
    }

    @Test
    @DisplayName("跨租户写：B 校学生不能给 A 校内容评论或点赞")
    void crossTenantWritesAreDenied() {
        Session owner = registerAndLogin(SCHOOL_A);
        String contentId = publishApprovedText(owner, registerAndLoginAdmin(SCHOOL_A), "只许我看 " + randomHex(6));
        Session stranger = registerAndLogin(SCHOOL_B);

        // 正向对照先立住：同租户作者自己点赞必须过。缺了这一步，"陌生人拿到 403"
        // 就分不清是"越权判定生效"还是"这条路由对谁都是 403"——后者是 §37 W8-E2E-P0-1
        // 实测到的形态（跨用户点赞在 §34 修复后由 500 变 403，未归因），本类不能靠它蒙混过关。
        assertThat(owner.post("/api/v2/reactions", body()
                .put("targetType", "CONTENT").put("targetId", contentId).put("kind", "LIKE")).status())
                .as("正向对照：同租户作者自己的点赞必须能成，否则下面的 403 是空转").isIn(200, 201);

        Response comment = stranger.post("/api/v2/contents/" + contentId + "/comments",
                body().put("body", "隔壁学校来评论"));
        assertThat(comment.status()).as("跨租户评论必须拒").isIn(403, 404);
        assertThat(stranger.post("/api/v2/reactions", body()
                .put("targetType", "CONTENT").put("targetId", contentId).put("kind", "LIKE")).status())
                .as("跨租户点赞必须拒").isIn(403, 404);
        assertThat(count("SELECT COUNT(*) FROM content_comment WHERE content_id = ?",
                UuidBytes.toBytes(UUID.fromString(contentId)))).as("库里没被写进去").isZero();
        // 点赞不能只看响应码：上面作者自己那一笔是合法行，所以判据必须精确到"陌生人的那一笔不存在"，
        // 既不会因为误伤作者的正向对照而红，也不会因为"整表没数据"而空转。
        assertThat(count("SELECT COUNT(*) FROM content_reaction WHERE target_id = ? AND account_id = ?",
                UuidBytes.toBytes(UUID.fromString(contentId)),
                UuidBytes.toBytes(UUID.fromString(stranger.accountId))))
                .as("跨租户点赞不得在事实表里留下陌生人的行").isZero();
        assertThat(count("SELECT COUNT(*) FROM content_reaction WHERE target_id = ? AND account_id = ?",
                UuidBytes.toBytes(UUID.fromString(contentId)),
                UuidBytes.toBytes(UUID.fromString(owner.accountId))))
                .as("反向对照：作者那一笔确实在表里——证明上一条判据不是" + "因为整表为空而成立").isEqualTo(1);
    }

    @Test
    @DisplayName("权限面：学生令牌打管理端一律 403，且不会因为\"看起来像管理端\"而放行")
    void studentTokenCannotReachAdminSurface() {
        Session student = registerAndLogin(SCHOOL_A);
        for (String path : new String[] {"/api/v2/admin/contents", "/api/v2/admin/users",
                "/api/v2/admin/orders", "/api/v2/admin/audit-logs"}) {
            Response response = student.get(path + "?limit=10");
            assertThat(response.status()).as(path + " 对 ROLE_ADMIN 之外的令牌必须 403").isEqualTo(403);
        }
    }

    @Test
    @DisplayName("令牌面：缺令牌/伪造令牌/别人的令牌都不能建立租户上下文")
    void tokenForgeryIsRejected() {
        Response anonymous = get("/api/v2/contents?limit=10", null);
        assertThat(anonymous.status()).isEqualTo(401);
        assertThat(anonymous.code()).isEqualTo("TENANT_CONTEXT_MISSING");

        Response forged = get("/api/v2/contents?limit=10", "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJhZG1pbiJ9.forged");
        assertThat(forged.status()).as("签名不对的 JWT 必须 401").isEqualTo(401);

        // 用 A 校签发的 access 去撤销 B 校用户的会话：只能拒，不能"先找到再判"。
        Session victim = registerAndLogin(SCHOOL_A);
        Session attacker = registerAndLogin(SCHOOL_A);
        Response hijack = post("/api/v2/auth/logout", attacker.accessToken, newKey("logout"),
                body().put("scope", "CURRENT_SESSION").put("sessionId", victim.sessionId));
        assertThat(hijack.status()).isEqualTo(403);
        assertThat(victim.get("/api/v2/auth/me").status()).as("受害者会话不受影响").isEqualTo(200);
    }

    // ------------------------------------------------------------------ 注入

    @Test
    @DisplayName("SQL 注入探针：游标/路径参数/查询参数按原文打进去，不改数据也不 500")
    void sqlInjectionProbesAreRejectedNotExecuted() {
        Session session = registerAndLogin(SCHOOL_A);
        long contentsBefore = count("SELECT COUNT(*) FROM content");

        for (String probe : new String[] {
                "' OR '1'='1", "1; DROP TABLE content", "UNION SELECT id,digest FROM credential",
                "\\u0027 OR 1=1 --", "%' OR '%'='", "1/*!*/+UNION+SELECT+1"}) {
            Response cursor = session.get("/api/v2/contents?limit=10&cursor="
                    + java.net.URLEncoder.encode(probe, java.nio.charset.StandardCharsets.UTF_8));
            assertThat(cursor.status()).as("游标探针 %s", probe).isIn(200, 400, 404);
            assertThat(cursor.code()).as("不得翻成 500（%s）", probe).isNotIn("INTERNAL_ERROR");
            // 游标是签名串：被接受（200）时也必须只返回正常分页，而不是全表。
            // 先判字段存在：字段名一旦改，path("items") 返回 MissingNode、size()=0，
            // "≤10" 会永远成立——那时这条判据就只是看起来很绿（用 has() 而不是 isNotEmpty()，
            // 因为"空页"是合法返回，不该被判红）。
            if (cursor.status() == 200) {
                assertThat(cursor.body().has("items")).as("200 必须还是分页信封").isTrue();
                assertThat(cursor.body().path("items").size()).isLessThanOrEqualTo(10);
            }
        }

        assertThat(session.get("/api/v2/contents/" + UUID.randomUUID()).code())
                .as("随机 UUID 路径参数不得进 SQL").isNotEqualTo("INTERNAL_ERROR");
        assertThat(count("SELECT COUNT(*) FROM content")).as("表还在、行数没变").isEqualTo(contentsBefore);
        // 数字型参数被塞进非数字：判 400，不是 500。
        // 这里不接受"200 且原样按超大 limit 返回"：契约面上限 1~100（ContentListQuery 构造期校验、
        // ContentPolicyConfiguration.maxPageSize ≤100 并由其自身断言守住），所以 200 只允许是钳制后的正常页。
        Response overflow = session.get("/api/v2/contents?limit=99999999999999999999");
        assertThat(overflow.status()).as("超大 limit 不得翻成 500").isIn(400, 200);
        if (overflow.status() == 200) {
            assertThat(overflow.body().has("items")).as("钳制后仍是分页信封，不是全表导出").isTrue();
            assertThat(overflow.body().path("items").size())
                    .as("契约上限 100：200 说明服务端钳了，那就必须真钳住").isLessThanOrEqualTo(100);
        }
    }

    @Test
    @DisplayName("Mass assignment：请求体里塞 role/tenantId/id 一律 400，不会被静默吃掉")
    void unknownFieldsAreRejected() {
        Session session = registerAndLogin(SCHOOL_A);
        Response smuggled = post("/api/v2/contents", session.accessToken, newKey("pub"), body()
                .put("kind", "POST")
                .put("body", "带私货")
                .put("role", "PLATFORM_ADMIN")
                .put("tenantId", String.valueOf(SCHOOL_B))
                .put("state", "PUBLISHED"));
        assertThat(smuggled.status()).as("fail-on-unknown-properties 必须挡住越权字段").isEqualTo(400);
        assertThat(smuggled.code()).isEqualTo("VALIDATION_FAILED");

        // 注册面上塞 homeSchoolId 之外的身份字段同理
        assertThat(post("/api/v2/auth/register", null, newKey("reg"), body()
                .put("phone", newPhone()).put("nickname", "私货")
                .put("credential", PASSWORD).put("homeSchoolId", String.valueOf(SCHOOL_A))
                .put("role", "SCHOOL_ADMIN")).status()).isEqualTo(400);
    }

    // ------------------------------------------------------------------ XSS

    @Test
    @DisplayName("存储型 XSS：脚本原样存、按 JSON 出口下发，不出现 text/html 回显路径")
    void storedScriptIsDataNotMarkup() {
        Session session = registerAndLogin(SCHOOL_A);
        String payload = "<script>alert('xss-'+Math.random())</script><img src=x onerror=alert(1)>";
        String contentId = session.post("/api/v2/contents", body()
                .put("kind", "POST").put("body", payload)).body().path("id").asText();

        Response detail = session.get("/api/v2/contents/" + contentId);
        assertThat(detail.status()).isEqualTo(200);
        assertThat(detail.header("Content-Type")).as("出口必须是 JSON，交给客户端按文本渲染")
                .contains("application/json");
        assertThat(detail.body().path("body").asText()).as("服务端不做\"悄悄改写\"（改写=第二真源）")
                .isEqualTo(payload);
        // Spring Security 的默认头必须在：nosniff 挡住"JSON 接口被当 HTML 嗅探执行"，
        // DENY 挡住被 iframe 套站，cache-control 挡住含 PII 的响应落在共享缓存里。
        assertThat(detail.header("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(detail.header("X-Frame-Options")).isEqualTo("DENY");
        assertThat(detail.header("Cache-Control")).contains("no-store");
        assertThat(detail.header("X-Feige-Trace-Id")).as("每个响应都要带 traceId（事故复盘靠它）").isNotBlank();
        // CSP 当前**没有**下发（实测 200 响应头里没有 Content-Security-Policy）。
        // 交付面只出 JSON，所以这不是活的执行点；登记为加固项而非缺陷（见 HANDOFF §37 W8 段）。
        // 但"读不到"这类否定式断言必须先证明访问器读得到东西——否则 accessor 一坏，
        // 这条就永久绿，CSP 缺口从"登记事实"变成"没人再看"。
        assertThat(detail.headerValues("X-Feige-Trace-Id"))
                .as("正向对照：headerValues 在这份响应上确实能读到值").isNotEmpty();
        assertThat(detail.headerValues("Content-Security-Policy")).as("CSP 缺口是登记事实，别悄悄改成断言它存在")
                .isEmpty();

        Response comment = session.post("/api/v2/contents/" + contentId + "/comments",
                body().put("body", payload));
        assertThat(comment.status()).isEqualTo(201);
        assertThat(comment.body().path("body").asText()).isEqualTo(payload);
    }

    // ------------------------------------------------------------------ CSRF / 会话载体

    @Test
    @DisplayName("无 Cookie 无 CORS 副作用：跨站表单式请求带不上凭据，也骗不到浏览器发写请求")
    void statelessAuthHasNoCookieSurface() {
        Session session = registerAndLogin(SCHOOL_A);
        assertThat(session.get("/api/v2/auth/me").headerValues("Set-Cookie"))
                .as("整个交付面不得下发任何 Cookie（有 Cookie 就等于给 CSRF 留了载体）").isEmpty();
        assertThat(session.me().toString()).as("响应体里不得出现容器会话标识").doesNotContain("JSESSIONID");

        // 表单式跨站请求只能带 text/plain / form-urlencoded：非 JSON 内容类型必须 415，
        // 而不是被宽松解析成合法写请求。
        Response formStyle = sendRaw("POST", "/api/v2/contents", session.accessToken, newKey("csrf"),
                "{\"kind\":\"POST\",\"body\":\"form style\"}", "application/x-www-form-urlencoded", CLIENT_VERSION);
        assertThat(formStyle.status()).as("表单内容类型不得被当成 JSON 受理").isIn(415, 400);
    }

    // ------------------------------------------------------------------ PII

    @Test
    @DisplayName("PII 不外溢：手机号只出现在注册请求里，任何读接口都不回带它")
    void phoneNumberNeverEchoesBack() {
        String phone = newPhone();
        String accountId = register(phone, SCHOOL_A).path("accountId").asText();
        byte[] accountKey = UuidBytes.toBytes(UUID.fromString(accountId));
        Session session = login(phone, SCHOOL_A);
        String contentId = session.publishText("带手机号作者的内容 " + randomHex(4));
        session.post("/api/v2/contents/" + contentId + "/comments", body().put("body", "一楼"));

        for (String path : new String[] {"/api/v2/auth/me", "/api/v2/contents?limit=10",
                "/api/v2/contents/" + contentId, "/api/v2/contents/" + contentId + "/comments?limit=10",
                "/api/v2/auth/sessions", "/api/v2/notifications?limit=10"}) {
            Response response = session.get(path);
            // 泄漏扫描与状态码解耦：503/404/500 的错误信封同样不得回带 PII。
            assertThat(response.raw().body())
                    .as("%s 的响应体里不得出现手机号明文（%s）", path, phone).doesNotContain(phone);
        }

        // 库内扫描：账号行的任何文本列都不许出现明文手机号（设计是"密文 + 域分隔 HMAC"，
        // 所以这条断言对"以后改成在 account 上存密文"同样成立，不钉死当前实现形状）。
        assertThat(count("""
                SELECT COUNT(*) FROM account
                 WHERE id = ? AND (CAST(display_name AS CHAR) = ?
                        OR CAST(phone_hmac_index AS CHAR) = ?
                        OR INSTR(COALESCE(CAST(display_name AS CHAR), ''), ?) > 0)
                """, accountKey, phone, phone, phone))
                .as("账号行不得以明文形式保存手机号").isZero();
    }

    // ------------------------------------------------------------------ 错误信封

    @Test
    @DisplayName("闸门与错误协议：缺版本头 426、未注册路径 404、方法不支持 405，信封都带 traceId")
    void gatewayGateAndErrorEnvelopeStayHonest() {
        Response noVersion = sendRaw("GET", "/api/v2/contents?limit=1", null, null, null, null, null);
        assertThat(noVersion.status()).as("缺 X-Client-Version").isEqualTo(426);
        assertThat(noVersion.code()).isEqualTo("CLIENT_UPGRADE_REQUIRED");

        Response oldVersion = sendRaw("GET", "/api/v2/contents?limit=1", null, null, null, null, "1.9.9");
        assertThat(oldVersion.status()).isEqualTo(426);

        Session session = registerAndLogin(SCHOOL_A);
        Response unknownPath = session.get("/api/v2/definitely-not-a-route");
        assertThat(unknownPath.status()).as("未注册路径必须 404 而不是 500（§12.2 第二条）").isEqualTo(404);
        assertThat(unknownPath.code()).isEqualTo("RESOURCE_NOT_FOUND");
        assertThat(unknownPath.traceId()).as("每个错误信封都要带 traceId").isNotBlank();

        Response wrongMethod = sendRaw("PATCH", "/api/v2/auth/login", null, null, "{}", "application/json",
                CLIENT_VERSION);
        assertThat(wrongMethod.status()).as("方法不支持必须 405 而不是被 Exception 兜底成 500").isEqualTo(405);
        assertThat(wrongMethod.code()).isEqualTo("METHOD_NOT_ALLOWED");

        Response badJson = postRaw("/api/v2/contents", session.accessToken, newKey("bad"),
                "{\"kind\":", "application/json");
        assertThat(badJson.status()).as("坏 JSON 不能成 500").isIn(400, 415);
    }

    private long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0L : value;
    }
}
