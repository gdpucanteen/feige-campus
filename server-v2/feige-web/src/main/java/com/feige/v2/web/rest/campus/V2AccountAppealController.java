package com.feige.v2.web.rest.campus;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.identity.application.CampusAdminService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.platform.operation.FeedbackTicket;
import com.feige.v2.platform.operation.OperationApplicationService;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 账号封禁申诉（契约 {@code POST /api/v2/account-appeals}，公开写路径）。
 *
 * <p><b>为什么公开</b>：封禁账号无法登录，任何"登录后再申诉"的入口都是死路；登录页必须在
 * 拿到令牌之前就能提交申诉。因此本端点与注册/找回密码同属公开集，安全边界不是登录态，而是：
 * <ul>
 *   <li>限流：按客户端 IP 5/min（与找回密码同档，nginx 边缘同速）；</li>
 *   <li>学校白名单：{@code homeSchoolId} 只能落在公开目录里 ACTIVE 的学校，非法值 400，
 *       不向调用方透露学校是否存在（统一"学校不可用"）；</li>
 *   <li>内容加密：登录标识与正文写入 {@code feedback_ticket.detail_ciphertext}（AES-GCM），
 *       管理端按 feedback.manage 权限在详情端点按需解密；联系方式不收集；</li>
 *   <li>无账号枚举：响应只回工单号与受理时间，不查也不回"该标识是否存在账号"。</li>
 * </ul>
 * 工单落 {@code kind=APPEAL}，与普通反馈同一队列；运营看到登录标识后可走既有封禁/解封流程。
 */
@RestController
@RequestMapping("/api/v2/account-appeals")
public class V2AccountAppealController {

    private final OperationApplicationService operations;
    private final CampusAdminService campuses;

    public V2AccountAppealController(OperationApplicationService operations, CampusAdminService campuses) {
        this.operations = Objects.requireNonNull(operations, "operations");
        this.campuses = Objects.requireNonNull(campuses, "campuses");
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AppealReceipt submit(@RequestBody @Valid AppealRequest body, HttpServletRequest request) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("账号申诉必须携带 Idempotency-Key 头");
        }
        long schoolId = requireActiveSchool(body.homeSchoolId());
        String detail = "账号申诉\n登录标识：" + body.identifier().trim() + "\n" + body.detail().trim();
        FeedbackTicket ticket = operations.submitFeedback(schoolId, null, "APPEAL", detail, null);
        return new AppealReceipt(ticket.id().value(), ticket.state(), ticket.createdAt());
    }

    /**
     * 学校校验只认公开目录里的 ACTIVE 行：不区分"学校不存在"与"学校已停用"，
     * 避免匿名调用方用申诉端点枚举平台服务哪些学校。
     */
    private long requireActiveSchool(String raw) {
        long schoolId;
        try {
            schoolId = Long.parseLong(raw.trim());
        } catch (NumberFormatException invalid) {
            throw ErrorCode.VALIDATION_FAILED.of("homeSchoolId 必须是十进制学校标识");
        }
        boolean active = campuses.publicDirectory().stream().anyMatch(row -> row.schoolId() == schoolId);
        if (!active) {
            throw ErrorCode.VALIDATION_FAILED.of("该学校当前不可提交申诉，请确认学校后重试");
        }
        return schoolId;
    }

    /** 契约 {@code AccountAppealRequest}：登录标识与说明都是用户自述，不做账号存在性查询。 */
    public record AppealRequest(@NotBlank @Pattern(regexp = "^[0-9]{1,19}$") String homeSchoolId,
                                @NotBlank @Size(min = 5, max = 64) String identifier,
                                @NotBlank @Size(min = 10, max = 2000) String detail) {
    }

    /** 契约 {@code AccountAppealReceipt}：只回工单号/状态/受理时间，不回账号存在性。 */
    public record AppealReceipt(String ticketId, String state, Instant createdAt) {
    }
}
