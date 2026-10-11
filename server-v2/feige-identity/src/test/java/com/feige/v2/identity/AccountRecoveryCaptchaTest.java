package com.feige.v2.identity;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.List;

import com.feige.v2.identity.application.AccountRecoveryService;
import com.feige.v2.identity.application.CaptchaService;
import com.feige.v2.identity.application.SecurityQuestionCatalog;
import com.feige.v2.identity.domain.CaptchaChallenge;
import com.feige.v2.identity.domain.PasswordResetChallenge;
import com.feige.v2.identity.port.CaptchaStore;
import com.feige.v2.identity.port.PasswordResetChallengeStore;
import com.feige.v2.identity.port.SecurityQuestionRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.feige.v2.identity.V2Assertions.assertRejected;

/**
 * 图形验证码与密保找回链路（V71）的领域级回归。
 *
 * <p>两条断言主线：
 * <ol>
 *   <li>验证码的一次性语义——答对作废、答错同样作废、过期作废、并发消费只成功一次；</li>
 *   <li>找回通道的判定顺序——验证码 → 手机号+全名（404 不区分）→ 未登记密保（409 显式）→
 *       答案集合相等 → 预算耗尽作废 → 口令策略 → 旋转 + 撤会话 + 清计数。</li>
 * </ol>
 */
@DisplayName("V71：图形验证码与密保找回")
class AccountRecoveryCaptchaTest {

    private static final String PHONE = "13800001111";
    private static final String FULL_NAME = "同学" + PHONE;
    private static final String CAPTCHA_CODE = "AB7C";

    private final IdentityHarness harness = IdentityHarness.create();
    private final CaptchaStore.InMemory captchaStore = new CaptchaStore.InMemory();
    private final SecurityQuestionRepository.InMemory questionStore = new SecurityQuestionRepository.InMemory();
    private final PasswordResetChallengeStore.InMemory challengeStore = new PasswordResetChallengeStore.InMemory();

    private CaptchaService captcha;
    private AccountRecoveryService recovery;

    @BeforeEach
    void setUp() {
        captcha = new CaptchaService(captchaStore, harness.hasher, harness.verifier, harness.clock,
                new SecureRandom());
        recovery = new AccountRecoveryService(harness.accountStore, harness.credentialStore, questionStore,
                challengeStore, captcha, harness.hasher, harness.verifier, harness.sessionStore,
                harness.loginStateStore, harness.audit, harness.configuration.policy(), harness.clock,
                UnitOfWork.passthrough());
        harness.seedSchool(IdentityHarness.SCHOOL_A);
        harness.register(PHONE, IdentityHarness.SCHOOL_A);
    }

    // ------------------------------------------------------------------ 验证码

    /** 直插一张已知答案的验证码：issue() 的明文按设计不可读回，测试走同一落库路径。 */
    private String seedCaptcha(String code) {
        PublicId id = PublicId.random();
        captchaStore.insert(CaptchaChallenge.issue(id, CaptchaChallenge.PURPOSE_AUTH,
                harness.hasher.hash(code), harness.clock.now(), Duration.ofMinutes(5)));
        return id.value();
    }

    @Test
    @DisplayName("issue：返回 data URL 图片与 300s 有效期，明文不出服务")
    void issueRendersPngDataUrl() {
        CaptchaService.IssuedCaptcha issued = captcha.issue();
        org.assertj.core.api.Assertions.assertThat(issued.captchaId()).isNotBlank();
        org.assertj.core.api.Assertions.assertThat(issued.imagePngDataUrl()).startsWith("data:image/png;base64,");
        org.assertj.core.api.Assertions.assertThat(issued.expiresInSeconds()).isEqualTo(300);
    }

    @Test
    @DisplayName("requireValid：答案归一化（大小写/空白）后通过，且一次尝试即作废")
    void requireValidConsumesTicketOnSuccess() {
        String id = seedCaptcha(CAPTCHA_CODE);
        captcha.requireValid(CaptchaChallenge.PURPOSE_AUTH, id, "  ab7c ");
        assertRejected(ErrorCode.AUTH_CAPTCHA_INVALID,
                () -> captcha.requireValid(CaptchaChallenge.PURPOSE_AUTH, id, CAPTCHA_CODE));
    }

    @Test
    @DisplayName("requireValid：答案错误同样消费掉该码（不给同一码第二次尝试）")
    void requireValidConsumesTicketOnFailure() {
        String id = seedCaptcha(CAPTCHA_CODE);
        assertRejected(ErrorCode.AUTH_CAPTCHA_INVALID,
                () -> captcha.requireValid(CaptchaChallenge.PURPOSE_AUTH, id, "XXXX"));
        // 即使第二次答案正确，码也已作废。
        assertRejected(ErrorCode.AUTH_CAPTCHA_INVALID,
                () -> captcha.requireValid(CaptchaChallenge.PURPOSE_AUTH, id, CAPTCHA_CODE));
    }

    @Test
    @DisplayName("requireValid：过期、用途不符、畸形 ID、空答案一律同一错误")
    void requireValidRejectsEveryInvalidShape() {
        PublicId expired = PublicId.random();
        captchaStore.insert(CaptchaChallenge.issue(expired, CaptchaChallenge.PURPOSE_AUTH,
                harness.hasher.hash(CAPTCHA_CODE), harness.clock.now().minus(Duration.ofMinutes(10)),
                Duration.ofMinutes(5)));
        String purposeless = seedCaptcha(CAPTCHA_CODE);
        assertRejected(ErrorCode.AUTH_CAPTCHA_INVALID,
                () -> captcha.requireValid(CaptchaChallenge.PURPOSE_AUTH, expired.value(), CAPTCHA_CODE));
        assertRejected(ErrorCode.AUTH_CAPTCHA_INVALID,
                () -> captcha.requireValid("OTHER", purposeless, CAPTCHA_CODE));
        assertRejected(ErrorCode.AUTH_CAPTCHA_INVALID,
                () -> captcha.requireValid(CaptchaChallenge.PURPOSE_AUTH, "not-a-public-id", CAPTCHA_CODE));
        assertRejected(ErrorCode.AUTH_CAPTCHA_INVALID,
                () -> captcha.requireValid(CaptchaChallenge.PURPOSE_AUTH, purposeless, "  "));
    }

    // ------------------------------------------------------------------ 登记（登录态）

    private AccountRecoveryService.EnrollCommand enrollOf(String currentPassword,
                                                          String key1, String answer1,
                                                          String key2, String answer2) {
        return new AccountRecoveryService.EnrollCommand(currentPassword, List.of(
                new AccountRecoveryService.Answer(key1, answer1),
                new AccountRecoveryService.Answer(key2, answer2)));
    }

    private void enrollDefault(AccountRecoveryService.Answer... extra) {
        var actor = harness.actorOf(harness.login(PHONE));
        java.util.List<AccountRecoveryService.Answer> answers = new java.util.ArrayList<>(List.of(
                new AccountRecoveryService.Answer("MOTHER_SURNAME", "  Chen "),
                new AccountRecoveryService.Answer("BIRTH_CITY", "HangZhou")));
        answers.addAll(List.of(extra));
        recovery.enroll(actor, harness.trace("enroll"),
                new AccountRecoveryService.EnrollCommand(IdentityHarness.PASSWORD, answers));
    }

    /** 用既有会话的租户上下文登记（不额外开登录会话，撤销数断言才可确定）。 */
    private void enrollAs(com.feige.v2.contracts.tenant.ActiveTenant actor,
                          AccountRecoveryService.Answer... extra) {
        java.util.List<AccountRecoveryService.Answer> answers = new java.util.ArrayList<>(List.of(
                new AccountRecoveryService.Answer("MOTHER_SURNAME", "  Chen "),
                new AccountRecoveryService.Answer("BIRTH_CITY", "HangZhou")));
        answers.addAll(List.of(extra));
        recovery.enroll(actor, harness.trace("enroll"),
                new AccountRecoveryService.EnrollCommand(IdentityHarness.PASSWORD, answers));
    }

    @Test
    @DisplayName("enroll：当前口令正确即整体登记，答案以摘要落库（不可读回）")
    void enrollStoresHashedAnswers() {
        enrollDefault();
        var actor = harness.actorOf(harness.login(PHONE));
        org.assertj.core.api.Assertions.assertThat(recovery.enrolledKeys(actor))
                .containsExactly("MOTHER_SURNAME", "BIRTH_CITY");
        org.assertj.core.api.Assertions.assertThat(questionStore.findByAccount(actor.actorId()))
                .allSatisfy(row -> org.assertj.core.api.Assertions.assertThat(row.answerHash())
                        .isNotBlank()
                        .isNotIn("chen", "hangzhou"));
    }

    @Test
    @DisplayName("enroll：再次登记是整体替换，旧题目集被覆盖")
    void enrollReplacesPreviousSet() {
        enrollDefault();
        enrollDefault(new AccountRecoveryService.Answer("FIRST_PET", "Mochi"));
        var actor = harness.actorOf(harness.login(PHONE));
        org.assertj.core.api.Assertions.assertThat(recovery.enrolledKeys(actor))
                .containsExactly("MOTHER_SURNAME", "BIRTH_CITY", "FIRST_PET");
    }

    @Test
    @DisplayName("enroll：当前口令错误 → 401 且计入失败预算")
    void enrollRejectsWrongCurrentPassword() {
        var actor = harness.actorOf(harness.login(PHONE));
        assertRejected(ErrorCode.AUTH_INVALID_CREDENTIALS, () -> recovery.enroll(actor, harness.trace("enroll"),
                enrollOf("Wrong-Pass-1", "MOTHER_SURNAME", "Chen", "BIRTH_CITY", "Hangzhou")));
        org.assertj.core.api.Assertions.assertThat(harness.loginStateStore.findByAccount(actor.actorId()))
                .isPresent();
    }

    @Test
    @DisplayName("enroll：题目键不在目录 / 键重复 / 数量越界 → 400")
    void enrollValidatesCatalogKeysAndSize() {
        var actor = harness.actorOf(harness.login(PHONE));
        assertRejected(ErrorCode.VALIDATION_FAILED, () -> recovery.enroll(actor, harness.trace("enroll"),
                enrollOf(IdentityHarness.PASSWORD, "MADE_UP_KEY", "x", "BIRTH_CITY", "y")));
        assertRejected(ErrorCode.VALIDATION_FAILED, () -> recovery.enroll(actor, harness.trace("enroll"),
                enrollOf(IdentityHarness.PASSWORD, "MOTHER_SURNAME", "x", "MOTHER_SURNAME", "y")));
        assertRejected(ErrorCode.VALIDATION_FAILED, () -> recovery.enroll(actor, harness.trace("enroll"),
                new AccountRecoveryService.EnrollCommand(IdentityHarness.PASSWORD,
                        List.of(new AccountRecoveryService.Answer("MOTHER_SURNAME", "x")))));
    }

    // ------------------------------------------------------------------ 忘记密码：挑战

    private AccountRecoveryService.ResetChallenge challengeDefault() {
        return recovery.challenge(new AccountRecoveryService.ChallengeCommand(PHONE, FULL_NAME,
                seedCaptcha(CAPTCHA_CODE), CAPTCHA_CODE.toLowerCase()), harness.trace("challenge"));
    }

    @Test
    @DisplayName("challenge：手机号+全名+验证码过闸 → 返回登记的全部题目与 15 分钟/5 次预算")
    void challengeReturnsEnrolledQuestions() {
        enrollDefault();
        AccountRecoveryService.ResetChallenge challenge = challengeDefault();
        org.assertj.core.api.Assertions.assertThat(challenge.questions())
                .extracting(SecurityQuestionCatalog.Option::key)
                .containsExactly("MOTHER_SURNAME", "BIRTH_CITY");
        org.assertj.core.api.Assertions.assertThat(challenge.expiresInSeconds()).isEqualTo(900);
        org.assertj.core.api.Assertions.assertThat(challenge.maxAttempts()).isEqualTo(5);
    }

    @Test
    @DisplayName("challenge：验证码不过闸 → 400 AUTH_CAPTCHA_INVALID（姓名/账号完全不被触碰）")
    void challengeRequiresValidCaptcha() {
        enrollDefault();
        assertRejected(ErrorCode.AUTH_CAPTCHA_INVALID,
                () -> recovery.challenge(new AccountRecoveryService.ChallengeCommand(PHONE, FULL_NAME,
                        seedCaptcha(CAPTCHA_CODE), "WRONG"), harness.trace("challenge")));
        org.assertj.core.api.Assertions.assertThat(challengeStore.size()).isZero();
    }

    @Test
    @DisplayName("challenge：账号不存在与姓名不匹配同一 404 文案；未登记密保显式 409")
    void challengeDistinguishesOnlyMissingEnrollment() {
        assertRejected(ErrorCode.RESOURCE_NOT_FOUND, () -> recovery.challenge(
                new AccountRecoveryService.ChallengeCommand("13999999999", FULL_NAME,
                        seedCaptcha(CAPTCHA_CODE), CAPTCHA_CODE), harness.trace("challenge")));
        assertRejected(ErrorCode.RESOURCE_NOT_FOUND, () -> recovery.challenge(
                new AccountRecoveryService.ChallengeCommand(PHONE, "别人", seedCaptcha(CAPTCHA_CODE),
                        CAPTCHA_CODE), harness.trace("challenge")));
        assertRejected(ErrorCode.AUTH_SECURITY_QUESTION_REQUIRED, () -> challengeDefault());
    }

    @Test
    @DisplayName("challenge：被封禁账号与未知账号同一 404（不泄露状态）")
    void challengeHidesBannedAccount() {
        enrollDefault();
        var actor = harness.actorOf(harness.login(PHONE));
        com.feige.v2.identity.domain.Account account = harness.accountStore.findById(actor.actorId())
                .orElseThrow();
        harness.accountStore.update(account.disable(actor.actorId(), "测试封禁", harness.clock.now()),
                account.version());
        assertRejected(ErrorCode.RESOURCE_NOT_FOUND, () -> challengeDefault());
    }

    // ---------------------------------------------------------- 账号级预算（§81.4 第 2 行）

    /**
     * 烧掉一份挑战的 5 次预算（前 4 次退"答案错误"，第 5 次退"挑战失效"）。
     * 逐次点名错误码：如果计数只活在挑战行上，这个 helper 之后重新签发还能拿到第二份 5 次。
     */
    private void burnChallengeBudget() {
        AccountRecoveryService.ResetChallenge challenge = challengeDefault();
        for (int attempt = 1; attempt <= 4; attempt++) {
            assertRejected(ErrorCode.AUTH_SECURITY_ANSWER_MISMATCH,
                    () -> confirmWith(challenge, "wrong", "wrong", "NewPass-2026x"));
        }
        assertRejected(ErrorCode.AUTH_RESET_CHALLENGE_INVALID,
                () -> confirmWith(challenge, "wrong", "wrong", "NewPass-2026x"));
    }

    @Test
    @DisplayName("密保错答计入账号级持久计数：4 次后 failedAttempts=4 且未锁，第 5 次让账号进入锁定期")
    void wrongAnswersCountAgainstTheAccountNotOnlyTheChallenge() {
        enrollDefault();
        var accountId = harness.actorOf(harness.login(PHONE)).actorId();
        AccountRecoveryService.ResetChallenge challenge = challengeDefault();
        for (int attempt = 1; attempt <= 4; attempt++) {
            assertRejected(ErrorCode.AUTH_SECURITY_ANSWER_MISMATCH,
                    () -> confirmWith(challenge, "wrong", "wrong", "NewPass-2026x"));
        }
        var state = harness.loginStateStore.findByAccount(accountId).orElseThrow(
                () -> new AssertionError("密保错答必须计入 principal_login_state——只记挑战内的 5 次，"
                        + "那么重新签发一张就把预算还原了，密保答案等于可以无限猜"));
        org.assertj.core.api.Assertions.assertThat(state.failedAttempts())
                .as("4 次错答应累计在账号上").isEqualTo(4);
        org.assertj.core.api.Assertions.assertThat(state.lockedUntil()).as("未达阈值不得锁定").isNull();

        assertRejected(ErrorCode.AUTH_RESET_CHALLENGE_INVALID,
                () -> confirmWith(challenge, "wrong", "wrong", "NewPass-2026x"));
        org.assertj.core.api.Assertions.assertThat(
                        harness.loginStateStore.findByAccount(accountId).orElseThrow().isLockedAt(harness.clock.now()))
                .as("第 5 次错答与登录错口令同一档：账号进入锁定期").isTrue();
    }

    @Test
    @DisplayName("锁定期内带全新验证码也签不出第二张挑战；期满后立即恢复（守卫不是永久封）")
    void lockedAccountGetsNoFreshChallengeUntilLockExpires() {
        enrollDefault();
        burnChallengeBudget();

        assertRejected(ErrorCode.RESOURCE_NOT_FOUND, this::challengeDefault);

        harness.advance(java.time.Duration.ofMinutes(16));
        org.assertj.core.api.Assertions.assertThat(challengeDefault().questions()).hasSize(2);
    }

    @Test
    @DisplayName("两个入口共用一个桶：登录错口令烧完预算，同样签不出找回挑战")
    void loginFailuresAlsoBlockRecoveryIssue() {
        enrollDefault();
        for (int attempt = 0; attempt < 5; attempt++) {
            harness.loginWithWrongPassword(PHONE);
        }
        assertRejected(ErrorCode.RESOURCE_NOT_FOUND, this::challengeDefault);
    }

    @Test
    @DisplayName("锁定期不构成可对外区分的第二档：与「账号不存在」同错误码、逐字同文案")
    void lockedAccountIsIndistinguishableFromUnknownAccount() {
        enrollDefault();
        burnChallengeBudget();
        Throwable locked = org.assertj.core.api.Assertions.catchThrowable(this::challengeDefault);
        Throwable unknown = org.assertj.core.api.Assertions.catchThrowable(() -> recovery.challenge(
                new AccountRecoveryService.ChallengeCommand("13999999999", FULL_NAME,
                        seedCaptcha(CAPTCHA_CODE), CAPTCHA_CODE), harness.trace("challenge")));

        org.assertj.core.api.Assertions.assertThat(locked)
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        org.assertj.core.api.Assertions.assertThat(locked.getClass()).isEqualTo(unknown.getClass());
        org.assertj.core.api.Assertions.assertThat(((com.feige.v2.kernel.error.V2Exception) locked).errorCode())
                .as("锁定期不能靠错误码枚举出来").isEqualTo(((com.feige.v2.kernel.error.V2Exception) unknown).errorCode());
        org.assertj.core.api.Assertions.assertThat(locked.getMessage())
                .as("锁定期不能靠文案枚举出来").isEqualTo(unknown.getMessage());
    }

    // ------------------------------------------------------------------ 忘记密码：确认重置

    private AccountRecoveryService.ResetResult confirmWith(AccountRecoveryService.ResetChallenge challenge,
                                                           String answer1, String answer2,
                                                           String newPassword) {
        return recovery.confirm(new AccountRecoveryService.ConfirmCommand(challenge.challengeId().value(),
                List.of(new AccountRecoveryService.Answer("MOTHER_SURNAME", answer1),
                        new AccountRecoveryService.Answer("BIRTH_CITY", answer2)),
                newPassword), harness.trace("confirm"));
    }

    @Test
    @DisplayName("confirm：全部答对 → 口令旋转 + 旧口令失效 + 会话撤销 + 挑战消费")
    void confirmRotatesPasswordAndRevokesSessions() {
        var login = harness.login(PHONE);
        enrollAs(harness.actorOf(login));
        AccountRecoveryService.ResetChallenge challenge = challengeDefault();
        AccountRecoveryService.ResetResult result = confirmWith(challenge, "chen", "  hangzhou  ",
                "NewPass-2026x");
        org.assertj.core.api.Assertions.assertThat(result.passwordVersion()).isEqualTo(2);
        org.assertj.core.api.Assertions.assertThat(result.revokedSessions()).isEqualTo(1);
        // 旧口令立刻失效，新口令立即可登录；挑战已被消费不能重放。
        assertRejected(ErrorCode.AUTH_INVALID_CREDENTIALS, () -> harness.services.identity().login(
                new com.feige.v2.identity.application.IdentityApplicationService.LoginCommand(PHONE,
                        IdentityHarness.PASSWORD, harness.deviceOf(PHONE), null), harness.trace("login-old")));
        var relogin = harness.services.identity().login(
                new com.feige.v2.identity.application.IdentityApplicationService.LoginCommand(PHONE,
                        "NewPass-2026x", harness.deviceOf(PHONE), null), harness.trace("login-new"));
        org.assertj.core.api.Assertions.assertThat(relogin.accountId()).isEqualTo(login.accountId());
        assertRejected(ErrorCode.AUTH_RESET_CHALLENGE_INVALID,
                () -> confirmWith(challenge, "chen", "hangzhou", "NewPass-2026x"));
    }

    @Test
    @DisplayName("confirm：答案错误计入预算；第 5 次错误挑战作废，此后即使答对也被拒")
    void confirmBurnsBudgetThenInvalidates() {
        enrollDefault();
        AccountRecoveryService.ResetChallenge challenge = challengeDefault();
        assertRejected(ErrorCode.AUTH_SECURITY_ANSWER_MISMATCH,
                () -> confirmWith(challenge, "wrong", "hangzhou", "NewPass-2026x"));
        assertRejected(ErrorCode.AUTH_SECURITY_ANSWER_MISMATCH,
                () -> confirmWith(challenge, "chen", "wrong", "NewPass-2026x"));
        assertRejected(ErrorCode.AUTH_SECURITY_ANSWER_MISMATCH,
                () -> confirmWith(challenge, "wrong", "wrong", "NewPass-2026x"));
        assertRejected(ErrorCode.AUTH_SECURITY_ANSWER_MISMATCH,
                () -> confirmWith(challenge, "wrong", "wrong", "NewPass-2026x"));
        // 第 5 次：预算耗尽，挑战作废。
        assertRejected(ErrorCode.AUTH_RESET_CHALLENGE_INVALID,
                () -> confirmWith(challenge, "wrong", "wrong", "NewPass-2026x"));
        assertRejected(ErrorCode.AUTH_RESET_CHALLENGE_INVALID,
                () -> confirmWith(challenge, "chen", "hangzhou", "NewPass-2026x"));
    }

    @Test
    @DisplayName("confirm：作答键集合与登记集不相等（少答/多答）按答案错误计")
    void confirmRequiresExactKeySet() {
        enrollDefault();
        AccountRecoveryService.ResetChallenge challenge = challengeDefault();
        assertRejected(ErrorCode.AUTH_SECURITY_ANSWER_MISMATCH, () -> recovery.confirm(
                new AccountRecoveryService.ConfirmCommand(challenge.challengeId().value(),
                        List.of(new AccountRecoveryService.Answer("MOTHER_SURNAME", "chen")),
                        "NewPass-2026x"), harness.trace("confirm")));
        assertRejected(ErrorCode.AUTH_SECURITY_ANSWER_MISMATCH, () -> recovery.confirm(
                new AccountRecoveryService.ConfirmCommand(challenge.challengeId().value(),
                        List.of(new AccountRecoveryService.Answer("MOTHER_SURNAME", "chen"),
                                new AccountRecoveryService.Answer("BIRTH_CITY", "hangzhou"),
                                new AccountRecoveryService.Answer("FIRST_PET", "mochi")),
                        "NewPass-2026x"), harness.trace("confirm")));
    }

    @Test
    @DisplayName("confirm：新口令走与自助改密同一条策略（缺数字拒绝）")
    void confirmAppliesPasswordPolicy() {
        enrollDefault();
        AccountRecoveryService.ResetChallenge challenge = challengeDefault();
        assertRejected(ErrorCode.VALIDATION_FAILED,
                () -> confirmWith(challenge, "chen", "hangzhou", "nodigitpassword"));
    }

    @Test
    @DisplayName("confirm：未知/畸形/过期挑战一律 AUTH_RESET_CHALLENGE_INVALID")
    void confirmRejectsUnknownOrExpiredChallenge() {
        enrollDefault();
        assertRejected(ErrorCode.AUTH_RESET_CHALLENGE_INVALID, () -> recovery.confirm(
                new AccountRecoveryService.ConfirmCommand("not-a-public-id",
                        List.of(new AccountRecoveryService.Answer("MOTHER_SURNAME", "chen"),
                                new AccountRecoveryService.Answer("BIRTH_CITY", "hangzhou")),
                        "NewPass-2026x"), harness.trace("confirm")));
        AccountRecoveryService.ResetChallenge challenge = challengeDefault();
        harness.advance(Duration.ofMinutes(16));
        assertRejected(ErrorCode.AUTH_RESET_CHALLENGE_INVALID, () -> confirmWith(challenge, "chen",
                "hangzhou", "NewPass-2026x"));
    }

    @Test
    @DisplayName("并发 CAS：两个线程同时消费同一验证码，恰好一个成功（真库行级 CAS 的内存等价验证）")
    void concurrentConsumeOnlyOneWins() throws Exception {
        String id = seedCaptcha(CAPTCHA_CODE);
        PublicId captchaId = PublicId.parse(id);
        java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(2);
        java.util.concurrent.atomic.AtomicInteger winners = new java.util.concurrent.atomic.AtomicInteger();
        Runnable contender = () -> {
            ready.countDown();
            try { ready.await(); } catch (InterruptedException ignored) { }
            if (captchaStore.consume(captchaId, harness.clock.now())) {
                winners.incrementAndGet();
            }
        };
        var t1 = new Thread(contender);
        var t2 = new Thread(contender);
        t1.start(); t2.start();
        t1.join(5000); t2.join(5000);
        org.assertj.core.api.Assertions.assertThat(winners.get()).as("恰好一个线程 CAS 成功").isEqualTo(1);
    }

    @Test
    @DisplayName("purgeExpired：消费行与过期行均被清理，活跃行保留")
    void purgeRemovesConsumedAndExpired() {
        String active = seedCaptcha("AAAA");
        String consumed = seedCaptcha("BBBB");
        captchaStore.consume(PublicId.parse(consumed), harness.clock.now());
        PublicId expired = PublicId.random();
        captchaStore.insert(CaptchaChallenge.issue(expired, CaptchaChallenge.PURPOSE_AUTH,
                harness.hasher.hash("CCCC"), harness.clock.now().minus(Duration.ofMinutes(10)),
                Duration.ofMinutes(5)));
        captchaStore.purgeExpired(harness.clock.now());
        org.assertj.core.api.Assertions.assertThat(captchaStore.find(PublicId.parse(active))).isPresent();
        org.assertj.core.api.Assertions.assertThat(captchaStore.find(PublicId.parse(consumed))).isEmpty();
        org.assertj.core.api.Assertions.assertThat(captchaStore.find(expired)).isEmpty();
    }

}
