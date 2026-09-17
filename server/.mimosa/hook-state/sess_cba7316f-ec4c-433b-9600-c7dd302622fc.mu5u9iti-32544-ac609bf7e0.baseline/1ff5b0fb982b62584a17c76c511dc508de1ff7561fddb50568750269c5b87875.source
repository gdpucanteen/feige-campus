package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.config.BusinessMetrics;
import com.feige.service.domain.ai.entity.AIToken;
import com.feige.service.domain.ai.mapper.AITokenMapper;
import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.ai.service.impl.AITokenServiceImpl;
import com.feige.service.domain.content.service.BlockRecordService;
import com.feige.service.domain.content.service.InformService;
import com.feige.service.domain.content.service.CommentService;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.errand.entity.TaskOrder;
import com.feige.service.domain.errand.mapper.TaskOrderApplicantMapper;
import com.feige.service.domain.errand.mapper.TaskOrderMapper;
import com.feige.service.domain.errand.service.impl.TaskOrderServiceImpl;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.social.entity.InviteCodeLottery;
import com.feige.service.domain.social.entity.InviteCodeParticipant;
import com.feige.service.domain.social.entity.Party;
import com.feige.service.domain.social.entity.Reward;
import com.feige.service.domain.social.entity.ScoreRecord;
import com.feige.service.domain.social.entity.SevenDayCouple;
import com.feige.service.domain.social.mapper.InviteCodeLotteryMapper;
import com.feige.service.domain.social.mapper.InviteCodeParticipantMapper;
import com.feige.service.domain.social.mapper.PartyJoinMapper;
import com.feige.service.domain.social.mapper.PartyKindMapper;
import com.feige.service.domain.social.mapper.PartyMapper;
import com.feige.service.domain.social.mapper.RewardMapper;
import com.feige.service.domain.social.mapper.ScoreRecordMapper;
import com.feige.service.domain.social.mapper.SevenDayCoupleMapper;
import com.feige.service.domain.social.mapper.SevenDayPersonMapper;
import com.feige.service.domain.social.mapper.SevenDaySquareMapper;
import com.feige.service.domain.social.service.impl.PartyServiceImpl;
import com.feige.service.domain.social.service.impl.RewardServiceImpl;
import com.feige.service.domain.social.service.impl.ScoreRecordServiceImpl;
import com.feige.service.domain.social.service.impl.SocialFeatureServiceImpl;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.mapper.SecondhandMapper;
import com.feige.service.domain.trade.service.impl.SecondhandServiceImpl;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.social.service.WeChatSubscribeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

/**
 * 管理端新增接口 — Service 层单元测试
 * 覆盖: TaskOrder.adminUpdateState / Party.adminCloseParty / Reward.adminSettleReward /
 *       ScoreRecord.pageAllRecords / SocialFeature.pageInviteCodeParticipants+pageSevenDayCouples /
 *       Secondhand.adminDeleteItem / AIToken.pageUserUsage
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("管理端新增接口-Service层测试")
class AdminOpsServiceTest extends MybatisPlusTestBase {

    // ==================== TaskOrder ====================

    @Mock private TaskOrderMapper taskOrderMapper;
    @Mock private TaskOrderApplicantMapper taskOrderApplicantMapper;

    @Test
    @DisplayName("任务订单-管理端置为完成: 已接取状态允许")
    void taskOrder_adminFinish_success() {
        TaskOrderServiceImpl service = new TaskOrderServiceImpl(taskOrderApplicantMapper);
        ReflectionTestUtils.setField(service, "baseMapper", taskOrderMapper);
        when(taskOrderMapper.selectById("o1"))
                .thenReturn(new TaskOrder().setOrderId("o1").setOrderState(1).setPublisherId("pub"));
        when(taskOrderMapper.update(isNull(), any())).thenReturn(1);

        assertDoesNotThrow(() -> service.adminUpdateState("o1", 3, "admin1"));
        verify(taskOrderMapper).update(isNull(), any());
    }

    @Test
    @DisplayName("任务订单-管理端置为取消: 待接单/已接取均允许")
    void taskOrder_adminCancel_success() {
        TaskOrderServiceImpl service = new TaskOrderServiceImpl(taskOrderApplicantMapper);
        ReflectionTestUtils.setField(service, "baseMapper", taskOrderMapper);
        when(taskOrderMapper.selectById("o2"))
                .thenReturn(new TaskOrder().setOrderId("o2").setOrderState(0).setPublisherId("pub"));
        when(taskOrderMapper.update(isNull(), any())).thenReturn(1);

        assertDoesNotThrow(() -> service.adminUpdateState("o2", 10, "admin1"));
    }

    @Test
    @DisplayName("任务订单-管理端状态修改幂等: 已处于目标状态直接成功且不触发UPDATE")
    void taskOrder_adminUpdate_idempotent() {
        TaskOrderServiceImpl service = new TaskOrderServiceImpl(taskOrderApplicantMapper);
        ReflectionTestUtils.setField(service, "baseMapper", taskOrderMapper);
        when(taskOrderMapper.selectById("o3"))
                .thenReturn(new TaskOrder().setOrderId("o3").setOrderState(3).setPublisherId("pub"));

        assertDoesNotThrow(() -> service.adminUpdateState("o3", 3, "admin1"));
        verify(taskOrderMapper, never()).update(isNull(), any());
    }

    @Test
    @DisplayName("任务订单-管理端非法目标状态拒绝")
    void taskOrder_adminUpdate_invalidTargetState() {
        TaskOrderServiceImpl service = new TaskOrderServiceImpl(taskOrderApplicantMapper);
        ReflectionTestUtils.setField(service, "baseMapper", taskOrderMapper);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.adminUpdateState("o1", 5, "admin1"));
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("任务订单-管理端状态机校验: 待接单不允许直接完成")
    void taskOrder_adminFinish_invalidTransition() {
        TaskOrderServiceImpl service = new TaskOrderServiceImpl(taskOrderApplicantMapper);
        ReflectionTestUtils.setField(service, "baseMapper", taskOrderMapper);
        when(taskOrderMapper.selectById("o4"))
                .thenReturn(new TaskOrder().setOrderId("o4").setOrderState(0).setPublisherId("pub"));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.adminUpdateState("o4", 3, "admin1"));
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        verify(taskOrderMapper, never()).update(isNull(), any());
    }

    @Test
    @DisplayName("任务订单-管理端CAS失败返回业务错误")
    void taskOrder_adminUpdate_casFailure() {
        TaskOrderServiceImpl service = new TaskOrderServiceImpl(taskOrderApplicantMapper);
        ReflectionTestUtils.setField(service, "baseMapper", taskOrderMapper);
        when(taskOrderMapper.selectById("o5"))
                .thenReturn(new TaskOrder().setOrderId("o5").setOrderState(1).setPublisherId("pub"));
        when(taskOrderMapper.update(isNull(), any())).thenReturn(0);

        assertThrows(BusinessException.class, () -> service.adminUpdateState("o5", 3, "admin1"));
    }

    @Test
    @DisplayName("任务订单-管理端操作不存在的订单返回NOT_FOUND")
    void taskOrder_adminUpdate_notFound() {
        TaskOrderServiceImpl service = new TaskOrderServiceImpl(taskOrderApplicantMapper);
        ReflectionTestUtils.setField(service, "baseMapper", taskOrderMapper);
        when(taskOrderMapper.selectById("missing")).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.adminUpdateState("missing", 3, "admin1"));
        assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
    }

    // ==================== Party ====================

    @Mock private PartyMapper partyMapper;
    @Mock private PartyKindMapper partyKindMapper;
    @Mock private PartyJoinMapper partyJoinMapper;
    @Mock private UserService userService;

    private PartyServiceImpl partyService() {
        PartyServiceImpl service = new PartyServiceImpl(
                new StringRedisTemplate(), partyKindMapper, partyJoinMapper, userService);
        ReflectionTestUtils.setField(service, "baseMapper", partyMapper);
        return service;
    }

    @Test
    @DisplayName("组局-管理端关闭: 进行中(status=1)→已结束(2)")
    void party_adminClose_success() {
        PartyServiceImpl service = partyService();
        when(partyMapper.selectById("1")).thenReturn(new Party().setId(1).setStatus(1).setUserId("owner"));
        when(partyMapper.update(isNull(), any())).thenReturn(1);

        assertDoesNotThrow(() -> service.adminCloseParty("1", "admin1"));
        verify(partyMapper).update(isNull(), any());
    }

    @Test
    @DisplayName("组局-管理端关闭幂等: 已结束(2)重复关闭直接成功")
    void party_adminClose_idempotent() {
        PartyServiceImpl service = partyService();
        when(partyMapper.selectById("1")).thenReturn(new Party().setId(1).setStatus(2).setUserId("owner"));

        assertDoesNotThrow(() -> service.adminCloseParty("1", "admin1"));
        verify(partyMapper, never()).update(isNull(), any());
    }

    @Test
    @DisplayName("组局-管理端关闭状态机校验: 已取消(0)不允许关闭")
    void party_adminClose_invalidState() {
        PartyServiceImpl service = partyService();
        when(partyMapper.selectById("1")).thenReturn(new Party().setId(1).setStatus(0).setUserId("owner"));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.adminCloseParty("1", "admin1"));
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("组局-管理端关闭: 组局不存在返回NOT_FOUND / CAS失败返回业务错误")
    void party_adminClose_notFoundAndCasFailure() {
        PartyServiceImpl service = partyService();
        when(partyMapper.selectById("missing")).thenReturn(null);
        BusinessException nf = assertThrows(BusinessException.class,
                () -> service.adminCloseParty("missing", "admin1"));
        assertEquals(ErrorCode.NOT_FOUND.getCode(), nf.getCode());

        when(partyMapper.selectById("2")).thenReturn(new Party().setId(2).setStatus(1).setUserId("owner"));
        when(partyMapper.update(isNull(), any())).thenReturn(0);
        BusinessException cas = assertThrows(BusinessException.class,
                () -> service.adminCloseParty("2", "admin1"));
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), cas.getCode());
    }

    // ==================== Reward ====================

    @Mock private RewardMapper rewardMapper;
    @Mock private ContentService contentService;
    @Mock private CommentService commentService;

    private RewardServiceImpl rewardService() {
        RewardServiceImpl service = new RewardServiceImpl(contentService, commentService);
        ReflectionTestUtils.setField(service, "baseMapper", rewardMapper);
        return service;
    }

    @Test
    @DisplayName("悬赏-管理端结赏: 已领取(1)→已完成(2) 与正常结赏一致")
    void reward_adminSettle_success() {
        RewardServiceImpl service = rewardService();
        when(rewardMapper.selectById("r1"))
                .thenReturn(new Reward().setId("r1").setRewardState(1).setUserId("pub").setRewardNumber(5));
        when(rewardMapper.update(isNull(), any())).thenReturn(1);

        assertDoesNotThrow(() -> service.adminSettleReward("r1", "admin1"));
        verify(rewardMapper).update(isNull(), any());
    }

    @Test
    @DisplayName("悬赏-管理端结赏幂等: 已完成(2)重复结赏直接成功")
    void reward_adminSettle_idempotent() {
        RewardServiceImpl service = rewardService();
        when(rewardMapper.selectById("r2"))
                .thenReturn(new Reward().setId("r2").setRewardState(2).setUserId("pub"));

        assertDoesNotThrow(() -> service.adminSettleReward("r2", "admin1"));
        verify(rewardMapper, never()).update(isNull(), any());
    }

    @Test
    @DisplayName("悬赏-管理端结赏状态机校验: 进行中(0)/已取消(3)不允许结赏")
    void reward_adminSettle_invalidState() {
        RewardServiceImpl service = rewardService();
        when(rewardMapper.selectById("r3"))
                .thenReturn(new Reward().setId("r3").setRewardState(0).setUserId("pub"));
        when(rewardMapper.selectById("r4"))
                .thenReturn(new Reward().setId("r4").setRewardState(3).setUserId("pub"));

        BusinessException active = assertThrows(BusinessException.class,
                () -> service.adminSettleReward("r3", "admin1"));
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), active.getCode());
        BusinessException cancelled = assertThrows(BusinessException.class,
                () -> service.adminSettleReward("r4", "admin1"));
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), cancelled.getCode());
        verify(rewardMapper, never()).update(isNull(), any());
    }

    @Test
    @DisplayName("悬赏-管理端结赏: 不存在返回NOT_FOUND / CAS失败返回业务错误")
    void reward_adminSettle_notFoundAndCasFailure() {
        RewardServiceImpl service = rewardService();
        when(rewardMapper.selectById("missing")).thenReturn(null);
        assertEquals(ErrorCode.NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> service.adminSettleReward("missing", "admin1")).getCode());

        when(rewardMapper.selectById("r5"))
                .thenReturn(new Reward().setId("r5").setRewardState(1).setUserId("pub"));
        when(rewardMapper.update(isNull(), any())).thenReturn(0);
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(),
                assertThrows(BusinessException.class, () -> service.adminSettleReward("r5", "admin1")).getCode());
    }

    // ==================== ScoreRecord ====================

    @Mock private ScoreRecordMapper scoreRecordMapper;
    @Mock private StringRedisTemplate redisTemplate;

    private ScoreRecordServiceImpl scoreRecordService() {
        ScoreRecordServiceImpl service = new ScoreRecordServiceImpl(userService, redisTemplate);
        ReflectionTestUtils.setField(service, "baseMapper", scoreRecordMapper);
        return service;
    }

    @Test
    @DisplayName("积分流水-管理端跨用户查询: 学校租户过滤解析用户集合")
    void score_pageAllRecords_schoolFilter() {
        ScoreRecordServiceImpl service = scoreRecordService();
        when(userService.list(any(Wrapper.class)))
                .thenReturn(List.of(new User().setUserId("u1"), new User().setUserId("u2")));
        when(scoreRecordMapper.selectPage(any(Page.class), any())).thenAnswer(inv -> {
            Page<ScoreRecord> p = inv.getArgument(0);
            p.setRecords(List.of(new ScoreRecord().setUserId("u1").setActionType(1).setChangeNum(10)));
            p.setTotal(1);
            return p;
        });

        Page<ScoreRecord> result = service.pageAllRecords(1, 10, null, 1, 2);

        assertEquals(1, result.getTotal());
        assertEquals(1, result.getRecords().size());
        assertEquals("u1", result.getRecords().get(0).getUserId());
        verify(userService).list(any(Wrapper.class));
    }

    @Test
    @DisplayName("积分流水-管理端查询: 该校无用户时返回空页且不触发记录查询")
    void score_pageAllRecords_emptySchool() {
        ScoreRecordServiceImpl service = scoreRecordService();
        when(userService.list(any(Wrapper.class))).thenReturn(List.of());

        Page<ScoreRecord> result = service.pageAllRecords(1, 10, null, null, 99);

        assertEquals(0, result.getTotal());
        assertTrue(result.getRecords().isEmpty());
        verify(scoreRecordMapper, never()).selectPage(any(), any());
    }

    @Test
    @DisplayName("积分流水-管理端查询: userId/actionType 过滤且无租户时不查用户表")
    void score_pageAllRecords_filtersWithoutTenant() {
        ScoreRecordServiceImpl service = scoreRecordService();
        when(scoreRecordMapper.selectPage(any(Page.class), any())).thenAnswer(inv -> {
            Page<ScoreRecord> p = inv.getArgument(0);
            p.setRecords(List.of());
            p.setTotal(0);
            return p;
        });

        service.pageAllRecords(1, 10, "u1", 2, null);

        verify(userService, never()).list(any(Wrapper.class));
        verify(scoreRecordMapper).selectPage(any(Page.class), any());
    }

    // ==================== SocialFeature (邀请码抽奖/七日情侣) ====================

    @Mock private SevenDayPersonMapper sevenDayPersonMapper;
    @Mock private SevenDayCoupleMapper sevenDayCoupleMapper;
    @Mock private SevenDaySquareMapper sevenDaySquareMapper;
    @Mock private InviteCodeLotteryMapper inviteCodeLotteryMapper;
    @Mock private InviteCodeParticipantMapper inviteCodeParticipantMapper;

    private SocialFeatureServiceImpl socialFeatureService() {
        return new SocialFeatureServiceImpl(sevenDayPersonMapper, sevenDayCoupleMapper, sevenDaySquareMapper,
                inviteCodeLotteryMapper, inviteCodeParticipantMapper);
    }

    @Test
    @DisplayName("邀请码抽奖-管理端参与名单: 正常分页返回")
    void inviteParticipants_success() {
        SocialFeatureServiceImpl service = socialFeatureService();
        when(inviteCodeLotteryMapper.selectById("L1"))
                .thenReturn(new InviteCodeLottery().setId("L1").setSchoolId(2));
        Page<InviteCodeParticipant> page = new Page<>(1, 10, 1);
        page.setRecords(List.of(new InviteCodeParticipant()
                .setLotteryId("L1").setUserId("u1").setIsWinner(1).setTokenCount(3)));
        when(inviteCodeParticipantMapper.selectPage(any(Page.class), any())).thenReturn(page);

        Page<InviteCodeParticipant> result = service.pageInviteCodeParticipants("L1", 1, 10, 2);

        assertEquals(1, result.getTotal());
        assertEquals(1, result.getRecords().get(0).getIsWinner());
    }

    @Test
    @DisplayName("邀请码抽奖-管理端参与名单: 活动不存在/跨校访问被拒")
    void inviteParticipants_tenantGuard() {
        SocialFeatureServiceImpl service = socialFeatureService();
        when(inviteCodeLotteryMapper.selectById("missing")).thenReturn(null);
        BusinessException nf = assertThrows(BusinessException.class,
                () -> service.pageInviteCodeParticipants("missing", 1, 10, null));
        assertEquals(ErrorCode.NOT_FOUND.getCode(), nf.getCode());

        when(inviteCodeLotteryMapper.selectById("L2"))
                .thenReturn(new InviteCodeLottery().setId("L2").setSchoolId(2));
        BusinessException fb = assertThrows(BusinessException.class,
                () -> service.pageInviteCodeParticipants("L2", 1, 10, 1));
        assertEquals(ErrorCode.FORBIDDEN.getCode(), fb.getCode());
    }

    @Test
    @DisplayName("七日情侣-管理端配对名单: 分页返回并支持批次过滤")
    void sevenDayCouples_success() {
        SocialFeatureServiceImpl service = socialFeatureService();
        Page<SevenDayCouple> page = new Page<>(1, 10, 1);
        page.setRecords(List.of(new SevenDayCouple()
                .setBoyUserId("b1").setGirlUserId("g1").setSchoolId(2).setBatchNum("B2026001")));
        when(sevenDayCoupleMapper.selectPage(any(Page.class), any())).thenReturn(page);

        Page<SevenDayCouple> result = service.pageSevenDayCouples(1, 10, 2, "B2026001");

        assertEquals(1, result.getTotal());
        assertEquals("b1", result.getRecords().get(0).getBoyUserId());
        assertEquals("g1", result.getRecords().get(0).getGirlUserId());
    }

    // ==================== Secondhand ====================

    @Mock private SecondhandMapper secondhandMapper;
    @Mock private WalletService wallet;
    @Mock private PaymentCompensationService compensation;
    @Mock private PaymentService payment;
    @Mock private WeChatSubscribeService subscribe;
    @Mock private BlockRecordService blockRecord;
    @Mock private InformService inform;
    @Mock private BusinessMetrics metrics;
    @Mock private EsSearchService esSearchService;

    private SecondhandServiceImpl secondhandService() {
        SecondhandServiceImpl service = new SecondhandServiceImpl(new StringRedisTemplate(), wallet,
                compensation, payment, subscribe, blockRecord, inform, metrics);
        ReflectionTestUtils.setField(service, "baseMapper", secondhandMapper);
        ReflectionTestUtils.setField(service, "esSearchService", esSearchService);
        return service;
    }

    @Test
    @DisplayName("二手-管理端删除: 在途担保交易(escrow 0/3/4)拒绝删除")
    void secondhand_adminDelete_escrowGuard() {
        SecondhandServiceImpl service = secondhandService();
        for (int escrow : new int[]{0, 3, 4}) {
            when(secondhandMapper.selectById("i" + escrow))
                    .thenReturn(new Secondhand().setId("i" + escrow).setEscrowState(escrow));
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> service.adminDeleteItem("i" + escrow, "admin1"),
                    "escrowState=" + escrow + " 应拒绝删除");
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }
        verify(secondhandMapper, never()).delete(any(Wrapper.class));
        verify(esSearchService, never()).deleteSecondhand(any());
    }

    @Test
    @DisplayName("二手-管理端删除: 终态(null/1/2)允许软删并清理ES索引")
    void secondhand_adminDelete_terminalStatesAllowed() {
        SecondhandServiceImpl service = secondhandService();
        when(secondhandMapper.delete(any(Wrapper.class))).thenReturn(1);
        // null = 未进入担保流程
        when(secondhandMapper.selectById("i-null"))
                .thenReturn(new Secondhand().setId("i-null").setEscrowState(null));
        assertDoesNotThrow(() -> service.adminDeleteItem("i-null", "admin1"));
        // 1 = 已放款
        when(secondhandMapper.selectById("i-released"))
                .thenReturn(new Secondhand().setId("i-released").setEscrowState(1));
        assertDoesNotThrow(() -> service.adminDeleteItem("i-released", "admin1"));
        // 2 = 已退款
        when(secondhandMapper.selectById("i-refunded"))
                .thenReturn(new Secondhand().setId("i-refunded").setEscrowState(2));
        assertDoesNotThrow(() -> service.adminDeleteItem("i-refunded", "admin1"));

        verify(secondhandMapper, times(3)).delete(any(Wrapper.class));
        verify(esSearchService).deleteSecondhand("i-null");
        verify(esSearchService).deleteSecondhand("i-released");
        verify(esSearchService).deleteSecondhand("i-refunded");
    }

    @Test
    @DisplayName("二手-管理端删除: 商品不存在/已删除返回NOT_FOUND")
    void secondhand_adminDelete_notFound() {
        SecondhandServiceImpl service = secondhandService();
        when(secondhandMapper.selectById("missing")).thenReturn(null);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.adminDeleteItem("missing", "admin1"));
        assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("二手-管理端删除: 删除CAS失败返回业务错误且不清理ES")
    void secondhand_adminDelete_casFailure() {
        SecondhandServiceImpl service = secondhandService();
        when(secondhandMapper.selectById("i1"))
                .thenReturn(new Secondhand().setId("i1").setEscrowState(2));
        when(secondhandMapper.delete(any(Wrapper.class))).thenReturn(0);

        assertThrows(BusinessException.class, () -> service.adminDeleteItem("i1", "admin1"));
        verify(esSearchService, never()).deleteSecondhand(any());
    }

    // ==================== AIToken ====================

    @Mock private AITokenMapper aiTokenMapper;

    private AITokenServiceImpl aiTokenService() {
        AITokenServiceImpl service = new AITokenServiceImpl();
        ReflectionTestUtils.setField(service, "baseMapper", aiTokenMapper);
        ReflectionTestUtils.setField(service, "userService", userService);
        return service;
    }

    @Test
    @DisplayName("AI用量-管理端分页: 余额/累计充值/累计消费/昵称聚合正确")
    void aiUsage_pageWithEnrichment() {
        AITokenServiceImpl service = aiTokenService();
        // 第一次 list(): 学校用户解析; 第二次 list(): 昵称匹配
        when(userService.list(any(Wrapper.class))).thenReturn(
                List.of(new User().setUserId("u1")),
                List.of(new User().setUserId("u1")));
        Page<AIToken> page = new Page<>(1, 10, 1);
        page.setRecords(List.of(new AIToken().setUserId("u1").setTokenNum(50)
                .setTotalRecharge(new BigDecimal("100.00")).setTotalConsume(new BigDecimal("30.50"))));
        when(aiTokenMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(userService.listByIds(anyCollection()))
                .thenReturn(List.of(new User().setUserId("u1").setNickName("肥哥")));

        Page<java.util.Map<String, Object>> result = service.pageUserUsage(1, 10, "肥", 2);

        assertEquals(1, result.getTotal());
        java.util.Map<String, Object> row = result.getRecords().get(0);
        assertEquals("u1", row.get("userId"));
        assertEquals("肥哥", row.get("nickname"));
        assertEquals(50, row.get("balance"));
        assertEquals(new BigDecimal("100.00"), row.get("totalRecharge"));
        assertEquals(new BigDecimal("30.50"), row.get("totalConsume"));
    }

    @Test
    @DisplayName("AI用量-管理端分页: 该校无用户返回空页且不触发记录查询")
    void aiUsage_emptySchool() {
        AITokenServiceImpl service = aiTokenService();
        when(userService.list(any(Wrapper.class))).thenReturn(List.of());

        Page<java.util.Map<String, Object>> result = service.pageUserUsage(1, 10, null, 99);

        assertEquals(0, result.getTotal());
        assertTrue(result.getRecords().isEmpty());
        verify(aiTokenMapper, never()).selectPage(any(), any());
    }

    @Test
    @DisplayName("AI用量-管理端分页: 无过滤时不查用户表且昵称兜底为空串")
    void aiUsage_noFilterNicknameFallback() {
        AITokenServiceImpl service = aiTokenService();
        Page<AIToken> page = new Page<>(1, 10, 1);
        page.setRecords(List.of(new AIToken().setUserId("u9").setTokenNum(0)
                .setTotalRecharge(BigDecimal.ZERO).setTotalConsume(BigDecimal.ZERO)));
        when(aiTokenMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(userService.listByIds(anyCollection())).thenReturn(List.of());

        Page<java.util.Map<String, Object>> result = service.pageUserUsage(1, 10, null, null);

        verify(userService, never()).list(any(Wrapper.class));
        assertEquals("", result.getRecords().get(0).get("nickname"));
        assertEquals(0, result.getRecords().get(0).get("balance"));
    }
}
