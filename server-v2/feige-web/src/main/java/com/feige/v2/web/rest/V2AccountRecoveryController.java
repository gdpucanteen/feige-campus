package com.feige.v2.web.rest;

import java.util.List;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.AccountRecoveryService;
import com.feige.v2.identity.application.RequestContext;
import com.feige.v2.identity.application.SecurityQuestionCatalog;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 账号找回与权限可见性交付面（V71/V72）：密保问题登记（登录态）、忘记密码挑战/确认（匿名）、
 * 有效权限点集合（菜单过滤数据源）。
 *
 * <p>形状与 {@link AuthController} 同一条纪律：请求/响应记录逐字对齐
 * {@code packages/api-contract/openapi.yaml}；控制器只绑定请求体、取上下文、调应用服务。
 * 匿名的两条路（challenge/confirm）的判定全部在应用服务里——验证码、姓名比对、答案预算、
 * 口令策略没有一个留在这一层。
 */
@RestController
@RequestMapping("/api/v2/auth")
public class V2AccountRecoveryController {

    private final AccountRecoveryService recovery;
    private final com.feige.v2.identity.application.AdminPermissionService adminPermissions;

    public V2AccountRecoveryController(AccountRecoveryService recovery,
                                       com.feige.v2.identity.application.AdminPermissionService adminPermissions) {
        this.recovery = recovery;
        this.adminPermissions = adminPermissions;
    }

    // ------------------------------------------------------------------ 请求体（契约形状）

    /** 契约 {@code SecurityQuestionAnswerInput}：题目键 + 明文答案（答案只在请求体出现一次）。 */
    public record QuestionAnswer(@NotBlank @Size(max = 32) String questionKey,
                                 @NotBlank @Size(max = 64) String answer) {

        AccountRecoveryService.Answer toAnswer() {
            return new AccountRecoveryService.Answer(questionKey, answer);
        }
    }

    /** 契约 {@code SecurityQuestionEnrollRequest}：当前口令二次确认 + 2-3 题问答。 */
    public record SecurityQuestionEnrollRequest(@NotBlank @Size(max = 128) String currentPassword,
                                                @NotEmpty @Size(min = 2, max = 3) List<@Valid QuestionAnswer> answers) {
    }

    /** 契约 {@code PasswordResetChallengeRequest}：手机号 + 全名 + 图形验证码两件套。 */
    public record PasswordResetChallengeRequest(@NotBlank @Size(max = 64) String identifier,
                                                @NotBlank @Size(max = 64) String fullName,
                                                @NotBlank @Size(max = 64) String captchaId,
                                                @NotBlank @Size(max = 8) String captchaCode) {
    }

    /** 契约 {@code PasswordResetConfirmRequest}：挑战 ID + 全部密保答案 + 新口令。 */
    public record PasswordResetConfirmRequest(@NotBlank @Size(max = 64) String challengeId,
                                              @NotEmpty @Size(min = 2, max = 3) List<@Valid QuestionAnswer> answers,
                                              @NotBlank @Size(min = 8, max = 72) String newPassword) {
    }

    // ------------------------------------------------------------------ 响应体（契约形状）

    /** 契约 {@code SecurityQuestionOption}：key + label。 */
    public record QuestionOptionView(String key, String label) {

        static QuestionOptionView of(SecurityQuestionCatalog.Option option) {
            return new QuestionOptionView(option.key(), option.label());
        }
    }

    /** 契约 {@code SecurityQuestionStatus}：目录 + 已登记键 + 额度。 */
    public record SecurityQuestionStatusView(List<QuestionOptionView> catalog, List<String> enrolledKeys,
                                             int minQuestions, int maxQuestions) {
    }

    /** 契约 {@code PasswordResetChallengeResult}。 */
    public record PasswordResetChallengeView(String challengeId, List<QuestionOptionView> questions,
                                             long expiresInSeconds, int maxAttempts) {
    }

    /** 契约 {@code PasswordResetResult}。 */
    public record PasswordResetResultView(long passwordVersion, int revokedSessions) {
    }

    // ------------------------------------------------------------------ 端点

    /** 契约 {@code AuthPermissionsView}：菜单/功能可见性的数据源（内置 = 固定集；自定义 = 角色键）。
     *  permissions 带目录标签——本端点不需要 roles.read，受限账号也能看懂自己的权限。 */
    @GetMapping("/permissions")
    public java.util.Map<String, Object> myPermissions(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        var effective = adminPermissions.effectivePermissions(actor);
        // 用 Map 而不是 record：roleId/roleName 是契约可选字段，custom 才下发（NON_NULL 序列化下
        // record 的 null 字段同样省略，但 Map 让"哪些键到场"在交付层一眼可见）。
        java.util.List<java.util.Map<String, String>> permissions = effective.keys().stream()
                .sorted()
                .map(key -> {
                    com.feige.v2.identity.application.AdminPermissionCatalog.Option option =
                            com.feige.v2.identity.application.AdminPermissionCatalog.findByKey(key);
                    // 键不在当前目录（已发布后被移除的键）时 label 回退为键本身，绝不因脏数据 500。
                    return java.util.Map.of(key, option == null ? key : option.label());
                })
                .map(map -> map.entrySet().iterator().next())
                .map(entry -> java.util.Map.of("key", entry.getKey(), "label", entry.getValue()))
                .toList();
        java.util.Map<String, Object> view = new java.util.LinkedHashMap<>();
        view.put("keys", effective.keys());
        view.put("permissions", permissions);
        view.put("source", effective.source());
        // 仅表示"是否管理员"，用于小程序安全页决定是否展示 MFA 自助绑定；真正的强制仍在管理端拦截器。
        view.put("isAdmin", actor.isAdmin());
        if (effective.roleId() != null) {
            view.put("roleId", effective.roleId().value());
            view.put("roleName", effective.roleName());
        }
        return view;
    }

    @GetMapping("/security-questions")
    public SecurityQuestionStatusView securityQuestions(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        List<QuestionOptionView> catalog = SecurityQuestionCatalog.catalog().stream()
                .map(QuestionOptionView::of)
                .toList();
        return new SecurityQuestionStatusView(catalog, recovery.enrolledKeys(actor),
                SecurityQuestionCatalog.MIN_QUESTIONS, SecurityQuestionCatalog.MAX_QUESTIONS);
    }

    @PutMapping("/security-questions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void enrollSecurityQuestions(@RequestBody @Valid SecurityQuestionEnrollRequest body,
                                        HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        recovery.enroll(actor, V2Requests.context(request),
                new AccountRecoveryService.EnrollCommand(body.currentPassword(),
                        body.answers().stream().map(QuestionAnswer::toAnswer).toList()));
    }

    @PostMapping("/password-reset/challenge")
    public PasswordResetChallengeView passwordResetChallenge(
            @RequestBody @Valid PasswordResetChallengeRequest body, HttpServletRequest request) {
        AccountRecoveryService.ResetChallenge challenge = recovery.challenge(
                new AccountRecoveryService.ChallengeCommand(body.identifier(), body.fullName(),
                        body.captchaId(), body.captchaCode()),
                V2Requests.context(request));
        return new PasswordResetChallengeView(challenge.challengeId().value(),
                challenge.questions().stream().map(QuestionOptionView::of).toList(),
                challenge.expiresInSeconds(), challenge.maxAttempts());
    }

    @PostMapping("/password-reset/confirm")
    public PasswordResetResultView passwordResetConfirm(@RequestBody @Valid PasswordResetConfirmRequest body,
                                                        HttpServletRequest request) {
        AccountRecoveryService.ResetResult result = recovery.confirm(
                new AccountRecoveryService.ConfirmCommand(body.challengeId(),
                        body.answers().stream().map(QuestionAnswer::toAnswer).toList(),
                        body.newPassword()),
                V2Requests.context(request));
        return new PasswordResetResultView(result.passwordVersion(), result.revokedSessions());
    }
}
