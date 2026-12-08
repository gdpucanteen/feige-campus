package com.feige.v2.identity.application;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.feige.v2.identity.domain.GrowthLevel;
import com.feige.v2.identity.port.GrowthRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 用户成长体系应用服务（积分 / 等级 / 签到）。
 *
 * <h2>积分动作与分值</h2>
 * <p>由 {@link PointReason} 枚举固定：发帖 +5、评论 +2、点赞（给出）+1、被点赞 +1、
 * 跑腿完成 +10、二手成交 +10、签到 +3。业务点（发帖成功 / 评论成功 / 点赞落库 /
 * 订单完结）只负责调用 {@link #awardPoints}，分值与流水口径收敛在本服务。
 *
 * <h2>签到</h2>
 * <p>每日 +3 起步，连续签到递增（第 N 天 = 3 + (N-1)），封顶 +10；昨天没签（或从未签）
 * 断签重置为第 1 天。今天已签由 {@code uk_signin_account_date} 唯一键兜底，撞键即 409。
 *
 * <h2>信用分已下线</h2>
 * <p>原 user_credit 信用分（初始 100、按时/超时/纠纷加减分、四档标签）随 V115 整体下线，
 * 用户信誉口径改为"好评率"（见评价聚合接口），本服务不再持有任何信用分逻辑。
 */
public final class GrowthApplicationService {

    private com.feige.v2.contracts.access.ActionDecisionPort actionDecisions;

    public void setActionDecisions(com.feige.v2.contracts.access.ActionDecisionPort actions) {
        this.actionDecisions = java.util.Objects.requireNonNull(actions);
    }

    /** 中国校园自然日口径：签到按 Asia/Shanghai 的"今天"判定。 */
    private static final ZoneId CAMPUS_ZONE = ZoneId.of("Asia/Shanghai");

    /**
     * 签到积分与 UGC 日封顶（forum_setting growth.*，2026-11-08 后续增强落地）：缺省保持常量档
     * （既有单测行为不变），生产装配热读 forum_setting。UGC 日封顶语义：达到上限后静默不发
     * （事实照常成立），0=当日不发分；跑腿完成/二手成交等低频高价值事实不设封顶。
     */
    private java.util.function.IntSupplier signInBasePoints = () -> 3;
    private java.util.function.IntSupplier signInMaxPoints = () -> 10;
    private java.util.function.IntSupplier ugcPostDailyCap = () -> 5;
    private java.util.function.IntSupplier ugcCommentDailyCap = () -> 10;
    private java.util.function.IntSupplier ugcLikeGivenDailyCap = () -> 20;
    private java.util.function.IntSupplier ugcLikeReceivedDailyCap = () -> 20;

    /**
     * UGC 类积分动作的每账号每校园自然日发放次数上限（GR-02 防刷）：发帖/评论/点赞给出/被点赞
     * 各有日封顶（forum_setting growth.ugc*DailyCap 热读），达到上限后静默不发——「发一帖秒删」
     * 这类循环刷分的单日净收益被钉在配置上限。跑腿完成/二手成交是低频高价值业务事实，不设封顶。
     */
    private int ugcCapOf(PointReason reason) {
        return switch (reason) {
            case POST -> ugcPostDailyCap.getAsInt();
            case COMMENT -> ugcCommentDailyCap.getAsInt();
            case LIKE_GIVEN -> ugcLikeGivenDailyCap.getAsInt();
            case LIKE_RECEIVED -> ugcLikeReceivedDailyCap.getAsInt();
            default -> Integer.MAX_VALUE;
        };
    }

    private final GrowthRepository growth;

    /** 签到总开关（forum_setting reward.checkinEnabled）：缺省=允许（既有单测不注入行为不变）。 */
    private java.util.function.BooleanSupplier checkinEnabled = () -> true;

    /** 六个热读注入器：生产装配接 forum_setting，缺省常量档（既有单测行为不变）。 */
    public void setSignInBasePoints(java.util.function.IntSupplier v) {
        this.signInBasePoints = java.util.Objects.requireNonNull(v, "signInBasePoints");
    }

    public void setSignInMaxPoints(java.util.function.IntSupplier v) {
        this.signInMaxPoints = java.util.Objects.requireNonNull(v, "signInMaxPoints");
    }

    public void setUgcPostDailyCap(java.util.function.IntSupplier v) {
        this.ugcPostDailyCap = java.util.Objects.requireNonNull(v, "ugcPostDailyCap");
    }

    public void setUgcCommentDailyCap(java.util.function.IntSupplier v) {
        this.ugcCommentDailyCap = java.util.Objects.requireNonNull(v, "ugcCommentDailyCap");
    }

    public void setUgcLikeGivenDailyCap(java.util.function.IntSupplier v) {
        this.ugcLikeGivenDailyCap = java.util.Objects.requireNonNull(v, "ugcLikeGivenDailyCap");
    }

    public void setUgcLikeReceivedDailyCap(java.util.function.IntSupplier v) {
        this.ugcLikeReceivedDailyCap = java.util.Objects.requireNonNull(v, "ugcLikeReceivedDailyCap");
    }

    public GrowthApplicationService(GrowthRepository growth) {
        this.growth = java.util.Objects.requireNonNull(growth, "growth");
    }

    /** 签到总开关注入（2026-10-28 backlog）：热读 forum_setting。false 时 signIn 如实拒绝。 */
    public void setCheckinEnabled(java.util.function.BooleanSupplier checkinEnabled) {
        this.checkinEnabled = java.util.Objects.requireNonNull(checkinEnabled, "checkinEnabled");
    }

    // ------------------------------------------------------------------ 我的积分

    /** 我的积分 + 等级 + 距下一级进度。 */
    public PointsView myPoints(PublicId accountId) {
        GrowthRepository.PointsView row = growth.findPoints(accountId);
        GrowthLevel level = GrowthLevel.of(row.totalPoints());
        return new PointsView(row.totalPoints(), level.name(), level.label(),
                level.pointsToNext(row.totalPoints()), level.progressPercent(row.totalPoints()), row.updatedAt());
    }

    /** 我的积分流水（游标分页）。 */
    public PointsLogPage pointsLog(PublicId accountId, UUID cursor, int limit) {
        int safeLimit = Math.max(1, Math.min(limit <= 0 ? 20 : limit, 50));
        GrowthRepository.PointsLogPage page = growth.listPointsLog(accountId, cursor, safeLimit);
        List<PointsLogRow> rows = page.rows().stream()
                .map(r -> new PointsLogRow(r.id(), r.delta(), r.reason(), r.refType(), r.createdAt()))
                .toList();
        return new PointsLogPage(rows, page.nextCursor(), page.hasMore());
    }

    void requireIncentiveJoin(com.feige.v2.contracts.tenant.ActiveTenant actor) {
        if (actionDecisions != null) actionDecisions.require(actor, null, null,
                com.feige.v2.contracts.access.BusinessAction.GROWTH_INCENTIVE_JOIN);
    }

    // ------------------------------------------------------------------ 每日签到

    /** 今日签到；今天已签抛 409 CONFLICT。 */
    public SignInView signIn(com.feige.v2.contracts.tenant.ActiveTenant actor) {
        if (actionDecisions != null) actionDecisions.require(actor, null, null,
                com.feige.v2.contracts.access.BusinessAction.GROWTH_SIGNIN);
        PublicId accountId = actor.actorId();
        // 签到总开关（reward.checkinEnabled）：0=关闭签到，在写签到流水/加积分之前如实拒绝。
        if (!checkinEnabled.getAsBoolean()) {
            throw ErrorCode.CONFLICT.of("签到功能当前关闭，请稍后再试");
        }
        LocalDate today = LocalDate.now(CAMPUS_ZONE);
        Optional<GrowthRepository.SignInRow> latest = growth.latestSignIn(accountId);

        if (latest.isPresent() && latest.get().signDate().equals(today)) {
            throw ErrorCode.CONFLICT.of("今日已签到，明日再来");
        }

        int streak;
        if (latest.isPresent() && latest.get().signDate().equals(today.minusDays(1))) {
            streak = latest.get().streakDays() + 1;
        } else {
            streak = 1;
        }

        int points = Math.min(signInBasePoints.getAsInt() + (streak - 1), signInMaxPoints.getAsInt());
        boolean inserted = growth.insertSignIn(accountId, today, streak, points);
        if (!inserted) {
            // 并发双击撞 uk_signin_account_date：与"今天已签"同一语义。
            throw ErrorCode.CONFLICT.of("今日已签到，明日再来");
        }
        growth.applyPointsDelta(accountId, points, PointReason.SIGN_IN.name(), "sign_in");

        GrowthLevel level = GrowthLevel.of(growth.findPoints(accountId).totalPoints());
        return new SignInView(today, streak, points, level.label());
    }

    // ------------------------------------------------------------------ 每日任务（V134）

    /** 校园自然日（Asia/Shanghai）：任务与签到共用同一个"今天"口径。 */
    public LocalDate currentCampusDate() {
        return LocalDate.now(CAMPUS_ZONE);
    }

    /** 某自然日内指定积分动作的发生次数（任务进度）：按 UTC 区间数流水行。 */
    public long countActionsOn(PublicId accountId, List<PointReason> reasons, LocalDate day) {
        java.util.Objects.requireNonNull(day, "day");
        if (reasons == null || reasons.isEmpty()) {
            return 0L;
        }
        java.time.Instant from = day.atStartOfDay(CAMPUS_ZONE).toInstant();
        java.time.Instant to = day.plusDays(1).atStartOfDay(CAMPUS_ZONE).toInstant();
        return growth.countPointsLog(accountId, reasons.stream().map(Enum::name).toList(), from, to);
    }

    /** 任务奖励积分：分值由任务定义给出，reason 固定 TASK_REWARD（不再计入任何任务进度）。 */
    public void awardTaskPoints(PublicId accountId, int points) {
        if (points <= 0) {
            return;
        }
        growth.applyPointsDelta(accountId, points, PointReason.TASK_REWARD.name(), "task");
    }

    // ------------------------------------------------------------------ 邀请阶梯奖励（V136）

    /**
     * 阶梯达成额外积分：分值由档位定义给出，reason 固定 {@code INVITE_TIER_BONUS}。
     *
     * <p>调用方是 {@code InviteApplicationService}，一行达成事实（{@code invite_tier_award}）
     * 与本笔流水同事务；"这一档发过没有"由唯一键裁决，所以这里不做判重、只负责记账口径。
     * 与任务奖励同理：这条 reason 不计入任何每日任务的进度。
     */
    public void awardInviteTierPoints(PublicId accountId, int points) {
        if (points <= 0) {
            return;
        }
        growth.applyPointsDelta(accountId, points, PointReason.INVITE_TIER_BONUS.name(), "invite_tier");
    }

    // ------------------------------------------------------------------ 积分兑换（V135）

    /**
     * 兑换花费：余额足够才扣（裁决在 SQL 条件 UPDATE 上），扣不到返回 false 且不写流水。
     * reason 固定 {@code REDEEM}，分值为负、由目录行的 costPoints 给出。
     */
    public boolean spendPointsForReward(PublicId accountId, int costPoints) {
        if (costPoints <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("兑换所需积分必须为正: " + costPoints);
        }
        return growth.deductPointsIfSufficient(accountId, costPoints, PointReason.REDEEM.name(), "reward");
    }

    /** 撤销兑换时把积分还回（reason 固定 REDEEM_REFUND，正值）。 */
    public void refundPointsForReward(PublicId accountId, int costPoints) {
        if (costPoints <= 0) {
            return;
        }
        growth.applyPointsDelta(accountId, costPoints, PointReason.REDEEM_REFUND.name(), "reward");
    }

    // ------------------------------------------------------------------ 业务接线（被内容/订单服务调用）

    /**
     * 业务点发放积分：发帖 / 评论 / 点赞 / 被点赞 / 跑腿完成 / 二手成交。
     *
     * <p>同一业务事实重复调用会重复加分——调用方必须保证在"事实首次成立"的那一次调用
     * （例如订单完结事件只发一次），本服务不做业务幂等键
     * （业务事件唯一键提案见类尾 GR-02 备注）。
     *
     * <p><b>UGC 类日封顶（GR-02）</b>：可刷的 UGC 动作（发帖/评论/点赞给出/被点赞）按
     * {@link #UGC_DAILY_CAPS} 每账号每校园自然日封顶——达到上限后<b>静默不发</b>（事实照常成立，
     * 只是不再发分；这是防刷产品语义而非失败，调用方无感知）。跑腿完成/二手成交是低频高价值
     * 事实，不设封顶。
     */
    public void awardPoints(PublicId accountId, PointReason reason, String refType) {
        long delta = reason.delta();
        if (delta == 0) {
            return;
        }
        int cap = ugcCapOf(reason);
        if (countActionsOn(accountId, List.of(reason), currentCampusDate()) >= cap) {
            return;
        }
        growth.applyPointsDelta(accountId, delta, reason.name(), refType);
    }

    /**
     * 删除已发分内容时的对冲回收（GR-02）：按原发的分值发一笔负向流水
     * （{@code <原reason>_OFFSET}，如 {@code POST_OFFSET}）。
     *
     * <p>双守卫都裁决在本方法内（调用方无需预检）：
     * <ul>
     *   <li>原事实行不存在（当时已触日封顶未得分）→ 不扣，防余额成负；</li>
     *   <li>OFFSET 行已存在（重复回收）→ 幂等跳过。</li>
     * </ul>
     */
    public void revokeAwardedPoints(PublicId accountId, PointReason originalReason, String refType) {
        long delta = originalReason.delta();
        if (delta == 0) {
            return;
        }
        String offsetReason = originalReason.name() + "_OFFSET";
        if (growth.countByRef(accountId, originalReason.name(), refType) == 0) {
            return;
        }
        if (growth.countByRef(accountId, offsetReason, refType) > 0) {
            return;
        }
        growth.applyPointsDelta(accountId, -delta, offsetReason, refType);
    }

    /**
     * 原事实是否发过正分（GR-02 对冲回收的前置判定）：按 (账号, reason, refType) 精确查流水。
     */
    public boolean hasAwardedPoints(PublicId accountId, PointReason reason, String refType) {
        return growth.countByRef(accountId, reason.name(), refType) > 0;
    }

    // ------------------------------------------------------------------ 管理端

    /** 管理端查看某用户的成长画像：积分 / 等级 / 近期签到。 */
    public AdminGrowthView adminGrowth(PublicId accountId) {
        GrowthRepository.PointsView points = growth.findPoints(accountId);
        List<GrowthRepository.SignInRow> recent = growth.recentSignIns(accountId, 30);
        return new AdminGrowthView(
                points.totalPoints(),
                GrowthLevel.of(points.totalPoints()).label(),
                recent.stream()
                        .map(r -> new AdminGrowthView.SignIn(r.signDate(), r.streakDays(), r.pointsEarned()))
                        .toList());
    }

    // ------------------------------------------------------------------ 契约形状（视图）

    /** 我的积分视图。 */
    public record PointsView(long totalPoints, String level, String levelLabel, long pointsToNext,
                             int levelProgressPercent, LocalDateTime updatedAt) {
    }

    /** 积分流水行。 */
    public record PointsLogRow(UUID id, long delta, String reason, String refType, LocalDateTime createdAt) {
    }

    /** 积分流水分页。 */
    public record PointsLogPage(List<PointsLogRow> rows, UUID nextCursor, boolean hasMore) {
        public PointsLogPage {
            rows = List.copyOf(rows);
        }
    }

    /** 签到结果视图。 */
    public record SignInView(LocalDate signDate, int streakDays, int pointsEarned, String levelLabel) {
    }

    /** 管理端成长画像。 */
    public record AdminGrowthView(long totalPoints, String levelLabel,
                                  List<SignIn> recentSignIns) {
        public AdminGrowthView {
            recentSignIns = List.copyOf(recentSignIns);
        }
        /** 近期签到一行。 */
        public record SignIn(LocalDate signDate, int streakDays, int pointsEarned) {
        }
    }

    // ------------------------------------------------------------------ 动作枚举

    /** 积分动作与分值（业务接线点唯一口径）。 */
    public enum PointReason {
        POST(5),
        COMMENT(2),
        /** 删除已发分内容时的对冲回收（GR-02）：负向流水行，分值取原发 delta 的负值。 */
        POST_OFFSET(0),
        COMMENT_OFFSET(0),
        LIKE_GIVEN(1),
        LIKE_RECEIVED(1),
        ERRAND_COMPLETE(10),
        SECONDHAND_DEAL(10),
        SIGN_IN(3),
        /** 邀请人奖励（V133）：每成功邀请一位同校同学。 */
        INVITE_INVITER(30),
        /** 被邀请人奖励（V133）：首次使用邀请码。 */
        INVITE_INVITEE(10),
        /** 邀请阶梯达成额外积分（V136）：分值由 {@code InviteTier} 给出，本枚举 delta 不参与计算。 */
        INVITE_TIER_BONUS(0),
        /** 每日任务奖励（V134）：分值由任务定义给出，本枚举 delta 不参与计算。 */
        TASK_REWARD(0),
        /** 积分兑换花费（V135）：负向流水，分值由目录行的 costPoints 给出，本枚举 delta 不参与计算。 */
        REDEEM(0),
        /** 撤销兑换退回（V135）：正向流水，分值取原兑换的 costPoints。 */
        REDEEM_REFUND(0),
        ADMIN_ADJUST(0);

        private final int delta;

        PointReason(int delta) {
            this.delta = delta;
        }

        public int delta() {
            return delta;
        }
    }
}
