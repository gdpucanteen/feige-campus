package com.feige.v2.identity.application;

import com.feige.v2.contracts.tenant.ActiveTenant;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.feige.v2.identity.domain.Account;
import com.feige.v2.identity.domain.InviteCode;
import com.feige.v2.identity.domain.InviteLeaderboardWindow;
import com.feige.v2.identity.domain.InviteRedemption;
import com.feige.v2.identity.domain.InviteTier;
import com.feige.v2.identity.domain.InviteTierAward;
import com.feige.v2.identity.domain.InviterRank;
import com.feige.v2.identity.port.AccountRepository;
import com.feige.v2.identity.port.InviteRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 邀请码用例（V133 + V136 + V137 + V140）：生成/复用我的邀请码、兑换邀请码、查看邀请成绩与阶梯进度，
 * 推广者查看每位被邀请人的任务进度，以及本校邀请排行榜。
 *
 * <p><b>兑换的三条硬规则</b>：
 * <ol>
 *   <li>同校：邀请码的租户必须与兑换人的当前学校一致，跨校码按"不存在"处理（不泄露别校码）；</li>
 *   <li>一人一次：{@code uk_invite_invitee} 终身兜底；同一张码的重复提交幂等返回首次结果，
 *       换一张码再试 409；</li>
 *   <li>次数/有效期裁决在 SQL 的条件 UPDATE 上（{@link InviteRepository#claimUse}），
 *       预读只用于生成错误消息。</li>
 * </ol>
 *
 * <p>奖励积分走增长体系（邀请人 {@value #INVITER_POINTS}、被邀请人 {@value #INVITEE_POINTS}），
 * 与兑换行同一事务：兑换事实落库失败则积分一起回滚，不存在"加了分却没有邀请记录"。
 *
 * <p><b>阶梯奖励（V136）为什么不会重发也不会漏发</b>：达成判定读的是"本校累计邀请人数"，
 * 发没发过只问 {@code uk_tier_award(tenant_id, account_id, tier)}——每一次兑换都把所有
 * "人数已够"的档逐档补记一次，唯一键挡住重复。读视图可能偏旧（并发兑换），后果只会是
 * 某一档推迟到下一次兑换再发，绝不会双发；兑换开头改用 {@link InviteRepository#lockByCode}
 * 的行锁把同码并发排在锁外，使本事务后续计数读到对手已提交的行，把这个推迟窗口也关掉。
 */
public class InviteApplicationService {

    static final int INVITER_POINTS = 30;
    static final int INVITEE_POINTS = 10;
    static final Duration CODE_TTL = Duration.ofDays(180);
    /** 榜单一次最多给这么长：一张校园榜不需要前 500 名，而这个数就是那条 SQL 的 limit。 */
    public static final int LEADERBOARD_ROWS = 20;
    private static final int CODE_ATTEMPTS = 5;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final InviteRepository invites;
    private final GrowthApplicationService growth;
    /** 被邀请人昵称只读掩码视图用；绝不回手机号/凭据（V137 信息面最小化）。 */
    private final AccountRepository accounts;
    /** 被邀请人任务进度复用每日任务的同一口径（V137）；只调读路径 today()。 */
    private final GrowthTaskApplicationService tasks;
    private final UnitOfWork unitOfWork;
    private final TimeProvider time;

    public InviteApplicationService(InviteRepository invites, GrowthApplicationService growth,
                                    AccountRepository accounts, GrowthTaskApplicationService tasks,
                                    UnitOfWork unitOfWork, TimeProvider time) {
        this.invites = Objects.requireNonNull(invites, "invites");
        this.growth = Objects.requireNonNull(growth, "growth");
        this.accounts = Objects.requireNonNull(accounts, "accounts");
        this.tasks = Objects.requireNonNull(tasks, "tasks");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.time = Objects.requireNonNull(time, "time");
    }

    // ------------------------------------------------------------------ 视图

    public record InviteCodeView(String code, String state, int maxUses, int usedCount, Instant expiresAt,
                                 Instant createdAt) {
    }

    /** 一档阶梯的进度视图：{@code achieved} 只回答"库里有没有这一档的达成行"。 */
    public record InviteTierView(int tier, int threshold, int bonusPoints, boolean achieved, Instant achievedAt) {
    }

    public record InviteSummaryView(InviteCodeView code, long invitedCount, long pointsEarned,
                                    List<InviteTierView> tiers) {
        public InviteSummaryView {
            tiers = List.copyOf(tiers);
        }
    }

    public record RedeemResult(String code, int inviterRewardPoints, int inviteeRewardPoints,
                               boolean alreadyRedeemed, Instant redeemedAt, int tierBonusPoints,
                               List<Integer> tiersAchieved) {
        public RedeemResult {
            tiersAchieved = List.copyOf(tiersAchieved);
        }
    }

    /**
     * 一位被邀请人的任务进度（V137）：{@code tasks} 直接复用每日任务的
     * {@link GrowthTaskApplicationService.TaskProgressView}——口径只此一份，不造第二套。
     * {@code nicknameMasked} 只留首字符（空名给空串），被邀请人身份面最小化。
     */
    public record InviteeProgressView(PublicId inviteeId, String nicknameMasked, Instant redeemedAt,
                                      List<GrowthTaskApplicationService.TaskProgressView> tasks) {
        public InviteeProgressView {
            tasks = List.copyOf(tasks);
        }
    }

    /**
     * 排行榜一行（V140）。{@code rank} 是<b>竞赛式名次</b>（1、2、2、4）：并列的人拿到同一个号，
     * 下一个号跳过占用的位次——这样"并列第 2"不会出现"第 2 和第 3"这种把同成绩拆开的假序。
     * 昵称沿用被邀请人进度那套掩码，只回首字符。
     */
    public record LeaderboardRowView(int rank, String nicknameMasked, long invitedCount) {
    }

    /**
     * 邀请排行榜（V140）：窗口 + 前 {@link #LEADERBOARD_ROWS} 行 + 我自己的名次。
     *
     * <p>{@code myRank=0} 表示"本窗口还没邀请成功过，无名次"，而不是"第 0 名"；
     * 与 {@code myInvitedCount=0} 同时出现，前端据此画"暂无名次，邀请第一位同学"。
     */
    public record InviteLeaderboardView(String window, List<LeaderboardRowView> rows, int myRank,
                                        long myInvitedCount) {
        public InviteLeaderboardView {
            rows = List.copyOf(rows);
        }
    }

    // ------------------------------------------------------------------ 用户侧

    /** 我的邀请码与成绩；从未生成过码时 {@code code=null}（不产生写副作用）。 */
    public InviteSummaryView summary(long tenantId, PublicId accountId) {
        Instant now = time.now();
        Optional<InviteCode> active = invites.findActiveByInviter(tenantId, accountId);
        InviteCodeView view = active.filter(code -> code.usableAt(now)).map(InviteApplicationService::viewOf)
                .orElse(null);
        long invitedCount = invites.countRedemptions(tenantId, accountId);
        return new InviteSummaryView(view, invitedCount, invites.sumInviterPoints(tenantId, accountId),
                tierViews(invites.listTierAwards(tenantId, accountId)));
    }

    /**
     * 生成或复用我的邀请码：有效码原样返回；已用尽/已过期则作废后换新码。
     *
     * <p>幂等键是库上的"同校一人一张有效码"唯一键：并发两次请求只会有一张码胜出，
     * 输家回读赢家那张返回。
     */
    public InviteCodeView ensureCode(ActiveTenant actor) {
        growth.requireIncentiveJoin(actor);
        long tenantId = actor.tenantId();
        PublicId accountId = actor.actorId();
        Instant now = time.now();
        return unitOfWork.inTransaction(() -> {
            Optional<InviteCode> existing = invites.findActiveByInviter(tenantId, accountId);
            if (existing.isPresent() && existing.get().usableAt(now)) {
                return viewOf(existing.get());
            }
            existing.ifPresent(code -> invites.updateCode(code.disabled(now), code.version()));
            for (int attempt = 0; attempt < CODE_ATTEMPTS; attempt++) {
                InviteCode candidate = InviteCode.create(PublicId.random(), tenantId, accountId, randomCode(),
                        InviteCode.DEFAULT_MAX_USES, now.plus(CODE_TTL), now);
                if (invites.insertCode(candidate)) {
                    return viewOf(candidate);
                }
                Optional<InviteCode> raced = invites.findActiveByInviter(tenantId, accountId);
                if (raced.isPresent() && raced.get().usableAt(now)) {
                    return viewOf(raced.get());
                }
            }
            throw ErrorCode.CONFLICT.of("邀请码生成冲突，请重试");
        });
    }

    /**
     * 兑换邀请码。重复提交同一张码返回首次结果（不再加分）；用别人的码再试 409。
     * 跨校码与不存在的码同口径 404。
     *
     * <p>本次兑换若让邀请人跨过某个阶梯门槛，阶梯积分与兑换行、双方奖励在同一事务发放；
     * 重放路径（{@code alreadyRedeemed=true}）不重复发阶梯。
     */
    public RedeemResult redeem(ActiveTenant actor, String rawCode) {
        growth.requireIncentiveJoin(actor);
        long tenantId = actor.tenantId();
        PublicId inviteeId = actor.actorId();
        String code = normalize(rawCode);
        Instant now = time.now();
        return unitOfWork.inTransaction(() -> {
            InviteCode invite = invites.lockByCode(code)
                    .filter(row -> row.tenantId() == tenantId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("邀请码不存在或已失效"));
            if (invite.inviterId().equals(inviteeId)) {
                throw ErrorCode.CONFLICT.of("不能使用自己的邀请码");
            }
            Optional<InviteRedemption> prior = invites.findRedemptionByInvitee(inviteeId);
            if (prior.isPresent()) {
                if (prior.get().codeId().equals(invite.id())) {
                    return new RedeemResult(invite.code(), prior.get().inviterPoints(), prior.get().inviteePoints(),
                            true, prior.get().createdAt(), 0, List.of());
                }
                throw ErrorCode.CONFLICT.of("你已使用过邀请码，不能重复兑换");
            }
            String reason = invite.unusableReason(now);
            if (reason != null) {
                throw ErrorCode.CONFLICT.of(reason);
            }
            if (!invites.claimUse(invite.id(), tenantId, now)) {
                InviteCode latest = invites.findByCode(code).orElse(invite);
                throw ErrorCode.CONFLICT.of(Objects.requireNonNullElse(latest.unusableReason(now), "邀请码暂不可用"));
            }
            InviteRedemption redemption = new InviteRedemption(PublicId.random(), tenantId, invite.id(),
                    invite.inviterId(), inviteeId, INVITER_POINTS, INVITEE_POINTS, now);
            if (!invites.insertRedemption(redemption)) {
                throw ErrorCode.CONFLICT.of("你已使用过邀请码，不能重复兑换");
            }
            growth.awardPoints(invite.inviterId(), GrowthApplicationService.PointReason.INVITE_INVITER, "invite");
            growth.awardPoints(inviteeId, GrowthApplicationService.PointReason.INVITE_INVITEE, "invite");
            List<InviteTier> awarded = awardPendingTiers(tenantId, invite.inviterId(), now);
            return new RedeemResult(invite.code(), INVITER_POINTS, INVITEE_POINTS, false, now,
                    awarded.stream().mapToInt(InviteTier::bonusPoints).sum(),
                    awarded.stream().map(InviteTier::tier).toList());
        });
    }

    /**
     * 我的每一位被邀请人"还差什么任务"（V137）：读本校兑换事实（by inviter），
     * 对每位被邀请人现算<b>今天</b>的六项任务进度——口径与被邀请人自己看到的
     * "今日任务"完全同源（{@link GrowthTaskApplicationService#today}）。
     *
     * <p>信息面最小化：昵称只回首字符掩码，不回手机号/学号/凭据；进度只回
     * 每日任务词表内的六个 code。读取路径不产生写副作用，也不包事务（与 {@link #summary}
     * 同口径：多次读不一致的后果仅是进度值相差毫秒级，不值得为它上锁）。
     */
    public List<InviteeProgressView> listInviteeProgress(long tenantId, PublicId inviterId) {
        List<InviteRedemption> redemptions = invites.listRedemptionsByInviter(tenantId, inviterId);
        return redemptions.stream()
                .map(redemption -> new InviteeProgressView(redemption.inviteeId(),
                        maskNickname(redemption.inviteeId()), redemption.createdAt(),
                        tasks.today(redemption.inviteeId()).tasks()))
                .toList();
    }

    /**
     * 昵称掩码：取首字符 + "**"（如 {@code 张三 → 张**}）；空名/账号缺失回空串，
     * 不发明"同学"之类的占位文案——展示侧自行决定空值长什么样。
     */
    private String maskNickname(PublicId inviteeId) {
        return accounts.findById(inviteeId)
                .map(Account::displayName)
                .filter(name -> !name.isBlank())
                .map(name -> name.substring(0, 1) + "**")
                .orElse("");
    }

    /**
     * 本校邀请排行榜（V140）。窗口解析、名次算法、信息面都在这一处，别处不算第二遍。
     *
     * <p><b>两次聚合必须同口径</b>：榜单行的名次在前 {@value #LEADERBOARD_ROWS} 行里就地推
     * （竞赛式：并列同号），"我的名次"另走一条"成绩严格大于我的人数 + 1"。我没出榜时这两条
     * 必须给出同一个数——这是本方法唯一的正确性风险，所以有回归测试专门钉它。
     *
     * <p><b>纯读、不包事务</b>：与 {@link #summary}、{@link #listInviteeProgress} 同口径。
     * 三条聚合之间若有并发兑换，后果是榜单某一行与"我的名次"相差一位；为一张展示榜上读锁不值。
     *
     * <p><b>信息面</b>：只出同校同学的掩码昵称与邀请人数。一所小学里"某窗口邀请 3 人"加上首字
     * 昵称可能重新指向具体某个人——这是排行榜固有的代价；掩码沿用 V137 已有口径，不发明更强的
     * 承诺，也绝不回手机号/学号/凭据。
     */
    public InviteLeaderboardView leaderboard(long tenantId, PublicId accountId, String rawWindow) {
        InviteLeaderboardWindow window = InviteLeaderboardWindow.parse(rawWindow);
        Instant cutoff = window.cutoff(time.now());
        List<LeaderboardRowView> rows = rankedRows(invites.rankInviters(tenantId, cutoff, LEADERBOARD_ROWS));
        long myCount = invites.inviterRankOf(tenantId, accountId, cutoff)
                .map(InviterRank::invitedCount).orElse(0L);
        // 0 人无名次可报：给 0 而不是 1，免得把"从没邀请过"画成"并列第 1"。
        int myRank = myCount == 0 ? 0 : Math.toIntExact(invites.countInvitersAbove(tenantId, myCount, cutoff)) + 1;
        return new InviteLeaderboardView(window.name(), rows, myRank, myCount);
    }

    // ------------------------------------------------------------------ 内部

    /**
     * 竞赛式名次（1、2、2、4）：降序列表里一行的名次 = 它前面<b>成绩严格更大</b>的不同成绩数 + 1。
     * 只在输入已按成绩降序时成立——排序是那条 {@code GROUP BY} SQL 的职责，这里既不重排也不复校，
     * 因为"排错了"应当表现为仓储红，而不是被应用层默默纠正好。
     */
    private List<LeaderboardRowView> rankedRows(List<InviterRank> sortedByCountDesc) {
        List<LeaderboardRowView> rows = new ArrayList<>(sortedByCountDesc.size());
        int rank = 0;
        long previousCount = -1;
        for (int index = 0; index < sortedByCountDesc.size(); index++) {
            InviterRank row = sortedByCountDesc.get(index);
            if (row.invitedCount() != previousCount) {
                rank = index + 1;
                previousCount = row.invitedCount();
            }
            rows.add(new LeaderboardRowView(rank, maskNickname(row.inviterId()), row.invitedCount()));
        }
        return rows;
    }

    /**
     * 逐档补记"人数已经够了"的阶梯：真正裁决是 {@code uk_tier_award} 的唯一键
     * （{@link InviteRepository#insertTierAward} 返回 false = 这一档已经发过）。
     * 只有插进新行的一档才发放积分，因此重复调用与并发兑换都不会双发。
     *
     * @return 本次新达成的档（按档位升序）；空集 = 没有跨过任何门槛
     */
    private List<InviteTier> awardPendingTiers(long tenantId, PublicId inviterId, Instant now) {
        long invitedCount = invites.countRedemptions(tenantId, inviterId);
        return InviteTier.achievedBy(invitedCount).stream()
                .filter(tier -> invites.insertTierAward(
                        InviteTierAward.of(tier, PublicId.random(), tenantId, inviterId, invitedCount, now)))
                .peek(tier -> growth.awardInviteTierPoints(inviterId, tier.bonusPoints()))
                .toList();
    }

    /**
     * 阶梯进度视图：已达成的档读达成行里的快照（改档位分值不影响历史凭证），
     * 未达成的档读当前策略。库里出现当前策略没有的编号时按当前策略显示，不凭空造
     * 一个"已达成"——那说明代码与数据不一致，宁可少显示一档。
     */
    private static List<InviteTierView> tierViews(List<InviteTierAward> awards) {
        Map<Integer, InviteTierAward> achieved = awards.stream()
                .collect(Collectors.toMap(InviteTierAward::tier, Function.identity(), (first, second) -> first));
        return Arrays.stream(InviteTier.values())
                .map(tier -> {
                    InviteTierAward award = achieved.get(tier.tier());
                    return award == null
                            ? new InviteTierView(tier.tier(), tier.threshold(), tier.bonusPoints(), false, null)
                            : new InviteTierView(tier.tier(), award.threshold(), award.bonusPoints(), true,
                                    award.createdAt());
                })
                .toList();
    }

    private static InviteCodeView viewOf(InviteCode code) {
        return new InviteCodeView(code.code(), code.state(), code.maxUses(), code.usedCount(),
                code.expiresAt(), code.createdAt());
    }

    /** 用户输入归一：去空白、转大写、把易混字符映射回 Crockford（I/L→1、O→0）。 */
    static String normalize(String rawCode) {
        if (rawCode == null || rawCode.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("请输入邀请码");
        }
        String normalized = rawCode.trim().toUpperCase(java.util.Locale.ROOT)
                .replace('I', '1').replace('L', '1').replace('O', '0');
        if (!InviteCode.CODE_SHAPE.matcher(normalized).matches()) {
            throw ErrorCode.VALIDATION_FAILED.of("邀请码格式不正确");
        }
        return normalized;
    }

    private static String randomCode() {
        StringBuilder builder = new StringBuilder(InviteCode.CODE_LENGTH);
        for (int i = 0; i < InviteCode.CODE_LENGTH; i++) {
            builder.append(InviteCode.ALPHABET.charAt(RANDOM.nextInt(InviteCode.ALPHABET.length())));
        }
        return builder.toString();
    }
}
