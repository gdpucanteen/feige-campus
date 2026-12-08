package com.feige.v2.identity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.feige.v2.identity.domain.Account;
import com.feige.v2.identity.domain.AccountStatus;
import com.feige.v2.identity.domain.InviteCode;
import com.feige.v2.identity.domain.InviteRedemption;
import com.feige.v2.identity.domain.InviteTier;
import com.feige.v2.identity.domain.InviteTierAward;
import com.feige.v2.identity.domain.InviterRank;
import com.feige.v2.identity.domain.TaskClaim;
import com.feige.v2.identity.port.AccountRepository;
import com.feige.v2.identity.port.GrowthRepository;
import com.feige.v2.identity.port.GrowthTaskRepository;
import com.feige.v2.identity.port.InviteRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("邀请码用例：建码复用、同校兑换、一人一次、积分奖励、阶梯达成与被邀请人进度（V133 + V136 + V137）")
class InviteApplicationServiceTest {

    private static final Instant T0 = Instant.parse("2026-10-31T00:00:00Z");
    private static final long SCHOOL = 101L;
    private static final long OTHER_SCHOOL = 202L;
    /** 被邀请人任务进度按"今天"现算：GrowthApplicationService 的自然日是真实时钟（Asia/Shanghai）。 */
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Shanghai"));

    private FakeInvites invites;
    private FakeGrowth growth;
    private FakeAccounts accounts;
    private FakeTaskClaims taskClaims;
    private InviteApplicationService service;

    @BeforeEach
    void setUp() {
        invites = new FakeInvites();
        growth = new FakeGrowth();
        accounts = new FakeAccounts();
        taskClaims = new FakeTaskClaims();
        GrowthApplicationService growthService = new GrowthApplicationService(growth);
        service = new InviteApplicationService(invites, growthService, accounts,
                new GrowthTaskApplicationService(taskClaims, growthService, UnitOfWork.passthrough(),
                        TimeProvider.fixed(T0)),
                UnitOfWork.passthrough(), TimeProvider.fixed(T0));
    }

    @Test
    @DisplayName("建码：首次生成 8 位码，再次调用原样返回；用尽后作废旧码并换新码")
    void ensureCodeReusesAndRotates() {
        PublicId inviter = PublicId.random();

        InviteApplicationService.InviteCodeView first = service.ensureCode(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, inviter));
        assertThat(first.code()).hasSize(8).matches(InviteCode.CODE_SHAPE.pattern());
        assertThat(service.ensureCode(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, inviter)).code()).isEqualTo(first.code());

        InviteCode old = invites.findActiveByInviter(SCHOOL, inviter).orElseThrow();
        invites.codes.put(old.id(), new InviteCode(old.id(), old.tenantId(), old.inviterId(), old.code(),
                InviteCode.ACTIVE, old.maxUses(), old.maxUses(), old.expiresAt(), old.createdAt(), old.updatedAt(),
                old.version()));

        InviteApplicationService.InviteCodeView rotated = service.ensureCode(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, inviter));
        assertThat(rotated.code()).isNotEqualTo(first.code());
        assertThat(invites.codes.get(old.id()).state()).isEqualTo(InviteCode.DISABLED);
    }

    @Test
    @DisplayName("兑换成功：邀请人 +30 / 被邀请人 +10，用掉一次、落兑换事实")
    void redeemAwardsBothSides() {
        PublicId inviter = PublicId.random();
        PublicId invitee = PublicId.random();
        seedCode(inviter, "ABCD2345", 20, 0, null);

        InviteApplicationService.RedeemResult result = service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, invitee), " abcd2345 ");

        assertThat(result.code()).isEqualTo("ABCD2345");
        assertThat(result.inviterRewardPoints()).isEqualTo(30);
        assertThat(result.inviteeRewardPoints()).isEqualTo(10);
        assertThat(result.alreadyRedeemed()).isFalse();
        assertThat(invites.findActiveByInviter(SCHOOL, inviter).orElseThrow().usedCount()).isEqualTo(1);
        assertThat(invites.findRedemptionByInvitee(invitee)).isPresent();
        assertThat(growth.awards).hasSize(2);
        assertThat(growth.awards.get(0)).containsExactly("INVITE_INVITER", "30", inviter.value());
        assertThat(growth.awards.get(1)).containsExactly("INVITE_INVITEE", "10", invitee.value());
    }

    @Test
    @DisplayName("同码重复兑换幂等返回首次结果且不再加分；换码再兑 409")
    void redeemReplayAndSecondCode() {
        PublicId inviter = PublicId.random();
        PublicId invitee = PublicId.random();
        seedCode(inviter, "ABCD2345", 20, 0, null);
        seedCode(inviter, "WXYZ6789", 20, 0, null);
        service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, invitee), "ABCD2345");

        InviteApplicationService.RedeemResult replay = service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, invitee), "ABCD2345");
        assertThat(replay.alreadyRedeemed()).isTrue();
        assertThat(replay.inviteeRewardPoints()).isEqualTo(10);
        assertThat(growth.awards).hasSize(2);

        assertThatThrownBy(() -> service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, invitee), "WXYZ6789"))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.CONFLICT))
                .hasMessageContaining("已使用过邀请码");
        assertThat(growth.awards).as("冲突路径不得加分").hasSize(2);
    }

    @Test
    @DisplayName("不能邀请自己；跨校码与不存在的码同口径 404；过期/用尽 409 点名原因")
    void rejectionRules() {
        PublicId inviter = PublicId.random();
        seedCode(inviter, "ABCD2345", 1, 0, null);

        assertThatThrownBy(() -> service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, inviter), "ABCD2345"))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("自己的邀请码");

        seedCode(OTHER_SCHOOL, PublicId.random(), "EFGH2345", 5, 0, null);
        assertThatThrownBy(() -> service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, PublicId.random()), "EFGH2345"))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));

        seedCode(PublicId.random(), "JKM23456", 5, 0, T0.minusSeconds(1));
        assertThatThrownBy(() -> service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, PublicId.random()), "JKM23456"))
                .hasMessageContaining("过期");

        seedCode(PublicId.random(), "NPQR2345", 1, 1, null);
        assertThatThrownBy(() -> service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, PublicId.random()), "NPQR2345"))
                .hasMessageContaining("次数");
    }

    @Test
    @DisplayName("输入归一：大小写与 O/I/L 易混字符；格式错 400")
    void normalization() {
        PublicId inviter = PublicId.random();
        seedCode(inviter, "ABC01234", 5, 0, null);

        assertThat(service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, PublicId.random()), "abcoi234").code()).isEqualTo("ABC01234");
        assertThatThrownBy(() -> service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, PublicId.random()), "短码"))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, PublicId.random()), "ABCD234U"))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    @DisplayName("我的邀请成绩：未建码时 code 缺席；兑换后人数与累计积分随事实增长")
    void summaryReflectsFacts() {
        PublicId inviter = PublicId.random();
        PublicId invitee = PublicId.random();

        InviteApplicationService.InviteSummaryView empty = service.summary(SCHOOL, inviter);
        assertThat(empty.code()).isNull();
        assertThat(empty.invitedCount()).isZero();

        InviteCode code = seedCode(inviter, "ABCD2345", 20, 0, null);
        service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, invitee), code.code());

        InviteApplicationService.InviteSummaryView after = service.summary(SCHOOL, inviter);
        assertThat(after.invitedCount()).isEqualTo(1);
        assertThat(after.pointsEarned()).isEqualTo(30);
    }

    // ---------------------------------------------------------------- 被邀请人进度（V137）

    @Test
    @DisplayName("被邀请人进度（V137）：每人一行按兑换先后；昵称只留首字符掩码；任务全量六项")
    void inviteeProgressListsRedemptionsWithMaskedNames() {
        PublicId inviter = PublicId.random();
        PublicId first = PublicId.random();
        PublicId second = PublicId.random();
        accounts.register(first, SCHOOL, "张三");
        accounts.register(second, SCHOOL, "欧阳");
        InviteCode code = seedCode(inviter, "ABCD2345", 20, 0, null);

        assertThat(service.listInviteeProgress(SCHOOL, inviter)).as("没人被邀请时空列表").isEmpty();

        service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, first), code.code());
        service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, second), code.code());

        List<InviteApplicationService.InviteeProgressView> rows = service.listInviteeProgress(SCHOOL, inviter);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).inviteeId()).isEqualTo(first);
        assertThat(rows.get(0).nicknameMasked()).isEqualTo("张**");
        assertThat(rows.get(1).nicknameMasked()).isEqualTo("欧**");
        assertThat(rows.get(0).redeemedAt()).isEqualTo(T0);
        assertThat(rows.get(0).tasks()).hasSize(6);
        assertThat(rows.get(0).tasks())
                .extracting(row -> row.code())
                .containsExactly("POST", "COMMENT", "LIKE", "SIGN_IN", "INVITE", "TRADE");
    }

    @Test
    @DisplayName("被邀请人进度（V137）：完成任务标 completed、已领奖标 claimed；异校兑换不串场")
    void inviteeProgressReflectsTaskFactsAndTenantScope() {
        PublicId inviter = PublicId.random();
        PublicId invitee = PublicId.random();
        accounts.register(invitee, SCHOOL, "同学甲");
        InviteCode mine = seedCode(inviter, "ABCD2345", 20, 0, null);
        InviteCode stranger = seedCode(OTHER_SCHOOL, PublicId.random(), "EFGH2345", 20, 0, null);

        service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, invitee), mine.code());
        // 被邀请人今天发了一帖并领了 POST 奖励（动作已发生 = 当日流水已有该 reason 行）
        growth.seedAction(invitee, "POST");
        taskClaims.seedClaim(invitee, "POST");
        // 异校受邀人在别校的兑换事实绝不进本校视图
        service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(OTHER_SCHOOL, PublicId.random()), stranger.code());

        List<InviteApplicationService.InviteeProgressView> rows = service.listInviteeProgress(SCHOOL, inviter);
        assertThat(rows).hasSize(1);
        var post = rows.get(0).tasks().stream().filter(row -> "POST".equals(row.code())).findFirst().orElseThrow();
        assertThat(post.completed()).isTrue();
        assertThat(post.claimed()).isTrue();
        assertThat(post.rewardPoints()).isEqualTo(5);
        var like = rows.get(0).tasks().stream().filter(row -> "LIKE".equals(row.code())).findFirst().orElseThrow();
        assertThat(like.completed()).isFalse();
        assertThat(like.claimed()).isFalse();
    }

    @Test
    @DisplayName("被邀请人进度（V137）：账号行缺失回空串掩码，不编造占位昵称")
    void inviteeProgressMasksMissingNicknameAsEmpty() {
        PublicId inviter = PublicId.random();
        PublicId ghost = PublicId.random();
        // 领域层保证 displayName 非空（Account 聚合校验），所以空掩码只会出现在
        // 账号行查不到的一致性异常场景——视图不掩盖事实，也不在这里编造文案。
        InviteCode code = seedCode(inviter, "ABCD2345", 20, 0, null);
        service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, ghost), code.code());

        List<InviteApplicationService.InviteeProgressView> rows = service.listInviteeProgress(SCHOOL, inviter);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).nicknameMasked()).isEmpty();
    }

    // ---------------------------------------------------------------- 阶梯奖励（V136）

    @Test
    @DisplayName("阶梯（V136）：第 3 位同学达成第一档 +30，第 4 位不重发，第 5 位跨第二档 +60")
    void tierAwardedOncePerThreshold() {
        PublicId inviter = PublicId.random();
        InviteCode code = seedCode(inviter, "ABCD2345", 20, 0, null);

        assertThat(service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, PublicId.random()), code.code()).tierBonusPoints())
                .as("1 人未达任何门槛").isZero();
        assertThat(service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, PublicId.random()), code.code()).tierBonusPoints())
                .as("2 人仍未达门槛").isZero();

        InviteApplicationService.RedeemResult third = service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, PublicId.random()), code.code());
        assertThat(third.tierBonusPoints()).isEqualTo(30);
        assertThat(third.tiersAchieved()).containsExactly(1);

        assertThat(service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, PublicId.random()), code.code()).tierBonusPoints())
                .as("第 4 位：第一档已达成，唯一键挡住重发").isZero();

        InviteApplicationService.RedeemResult fifth = service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, PublicId.random()), code.code());
        assertThat(fifth.tiersAchieved()).as("第 5 位只跨第二档").containsExactly(2);
        assertThat(fifth.tierBonusPoints()).isEqualTo(60);

        assertThat(invites.tierAwards.values()).extracting(InviteTierAward::tier).containsExactly(1, 2);
        assertThat(tierDeltas(growth)).containsExactly("30", "60");
    }

    @Test
    @DisplayName("阶梯判定读偏旧也不会双发：达成行已在时唯一键返回 false，本次不发分")
    void tierAwardIsIdempotentAgainstExistingRows() {
        PublicId inviter = PublicId.random();
        InviteCode code = seedCode(inviter, "ABCD2345", 20, 0, null);
        for (int i = 0; i < 3; i++) {
            service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, PublicId.random()), code.code());
        }
        growth.awards.clear();

        InviteApplicationService.RedeemResult fourth = service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, PublicId.random()), code.code());

        assertThat(fourth.tierBonusPoints()).isZero();
        assertThat(fourth.tiersAchieved()).isEmpty();
        assertThat(tierDeltas(growth)).as("已达成档位不得再发一遍").isEmpty();
    }

    @Test
    @DisplayName("阶梯漏发能自愈：上一轮读视图偏旧没记上行，下一次兑换把所有够格的档补齐")
    void tierAwardCatchesUpAfterStaleRead() {
        PublicId inviter = PublicId.random();
        InviteCode code = seedCode(inviter, "ABCD2345", 20, 0, null);
        for (int i = 0; i < 4; i++) {
            service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, PublicId.random()), code.code());
        }
        invites.tierAwards.clear();
        growth.awards.clear();

        InviteApplicationService.RedeemResult fifth = service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, PublicId.random()), code.code());

        assertThat(fifth.tiersAchieved()).as("第 5 人：一次补齐第一、第二档").containsExactly(1, 2);
        assertThat(tierDeltas(growth)).containsExactly("30", "60");
    }

    @Test
    @DisplayName("阶梯只在真正成交的那一次发放：重放路径与冲突路径都不补发")
    void tierNotAwardedOnReplayOrConflict() {
        PublicId inviter = PublicId.random();
        InviteCode code = seedCode(inviter, "ABCD2345", 20, 0, null);
        for (int i = 0; i < 2; i++) {
            service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, PublicId.random()), code.code());
        }
        PublicId third = PublicId.random();
        service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, third), code.code());
        int awardsBefore = growth.awards.size();
        int tiersBefore = invites.tierAwards.size();

        InviteApplicationService.RedeemResult replay = service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, third), code.code());

        assertThat(replay.alreadyRedeemed()).isTrue();
        assertThat(replay.tierBonusPoints()).isZero();
        assertThat(replay.tiersAchieved()).isEmpty();
        assertThat(growth.awards).hasSize(awardsBefore);
        assertThat(invites.tierAwards).hasSize(tiersBefore);
    }

    @Test
    @DisplayName("兑换开头用行锁读码：读视图在取锁之后建立，之后的邀请人数才不会偏旧")
    void redeemReadsCodeUnderLock() {
        PublicId inviter = PublicId.random();
        InviteCode code = seedCode(inviter, "ABCD2345", 20, 0, null);

        service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, PublicId.random()), code.code());

        assertThat(invites.lockCalls).isEqualTo(1);
    }

    @Test
    @DisplayName("成绩视图给全量档位：未达成读当前策略，已达成读达成行快照")
    void summaryCarriesAllTiers() {
        PublicId inviter = PublicId.random();
        InviteCode code = seedCode(inviter, "ABCD2345", 20, 0, null);

        InviteApplicationService.InviteSummaryView before = service.summary(SCHOOL, inviter);
        assertThat(before.tiers()).hasSize(InviteTier.values().length);
        assertThat(before.tiers()).allSatisfy(row -> assertThat(row.achieved()).isFalse());
        assertThat(before.tiers().get(0).threshold()).isEqualTo(3);

        for (int i = 0; i < 3; i++) {
            service.redeem(com.feige.v2.contracts.tenant.ActiveTenant.of(SCHOOL, PublicId.random()), code.code());
        }
        InviteApplicationService.InviteSummaryView after = service.summary(SCHOOL, inviter);
        assertThat(after.tiers().get(0).achieved()).isTrue();
        assertThat(after.tiers().get(0).achievedAt()).isEqualTo(T0);
        assertThat(after.tiers().get(1).achieved()).isFalse();
        assertThat(after.tiers().get(1).achievedAt()).isNull();
    }

    // ---------------------------------------------------------------- 排行榜（V140）

    @Test
    @DisplayName("排行榜（V140）：人数倒序、并列同号（1、1、3、4）、同数先达成者排前、昵称走掩码")
    void leaderboardOrdersByCountAndUsesCompetitionRanks() {
        PublicId heavy = PublicId.random();
        PublicId sameCountLater = PublicId.random();
        PublicId middle = PublicId.random();
        PublicId ghost = PublicId.random();
        accounts.register(heavy, SCHOOL, "李雷");
        accounts.register(sameCountLater, SCHOOL, "韩梅");
        accounts.register(middle, SCHOOL, "王");
        // 三人并列 3 人时先达成的排前面：heavy 的首次兑换更早（T0-5d < T0-3d）
        seedRedemption(heavy, T0.minusSeconds(5 * 86_400));
        seedRedemption(heavy, T0.minusSeconds(2 * 86_400));
        seedRedemption(heavy, T0.minusSeconds(86_400));
        seedRedemption(sameCountLater, T0.minusSeconds(3 * 86_400));
        seedRedemption(sameCountLater, T0.minusSeconds(86_400L * 2));
        seedRedemption(sameCountLater, T0);
        seedRedemption(middle, T0.minusSeconds(4 * 86_400));
        seedRedemption(middle, T0);
        seedRedemption(ghost, T0);

        InviteApplicationService.InviteLeaderboardView board = service.leaderboard(SCHOOL, middle, "WEEK");

        assertThat(board.window()).isEqualTo("WEEK");
        assertThat(board.rows()).extracting(InviteApplicationService.LeaderboardRowView::rank)
                .containsExactly(1, 1, 3, 4);
        assertThat(board.rows()).extracting(InviteApplicationService.LeaderboardRowView::invitedCount)
                .containsExactly(3L, 3L, 2L, 1L);
        assertThat(board.rows()).extracting(InviteApplicationService.LeaderboardRowView::nicknameMasked)
                .containsExactly("李**", "韩**", "王**", "");
        // middle 出榜（第 3 名 2 人）：榜单那一行给的号与"我的名次"必须是同一个数
        assertThat(board.myRank()).isEqualTo(3);
        assertThat(board.myInvitedCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("排行榜（V140）：榜单封顶 20 行；我没出榜时名次按'严格大于我的人数 + 1'全窗口算")
    void leaderboardCapsRowsAndStillRanksMeOffBoard() {
        for (int i = 0; i < 20; i++) {
            PublicId stronger = PublicId.random();
            seedRedemption(stronger, T0.minusSeconds(86_400L * (i + 1)));
            seedRedemption(stronger, T0);
        }
        PublicId me = PublicId.random();
        accounts.register(me, SCHOOL, "我");
        seedRedemption(me, T0);

        InviteApplicationService.InviteLeaderboardView board = service.leaderboard(SCHOOL, me, "MONTH");

        assertThat(board.rows()).as("行数由服务端常量封死，客户端不能放大").hasSize(20);
        assertThat(board.rows()).allSatisfy(row -> assertThat(row.invitedCount()).isEqualTo(2));
        assertThat(board.rows()).extracting(InviteApplicationService.LeaderboardRowView::rank)
                .as("20 行同成绩 → 全部并列第 1，下一个号才跳到 21")
                .containsOnly(1);
        assertThat(board.myRank()).as("20 个人成绩严格大于我 → 第 21 名").isEqualTo(21);
        assertThat(board.myInvitedCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("排行榜（V140）：窗口是滚动下界——WEEK 滤掉 8 天前的兑换，MONTH 与 ALL 收回来")
    void leaderboardWindowsAreRollingCutoffs() {
        PublicId early = PublicId.random();
        PublicId recent = PublicId.random();
        seedRedemption(early, T0.minusSeconds(8 * 86_400));
        seedRedemption(recent, T0.minusSeconds(6 * 86_400));

        assertThat(service.leaderboard(SCHOOL, recent, "WEEK").rows())
                .as("近 7 天：8 天前那条不计，只剩 recent 的 1 人")
                .extracting(InviteApplicationService.LeaderboardRowView::invitedCount)
                .containsExactly(1L);
        assertThat(service.leaderboard(SCHOOL, recent, "month").rows())
                .as("近 30 天两条都在；同成绩 1 人时 early 先达成排前")
                .extracting(InviteApplicationService.LeaderboardRowView::invitedCount)
                .containsExactly(1L, 1L);
        assertThat(service.leaderboard(SCHOOL, recent, " ALL ").rows()).hasSize(2);
        assertThat(service.leaderboard(SCHOOL, recent, "ALL").myInvitedCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("排行榜（V140）：窗口不在词表内按 400 拒，不静默回落成某个默认窗口")
    void leaderboardRejectsUnknownWindow() {
        assertThatThrownBy(() -> service.leaderboard(SCHOOL, PublicId.random(), "DAY"))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("排行榜窗口");
        assertThatThrownBy(() -> service.leaderboard(SCHOOL, PublicId.random(), "  "))
                .isInstanceOf(V2Exception.class);
        assertThat(ErrorCode.VALIDATION_FAILED.httpStatus()).isEqualTo(400);
    }

    @Test
    @DisplayName("排行榜（V140）：窗口内没人邀请成功 → 空榜单，且我的名次是 0（无名次）而不是 1")
    void leaderboardWithoutAnyRedemptionReportsNoRank() {
        InviteApplicationService.InviteLeaderboardView board = service.leaderboard(SCHOOL, PublicId.random(), "WEEK");

        assertThat(board.rows()).isEmpty();
        assertThat(board.myRank()).as("0 人不能画成'并列第 1'").isZero();
        assertThat(board.myInvitedCount()).isZero();
    }

    // ------------------------------------------------------------------ 台架

    /** 直接种一条兑换事实（排行榜按窗口过滤历史事实，走 redeem() 造不出"过去时刻"）。 */
    private void seedRedemption(PublicId inviter, Instant at) {
        invites.redemptions.put(PublicId.random(), new InviteRedemption(PublicId.random(), SCHOOL,
                PublicId.random(), inviter, PublicId.random(), 30, 10, at));
    }

    /** 本次发放的阶梯积分流水（只取 INVITE_TIER_BONUS 的分值，按发放顺序）。 */
    private static List<String> tierDeltas(FakeGrowth growth) {
        return growth.awards.stream()
                .filter(row -> "INVITE_TIER_BONUS".equals(row[0]))
                .map(row -> row[1])
                .toList();
    }

    private InviteCode seedCode(PublicId inviter, String code, int maxUses, int usedCount, Instant expiresAt) {
        return seedCode(SCHOOL, inviter, code, maxUses, usedCount, expiresAt);
    }

    private InviteCode seedCode(long tenantId, PublicId inviter, String code, int maxUses, int usedCount,
                                Instant expiresAt) {
        Instant created = expiresAt == null ? T0 : expiresAt.minusSeconds(3600);
        InviteCode row = new InviteCode(PublicId.random(), tenantId, inviter, code, InviteCode.ACTIVE, maxUses,
                usedCount, expiresAt, created, created, 1L);
        invites.codes.put(row.id(), row);
        return row;
    }

    static final class FakeInvites implements InviteRepository {

        final Map<PublicId, InviteCode> codes = new LinkedHashMap<>();
        final Map<PublicId, InviteRedemption> redemptions = new LinkedHashMap<>();
        final Map<String, InviteTierAward> tierAwards = new LinkedHashMap<>();
        /** 兑换走了几条加锁读：读视图必须在取锁之后建立，否则阶梯判定会读到偏旧的人数。 */
        int lockCalls;

        @Override
        public Optional<InviteCode> findActiveByInviter(long tenantId, PublicId inviterId) {
            return codes.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.inviterId().equals(inviterId))
                    .filter(row -> InviteCode.ACTIVE.equals(row.state()))
                    .findFirst();
        }

        @Override
        public Optional<InviteCode> findByCode(String code) {
            return codes.values().stream().filter(row -> row.code().equals(code)).findFirst();
        }

        @Override
        public Optional<InviteCode> lockByCode(String code) {
            lockCalls++;
            return findByCode(code);
        }

        @Override
        public boolean insertCode(InviteCode code) {
            boolean duplicateCode = codes.values().stream().anyMatch(row -> row.code().equals(code.code()));
            boolean duplicateActive = InviteCode.ACTIVE.equals(code.state()) && codes.values().stream()
                    .anyMatch(row -> row.tenantId() == code.tenantId()
                            && row.inviterId().equals(code.inviterId())
                            && InviteCode.ACTIVE.equals(row.state()));
            if (duplicateCode || duplicateActive) {
                return false;
            }
            codes.put(code.id(), code);
            return true;
        }

        @Override
        public boolean updateCode(InviteCode code, long expectedVersion) {
            InviteCode current = codes.get(code.id());
            if (current == null || current.version() != expectedVersion) {
                return false;
            }
            codes.put(code.id(), code);
            return true;
        }

        @Override
        public boolean claimUse(PublicId codeId, long tenantId, Instant now) {
            InviteCode current = codes.get(codeId);
            if (current == null || current.tenantId() != tenantId || !current.usableAt(now)) {
                return false;
            }
            codes.put(codeId, current.withUse(now));
            return true;
        }

        @Override
        public boolean insertRedemption(InviteRedemption redemption) {
            boolean duplicate = redemptions.values().stream()
                    .anyMatch(row -> row.inviteeId().equals(redemption.inviteeId()));
            if (duplicate) {
                return false;
            }
            redemptions.put(redemption.id(), redemption);
            return true;
        }

        @Override
        public Optional<InviteRedemption> findRedemptionByInvitee(PublicId inviteeId) {
            return redemptions.values().stream().filter(row -> row.inviteeId().equals(inviteeId)).findFirst();
        }

        @Override
        public List<InviteRedemption> listRedemptionsByInviter(long tenantId, PublicId inviterId) {
            // 与 SQL 同口径：过滤本校本邀请人后按 created_at 升序；同刻按插入序（List.sort 稳定）。
            return redemptions.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.inviterId().equals(inviterId))
                    .sorted(Comparator.comparing(InviteRedemption::createdAt))
                    .toList();
        }

        @Override
        public long countRedemptions(long tenantId, PublicId inviterId) {
            return redemptions.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.inviterId().equals(inviterId)).count();
        }

        @Override
        public long sumInviterPoints(long tenantId, PublicId inviterId) {
            return redemptions.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.inviterId().equals(inviterId))
                    .mapToLong(InviteRedemption::inviterPoints).sum();
        }

        @Override
        public boolean insertTierAward(InviteTierAward award) {
            // 键就是 uk_tier_award 的三列：同键的第二张插不进去（与库上唯一键同语义）
            return tierAwards.putIfAbsent(tierKey(award.tenantId(), award.accountId(), award.tier()), award) == null;
        }

        @Override
        public List<InviteTierAward> listTierAwards(long tenantId, PublicId accountId) {
            return tierAwards.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.accountId().equals(accountId))
                    .sorted(Comparator.comparingInt(InviteTierAward::tier))
                    .toList();
        }

        @Override
        public List<InviterRank> rankInviters(long tenantId, Instant fromInclusive, int limit) {
            // 与那条 GROUP BY 同形状：先分组，再按（人数倒序，首次时刻正序）排，最后截 limit 行。
            return rankGroups(tenantId, fromInclusive).values().stream()
                    .sorted(Comparator.comparingLong(InviterRank::invitedCount).reversed()
                            .thenComparing(InviterRank::firstInvitedAt))
                    .limit(limit)
                    .toList();
        }

        @Override
        public Optional<InviterRank> inviterRankOf(long tenantId, PublicId inviterId, Instant fromInclusive) {
            return rankGroups(tenantId, fromInclusive).values().stream()
                    .filter(row -> row.inviterId().equals(inviterId))
                    .findFirst();
        }

        @Override
        public long countInvitersAbove(long tenantId, long invitedCount, Instant fromInclusive) {
            return rankGroups(tenantId, fromInclusive).values().stream()
                    .filter(row -> row.invitedCount() > invitedCount)
                    .count();
        }

        /** 窗口内本校兑换按邀请人收拢成（人数，首次时刻）：SQL 里那是 GROUP BY，这里是一个 Map。 */
        private Map<PublicId, InviterRank> rankGroups(long tenantId, Instant fromInclusive) {
            Map<PublicId, InviterRank> groups = new LinkedHashMap<>();
            redemptions.values().stream()
                    .filter(row -> row.tenantId() == tenantId && !row.createdAt().isBefore(fromInclusive))
                    .forEach(row -> groups.compute(row.inviterId(), (inviterId, existing) -> existing == null
                            ? new InviterRank(inviterId, 1, row.createdAt())
                            : new InviterRank(inviterId, existing.invitedCount() + 1,
                                    earlier(existing.firstInvitedAt(), row.createdAt()))));
            return groups;
        }

        private static Instant earlier(Instant left, Instant right) {
            return right.isBefore(left) ? right : left;
        }

        private static String tierKey(long tenantId, PublicId accountId, int tier) {
            return tenantId + "/" + accountId + "/" + tier;
        }
    }

    static final class FakeGrowth implements GrowthRepository {

        final List<String[]> awards = new ArrayList<>();
        /** 当日动作计数（key = accountId + '#' + reason）：喂被邀请人任务进度的现算口径。 */
        final Map<String, Long> actionCounts = new LinkedHashMap<>();

        /** 记一次"当天已发生的动作"（等价于积分流水里已有这条 reason 行）。 */
        void seedAction(PublicId accountId, String reason) {
            actionCounts.merge(accountId.value() + "#" + reason, 1L, Long::sum);
        }

        @Override
        public PointsView findPoints(PublicId accountId) {
            return new PointsView(0L, LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC));
        }

        @Override
        public void applyPointsDelta(PublicId accountId, long delta, String reason, String refType) {
            awards.add(new String[]{reason, String.valueOf(delta), accountId.value()});
        }

        /** 与生产同语义：余额足够才扣并记流水，余额不足返回 false 且不记（本替身余额恒 0）。 */
        @Override
        public boolean deductPointsIfSufficient(PublicId accountId, long cost, String reason, String refType) {
            return false;
        }

        @Override
        public PointsLogPage listPointsLog(PublicId accountId, UUID cursor, int limit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long countPointsLog(PublicId accountId, List<String> reasons,
                                   java.time.Instant fromInclusive, java.time.Instant toExclusive) {
            return reasons.stream()
                    .mapToLong(reason -> actionCounts.getOrDefault(accountId.value() + "#" + reason, 0L))
                    .sum();
        }

        @Override
        public long countByRef(PublicId accountId, String reason, String refType) {
            return 0L;
        }

        public Optional<SignInRow> latestSignIn(PublicId accountId) {
            return Optional.empty();
        }

        @Override
        public boolean insertSignIn(PublicId accountId, LocalDate signDate, int streakDays, int pointsEarned) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<SignInRow> recentSignIns(PublicId accountId, int limit) {
            return List.of();
        }
    }

    /** 只喂 displayName 的账号替身：进度视图只需要掩码昵称，不触碰凭据。 */
    static final class FakeAccounts implements AccountRepository {

        final Map<PublicId, Account> rows = new LinkedHashMap<>();

        void register(PublicId accountId, long tenantId, String displayName) {
            rows.put(accountId, new Account(accountId, PublicId.random(), tenantId, displayName,
                    AccountStatus.ACTIVE, null, null, T0, T0, null, null, null, null, null, null, null, 1L));
        }

        @Override
        public Optional<Account> findById(PublicId accountId) {
            return Optional.ofNullable(rows.get(accountId));
        }

        @Override
        public Optional<Account> findByCredentialId(PublicId credentialId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Account insert(Account account) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Account update(Account next, long expectedVersion) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CursorPage<Account> listByTenant(long tenantId, PublicId afterAccountId, int limit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<Account> findExpiredBans(Instant now, int limit) {
            return rows.values().stream()
                    .filter(a -> a.status() == AccountStatus.DISABLED)
                    .filter(a -> a.bannedUntil() != null && !a.bannedUntil().isAfter(now))
                    .limit(Math.max(1, limit))
                    .toList();
        }
    }

    /** 每日任务领取行替身：只服务"claimed"一列的现读。 */
    static final class FakeTaskClaims implements GrowthTaskRepository {

        final List<TaskClaim> rows = new ArrayList<>();

        void seedClaim(PublicId accountId, String taskCode) {
            rows.add(new TaskClaim(PublicId.random(), accountId, taskCode, TODAY, 5, T0));
        }

        @Override
        public List<TaskClaim> claimsOn(PublicId accountId, LocalDate claimDate) {
            return rows.stream()
                    .filter(row -> row.accountId().equals(accountId) && row.claimDate().equals(claimDate))
                    .toList();
        }

        @Override
        public Optional<TaskClaim> findClaim(PublicId accountId, String taskCode, LocalDate claimDate) {
            return claimsOn(accountId, claimDate).stream()
                    .filter(row -> row.taskCode().equals(taskCode)).findFirst();
        }

        @Override
        public boolean insert(TaskClaim claim) {
            rows.add(claim);
            return true;
        }
    }
}
