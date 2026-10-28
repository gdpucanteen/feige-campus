package com.feige.v2.web.rest.admin;

import java.util.List;

import com.feige.v2.identity.application.GrowthApplicationService;
import com.feige.v2.identity.application.IdentityApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端查看某用户的成长画像（契约 {@code GET /api/v2/admin/users/{id}/growth}）：
 * 积分 / 等级徽章 / 近期签到记录。
 *
 * <p>只做读投影：不在这里调整积分（加分由业务事实事件驱动），
 * 管理员判定见各业务的仲裁流程。
 *
 * <p>注：原信用分与分档字段随 user_credit（V115）整体下线；用户信誉口径见好评率聚合接口。
 */
@RestController
@RequestMapping("/api/v2/admin/users")
public class V2AdminUserGrowthController {

    private final GrowthApplicationService growth;
    private final IdentityApplicationService identity;

    public V2AdminUserGrowthController(GrowthApplicationService growth, IdentityApplicationService identity) {
        this.growth = java.util.Objects.requireNonNull(growth, "growth");
        this.identity = java.util.Objects.requireNonNull(identity, "identity");
    }

    /** 某用户成长画像。 */
    @GetMapping("/{id}/growth")
    public AdminGrowthView adminGrowth(@PathVariable("id") String id, HttpServletRequest request) {
        var admin = V2AdminRequests.administrator(request);
        if (!PublicId.isValid(id)) {
            throw ErrorCode.VALIDATION_FAILED.of("用户 id 必须是合法 UUID");
        }
        PublicId userId = PublicId.parse(id);
        // 成长数据本身不带租户轴：先用账号详情做同校/平台管理员收窄，
        // 否则任何持 users.act 的校级管理员都能按 UUID 读邻校用户积分与签到。
        identity.adminAccountDetail(admin, userId);
        GrowthApplicationService.AdminGrowthView view = growth.adminGrowth(userId);
        List<AdminGrowthView.SignIn> signIns = view.recentSignIns().stream()
                .map(s -> new AdminGrowthView.SignIn(s.signDate().toString(), s.streakDays(), s.pointsEarned()))
                .toList();
        return new AdminGrowthView(view.totalPoints(), view.levelLabel(), signIns);
    }

    /** 管理端成长画像（契约 {@code AdminUserGrowth}）。 */
    public record AdminGrowthView(long totalPoints, String levelLabel,
                                  List<SignIn> recentSignIns) {
        /** 近期签到一行。 */
        public record SignIn(String signDate, int streakDays, int pointsEarned) {
        }
    }
}
