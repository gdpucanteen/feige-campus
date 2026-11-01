package com.feige.v2.web.rest.identity;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.GrowthTaskApplicationService;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 每日任务用户侧交付面（V134）：今日进度与领取。
 *
 * <p>任务码是固定词表；进度来自当日积分流水，领取按自然日幂等。
 * 租户/账号只取签名态，无请求参数。
 */
@RestController
@RequestMapping("/api/v2/tasks")
public class V2GrowthTaskController {

    private final GrowthTaskApplicationService tasks;

    public V2GrowthTaskController(GrowthTaskApplicationService tasks) {
        this.tasks = tasks;
    }

    /** 契约 {@code GET /api/v2/tasks/today}：今日任务与进度/领取状态。 */
    @GetMapping("/today")
    public TodayTasksView today(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        GrowthTaskApplicationService.TodayTasksView view = tasks.today(actor.actorId());
        List<TaskItemView> items = view.tasks().stream()
                .map(task -> new TaskItemView(task.code(), task.target(), task.progress(), task.completed(),
                        task.claimed(), task.rewardPoints()))
                .toList();
        return new TodayTasksView(view.date(), items);
    }

    /** 契约 {@code POST /api/v2/tasks/{code}/claim}：领取今日任务奖励；已领取幂等返回首次值。 */
    @PostMapping("/{code}/claim")
    public ClaimResultView claim(@PathVariable String code, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        GrowthTaskApplicationService.ClaimResultView result = tasks.claim(actor.actorId(), code);
        return new ClaimResultView(result.code(), result.rewardPoints(), result.alreadyClaimed(),
                result.claimedAt());
    }

    /** 契约 {@code GrowthTaskItem}。 */
    public record TaskItemView(String code, int target, int progress, boolean completed, boolean claimed,
                               int rewardPoints) {
    }

    /** 契约 {@code GrowthTaskToday}。 */
    public record TodayTasksView(String date, List<TaskItemView> tasks) {
    }

    /** 契约 {@code GrowthTaskClaimResult}。 */
    public record ClaimResultView(String code, int rewardPoints, boolean alreadyClaimed, Instant claimedAt) {
    }
}
