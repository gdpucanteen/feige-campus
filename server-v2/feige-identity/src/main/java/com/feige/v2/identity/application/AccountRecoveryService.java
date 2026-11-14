package com.feige.v2.identity.application;

import java.time.Instant;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.SecurityQuestionCatalog.Option;
import com.feige.v2.identity.domain.Account;
import com.feige.v2.identity.domain.AccountSecurityQuestion;
import com.feige.v2.identity.domain.AccountStatus;
import com.feige.v2.identity.domain.CaptchaChallenge;
import com.feige.v2.identity.domain.Credential;
import com.feige.v2.identity.domain.PasswordResetChallenge;
import com.feige.v2.identity.domain.RevocationReason;
import com.feige.v2.identity.port.AccountRepository;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.identity.port.CredentialRepository;
import com.feige.v2.identity.port.DeviceSessionRepository;
import com.feige.v2.identity.port.LoginStateRepository;
import com.feige.v2.identity.port.PasswordHasher;
import com.feige.v2.identity.port.PasswordResetChallengeStore;
import com.feige.v2.identity.port.PasswordVerifier;
import com.feige.v2.identity.port.SecurityQuestionRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 账号找回用例：密保问题登记、忘记密码挑战与确认重置。
 *
 * <p>与 {@link IdentityApplicationService} 的分工是刻意的：那条管"有会话的凭证旋转"
 * （自助改密要当前口令、管理员重置要 MFA 二次因子），本类管"没有会话时的自助找回"——
 * 匿名入口的身份证明从口令换成"手机号 + 全名 + 全部密保答案"。共用同一条口令策略
 * （{@link PasswordAcceptance}）、同一套哈希与撤销机制，不共用代码路径。
 *
 * <p>本类的不变量：
 * <ol>
 *   <li>匿名侧绝不产生信息差：账号不存在与姓名不匹配同一个 404 文案；未登记密保是唯一
 *       显式区分的分支（409 {@code AUTH_SECURITY_QUESTION_REQUIRED}）——因为补救动作不同
 *       （联系管理员），把用户蒙在鼓里等于让工作人员手工排查；</li>
 *   <li>作答必须与登记集<b>集合相等</b>：多答（提交未登记的题）与少答都是失败，计入同一
 *       预算；挑战内 5 次耗尽该张作废，须带新验证码重新发起。<b>另有一层账号级预算</b>：每次错答
 *       同时计入 {@code principal_login_state}（与登录错口令同一个桶），账号在锁定期内
 *       {@link #challenge} 不再签发新挑战——否则"重新发起"就是把 5 次额度还原一次，
 *       锁定期本身不是可对外区分的状态，签不出时退与"账号不存在"逐字相同的 404；</li>
 *   <li>答案归一化（trim、小写、折叠空白）后 BCrypt 比对：两侧同一归一化函数，大小写与
 *       多余空格不制造假失败，也不给攻击者枚举空间；</li>
 *   <li>重置成功 = 口令旋转（passwordVersion +1）+ 撤销全部设备会话 + 清零登录失败计数 +
 *       挑战消费；审计只记事实，答案与新口令永不入审计、日志与事件。</li>
 * </ol>
 */
public class AccountRecoveryService {

    /** 挑战有效期：留足"翻出答案 → 作答"的人工时间，短于撞库的可行时间窗。 */
    private static final Duration CHALLENGE_TTL = Duration.ofMinutes(15);
    /** 每张挑战允许的答案错误次数：耗尽即作废，重试必须重新发起挑战（重新过验证码）。 */
    private static final int MAX_ATTEMPTS = 5;

    private final AccountRepository accounts;
    private final CredentialRepository credentials;
    private final SecurityQuestionRepository securityQuestions;
    private final PasswordResetChallengeStore challenges;
    private final CaptchaService captcha;
    private final PasswordHasher hasher;
    private final PasswordVerifier verifier;
    private final DeviceSessionRepository sessions;
    private final LoginStateRepository loginStates;
    private final AuditTrailPort audit;
    private final com.feige.v2.identity.domain.IdentityPolicy policy;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;

    public AccountRecoveryService(AccountRepository accounts,
                                  CredentialRepository credentials,
                                  SecurityQuestionRepository securityQuestions,
                                  PasswordResetChallengeStore challenges,
                                  CaptchaService captcha,
                                  PasswordHasher hasher,
                                  PasswordVerifier verifier,
                                  DeviceSessionRepository sessions,
                                  LoginStateRepository loginStates,
                                  AuditTrailPort audit,
                                  com.feige.v2.identity.domain.IdentityPolicy policy,
                                  TimeProvider time,
                                  UnitOfWork unitOfWork) {
        this.accounts = Objects.requireNonNull(accounts, "accounts");
        this.credentials = Objects.requireNonNull(credentials, "credentials");
        this.securityQuestions = Objects.requireNonNull(securityQuestions, "securityQuestions");
        this.challenges = Objects.requireNonNull(challenges, "challenges");
        this.captcha = Objects.requireNonNull(captcha, "captcha");
        this.hasher = Objects.requireNonNull(hasher, "hasher");
        this.verifier = Objects.requireNonNull(verifier, "verifier");
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        this.loginStates = Objects.requireNonNull(loginStates, "loginStates");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.lockPolicySource = com.feige.v2.identity.domain.LoginLockPolicySource.fixed(
                policy.loginLockPolicy());
    }

    /** 动态锁定策略源（V88）：未注入时按构造期固定策略走，与改造前逐字一致。 */
    private volatile com.feige.v2.identity.domain.LoginLockPolicySource lockPolicySource;

    /** 动态密码最小长度源（V88）：-1 表示无配置，回落 IdentityPolicy 的固定下限。 */
    private volatile java.util.function.IntSupplier passwordMinLengthSource = () -> -1;

    /** 动态口令组成策略源（V88 四个 password_require_* 开关）：未注入时按缺省组合。 */
    private volatile java.util.function.Supplier<com.feige.v2.identity.domain.PasswordComposition>
            passwordCompositionSource =
            () -> com.feige.v2.identity.domain.PasswordComposition.DEFAULTS;

    public void setLockPolicySource(com.feige.v2.identity.domain.LoginLockPolicySource source) {
        this.lockPolicySource = Objects.requireNonNull(source, "lockPolicySource");
    }

    /**
     * 找回通道与自助改密共用同一份动态口令策略（最小长度 + 组成开关）。
     *
     * <p>旧实现这里只调三参 {@code requireAcceptable}，用的是装配期固定下限与硬编码的
     * "字母+数字"，于是管理员在安全策略里调高长度、打开大写/特殊字符要求后，
     * 从找回入口仍然能用弱口令重置成功——同一套策略走两个松紧度，正是要消除的漂移。
     */
    public void setPasswordPolicySources(java.util.function.IntSupplier minLengthSource,
                                         java.util.function.Supplier<com.feige.v2.identity.domain.PasswordComposition>
                                                 compositionSource) {
        this.passwordMinLengthSource = Objects.requireNonNull(minLengthSource, "minLengthSource");
        this.passwordCompositionSource = Objects.requireNonNull(compositionSource, "compositionSource");
    }

    private com.feige.v2.identity.domain.LoginLockPolicy currentLockPolicy() {
        com.feige.v2.identity.domain.LoginLockPolicySource source = this.lockPolicySource;
        return source == null ? policy.loginLockPolicy() : source.current();
    }

    // ------------------------------------------------------------------ 登记与状态（登录态）

    /** 一次作答输入：题目键 + 明文答案（只在请求体里出现一次）。 */
    public record Answer(String questionKey, String answer) {

        public Answer {
            Objects.requireNonNull(questionKey, "questionKey");
            Objects.requireNonNull(answer, "answer");
        }
    }

    /** 登记命令：当前口令二次确认 + 2-3 题问答。 */
    public record EnrollCommand(String currentPassword, List<Answer> answers) {

        public EnrollCommand {
            Objects.requireNonNull(answers, "answers");
            answers = List.copyOf(answers);
        }
    }

    /** 已登记的题目键（不含答案）。 */
    public List<String> enrolledKeys(ActiveTenant actor) {
        return securityQuestions.findByAccount(actor.actorId()).stream()
                .map(AccountSecurityQuestion::questionKey)
                .toList();
    }

    /**
     * 登记（整体替换）：当前口令必须正确，题目集必须取自目录、键不重复、数量 2-3。
     * 删除旧题目与写入新题目同事务提交——"半套密保"的中间态会让作答判定出现裂缝。
     */
    public void enroll(ActiveTenant actor, RequestContext ctx, EnrollCommand cmd) {
        Instant now = time.now();
        Credential credential = credentials.findByAccountId(actor.actorId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("账号缺少登录凭据"));
        if (!verifier.matches(cmd.currentPassword(), credential.passwordDigest())) {
            // 与登录/改密失败同一条持久化路径：错口令计入失败预算（HANDOFF §2.1）。
            loginStates.recordFailure(actor.actorId(), actor.tenantId(), currentLockPolicy(), now);
            throw ErrorCode.AUTH_INVALID_CREDENTIALS.of("当前密码不正确");
        }
        List<AccountSecurityQuestion> rows = validatedEnrollment(actor.actorId(), cmd.answers(), now);
        unitOfWork.inTransaction(() -> {
            securityQuestions.replaceAll(actor.actorId(), rows);
            // 口令已证明正确：与登录成功同口径清失败预算（见 SessionAuthService#changePassword）。
            loginStates.resetOnSuccess(actor.actorId());
            return null;
        });
        String keys = String.join(",", rows.stream().map(AccountSecurityQuestion::questionKey).toList());
        audit.allow(actor, "identity.security_question.enroll", "account", actor.actorId().value(),
                "登记密保问题 " + keys + "（整体替换）", now, ctx.traceId());
    }

    private List<AccountSecurityQuestion> validatedEnrollment(PublicId accountId, List<Answer> answers,
                                                              Instant now) {
        DomainChecks.requireSize(answers, SecurityQuestionCatalog.MIN_QUESTIONS,
                SecurityQuestionCatalog.MAX_QUESTIONS);
        Set<String> seen = new LinkedHashSet<>();
        List<AccountSecurityQuestion> rows = new java.util.ArrayList<>(answers.size());
        for (Answer answer : answers) {
            Option option = SecurityQuestionCatalog.findByKey(answer.questionKey());
            if (option == null) {
                throw ErrorCode.VALIDATION_FAILED.of("密保题目键不在目录内: " + answer.questionKey());
            }
            if (!seen.add(option.key())) {
                throw ErrorCode.VALIDATION_FAILED.of("密保题目重复: " + option.key());
            }
            String normalized = normalizeAnswer(answer.answer());
            if (normalized.isEmpty()) {
                throw ErrorCode.VALIDATION_FAILED.of("密保答案不得为空");
            }
            if (normalized.length() > 64) {
                throw ErrorCode.VALIDATION_FAILED.of("密保答案不得超过 64 个字符");
            }
            rows.add(AccountSecurityQuestion.enroll(accountId, option.key(), hasher.hash(normalized), now));
        }
        return List.copyOf(rows);
    }

    // ------------------------------------------------------------------ 忘记密码（匿名）

    /** 挑战命令：手机号 + 全名 + 图形验证码两件套。 */
    public record ChallengeCommand(String identifier, String fullName, String captchaId, String captchaCode) {
    }

    /** 挑战结果：交付层拼契约响应；题目按目录顺序给出，不含答案。 */
    public record ResetChallenge(PublicId challengeId, List<Option> questions,
                                 long expiresInSeconds, int maxAttempts) {

        /** 防御性拷贝：不把调用方可变 List 的引用存进值对象（SpotBugs EI_EXPOSE_REP2）。 */
        public ResetChallenge {
            questions = List.copyOf(questions);
        }

        /** 返回不可变副本，调用方无法回写值对象（SpotBugs EI_EXPOSE_REP）。 */
        @Override
        public List<Option> questions() {
            return List.copyOf(questions);
        }
    }

    /** 确认命令：挑战 ID + 全部密保答案 + 新口令。 */
    public record ConfirmCommand(String challengeId, List<Answer> answers, String newPassword) {

        public ConfirmCommand {
            Objects.requireNonNull(answers, "answers");
            answers = List.copyOf(answers);
        }
    }

    /** 重置结果：口令版本与被撤销的会话数，供前端提示"其他设备已退出"。 */
    public record ResetResult(long passwordVersion, int revokedSessions) {
    }

    public ResetChallenge challenge(ChallengeCommand cmd, RequestContext ctx) {
        Instant now = time.now();
        captcha.requireValid(CaptchaChallenge.PURPOSE_AUTH, cmd.captchaId(), cmd.captchaCode());
        String identifier = Credential.normalize(cmd.identifier());
        Credential credential = credentials.findByIdentifier(identifier).orElse(null);
        if (credential == null) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("账号不存在或姓名不匹配");
        }
        Account account = accounts.findById(credential.accountId())
                .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("凭据缺少对应账号: " + credential.credentialId()));
        // 封禁/注销账号不给独立信号（同一 404）：自助找回对不可用账号没有意义，泄露状态反而帮探测。
        if (account.status() != AccountStatus.ACTIVE || !nameMatches(cmd.fullName(), account.displayName())) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("账号不存在或姓名不匹配");
        }
        // 账号级预算：密保错答与登录错口令记在同一个 principal_login_state 上（见 confirm 的
        // onWrongAnswer）。锁定期内不再签发新挑战，否则"每份挑战 5 次"等于"无限份挑战 × 5 次"，
        // 密保答案可以无限猜。文案与"账号不存在/姓名不匹配"同一档：锁定期不是可对外区分的状态，
        // 与登录侧"锁定与否不靠 401 文案区分"是同一套反枚举纪律。
        if (loginStates.findByAccount(account.accountId())
                .map(state -> state.isLockedAt(now))
                .orElse(false)) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("账号不存在或姓名不匹配");
        }
        List<AccountSecurityQuestion> enrolled = securityQuestions.findByAccount(account.accountId());
        if (enrolled.isEmpty()) {
            // 唯一显式区分的拒绝分支：补救动作不同（登记过的人重试即可，没登记的必须找管理员）。
            throw ErrorCode.AUTH_SECURITY_QUESTION_REQUIRED.of("该账号未登记密保问题，请联系管理员重置密码");
        }
        try {
            challenges.purgeFinished(now);
        } catch (RuntimeException cleanupFailure) {
            // 卫生动作，失败不影响挑战签发。
        }
        PasswordResetChallenge opened = PasswordResetChallenge.open(PublicId.random(), account.accountId(),
                MAX_ATTEMPTS, now, CHALLENGE_TTL);
        challenges.insert(opened);
        List<Option> questions = enrolled.stream()
                .map(row -> SecurityQuestionCatalog.findByKey(row.questionKey()))
                .filter(Objects::nonNull)
                .toList();
        audit.recordSystem("identity-password-reset", account.tenantId(), "identity.password.reset_challenge",
                "account", account.accountId().value(),
                "忘记密码挑战已签发（题目 " + questions.size() + " 道）", now, ctx.traceId(),
                AuditTrailPort.Outcome.ALLOWED);
        return new ResetChallenge(opened.challengeId(), questions, CHALLENGE_TTL.toSeconds(), MAX_ATTEMPTS);
    }

    public ResetResult confirm(ConfirmCommand cmd, RequestContext ctx) {
        Instant now = time.now();
        PasswordResetChallenge challenge = findAnswerable(cmd.challengeId());
        PublicId accountId = challenge.accountId();
        // 账号在读答案之前就取出来：错答要计入的是<b>账号级</b>持久预算，需要它的 tenantId。
        // 账号行缺失与"挑战失效"同一条错误（旧实现只在答案全对之后才读账号，读到的也是同一个码）。
        Account account = accounts.findById(accountId)
                .orElseThrow(() -> ErrorCode.AUTH_RESET_CHALLENGE_INVALID.of("重置挑战不存在或已失效，请重新发起"));
        List<AccountSecurityQuestion> enrolled = securityQuestions.findByAccount(accountId);
        if (enrolled.isEmpty()) {
            // 挑战签发后密保被管理员清空：挑战随之失效，不能放行。
            challenges.replaceIfStatus(challenge.challengeId(), PasswordResetChallenge.STATUS_PENDING,
                    invalidated(challenge, now, "登记的密保问题已被清除"));
            throw ErrorCode.AUTH_RESET_CHALLENGE_INVALID.of("重置挑战不存在或已失效，请重新发起");
        }
        if (!answerKeysMatch(cmd.answers(), enrolled)) {
            // 键集合与登记集不相等（少答/多答/答错题）与"答案错误"同一预算、同一文案。
            throw onWrongAnswer(challenge, account, now);
        }
        for (Answer answer : cmd.answers()) {
            String expected = enrolled.stream()
                    .filter(row -> row.questionKey().equals(answer.questionKey()))
                    .findFirst()
                    .orElseThrow()
                    .answerHash();
            if (!verifier.matches(normalizeAnswer(answer.answer()), expected)) {
                throw onWrongAnswer(challenge, account, now);
            }
        }
        // 口令策略与自助改密同一条（动态最小长度、四个组成开关、不等于登录名）。
        Credential credential = credentials.findByAccountId(accountId)
                .orElseThrow(() -> ErrorCode.AUTH_RESET_CHALLENGE_INVALID.of("重置挑战不存在或已失效，请重新发起"));
        PasswordAcceptance.requireAcceptable(policy, passwordMinLengthSource.getAsInt(),
                passwordCompositionSource.get(), cmd.newPassword(), credential.identifier());
        // 挑战消费先行：并发 confirm 只有一个能通过 CAS，输家在旋转口令前就被拒。
        if (!challenges.replaceIfStatus(challenge.challengeId(), PasswordResetChallenge.STATUS_PENDING,
                challenge.consume(now))) {
            throw ErrorCode.AUTH_RESET_CHALLENGE_INVALID.of("重置挑战不存在或已失效，请重新发起");
        }
        Credential rotated = credentials.update(
                credential.rotatePassword(hasher.hash(cmd.newPassword()), accountId, now),
                credential.version());
        // 会话撤销走 DeviceSessionRepository（与 SessionTokenIssuer.revokeAllForAccount 同一条语句）：
        // 旧 access 令牌另由 passwordVersion +1 在下次校验时判死，双保险缺一不可。
        int revokedSessions = sessions.revokeAllForAccount(accountId, accountId,
                RevocationReason.PASSWORD_ROTATED, now);
        loginStates.resetOnSuccess(accountId);
        audit.recordSystem("identity-password-reset", account.tenantId(), "identity.password.reset_confirmed",
                "credential", rotated.credentialId().value(),
                "密保答案全部正确，口令已重置；撤销会话 " + revokedSessions + " 条", now, ctx.traceId(),
                AuditTrailPort.Outcome.ALLOWED);
        return new ResetResult(rotated.passwordVersion(), revokedSessions);
    }

    // ------------------------------------------------------------------ 私有

    private PasswordResetChallenge findAnswerable(String rawChallengeId) {
        PublicId id;
        try {
            id = PublicId.parse(rawChallengeId == null ? "" : rawChallengeId.trim());
        } catch (IllegalArgumentException malformed) {
            throw ErrorCode.AUTH_RESET_CHALLENGE_INVALID.of("重置挑战不存在或已失效，请重新发起");
        }
        PasswordResetChallenge challenge = challenges.find(id)
                .orElseThrow(() -> ErrorCode.AUTH_RESET_CHALLENGE_INVALID.of("重置挑战不存在或已失效，请重新发起"));
        if (!challenge.answerableAt(time.now())) {
            throw ErrorCode.AUTH_RESET_CHALLENGE_INVALID.of("重置挑战不存在或已失效，请重新发起");
        }
        return challenge;
    }

    /** 答案错误：预算内退 401 AUTH_SECURITY_ANSWER_MISMATCH；预算耗尽挑战作废并退失效错误。 */
    private RuntimeException onWrongAnswer(PasswordResetChallenge challenge, Account account, Instant now) {
        // 账号级预算（与登录错口令、enroll 错当前口令同一条持久化路径，HANDOFF §2.1 / §81.4 第 2 行）：
        // 挑战行上的 5 次只是"这一份挑战"的额度，重新签发一张就把计数还原了，密保答案因此可以无限猜。
        // 记在这里而不是调用方：三条错答支路（键集合不符、单题不符、并发输家）必须无一漏计。
        loginStates.recordFailure(account.accountId(), account.tenantId(), currentLockPolicy(), now);
        String reason = "密保答案错误";
        PasswordResetChallenge next = challenge.afterFailure(now, reason);
        if (!challenges.replaceIfStatus(challenge.challengeId(), PasswordResetChallenge.STATUS_PENDING, next)) {
            // 并发失败抢先写入了状态（预算耗尽/已消费）：本请求按挑战失效处理。
            return ErrorCode.AUTH_RESET_CHALLENGE_INVALID.of("重置挑战不存在或已失效，请重新发起");
        }
        if (PasswordResetChallenge.STATUS_INVALIDATED.equals(next.status())) {
            return ErrorCode.AUTH_RESET_CHALLENGE_INVALID.of("答案错误次数已达上限，请重新发起重置");
        }
        return ErrorCode.AUTH_SECURITY_ANSWER_MISMATCH.of("密保答案不正确");
    }

    private PasswordResetChallenge invalidated(PasswordResetChallenge challenge, Instant now, String reason) {
        return new PasswordResetChallenge(challenge.challengeId(), challenge.accountId(),
                PasswordResetChallenge.STATUS_INVALIDATED, challenge.failedAttempts(), challenge.maxAttempts(),
                challenge.createdAt(), challenge.expiresAt(), null, now, reason);
    }

    private static boolean answerKeysMatch(List<Answer> answers, List<AccountSecurityQuestion> enrolled) {
        if (answers.size() != enrolled.size()) {
            return false;
        }
        Set<String> submitted = answers.stream().map(Answer::questionKey).collect(java.util.stream.Collectors.toSet());
        Set<String> required = enrolled.stream()
                .map(AccountSecurityQuestion::questionKey)
                .collect(java.util.stream.Collectors.toSet());
        return submitted.equals(required);
    }

    /** 全名比对：trim 后忽略大小写；中文名天然相等，英文名大小写差异不制造假失败。 */
    private static boolean nameMatches(String fullName, String displayName) {
        if (fullName == null || displayName == null) {
            return false;
        }
        return fullName.trim().equalsIgnoreCase(displayName.trim());
    }

    /** 答案归一化：去首尾空白、小写、折叠连续空白——登记与作答两侧共用同一函数。 */
    private static String normalizeAnswer(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    /** 局部断言助手：数量越界统一 400。 */
    private static final class DomainChecks {

        private DomainChecks() {
        }

        static void requireSize(List<?> items, int min, int max) {
            if (items.size() < min || items.size() > max) {
                throw ErrorCode.VALIDATION_FAILED.of("密保问题数量必须在 " + min + " 到 " + max + " 题之间");
            }
        }
    }
}
