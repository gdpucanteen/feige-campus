package com.feige.v2.web.rest.identity;

import java.time.Instant;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.AdminMfaService;
import com.feige.v2.identity.application.AdminMfaService.ConfirmCommand;
import com.feige.v2.identity.application.AdminMfaService.EnrollmentView;
import com.feige.v2.identity.application.RequestContext;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理员二次因子绑定（契约 {@code POST /api/v2/auth/mfa/{enroll,verify}}）。
 *
 * <p>{@code challengeId} 与域内 {@code secretRef} 的关系是本类唯一的形式化工作：仓储里的引用形如
 * {@code mfa/<accountId>/<uuid>}，而客户端只该看到那个 UUID。绑定时截出尾段返回，确认时
 * <b>用令牌里的 accountId 重新拼</b>——绝不允许客户端提交整段 secretRef，否则任何人都能把
 * 别人的 {@code secretRef} 塞进来，让本账号去确认一个不属于它的票据（票据表按 secretRef 主键，
 * 域内的 {@code pendingTicketValid} 只校验 accountId 归属，前置拼接就是唯一防线）。
 *
 * <p>只支持 TOTP：{@code SmsOtpAdapter} 不存在（短信通道在 V2 仍未接入），因此 SMS 一律
 * {@code CAPABILITY_NOT_CONFIGURED}，而不是"接受请求然后什么也不做"。
 */
@RestController
@RequestMapping("/api/v2/auth/mfa")
public class V2MfaController {

    private static final String SECRET_REF_PREFIX = "mfa/";

    private final AdminMfaService mfa;

    public V2MfaController(AdminMfaService mfa) {
        this.mfa = mfa;
    }

    @GetMapping("/status")
    public MfaStatusView status(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        if (!actor.isAdmin()) {
            throw ErrorCode.ACCESS_DENIED.of("仅管理员可查询 MFA 绑定状态");
        }
        return new MfaStatusView(mfa.enrolled(actor), MfaMethod.TOTP.name());
    }

    @PostMapping("/enroll")
    public MfaChallengeView enroll(@RequestBody @Valid MfaMethodRequest body, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireTotp(body.method());
        RequestContext ctx = requireIdempotencyKey(request);
        EnrollmentView enrollment = mfa.startEnrollment(actor, ctx, body.currentPassword());
        return new MfaChallengeView(body.method().name(), challengeIdOf(enrollment.secretRef(), actor), true,
                enrollment.provisioningUri(), enrollment.expiresAt());
    }

    @PostMapping("/verify")
    public MfaVerifyResult verify(@RequestBody @Valid MfaVerifyRequest body, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireTotp(body.method());
        RequestContext ctx = requireIdempotencyKey(request);
        mfa.confirmEnrollment(actor, ctx, new ConfirmCommand(secretRefOf(body.challengeId(), actor), body.code()));
        return new MfaVerifyResult(true, null);
    }

    /**
     * 契约把 {@code Idempotency-Key} 声明为这两个端点的必填头，交付层就照此把关。
     * 需要说明的是它并不是这里的幂等机制本身：真正的"不能绑两次"由票据状态机保证
     * （{@code pendingTicketValid} + {@code confirmBinding} 消费票据，第二次确认直接 CONFLICT）。
     * 收这个头是为了让"客户端超时重发"在审计日志里可对账，而不是发明第二套重放语义。
     */
    private static RequestContext requireIdempotencyKey(HttpServletRequest request) {
        if (V2Requests.idempotencyKey(request) == null) {
            throw ErrorCode.VALIDATION_FAILED.of("MFA 绑定必须携带 " + V2Requests.IDEMPOTENCY_HEADER + " 头");
        }
        return V2Requests.context(request);
    }

    public enum MfaMethod {
        TOTP, SMS
    }

    public record MfaMethodRequest(@NotNull MfaMethod method,
                                   @NotBlank @Size(min = 8, max = 128) String currentPassword) {
    }

    public record MfaVerifyRequest(@NotNull MfaMethod method, @NotNull PublicId challengeId,
                                   @Pattern(regexp = "^[0-9A-Za-z\\-]{4,16}$") @NotNull String code) {
    }

    public record MfaStatusView(boolean enrolled, String method) {
    }

    public record MfaChallengeView(String method, PublicId challengeId, boolean verifyRequired,
                                   String provisioningUri, Instant expiresAt) {
    }

    /** {@code recoveryCodes} 由撤销/重置流程签发，绑定时还没有；因此这里恒为空，由 non_null 省略。 */
    public record MfaVerifyResult(boolean verified, java.util.List<String> recoveryCodes) {
    }

    private static void requireTotp(MfaMethod method) {
        if (method != MfaMethod.TOTP) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("二次因子只支持 TOTP：短信验证码通道尚未接入");
        }
    }

    private static PublicId challengeIdOf(String secretRef, ActiveTenant actor) {
        String expectedPrefix = SECRET_REF_PREFIX + actor.actorId().value() + "/";
        if (secretRef == null || !secretRef.startsWith(expectedPrefix)) {
            // 端口实现改格式时宁可当场失败，也不要静默截出一段错位的 ID 发给客户端。
            throw ErrorCode.INTERNAL_ERROR.of("MFA 票据引用格式与交付层假设不一致");
        }
        return PublicId.parse(secretRef.substring(expectedPrefix.length()));
    }

    private static String secretRefOf(PublicId challengeId, ActiveTenant actor) {
        return SECRET_REF_PREFIX + actor.actorId().value() + "/" + challengeId.value();
    }
}
