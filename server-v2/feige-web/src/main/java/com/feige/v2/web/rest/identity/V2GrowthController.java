package com.feige.v2.web.rest.identity;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.GrowthApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户成长体系 C 端 HTTP 入口（契约 {@code /api/v2/me/points*}、{@code /me/sign-in}）。
 * 管理端画像见 {@code V2AdminUserGrowthController}。
 *
 * <p>Controller 只做：取 {@link ActiveTenant}、解析 cursor、调 {@link GrowthApplicationService}、
 * 把 LocalDateTime(UTC) 投影成 Instant 回执。等级、签到连续天数、积分分值全部在
 * 应用服务里判定，本类不复制任何业务规则。
 *
 * <p>注：原 {@code GET /me/credit}（信用分）随 V115 整体下线；用户信誉口径见好评率聚合接口。
 */
@RestController
@RequestMapping("/api/v2")
public class V2GrowthController {

    private final GrowthApplicationService growth;

    public V2GrowthController(GrowthApplicationService growth) {
        this.growth = java.util.Objects.requireNonNull(growth, "growth");
    }

    // ------------------------------------------------------------------ 我的积分

    /** 我的积分 + 等级。 */
    @GetMapping("/me/points")
    public PointsView myPoints(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        GrowthApplicationService.PointsView view = growth.myPoints(actor.actorId());
        return new PointsView(view.totalPoints(), view.level(), view.levelLabel(),
                view.pointsToNext(), view.levelProgressPercent(), toInstant(view.updatedAt()));
    }

    /** 我的积分流水（游标分页）。 */
    @GetMapping("/me/points/log")
    public PointsLogPage myPointsLog(@RequestParam(required = false) String cursor,
                                     @RequestParam(defaultValue = "20") int limit,
                                     HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        GrowthApplicationService.PointsLogPage page =
                growth.pointsLog(actor.actorId(), parseCursor(cursor), limit);
        List<PointsLogRow> rows = page.rows().stream()
                .map(r -> new PointsLogRow(r.id().toString(), r.delta(), r.reason(), r.refType(),
                        toInstant(r.createdAt())))
                .toList();
        return new PointsLogPage(rows, page.nextCursor() == null ? null : page.nextCursor().toString(),
                page.hasMore());
    }

    // ------------------------------------------------------------------ 签到

    /** 今日签到；今天已签返回 409。 */
    @PostMapping("/me/sign-in")
    public SignInView signIn(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        GrowthApplicationService.SignInView view = growth.signIn(actor.actorId());
        return new SignInView(view.signDate().toString(), view.streakDays(), view.pointsEarned(),
                view.levelLabel());
    }

    // ------------------------------------------------------------------ 回执形状

    /** 我的积分视图（契约 {@code MyGrowthPoints}）。 */
    public record PointsView(long totalPoints, String level, String levelLabel, long pointsToNext,
                             int levelProgressPercent, Instant updatedAt) {
    }

    /** 积分流水行（契约 {@code PointsLogEntry}）。 */
    public record PointsLogRow(String id, long delta, String reason, String refType, Instant createdAt) {
    }

    /** 积分流水分页（契约 {@code PointsLogPage}）。 */
    public record PointsLogPage(List<PointsLogRow> rows, String nextCursor, boolean hasMore) {
    }

    /** 签到结果（契约 {@code SignInResult}）。 */
    public record SignInView(String signDate, int streakDays, int pointsEarned, String levelLabel) {
    }

    // ------------------------------------------------------------------ 私有

    private static Instant toInstant(LocalDateTime time) {
        return time == null ? null : time.toInstant(ZoneOffset.UTC);
    }

    private static UUID parseCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(cursor.trim());
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 必须是合法 UUID", ex);
        }
    }
}
