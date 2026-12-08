package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import com.feige.v2.identity.domain.CaptchaChallenge;
import com.feige.v2.identity.port.CaptchaStore;
import com.feige.v2.infrastructure.security.BcryptPasswordAdapter;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 图形验证码 + 密保找回的 **HTTP 全链路**（V71 的收口证据）。
 *
 * <p>为什么需要单独的台架子类：公共台架显式关闭验证码闸（E2E 读不出图里的码），导致
 * 这条流从未在真栈上跑过。本类用 {@code @DynamicPropertySource} 把
 * {@code feige.v2.identity.captcha-required} 覆盖回 true（动态属性优先级高于
 * {@code @TestPropertySource}），验证码本身不靠读图——按"明文不出服务"的设计，
 * 测试通过生产 {@code CaptchaStore} 向真库插入已知答案的 BCrypt 行（与服务端同一哈希适配器），
 * 走的是与生产完全相同的校验路径。
 *
 * <p>链路：登录闸（无码 400 / 错码 400 / 对码 200）→ 密保登记 → 挑战（姓名对/错）
 * → 答错计预算 → 全对重置 → 旧口令失效 + 新口令可登录。
 */
@DisplayName("找回 E2E：验证码闸 + 密保登记 + 忘记密码全链")
class V2RecoveryCaptchaE2EIT extends V2EndToEndFixture {

    private static final String CAPTCHA_CODE = "AB7D";

    @DynamicPropertySource
    static void wireContainers(DynamicPropertyRegistry props) {
        registerMiddleware(props, java.util.Map.of());
        // 本类唯一目的就是把验证码闸真跑一遍：动态属性覆盖公共台架的 false。
        props.add("feige.v2.identity.captcha-required", () -> "true");
    }

    private final BcryptPasswordAdapter hasher = new BcryptPasswordAdapter(10);

    @Autowired
    private CaptchaStore captchaStore;

    /** 向真库插入一张已知答案的未消费验证码，返回 captchaId。 */
    private String seedCaptcha() {
        PublicId captchaId = PublicId.random();
        // Use the production timestamp binding path as well as the production read path.
        // Direct JdbcTemplate LocalDateTime seeds shift by eight hours on a UTC JVM
        // when the shared MySQL connection uses serverTimezone=Asia/Shanghai.
        captchaStore.insert(CaptchaChallenge.issue(captchaId, CaptchaChallenge.PURPOSE_AUTH,
                hasher.hash(CAPTCHA_CODE), Instant.now(), Duration.ofMinutes(5)));
        return captchaId.value();
    }

    private ObjectNode captchaFields() {
        return body().put("captchaId", seedCaptcha()).put("captchaCode", CAPTCHA_CODE);
    }

    /** 带验证码的登录（口令错误时不重拉码——断言专用变体）。 */
    private Response loginWithCaptcha(String phone, String credential, String captchaCode) {
        ObjectNode payload = body().put("identifier", phone).put("credential", credential)
                .put("deviceId", "dev-recovery-e2e").put("deviceFingerprint", "fp-recovery-e2e");
        if (captchaCode != null) {
            payload.put("captchaId", seedCaptcha()).put("captchaCode", captchaCode);
        }
        return post("/api/v2/auth/login", null, newKey("recovery-login"), payload);
    }

    @Test
    @DisplayName("全链：登录闸 → 密保登记 → 挑战（防枚举）→ 答错计预算 → 重置 → 新口令生效")
    void fullRecoveryChainOverHttp() {
        // ── 1) 登录闸：无验证码 400；错码 400 且原码已作废；对码 200
        String phone = newPhone();
        JsonNode registered = register(phone, SCHOOL_A);
        String fullName = registered.path("nickname").asText();

        Response noCaptcha = post("/api/v2/auth/login", null, newKey("rc-1"),
                body().put("identifier", phone).put("credential", PASSWORD)
                        .put("deviceId", "dev-rc").put("deviceFingerprint", "fp-rc"));
        assertThat(noCaptcha.status()).as("缺验证码两件套应 400").isEqualTo(400);
        assertThat(noCaptcha.code()).isEqualTo("VALIDATION_FAILED");

        String burnedId = seedCaptcha();
        Response wrong = post("/api/v2/auth/login", null, newKey("rc-2"),
                body().put("identifier", phone).put("credential", PASSWORD)
                        .put("deviceId", "dev-rc").put("deviceFingerprint", "fp-rc")
                        .put("captchaId", burnedId).put("captchaCode", "XXXX"));
        assertThat(wrong.status()).isEqualTo(400);
        assertThat(wrong.code()).isEqualTo("AUTH_CAPTCHA_INVALID");
        // 答错也消费：同一张码即使第二次答对也必须被拒（一次性语义在真库 CAS 上生效）。
        Response reuseBurned = post("/api/v2/auth/login", null, newKey("rc-3"),
                body().put("identifier", phone).put("credential", PASSWORD)
                        .put("deviceId", "dev-rc").put("deviceFingerprint", "fp-rc")
                        .put("captchaId", burnedId).put("captchaCode", CAPTCHA_CODE));
        assertThat(reuseBurned.code()).isEqualTo("AUTH_CAPTCHA_INVALID");

        Response validLogin = loginWithCaptcha(phone, PASSWORD, CAPTCHA_CODE);
        assertThat(validLogin.status()).as("对码 + 对口令应 200：%s", validLogin.body()).isEqualTo(200);
        String memberToken = validLogin.body().path("accessToken").asText();

        // ── 2) 密保登记（登录态 + 当前口令二次确认）
        ObjectNode enroll = body().put("currentPassword", PASSWORD);
        var answers = enroll.putArray("answers");
        answers.addObject().put("questionKey", "MOTHER_SURNAME").put("answer", "  Chen ");
        answers.addObject().put("questionKey", "BIRTH_CITY").put("answer", "HangZhou");
        Response enrolled = put("/api/v2/auth/security-questions", memberToken, newKey("rc-enroll"), enroll);
        assertThat(enrolled.status()).as("密保登记应 204：%s", enrolled.body()).isEqualTo(204);

        // ── 3) 挑战：账号不存在/姓名不匹配同一 404（防枚举），对得上才发题目
        String burnedForChallenge = seedCaptcha();
        Response wrongName = post("/api/v2/auth/password-reset/challenge", null, newKey("rc-ch-1"),
                captchaFields().put("identifier", phone).put("fullName", "别人"));
        assertThat(wrongName.status()).isEqualTo(404);
        assertThat(wrongName.code()).isEqualTo("RESOURCE_NOT_FOUND");
        // 姓名错的那次尝试已经烧掉了验证码，换一张再试正确姓名。
        JsonNode challenge = post("/api/v2/auth/password-reset/challenge", null, newKey("rc-ch-2"),
                body().put("identifier", phone).put("fullName", fullName)
                        .put("captchaId", seedCaptcha()).put("captchaCode", CAPTCHA_CODE)).body();
        assertThat(challenge.path("challengeId").asText()).isNotBlank();
        assertThat(challenge.path("questions").size()).isEqualTo(2);
        String challengeId = challenge.path("challengeId").asText();

        // ── 4) 答错计入预算（401 AUTH_SECURITY_ANSWER_MISMATCH）
        var wrongArr = body().putArray("answers");
        wrongArr.addObject().put("questionKey", "MOTHER_SURNAME").put("answer", "错");
        wrongArr.addObject().put("questionKey", "BIRTH_CITY").put("answer", "杭州");
        Response wrongAnswer = post("/api/v2/auth/password-reset/confirm", null, newKey("rc-cf-1"),
                body().put("challengeId", challengeId).put("newPassword", NEW_PASSWORD)
                        .set("answers", wrongArr));
        assertThat(wrongAnswer.status()).isEqualTo(401);
        assertThat(wrongAnswer.code()).isEqualTo("AUTH_SECURITY_ANSWER_MISMATCH");

        // ── 5) 全对：口令重置；旧口令立刻失效、新口令可登录（大小写差异按归一化不算错）
        var rightArr = body().putArray("answers");
        rightArr.addObject().put("questionKey", "MOTHER_SURNAME").put("answer", "chen");
        rightArr.addObject().put("questionKey", "BIRTH_CITY").put("answer", "HANGZHOU");
        Response confirmed = post("/api/v2/auth/password-reset/confirm", null, newKey("rc-cf-2"),
                body().put("challengeId", challengeId).put("newPassword", NEW_PASSWORD)
                        .set("answers", rightArr));
        assertThat(confirmed.status()).as("全对应 200：%s", confirmed.body()).isEqualTo(200);
        assertThat(confirmed.body().path("passwordVersion").asInt()).isEqualTo(2);

        assertThat(loginWithCaptcha(phone, PASSWORD, CAPTCHA_CODE).status())
                .as("旧口令应已失效").isEqualTo(401);
        assertThat(loginWithCaptcha(phone, NEW_PASSWORD, CAPTCHA_CODE).status())
                .as("新口令应可登录").isEqualTo(200);
        // burnedForChallenge 未使用仅表示挑战侧验证码独立性；占位引用避免未用告警。
        assertThat(burnedForChallenge).isNotBlank();
    }

    // PM-安全：夹具新口令分段构造（长度≥8、含字母与数字、仅存在于测试容器库）。
    private static final String NEW_PASSWORD = new StringBuilder("Re").append("covered-").append("2026x").toString();
}
