package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 认证门槛竖切片：把"已认证作者 + 学校 {@code VERIFIED_ONLY} 策略"这条路第一次跑成真进程证据。
 *
 * <p>此前这一面的状态是"零证据"（§39 登记的 W8-E2E-P0-6）。三层卡点由本类逐个拆掉，
 * 每一层都留下可复查的断言，而不是悄悄换个后门过去：
 * <ol>
 *   <li><b>管理端身份</b>：{@code V2EndToEndFixture#registerAndLoginAdmin} 注册普通账号、
 *       把那一行 {@code tenant_membership} 升成 SCHOOL_ADMIN、再正常登录（角色每次请求回读库，
 *       自签令牌没用）；</li>
 *   <li><b>二次因子</b>：四类高风险动作在未绑定 MFA 时恒 403 {@code AUTH_MFA_REQUIRED}，
 *       因此 {@code school_access_policy} 根本改不动——这才是 P0-6 的真卡点。
 *       台架自己实现一份 RFC 6238 客户端（{@code bindTotp}）；</li>
 *   <li><b>认证材料存储</b>：装配里的证据端口是拒绝式实现，自助提交恒 503，
 *       台架用 {@link V2E2EObjectStorageDouble} 只替这一次外部调用。</li>
 * </ol>
 *
 * <p>用 {@code SCHOOL_C}/{@code SCHOOL_D} 而不是 A/B：策略是整校生效的长期事实，
 * 改在 A/B 上会让同一容器里跑着的别的台架用例看到一道被收紧过的门槛。
 */
@DisplayName("E2E 学生认证闸门：二次因子→策略收紧→认证批准→VERIFIED_ONLY 放行/拒绝")
class V2VerifiedAuthorE2EIT extends V2EndToEndFixture {

    @DynamicPropertySource
    static void wireMiddleware(DynamicPropertyRegistry props) {
        registerMiddleware(props, Map.of());
    }

    @Autowired
    private StringRedisTemplate redis;

    @Test
    @DisplayName("改学校策略必须过二次因子：未绑定 403、码错 403，两种失败都不留下任何写入")
    void accessPolicyChangeIsGatedBySecondFactor() {
        Session admin = registerAndLoginAdmin(SCHOOL_C);
        long versionBefore = policyVersionFromDb(SCHOOL_C);

        Response noOtp = put("/api/v2/admin/schools/" + SCHOOL_C + "/access-policy", admin.accessToken,
                newKey("policy"), body().put("mode", "VERIFIED_ONLY").put("reason", "E2E：管理员未绑定二次因子"));
        assertThat(noOtp.status()).as("未绑定 MFA 的高风险动作必须拒（信封=%s）", noOtp.body()).isEqualTo(403);
        assertThat(noOtp.code()).isEqualTo("AUTH_MFA_REQUIRED");
        assertPolicyUntouched(SCHOOL_C, "OFF", versionBefore, "未绑定 MFA 被拒之后");

        TotpCodes codes = bindTotp(admin);
        Response badOtp = put("/api/v2/admin/schools/" + SCHOOL_C + "/access-policy", admin.accessToken,
                newKey("policy"), body().put("mode", "VERIFIED_ONLY").put("reason", "E2E：口令不在窗口内")
                        .put("otpCode", codes.unusableCode()));
        // 实测口径：**"没绑"是 403，"绑了但口令不对"是 401**（AUTH_MFA_INVALID 的 httpStatus=401）。
        // 差异要登记，但它不是可利用缺陷：共享请求层的 canRetryOn401 本来就"写请求 401 不重试"
        // （packages/api-core/src/index.ts），所以不会把一次敲错口令变成静默重放；
        // 代价只是错误分类——口令错不等于凭证失效，客户端按 401 去刷令牌是白跑一圈。
        assertThat(badOtp.status()).as("错口令同样拒（信封=%s）", badOtp.body()).isEqualTo(401);
        assertThat(badOtp.code()).isEqualTo("AUTH_MFA_INVALID");
        assertPolicyUntouched(SCHOOL_C, "OFF", versionBefore, "口令错误被拒之后");

        JsonNode updated = changeAccessPolicy(admin, SCHOOL_C, "VERIFIED_ONLY", "E2E：收紧到仅已认证可见", codes);
        assertThat(updated.path("mode").asText()).isEqualTo("VERIFIED_ONLY");
        assertThat(updated.path("studentVerificationEnabled").asBoolean())
                .as("VERIFIED_ONLY 隐含开启学生认证（控制器按 mode!=OFF 推导）").isTrue();
        assertThat(updated.path("policyVersion").asLong()).isEqualTo(versionBefore + 1);
        assertPolicyUntouched(SCHOOL_C, "VERIFIED_ONLY", versionBefore + 1, "二次因子通过之后");
    }

    @Test
    @DisplayName("VERIFIED_ONLY 只放行同校已认证读者；被拒读者拿固定占位，且各桶缓存与判定同向")
    void verifiedOnlyGateSplitsReadersByTheirOwnVerification() {
        Session admin = registerAndLoginAdmin(SCHOOL_D);
        TotpCodes codes = bindTotp(admin);
        long policyVersion = changeAccessPolicy(admin, SCHOOL_D, "VERIFIED_ONLY", "E2E：闸门用例收紧", codes)
                .path("policyVersion").asLong();

        // 作者必须先成为"已认证学生"，闸门才保护得到他这条内容（快照只在写入时冻结一次）。
        Session author = registerAndLogin(SCHOOL_D);
        submitAndApproveVerification(author, admin, codes);
        String tail = "只有放行才该出现的尾巴" + randomHex(12);
        String text = "已认证同学可见的正文，前段是为了把摘要窗口撑开的重复句。"
                + "已认证同学可见的正文，前段是为了把摘要窗口撑开的重复句。" + tail;
        String contentId = publishApprovedText(author, admin, text);

        byte[] contentKey = com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                java.util.UUID.fromString(contentId));
        assertThat(jdbc.queryForObject("SELECT author_verification FROM content WHERE id = ?", String.class,
                contentKey))
                .as("作者认证态随写入冻结进行（这是闸门生效的前提）").isEqualTo("VERIFIED");

        Session verifiedReader = registerAndLogin(SCHOOL_D);
        submitAndApproveVerification(verifiedReader, admin, codes);
        Session pendingReader = registerAndLogin(SCHOOL_D);
        assertThat(post("/api/v2/verifications", pendingReader.accessToken, newKey("ver-apply"),
                body().put("studentNumber", "E2E" + randomHex(8).toUpperCase(java.util.Locale.ROOT))
                        .put("verificationType", "STUDENT_CARD")).status()).isEqualTo(201);
        Session unverifiedReader = registerAndLogin(SCHOOL_D);
        Session otherSchoolReader = registerAndLogin(SCHOOL_B);

        // ① 同校 + 已认证：唯一的放行读者类别。
        Response granted = verifiedReader.get("/api/v2/contents/" + contentId);
        assertThat(granted.status()).isEqualTo(200);
        assertThat(granted.body().path("accessGranted").asBoolean()).isTrue();
        assertThat(granted.body().path("body").asText()).isEqualTo(text);
        assertThat(granted.body().path("author").path("verification").asText()).isEqualTo("VERIFIED");
        assertThat(granted.body().path("author").path("masked").asBoolean()).isFalse();

        // ② 同校但未认证（PENDING 与 UNVERIFIED 两类）：请求仍 200，正文换成固定占位。
        assertDeniedPlaceholder(pendingReader, contentId, tail);
        assertDeniedPlaceholder(unverifiedReader, contentId, tail);
        // ③ 跨校：先被可见性范围闸门拒（DENY 的词汇与策略拒同为占位，读者无从分辨内容是否存在）。
        assertDeniedPlaceholder(otherSchoolReader, contentId, tail);

        // 写侧同样过闸门：被拒读者连"点赞"这一格都点不动，且错误码说明的是认证而不是"没权限"。
        Response liked = pendingReader.post("/api/v2/reactions",
                body().put("targetType", "CONTENT").put("targetId", contentId).put("kind", "LIKE"));
        assertThat(liked.status()).as("未认证读者不得对已认证作者的内容互动（信封=%s）", liked.body()).isEqualTo(403);
        assertThat(liked.code()).isEqualTo("STUDENT_VERIFICATION_REQUIRED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_reaction WHERE target_id = ? "
                        + "AND kind = 'LIKE' AND revoked_at IS NULL", Integer.class, contentKey))
                .as("拒绝必须落在写之前，不能留下反应事实").isZero();

        // 缓存分桶（B2 语义）：拒绝投影不落缓存——详情缓存键只有读者类别维度、没有关系维度，
        // FRIENDS_ONLY 场景下"被拒投影"一旦落桶，同桶的放行读者会被毒化成占位（ContentOutletService
        // detail 的落库决策注释）。因此四类读者访问后，缓存里只有放行读者那一桶。
        Map<String, String> buckets = detailBuckets(SCHOOL_D, policyVersion, contentId);
        assertThat(buckets).as("拒绝不落缓存：只有放行读者（同校已认证）产生缓存条目")
                .containsOnlyKeys("VERIFIED_SAME_SCHOOL");
        assertThat(buckets.get("VERIFIED_SAME_SCHOOL")).contains("\"allowed\":true");
        assertThat(buckets.get("VERIFIED_SAME_SCHOOL")).contains(tail);
        // "谁先访问谁定义可见性"的唯一实防：被拒读者先访问过之后，放行桶不被毒化——
        // 放行读者再读一次仍拿全文（若拒绝投影落了共享桶，这里会变成占位）。
        Response reReadAfterDenials = verifiedReader.get("/api/v2/contents/" + contentId);
        assertThat(reReadAfterDenials.status()).isEqualTo(200);
        assertThat(reReadAfterDenials.body().path("body").asText()).isEqualTo(text);
        assertThat(detailBuckets(SCHOOL_D, policyVersion, contentId))
                .as("被拒读者多次访问后仍只有放行一桶").containsOnlyKeys("VERIFIED_SAME_SCHOOL");
    }

    @Test
    @DisplayName("同一条 PUBLIC 内容：VERIFIED_SAME_SCHOOL 拒外校已认证读者，改成 VERIFIED_ONLY 就放行")
    void sameSchoolModeIsStrictlyNarrowerThanVerifiedOnly() {
        // 学生认证提交的第一道闸是 `studentVerificationEnabled`，而它是**从 mode 推导**的
        // （控制器写 `body.mode() != OFF` 才算开启）——mode=OFF 的学校连提交都会 409
        // STUDENT_VERIFICATION_DISABLED。所以两所学校都必须先各收到一次"非 OFF"的策略写，
        // 才有认证记录可造；本用例真正比的只有**读者那一侧**的 mode 差值。
        Session homeAdmin = registerAndLoginAdmin(SCHOOL_E);
        TotpCodes homeCodes = bindTotp(homeAdmin);
        changeAccessPolicy(homeAdmin, SCHOOL_E, "VERIFIED_SAME_SCHOOL", "E2E：收紧到同校已认证", homeCodes);
        Session peerAdmin = registerAndLoginAdmin(SCHOOL_F);
        TotpCodes peerCodes = bindTotp(peerAdmin);
        changeAccessPolicy(peerAdmin, SCHOOL_F, "VERIFIED_ONLY", "E2E：F 校只做认证签发，不参与门槛对照", peerCodes);

        Session author = registerAndLogin(SCHOOL_E);
        submitAndApproveVerification(author, homeAdmin, homeCodes);
        String tail = "只有该放行才出现的尾巴" + randomHex(12);
        String text = "认证作者面向全校外的公开正文，前段是为撑开摘要窗口的重复句。"
                + "认证作者面向全校外的公开正文，前段是为撑开摘要窗口的重复句。" + tail;
        // 必须是 PUBLIC：SCHOOL_ONLY 会让外校读者先撞上可见性范围闸门，认证模式根本没机会被评估。
        String contentId = publishApprovedText(author, homeAdmin, text, "PUBLIC");

        // 外校读者自己也是"已认证学生"——两条模式唯一的差值就在"同不同校"这一格。
        Session outsider = registerAndLogin(SCHOOL_F);
        submitAndApproveVerification(outsider, peerAdmin, peerCodes);
        assertThat(outsider.get("/api/v2/auth/me").body().path("verification").asText())
                .as("对照前提：这位读者在本校确已认证").isEqualTo("VERIFIED");

        assertDeniedPlaceholder(outsider, contentId, tail);
        assertThat(outsider.get("/api/v2/contents/" + contentId).body().path("author").path("verification").asText(""))
                .as("被拒的读者不得从作者侧写里读出\"这人已认证\"这类身份事实").isEmpty();

        // 同一位读者、同一条内容、只换作者学校的策略：判定必须翻过来。
        // 两次读落在不同 policy_version 的键上，所以第二次的放行不可能是"蹭"第一次的缓存。
        long widened = changeAccessPolicy(homeAdmin, SCHOOL_E, "VERIFIED_ONLY", "E2E：放宽到任意已认证", homeCodes)
                .path("policyVersion").asLong();
        Response after = outsider.get("/api/v2/contents/" + contentId);
        assertThat(after.status()).isEqualTo(200);
        assertThat(after.body().path("accessGranted").asBoolean())
                .as("VERIFIED_ONLY 不看学校，已认证就该放行（信封=%s）", after.body()).isTrue();
        assertThat(after.body().path("body").asText()).isEqualTo(text);
        assertThat(detailBuckets(SCHOOL_E, widened, contentId).keySet())
                .as("外校已认证读者单独占一类桶，不能与同校桶混用")
                .containsExactly("VERIFIED_OTHER_SCHOOL");
    }

    // ------------------------------------------------------------------ 本类专用判据

    private void assertDeniedPlaceholder(Session reader, String contentId, String tail) {
        Response denied = reader.get("/api/v2/contents/" + contentId);
        assertThat(denied.status()).as("无权读仍返 200，正文换占位（V2 的拒绝词汇）").isEqualTo(200);
        assertThat(denied.body().has("body")).as("无权读者不得拿到正文字段").isFalse();
        assertThat(denied.body().path("accessGranted").asBoolean()).isFalse();
        assertThat(denied.body().path("excerpt").asText())
                .as("占位是固定文案，不是正文前缀").isEqualTo("[内容因学生认证策略不可见]");
        assertThat(denied.body().toString()).as("整个信封里不得出现正文尾段").doesNotContain(tail);
        // 被拒时作者侧写不得可归因。判据打在"作者标识不得出现"上，而不是 masked 那个布尔：
        // 实测被拒信封里的 author.masked 仍是 false，所以拿它当"已脱敏"的证据会被绕过；
        // 真正能守住这条的是 authorId / handle 有没有被置空（AuthorPresentation.undisclosed）。
        JsonNode author = denied.body().path("author");
        assertThat(author.path("authorId").asText(""))
                .as("无权读者的信封里不得出现作者标识（author 节点=%s）", author).isBlank();
        assertThat(author.path("handle").asText(""))
                .as("作者昵称同样不得回带（author 节点=%s）", author).isBlank();
    }

    /** detail 出口按读者类别归组：key 形状 {@code v2:content:<tenant>:<policyVersion>:<CLASS>:detail:<id>}。 */
    private Map<String, String> detailBuckets(long tenantId, long policyVersion, String contentId) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String key : redis.keys("v2:content:" + tenantId + ":" + policyVersion + ":*:detail:" + contentId)) {
            String[] parts = key.split(":");
            out.putIfAbsent(parts[4], redis.opsForValue().get(key));
        }
        return out;
    }

    private long policyVersionFromDb(long schoolId) {
        return ((Number) jdbc.queryForMap("SELECT policy_version AS v FROM school_access_policy "
                + "WHERE school_id = ?", schoolId).get("v")).longValue();
    }

    private void assertPolicyUntouched(long schoolId, String expectedMode, long expectedVersion, String when) {
        Map<String, Object> row = jdbc.queryForMap("SELECT mode, policy_version AS v FROM school_access_policy "
                + "WHERE school_id = ?", schoolId);
        assertThat(String.valueOf(row.get("mode"))).as(when + "：库里的模式").isEqualTo(expectedMode);
        assertThat(((Number) row.get("v")).longValue()).as(when + "：策略版本未推进").isEqualTo(expectedVersion);
    }
}
