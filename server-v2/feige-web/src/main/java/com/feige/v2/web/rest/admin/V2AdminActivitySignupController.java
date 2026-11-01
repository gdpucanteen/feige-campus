package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.ActivitySignup;
import com.feige.v2.platform.operation.ActivitySignupApplicationService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 活动报名的管理端交付面（V94 / CT-A1）：现场名单 + 签到核销。
 *
 * <p>为什么名单和核销要单独有一组路由：签到不是"管理员改个状态"，它是**现场流程**——
 * 检票口拿到的是报名行的 id（扫码/手输），核销必须能按 signupId 定位一行、并且对重试幂等。
 * 没有名单路由时，管理员拿不到 signupId，核销端点就是个调不通的空壳
 * （同 CT-A2 的教训：交付一个调用方取不到参数的端点等于没交付）。
 *
 * <p>租户一律取服务端签发的 {@link V2AdminRequests#administrator}，路由不接收 schoolId；
 * 跨校 signupId / activityId 一律 404 或 {@code TENANT_MISMATCH}，由服务层裁决。
 */
@RestController
@RequestMapping("/api/v2/admin")
public class V2AdminActivitySignupController {

    private final ActivitySignupApplicationService signups;

    public V2AdminActivitySignupController(ActivitySignupApplicationService signups) {
        this.signups = Objects.requireNonNull(signups, "signups");
    }

    /**
     * 报名名单（契约 {@code GET /api/v2/admin/activities/{activityId}/signups}）。
     *
     * <p>名单里**照常包含已取消与候补的行**：现场要能回答"这个人为什么不在座位上"，
     * 只给占座的人会让检票口无法处理"我明明报了名"的争议。
     */
    @GetMapping("/activities/{activityId}/signups")
    public SignupListResponse roster(@PathVariable String activityId,
                                     @RequestParam(required = false) String cursor,
                                     @RequestParam(defaultValue = "20") int limit,
                                     HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        CursorPage<ActivitySignup> page = signups.roster(admin, requireId(activityId, "activityId"),
                parseCursor(cursor), limit);
        return new SignupListResponse(page.items().stream().map(V2AdminActivitySignupController::toView).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 签到核销（契约 {@code POST /api/v2/admin/activity-signups/{signupId}/check-in}）。
     *
     * <p>重复扫码幂等：已签到返回当前事实（200，不重复记账）。把重试判成 409 会让检票口卡住一个人，
     * 而"候补/已取消来签到"才是真实的状态冲突，必须 409 并点名原因。
     */
    @PostMapping("/activity-signups/{signupId}/check-in")
    public SignupView checkIn(@PathVariable String signupId, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        return toView(signups.checkIn(admin, requireId(signupId, "signupId")));
    }

    /** 契约 {@code ActivitySignupItem}；{@code checkedInAt} 为 null 时由 NON_NULL 序列化省掉。 */
    public record SignupView(String id, String activityId, String accountId, String state,
                             String paymentOrderId, Instant paidAt, Instant checkedInAt,
                             Instant createdAt, Instant updatedAt) {
    }

    public record SignupListResponse(List<SignupView> items, String nextCursor, boolean hasMore) {
    }

    private static SignupView toView(ActivitySignup signup) {
        return new SignupView(signup.id().value(), signup.activityId().value(), signup.accountId().value(),
                AdminStateVocabulary.requireEmitted("ActivitySignupItem.state", signup.state(), signup.id()),
                signup.paymentOrderId() == null ? null : signup.paymentOrderId().value(), signup.paidAt(),
                signup.checkedInAt(), signup.createdAt(), signup.updatedAt());
    }

    private static PublicId requireId(String raw, String name) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of(name + " 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    private static PublicId parseCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        if (!PublicId.isValid(cursor)) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(cursor);
    }
}
