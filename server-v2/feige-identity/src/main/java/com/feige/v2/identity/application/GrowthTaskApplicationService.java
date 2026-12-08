package com.feige.v2.identity.application;

import com.feige.v2.contracts.tenant.ActiveTenant;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.feige.v2.identity.domain.TaskClaim;
import com.feige.v2.identity.port.GrowthTaskRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 每日任务用例（V134）：今日任务进度、按天领取奖励。
 *
 * <p>进度只取当日积分流水（动作已发生 = 积分已发放），不另存进度表；领取事实按
 * {@code (account, task, 自然日)} 唯一，重复领取幂等返回首次奖励值，不重复加分。
 * 领取与奖励积分同一事务：加分失败则领取行一起回滚。
 */
public class GrowthTaskApplicationService {

    private final GrowthTaskRepository claims;
    private final GrowthApplicationService growth;
    private final UnitOfWork unitOfWork;
    private final TimeProvider time;

    public GrowthTaskApplicationService(GrowthTaskRepository claims, GrowthApplicationService growth,
                                        UnitOfWork unitOfWork, TimeProvider time) {
        this.claims = Objects.requireNonNull(claims, "claims");
        this.growth = Objects.requireNonNull(growth, "growth");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.time = Objects.requireNonNull(time, "time");
    }

    public record TaskProgressView(String code, int target, int progress, boolean completed, boolean claimed,
                                   int rewardPoints) {
    }

    public record TodayTasksView(String date, List<TaskProgressView> tasks) {
        public TodayTasksView {
            tasks = List.copyOf(tasks);
        }
    }

    public record ClaimResultView(String code, int rewardPoints, boolean alreadyClaimed, Instant claimedAt) {
    }

    /** 今日任务列表：进度按当日流水现算，领取状态按当日领取行。 */
    public TodayTasksView today(PublicId accountId) {
        Objects.requireNonNull(accountId, "accountId");
        LocalDate day = growth.currentCampusDate();
        Map<String, TaskClaim> claimed = claims.claimsOn(accountId, day).stream()
                .collect(Collectors.toMap(TaskClaim::taskCode, Function.identity(), (left, right) -> left));
        List<TaskProgressView> tasks = java.util.Arrays.stream(GrowthTask.values())
                .map(task -> {
                    long progress = growth.countActionsOn(accountId, task.sources(), day);
                    int shown = (int) Math.min(progress, Integer.MAX_VALUE);
                    return new TaskProgressView(task.code(), task.target(), shown,
                            progress >= task.target(), claimed.containsKey(task.code()), task.rewardPoints());
                })
                .toList();
        return new TodayTasksView(day.toString(), tasks);
    }

    /**
     * 领取任务奖励：未完成 409；已领取幂等返回首次奖励值；未知任务码 404。
     */
    public ClaimResultView claim(ActiveTenant actor, String rawCode) {
        growth.requireIncentiveJoin(actor);
        PublicId accountId = actor.actorId();
        Objects.requireNonNull(accountId, "accountId");
        GrowthTask task = GrowthTask.parse(rawCode)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("任务不存在: " + rawCode));
        LocalDate day = growth.currentCampusDate();
        Instant now = time.now();
        return unitOfWork.inTransaction(() -> {
            Optional<TaskClaim> existing = claims.findClaim(accountId, task.code(), day);
            if (existing.isPresent()) {
                return replay(existing.get());
            }
            long progress = growth.countActionsOn(accountId, task.sources(), day);
            if (progress < task.target()) {
                throw ErrorCode.CONFLICT.of("任务尚未完成（进度 " + Math.min(progress, Integer.MAX_VALUE)
                        + "/" + task.target() + "）");
            }
            TaskClaim claim = new TaskClaim(PublicId.random(), accountId, task.code(), day, task.rewardPoints(), now);
            if (!claims.insert(claim)) {
                // 并发双击：输家回读赢家的领取行，幂等返回，不重复加分。
                TaskClaim latest = claims.findClaim(accountId, task.code(), day)
                        .orElseThrow(() -> ErrorCode.CONFLICT.of("领取冲突，请重试"));
                return replay(latest);
            }
            growth.awardTaskPoints(accountId, task.rewardPoints());
            return new ClaimResultView(task.code(), task.rewardPoints(), false, now);
        });
    }

    private static ClaimResultView replay(TaskClaim claim) {
        return new ClaimResultView(claim.taskCode(), claim.rewardPoints(), true, claim.createdAt());
    }
}
