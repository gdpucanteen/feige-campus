package com.feige.v2.web.rest.identity;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.GrowthTaskApplicationService;
import com.feige.v2.identity.application.InviteApplicationService;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 邀请码用户侧交付面（V133 + V136 + V137 + V140）：我的邀请码、生成/复用、兑换、阶梯进度、
 * 每位被邀请人的任务进度，以及本校邀请排行榜。
 *
 * <p>租户与账号只来自签名态；请求体只有邀请码文本，查询参数只有一个窗口词表，
 * 没有任何 schoolId/accountId 入参。
 */
@RestController
@RequestMapping("/api/v2/invites")
public class V2InviteController {

    private final InviteApplicationService invites;

    public V2InviteController(InviteApplicationService invites) {
        this.invites = invites;
    }

    /** 契约 {@code GET /api/v2/invites/me}：我的码（可能尚未生成）与邀请成绩。 */
    @GetMapping("/me")
    public InviteSummaryView summary(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        InviteApplicationService.InviteSummaryView view = invites.summary(actor.tenantId(), actor.actorId());
        return new InviteSummaryView(view.code() == null ? null : InviteCodeView.of(view.code()),
                view.invitedCount(), view.pointsEarned(),
                view.tiers().stream().map(InviteTierView::of).toList());
    }

    /** 契约 {@code POST /api/v2/invites/me/code}：生成或复用我的邀请码（有效码原样返回）。 */
    @PostMapping("/me/code")
    public InviteCodeView ensureCode(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        return InviteCodeView.of(invites.ensureCode(actor.tenantId(), actor.actorId()));
    }

    /** 契约 {@code POST /api/v2/invites/redeem}：兑换同校邀请码；同码重复提交幂等返回首次结果。 */
    @PostMapping("/redeem")
    public RedeemResultView redeem(@RequestBody @Valid RedeemRequest body, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        InviteApplicationService.RedeemResult result =
                invites.redeem(actor.tenantId(), actor.actorId(), body.code());
        return new RedeemResultView(result.code(), result.inviterRewardPoints(), result.inviteeRewardPoints(),
                result.alreadyRedeemed(), result.redeemedAt(), result.tierBonusPoints(), result.tiersAchieved());
    }

    /** 契约 {@code GET /api/v2/invites/me/invitees}：每位被邀请人的任务进度（V137，只读）。 */
    @GetMapping("/me/invitees")
    public List<InviteeProgressView> inviteeProgress(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        return invites.listInviteeProgress(actor.tenantId(), actor.actorId()).stream()
                .map(InviteeProgressView::of)
                .toList();
    }

    /**
     * 契约 {@code GET /api/v2/invites/leaderboard}：本校邀请排行榜（V140，只读）。
     *
     * <p>{@code window} 是唯一的入参，且只有词表里三个值：拼错按 400 拒，不静默回落到某个默认窗口。
     * 行数由服务侧常量固定（前 20），不开放 limit——一个能被客户端调大的 limit 就是一张
     * 无上限的同学名单。
     */
    @GetMapping("/leaderboard")
    public InviteLeaderboardView leaderboard(@RequestParam(required = false, defaultValue = "WEEK") String window,
                                             HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        InviteApplicationService.InviteLeaderboardView view =
                invites.leaderboard(actor.tenantId(), actor.actorId(), window);
        return new InviteLeaderboardView(view.window(),
                view.rows().stream().map(LeaderboardRowView::of).toList(), view.myRank(), view.myInvitedCount());
    }

    /** 契约 {@code InviteCode}。 */
    public record InviteCodeView(String code, String state, int maxUses, int usedCount, Instant expiresAt,
                                 Instant createdAt) {

        static InviteCodeView of(InviteApplicationService.InviteCodeView view) {
            return new InviteCodeView(view.code(), view.state(), view.maxUses(), view.usedCount(),
                    view.expiresAt(), view.createdAt());
        }
    }

    /** 契约 {@code InviteTierProgress}。 */
    public record InviteTierView(int tier, int threshold, int bonusPoints, boolean achieved, Instant achievedAt) {

        static InviteTierView of(InviteApplicationService.InviteTierView view) {
            return new InviteTierView(view.tier(), view.threshold(), view.bonusPoints(), view.achieved(),
                    view.achievedAt());
        }
    }

    /** 契约 {@code InviteSummary}。 */
    public record InviteSummaryView(InviteCodeView code, long invitedCount, long pointsEarned,
                                    List<InviteTierView> tiers) {
    }

    /** 契约 {@code InviteRedeemRequest}。 */
    public record RedeemRequest(@NotBlank @Size(max = 16) String code) {
    }

    /** 契约 {@code InviteRedeemResult}。 */
    public record RedeemResultView(String code, int inviterRewardPoints, int inviteeRewardPoints,
                                   boolean alreadyRedeemed, Instant redeemedAt, int tierBonusPoints,
                                   List<Integer> tiersAchieved) {
    }

    /** 契约 {@code InviteeTaskProgress}：与每日任务 {@code GrowthTaskItem} 同字段（口径同源）。 */
    public record InviteeTaskView(String code, int target, int progress, boolean completed, boolean claimed,
                                  int rewardPoints) {

        static InviteeTaskView of(GrowthTaskApplicationService.TaskProgressView view) {
            return new InviteeTaskView(view.code(), view.target(), view.progress(), view.completed(),
                    view.claimed(), view.rewardPoints());
        }
    }

    /** 契约 {@code InviteeProgressView}：一位被邀请人（昵称掩码）+ 今日六项任务进度。 */
    public record InviteeProgressView(String inviteeId, String nicknameMasked, Instant redeemedAt,
                                      List<InviteeTaskView> tasks) {

        static InviteeProgressView of(InviteApplicationService.InviteeProgressView view) {
            return new InviteeProgressView(view.inviteeId().value(), view.nicknameMasked(), view.redeemedAt(),
                    view.tasks().stream().map(InviteeTaskView::of).toList());
        }
    }

    /** 契约 {@code InviteLeaderboardRow}：一行榜单（竞赛式名次 + 掩码昵称 + 邀请人数）。 */
    public record LeaderboardRowView(int rank, String nicknameMasked, long invitedCount) {

        static LeaderboardRowView of(InviteApplicationService.LeaderboardRowView row) {
            return new LeaderboardRowView(row.rank(), row.nicknameMasked(), row.invitedCount());
        }
    }

    /** 契约 {@code InviteLeaderboard}：窗口、榜单与前 20 名之外的"我的名次"。 */
    public record InviteLeaderboardView(String window, List<LeaderboardRowView> rows, int myRank,
                                        long myInvitedCount) {
    }
}
