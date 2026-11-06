package com.feige.v2.identity.port;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.feige.v2.kernel.id.PublicId;

/**
 * 用户成长体系（{@code user_points} / {@code user_points_log} / {@code sign_in_record}）的读写端口。
 *
 * <p>三张表全部 USER_OWNED：归属列是 {@code account_id}（BINARY(16)），不挂 tenant_id——
 * 积分是账号级事实，跨校跟随账号。所有方法都按账号主键直读，不带租户谓词。
 *
 * <p>事务边界由实现承担：{@link #applyPointsDelta} 必须在同一事务里 upsert 汇总行 + 追加流水；
 * {@link #insertSignIn} 撞 {@code uk_signin_account_date} 唯一键即返回 {@code false}
 * （今天已签），不做"先查后插"的竞态窗口。
 *
 * <p>注：原 {@code user_credit} 信用分表与本端口的 findCredit/adjustCredit 随 V115 整体下线。
 */
public interface GrowthRepository {

    /** 积分汇总行；没有行时 totalPoints 按 0 返回（首次加分时再 upsert）。 */
    PointsView findPoints(PublicId accountId);

    /**
     * 在同一事务里：upsert {@code user_points.total_points += delta}，并向 {@code user_points_log}
     * 追加一条流水。delta 可正可负（扣回场景）。
     */
    void applyPointsDelta(PublicId accountId, long delta, String reason, String refType);

    /**
     * 花费积分（V135 兑换）：只在账号汇总行余额足够时扣。
     *
     * <p>裁决是单条条件 UPDATE（{@code WHERE total_points >= cost}）：并发两次兑换都读到
     * 同一个余额就会扣成负数。扣不到（余额不足或还没有汇总行）返回 {@code false} 且
     * <b>不写流水</b>，调用方据此拒绝业务，不产生"扣了分却没兑到东西"的中间态。
     */
    boolean deductPointsIfSufficient(PublicId accountId, long cost, String reason, String refType);

    /** 积分流水游标分页：按 created_at DESC、id DESC；cursor 为上一页最后一行的 id。 */
    PointsLogPage listPointsLog(PublicId accountId, UUID cursor, int limit);

    /**
     * 数某账号在 [fromInclusive, toExclusive) 内、指定 reason 集合的流水行数（V134 任务进度）。
     * 只数事实，不读汇总行；区间是 UTC 时刻，自然日换算由应用层负责。
     */
    long countPointsLog(PublicId accountId, java.util.List<String> reasons,
                        java.time.Instant fromInclusive, java.time.Instant toExclusive);

    /**
     * 数某账号在指定 (reason, refType) 上的流水行数（GR-02 对冲回收前置判定）：
     * {@code refType} 是业务事实定位（如 {@code content:<uuid>}），精确等值匹配。
     */
    long countByRef(PublicId accountId, String reason, String refType);

    /** 最近一次签到行（含日期与连续天数）；从未签到返回 empty。 */
    Optional<SignInRow> latestSignIn(PublicId accountId);

    /**
     * 写入一条签到记录。撞 {@code uk_signin_account_date}（今天已签）返回 {@code false}；
     * 成功插入返回 {@code true}。
     */
    boolean insertSignIn(PublicId accountId, LocalDate signDate, int streakDays, int pointsEarned);

    /** 管理端：某账号的最近签到记录（最多 limit 条，倒序）。 */
    List<SignInRow> recentSignIns(PublicId accountId, int limit);

    /** 积分汇总读模型。 */
    record PointsView(long totalPoints, LocalDateTime updatedAt) {
    }

    /** 积分流水行。 */
    record PointsLogRow(UUID id, long delta, String reason, String refType, LocalDateTime createdAt) {
    }

    /** 流水分页。 */
    record PointsLogPage(List<PointsLogRow> rows, UUID nextCursor, boolean hasMore) {
        public PointsLogPage {
            rows = List.copyOf(rows);
        }
    }

    /** 签到行（读模型）。 */
    record SignInRow(LocalDate signDate, int streakDays, int pointsEarned, LocalDateTime createdAt) {
    }
}
