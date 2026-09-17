package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.content.entity.Comment;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.CommentService;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.WeChatContentModerationService;
import com.feige.service.domain.errand.entity.TaskOrder;
import com.feige.service.domain.errand.entity.TaskOrderApplicant;
import com.feige.service.domain.errand.mapper.TaskOrderApplicantMapper;
import com.feige.service.domain.errand.mapper.TaskOrderMapper;
import com.feige.service.domain.errand.service.impl.TaskOrderServiceImpl;
import com.feige.service.domain.operation.entity.PopupNoRemind;
import com.feige.service.domain.operation.mapper.PopupNoRemindMapper;
import com.feige.service.domain.operation.service.impl.PopupNoRemindServiceImpl;
import com.feige.service.domain.payment.entity.PayConfig;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.entity.UserWallet;
import com.feige.service.domain.payment.entity.UserWalletRecord;
import com.feige.service.domain.payment.mapper.PayConfigMapper;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.mapper.UserWalletMapper;
import com.feige.service.domain.payment.mapper.UserWalletRecordMapper;
import com.feige.service.domain.payment.service.impl.PayConfigServiceImpl;
import com.feige.service.domain.payment.service.impl.PayRecordServiceImpl;
import com.feige.service.domain.payment.service.impl.UserWalletServiceImpl;
import com.feige.service.domain.social.entity.ActivityOwner;
import com.feige.service.domain.social.entity.CheckRecord;
import com.feige.service.domain.social.entity.Party;
import com.feige.service.domain.social.entity.PartyJoin;
import com.feige.service.domain.social.entity.PartyKind;
import com.feige.service.domain.social.entity.Reward;
import com.feige.service.domain.social.mapper.ActivityOwnerMapper;
import com.feige.service.domain.social.mapper.CheckRecordMapper;
import com.feige.service.domain.social.mapper.PartyJoinMapper;
import com.feige.service.domain.social.mapper.PartyKindMapper;
import com.feige.service.domain.social.mapper.PartyMapper;
import com.feige.service.domain.social.mapper.RewardMapper;
import com.feige.service.domain.social.service.impl.ActivityOwnerServiceImpl;
import com.feige.service.domain.social.service.impl.CheckRecordServiceImpl;
import com.feige.service.domain.social.service.impl.PartyServiceImpl;
import com.feige.service.domain.social.service.impl.RewardServiceImpl;
import com.feige.service.domain.social.service.ScoreRecordService;
import com.feige.service.domain.user.entity.InfoCard;
import com.feige.service.domain.user.entity.Sign;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.mapper.InfoCardMapper;
import com.feige.service.domain.user.mapper.SignMapper;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.user.service.impl.InfoCardServiceImpl;
import com.feige.service.domain.user.service.impl.SignServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 剩余未覆盖 Service 综合测试 — 提升 JaCoCo 覆盖率至 100% Service 层覆盖
 *
 * 覆盖:
 *  - PartyServiceImpl: 组局CRUD/加入/退出/状态管理/自动结束
 *  - RewardServiceImpl: 悬赏创建/认领/完成
 *  - TaskOrderServiceImpl: 任务订单创建/接取/完成/取消
 *  - UserWalletServiceImpl: 钱包余额/入账/冻结/解冻/确认出账
 *  - ActivityOwnerServiceImpl: 主办方申请/审核/分页
 *  - CheckRecordServiceImpl: 内容审核(通过/拒绝/异常)
 *  - SignServiceImpl: 签到打卡/状态查询/分页
 *  - InfoCardServiceImpl: 信息卡片CRUD
 *  - PayConfigServiceImpl: 支付配置查询/保存/VIP价格
 *  - PayRecordServiceImpl: 支付记录查询/CAS抢占
 *  - PopupNoRemindServiceImpl: 弹窗不再提醒
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
@DisplayName("剩余未覆盖 Service 综合测试")
class RemainingServicesTest extends MybatisPlusTestBase {

    // ==================== PartyServiceImpl ====================

    @Nested
    @DisplayName("PartyServiceImpl 组局服务")
    class PartyServiceImplTest {

        @Mock private PartyMapper partyMapper;
        @Mock private PartyKindMapper partyKindMapper;
        @Mock private PartyJoinMapper partyJoinMapper;
        @Mock private StringRedisTemplate redisTemplate;
        @Mock private SetOperations<String, String> setOperations;
        @Mock private UserService userService;
        private PartyServiceImpl partyService;

        @BeforeEach
        void setUp() {
            partyService = spy(new PartyServiceImpl(redisTemplate, partyKindMapper, partyJoinMapper, userService));
            ReflectionTestUtils.setField(partyService, "baseMapper", partyMapper);
            lenient().when(redisTemplate.opsForSet()).thenReturn(setOperations);
        }

        @Test
        @DisplayName("createParty-标题为空抛出异常")
        void createParty_emptyTitle_throws() {
            Party party = new Party();
            party.setTitle("");
            assertThrows(BusinessException.class, () -> partyService.createParty(party));
        }

        @Test
        @DisplayName("createParty-正常创建设置默认值")
        void createParty_normal_success() {
            Party party = new Party();
            party.setTitle("周末聚餐");
            party.setDetail("详情");
            doReturn(true).when(partyService).save(any(Party.class));

            partyService.createParty(party);
            assertEquals(0, party.getNumJoin());
            assertEquals(1, party.getStatus());
            assertNotNull(party.getCreateTime());
        }

        @Test
        @DisplayName("getPartyDetail-不存在抛出异常")
        void getPartyDetail_notFound_throws() {
            doReturn(null).when(partyService).getById("nonexistent");
            assertThrows(BusinessException.class, () -> partyService.getPartyDetail("nonexistent"));
        }

        @Test
        @DisplayName("getPartyDetail-正常返回详情")
        void getPartyDetail_normal_returnsParty() {
            Party party = new Party();
            party.setId(1);
            party.setTitle("活动");
            doReturn(party).when(partyService).getById("1");
            assertNotNull(partyService.getPartyDetail("1"));
        }

        @Test
        @DisplayName("joinParty-组局不存在抛出异常")
        void joinParty_notFound_throws() {
            doReturn(null).when(partyService).getById("p001");
            assertThrows(BusinessException.class, () -> partyService.joinParty("p001", "user001"));
        }

        @Test
        @DisplayName("joinParty-组局已关闭抛出异常")
        void joinParty_closed_throws() {
            Party party = new Party();
            party.setStatus(0);
            doReturn(party).when(partyService).getById("p001");
            assertThrows(BusinessException.class, () -> partyService.joinParty("p001", "user001"));
        }

        @Test
        @DisplayName("joinParty-人数已满抛出异常")
        void joinParty_full_throws() {
            Party party = new Party();
            party.setStatus(1);
            party.setNum(10);
            party.setNumJoin(10);
            doReturn(party).when(partyService).getById("p001");
            when(partyJoinMapper.selectOne(any())).thenReturn(null);
            assertThrows(BusinessException.class, () -> partyService.joinParty("p001", "user001"));
        }

        @Test
        @DisplayName("joinParty-已加入且状态为1抛出异常")
        void joinParty_alreadyJoined_throws() {
            Party party = new Party();
            party.setStatus(1);
            party.setNum(0);
            party.setNumJoin(0);
            doReturn(party).when(partyService).getById("p001");
            PartyJoin existing = new PartyJoin();
            existing.setId("j001");
            existing.setState(1);
            when(partyJoinMapper.selectOne(any())).thenReturn(existing);
            assertThrows(BusinessException.class, () -> partyService.joinParty("p001", "user001"));
        }

        @Test
        @DisplayName("getKindList-正常返回分类列表")
        void getKindList_normal_returnsList() {
            PartyKind kind = new PartyKind();
            when(partyKindMapper.selectList(any())).thenReturn(List.of(kind));
            assertNotNull(partyService.getKindList(1));
        }

        @Test
        @DisplayName("getJoinList-正常返回参与列表")
        void getJoinList_normal_returnsList() {
            PartyJoin join = new PartyJoin();
            join.setPartyId("p001");
            when(partyJoinMapper.selectList(any())).thenReturn(List.of(join));
            assertNotNull(partyService.getJoinList("p001"));
        }

        @Test
        @DisplayName("updatePartyStatus-组局不存在抛出异常")
        void updatePartyStatus_notFound_throws() {
            doReturn(null).when(partyService).getById("p001");
            assertThrows(BusinessException.class, () -> partyService.updatePartyStatus("p001", 0, "user001"));
        }

        @Test
        @DisplayName("updatePartyStatus-非创建者抛出权限异常")
        void updatePartyStatus_notOwner_throws() {
            Party party = new Party();
            party.setUserId("creator001");
            doReturn(party).when(partyService).getById("p001");
            assertThrows(BusinessException.class, () -> partyService.updatePartyStatus("p001", 0, "user002"));
        }

        @Test
        @DisplayName("updatePartyStatus-无效状态抛出异常")
        void updatePartyStatus_invalidStatus_throws() {
            Party party = new Party();
            party.setUserId("user001");
            doReturn(party).when(partyService).getById("p001");
            assertThrows(BusinessException.class, () -> partyService.updatePartyStatus("p001", 99, "user001"));
        }

        @Test
        @DisplayName("search-带关键词和筛选条件")
        void search_withKeywordAndFilters() {
            Page<Party> mockPage = new Page<>(1, 10);
            doReturn(mockPage).when(partyService).page(any(), any());
            assertNotNull(partyService.search("聚餐", 1, 1, 1, 10));
        }

        @Test
        @DisplayName("totalPeople-正常返回总人数")
        void totalPeople_normal_returnsCount() {
            when(partyMapper.selectMaps(any())).thenReturn(List.of(Map.of("total", 42)));
            assertEquals(42, partyService.totalPeople(1));
        }

        @Test
        @DisplayName("autoEndExpiredParties-无过期组局直接返回")
        void autoEndExpiredParties_noExpired() {
            doReturn(Collections.emptyList()).when(partyService).list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
            assertDoesNotThrow(() -> partyService.autoEndExpiredParties());
        }

        @Test
        void partyLifecycleHandlesRejoinLeaveAndOwnerChecks() {
            Party party = new Party().setId(1).setUserId("owner").setStatus(1).setNum(3).setNumJoin(1);
            doReturn(party).when(partyService).getById("p1");
            PartyJoin removed = new PartyJoin().setId("j1").setPartyId("p1").setUserId("u1").setState(0);
            when(partyJoinMapper.selectOne(any())).thenReturn(removed);
            when(partyJoinMapper.update(isNull(), any())).thenReturn(1);
            when(partyMapper.update(isNull(), any())).thenReturn(1);
            TransactionSynchronizationManager.initSynchronization();
            try {
                partyService.joinParty("p1", "u1");
                verify(partyJoinMapper).update(isNull(), any());
            } finally {
                TransactionSynchronizationManager.clearSynchronization();
            }

            partyService.checkCanViewApplicants("p1", "owner");
            assertThrows(BusinessException.class, () -> partyService.checkCanViewApplicants("p1", "other"));
            assertThrows(BusinessException.class, () -> partyService.updateJoinState("p1", "u1", 1, "other"));
            TransactionSynchronizationManager.initSynchronization();
            try {
                partyService.updateJoinState("p1", "u1", 0, "owner");
                partyService.leaveParty("p1", "u1");
            } finally {
                TransactionSynchronizationManager.clearSynchronization();
            }
        }

        @Test
        void partyLifecycleRejectsClosedEndedAndCasFailures() {
            Party closed = new Party().setId(1).setStatus(0).setUserId("owner");
            doReturn(closed).when(partyService).getById("p1");
            assertThrows(BusinessException.class, () -> partyService.leaveParty("p1", "u1"));

            Party ended = new Party().setId(1).setStatus(2).setUserId("owner");
            doReturn(ended).when(partyService).getById("p1");
            assertThrows(BusinessException.class, () -> partyService.leaveParty("p1", "u1"));

            Party active = new Party().setId(1).setStatus(1).setUserId("owner");
            doReturn(active).when(partyService).getById("p1");
            when(partyMapper.update(isNull(), any())).thenReturn(0);
            assertThrows(BusinessException.class, () -> partyService.updatePartyStatus("p1", 2, "owner"));
            assertThrows(BusinessException.class, () -> partyService.updatePartyStatus("p1", 9, "owner"));
        }

        @Test
        void partyAggregatesHandleEmptyAndPopulatedPages() {
            when(partyMapper.selectMaps(any())).thenReturn(Collections.emptyList(), List.of(Map.of("total", 5L)));
            assertEquals(0, partyService.totalPeople(null));
            assertEquals(5, partyService.totalPeople(1));

            Page<PartyJoin> joins = new Page<>(1, 10);
            joins.setTotal(1);
            joins.setRecords(List.of(new PartyJoin().setPartyId("1").setUserId("u1")));
            when(partyJoinMapper.selectPage(any(), any())).thenAnswer(inv -> {
                Page<PartyJoin> target = inv.getArgument(0);
                target.setTotal(1);
                target.setRecords(joins.getRecords());
                return target;
            });
            when(partyMapper.selectByIds(anyCollection())).thenReturn(List.of(new Party().setId(1).setTitle("p")));
            assertEquals(1, partyService.myJoins("u1", 1, 10).getRecords().size());
        }
    }

    // ==================== RewardServiceImpl ====================

    @Nested
    @DisplayName("RewardServiceImpl 悬赏服务")
    class RewardServiceImplTest {

        @Mock private RewardMapper rewardMapper;
        @Mock private ContentService contentService;
        @Mock private CommentService commentService;
        private RewardServiceImpl rewardService;

        @BeforeEach
        void setUp() {
            rewardService = spy(new RewardServiceImpl(contentService, commentService));
            ReflectionTestUtils.setField(rewardService, "baseMapper", rewardMapper);
        }

        @Test
        @DisplayName("createReward-帖子ID为空抛出异常")
        void createReward_emptyContentId_throws() {
            Reward reward = new Reward();
            reward.setRewardNumber(10);
            assertThrows(BusinessException.class, () -> rewardService.createReward(reward, "user001"));
        }

        @Test
        @DisplayName("createReward-悬赏数量为0抛出异常")
        void createReward_zeroNumber_throws() {
            Reward reward = new Reward();
            reward.setContentId("c001");
            reward.setRewardNumber(0);
            assertThrows(BusinessException.class, () -> rewardService.createReward(reward, "user001"));
        }

        @Test
        @DisplayName("createReward-悬赏数量为null抛出异常")
        void createReward_nullNumber_throws() {
            Reward reward = new Reward();
            reward.setContentId("c001");
            reward.setRewardNumber(null);
            assertThrows(BusinessException.class, () -> rewardService.createReward(reward, "user001"));
        }

        @Test
        void createReward_rejectsMissingOwnerAndExcessiveNumber() {
            Reward reward = new Reward().setContentId("c001").setRewardNumber(10);
            assertThrows(BusinessException.class, () -> rewardService.createReward(reward, " "));
            reward.setRewardNumber(10000);
            assertThrows(BusinessException.class, () -> rewardService.createReward(reward, "user001"));
        }

        @Test
        void createReward_rejectsDeletedContentAndCleansAllocationHtml() {
            Reward reward = new Reward().setContentId("c001").setRewardNumber(10)
                    .setRewardAllocation("<script>alert(1)</script><b>10</b>");
            Content deleted = new Content().setContentState(1);
            when(contentService.getContentById("c001")).thenReturn(deleted);
            assertThrows(BusinessException.class, () -> rewardService.createReward(reward, "user001"));

            // BUG-12修复: 校验帖子归属 — active 帖子必须属于当前用户，且一帖一悬赏查重需通过
            Content active = new Content().setContentState(0).setContentId("c001").setUserId("user001");
            when(contentService.getContentById("c001")).thenReturn(active);
            doReturn(0L).when(rewardService).count(any());
            doReturn(true).when(rewardService).save(any(Reward.class));
            when(contentService.update(any())).thenReturn(true);
            Reward created = rewardService.createReward(reward, "user001");
            assertNotNull(created.getRewardAllocation());
            assertFalse(created.getRewardAllocation().contains("script"));
            assertTrue(created.getRewardAllocation().contains("<b>10</b>"));
        }

        @Test
        @DisplayName("createReward-正常创建成功")
        void createReward_normal_success() {
            Reward reward = new Reward();
            reward.setContentId("c001");
            reward.setRewardNumber(10);
            com.feige.service.domain.content.entity.Content content = new com.feige.service.domain.content.entity.Content();
            content.setContentState(0);
            // BUG-12修复: 帖子归属校验 — content.userId 必须等于当前用户
            content.setUserId("user001");
            when(contentService.getContentById("c001")).thenReturn(content);
            doReturn(0L).when(rewardService).count(any());
            when(contentService.update(any())).thenReturn(true);
            doReturn(true).when(rewardService).save(any(Reward.class));
            Reward result = rewardService.createReward(reward, "user001");
            assertNotNull(result);
            assertEquals("user001", reward.getUserId());
            assertEquals(0, reward.getRewardState());
        }

        @Test
        @DisplayName("getRewardByContentId-正常返回悬赏")
        void getRewardByContentId_normal() {
            Reward reward = new Reward();
            reward.setId("r001");
            // BUG-12修复: getOne 改为两参 (wrapper, false) 不抛多行异常版本
            doReturn(reward).when(rewardService).getOne(any(), anyBoolean());
            assertNotNull(rewardService.getRewardByContentId("c001"));
        }

        @Test
        @DisplayName("claimReward-悬赏不存在抛出异常")
        void claimReward_notFound_throws() {
            doReturn(null).when(rewardService).getById("r001");
            assertThrows(BusinessException.class, () -> rewardService.claimReward("r001", "a001", "user001"));
        }

        @Test
        @DisplayName("claimReward-非悬赏发布者抛出权限异常")
        void claimReward_notOwner_throws() {
            Reward reward = new Reward();
            reward.setUserId("creator001");
            doReturn(reward).when(rewardService).getById("r001");
            assertThrows(BusinessException.class, () -> rewardService.claimReward("r001", "a001", "user002"));
        }

        @Test
        @DisplayName("claimReward-回答不存在抛出异常")
        void claimReward_commentNotFound_throws() {
            Reward reward = new Reward();
            reward.setUserId("user001");
            reward.setContentId("c001");
            doReturn(reward).when(rewardService).getById("r001");
            when(commentService.getById("a001")).thenReturn(null);
            assertThrows(BusinessException.class, () -> rewardService.claimReward("r001", "a001", "user001"));
        }

        @Test
        @DisplayName("claimReward-回答不属于该帖子抛出异常")
        void claimReward_commentNotMatch_throws() {
            Reward reward = new Reward();
            reward.setUserId("user001");
            reward.setContentId("c001");
            doReturn(reward).when(rewardService).getById("r001");
            Comment comment = new Comment();
            comment.setContentId("c002");
            when(commentService.getById("a001")).thenReturn(comment);
            assertThrows(BusinessException.class, () -> rewardService.claimReward("r001", "a001", "user001"));
        }

        @Test
        void claimReward_updatesStateWhenCasSucceeds() {
            Reward reward = new Reward().setUserId("user001").setContentId("c001");
            Comment comment = new Comment().setContentId("c001");
            doReturn(reward).when(rewardService).getById("r001");
            when(commentService.getById("a001")).thenReturn(comment);
            when(rewardMapper.update(isNull(), any())).thenReturn(1);

            assertDoesNotThrow(() -> rewardService.claimReward("r001", "a001", "user001"));
            verify(rewardMapper).update(isNull(), any());
        }

        @Test
        void claimReward_rejectsCasConflict() {
            Reward reward = new Reward().setUserId("user001").setContentId("c001");
            Comment comment = new Comment().setContentId("c001");
            doReturn(reward).when(rewardService).getById("r001");
            when(commentService.getById("a001")).thenReturn(comment);
            when(rewardMapper.update(isNull(), any())).thenReturn(0);

            assertThrows(BusinessException.class, () -> rewardService.claimReward("r001", "a001", "user001"));
        }

        @Test
        @DisplayName("finishReward-悬赏不存在抛出异常")
        void finishReward_notFound_throws() {
            doReturn(null).when(rewardService).getById("r001");
            assertThrows(BusinessException.class, () -> rewardService.finishReward("r001", "user001"));
        }

        @Test
        @DisplayName("finishReward-非发布者抛出权限异常")
        void finishReward_notOwner_throws() {
            Reward reward = new Reward();
            reward.setUserId("creator001");
            doReturn(reward).when(rewardService).getById("r001");
            assertThrows(BusinessException.class, () -> rewardService.finishReward("r001", "user002"));
        }

        @Test
        void finishReward_updatesStateWhenCasSucceeds() {
            Reward reward = new Reward().setUserId("user001");
            doReturn(reward).when(rewardService).getById("r001");
            when(rewardMapper.update(isNull(), any())).thenReturn(1);

            assertDoesNotThrow(() -> rewardService.finishReward("r001", "user001"));
            verify(rewardMapper).update(isNull(), any());
        }

        @Test
        void finishReward_rejectsCasConflict() {
            Reward reward = new Reward().setUserId("user001");
            doReturn(reward).when(rewardService).getById("r001");
            when(rewardMapper.update(isNull(), any())).thenReturn(0);

            assertThrows(BusinessException.class, () -> rewardService.finishReward("r001", "user001"));
        }
    }

    // ==================== TaskOrderServiceImpl ====================

    @Nested
    @DisplayName("TaskOrderServiceImpl 任务订单服务")
    class TaskOrderServiceImplTest {

        @Mock private TaskOrderMapper taskOrderMapper;
        @Mock private TaskOrderApplicantMapper taskOrderApplicantMapper;
        private TaskOrderServiceImpl taskOrderService;

        @BeforeEach
        void setUp() {
            taskOrderService = spy(new TaskOrderServiceImpl(taskOrderApplicantMapper));
            ReflectionTestUtils.setField(taskOrderService, "baseMapper", taskOrderMapper);
        }

        @Test
        @DisplayName("createOrder-内容为空抛出异常")
        void createOrder_emptyContent_throws() {
            TaskOrder order = new TaskOrder();
            order.setOrderContent("");
            assertThrows(BusinessException.class, () -> taskOrderService.createOrder(order, "user001", 1L));
        }

        @Test
        @DisplayName("createOrder-正常创建成功")
        void createOrder_normal_success() {
            TaskOrder order = new TaskOrder();
            order.setOrderContent("代取快递");
            order.setOrderKind(1);
            doReturn(true).when(taskOrderService).save(any(TaskOrder.class));
            TaskOrder result = taskOrderService.createOrder(order, "user001", 1L);
            assertNotNull(result);
            assertEquals("user001", order.getPublisherId());
            assertNotNull(order.getOrderId());
        }

        @Test
        @DisplayName("getOrderList-带筛选条件查询")
        void getOrderList_withFilters() {
            Page<TaskOrder> mockPage = new Page<>(1, 10);
            doReturn(mockPage).when(taskOrderService).page(any(), any());
            assertNotNull(taskOrderService.getOrderList(1, 10, 1, 0, 0, "user001"));
        }

        @Test
        @DisplayName("applyOrder-订单不存在抛出异常")
        void applyOrder_notFound_throws() {
            doReturn(null).when(taskOrderService).getById("o001");
            assertThrows(BusinessException.class, () -> taskOrderService.applyOrder("o001", "user002"));
        }

        @Test
        @DisplayName("applyOrder-不能接取自己发布的任务")
        void applyOrder_selfPublish_throws() {
            TaskOrder order = new TaskOrder();
            order.setPublisherId("user001");
            doReturn(order).when(taskOrderService).getById("o001");
            assertThrows(BusinessException.class, () -> taskOrderService.applyOrder("o001", "user001"));
        }

        @Test
        @DisplayName("finishOrder-订单不存在抛出异常")
        void finishOrder_notFound_throws() {
            doReturn(null).when(taskOrderService).getById("o001");
            assertThrows(BusinessException.class, () -> taskOrderService.finishOrder("o001", "user001"));
        }

        @Test
        @DisplayName("finishOrder-非发布者抛出权限异常")
        void finishOrder_notOwner_throws() {
            TaskOrder order = new TaskOrder();
            order.setPublisherId("creator001");
            order.setOrderState(1);
            doReturn(order).when(taskOrderService).getById("o001");
            assertThrows(BusinessException.class, () -> taskOrderService.finishOrder("o001", "user002"));
        }

        @Test
        @DisplayName("cancelOrder-订单不存在抛出异常")
        void cancelOrder_notFound_throws() {
            doReturn(null).when(taskOrderService).getById("o001");
            assertThrows(BusinessException.class, () -> taskOrderService.cancelOrder("o001", "user001"));
        }

        @Test
        @DisplayName("cancelOrder-非发布者抛出权限异常")
        void cancelOrder_notOwner_throws() {
            TaskOrder order = new TaskOrder();
            order.setPublisherId("creator001");
            order.setOrderState(0);
            doReturn(order).when(taskOrderService).getById("o001");
            assertThrows(BusinessException.class, () -> taskOrderService.cancelOrder("o001", "user002"));
        }

        @Test
        @DisplayName("cancelOrder-已完成订单不允许取消")
        void cancelOrder_finishedState_throws() {
            TaskOrder order = new TaskOrder();
            order.setPublisherId("user001");
            order.setOrderState(3); // FINISHED
            doReturn(order).when(taskOrderService).getById("o001");
            assertThrows(BusinessException.class, () -> taskOrderService.cancelOrder("o001", "user001"));
        }

        @Test
        @DisplayName("createOrder-schoolId为null不设置")
        void createOrder_nullSchoolId() {
            TaskOrder order = new TaskOrder();
            order.setOrderContent("代取快递");
            doReturn(true).when(taskOrderService).save(any(TaskOrder.class));
            TaskOrder result = taskOrderService.createOrder(order, "user001", null);
            assertNotNull(result);
        }
    }

    // ==================== UserWalletServiceImpl ====================

    @Nested
    @DisplayName("UserWalletServiceImpl 用户钱包服务")
    class UserWalletServiceImplTest {

        @Mock private UserWalletMapper userWalletMapper;
        @Mock private UserWalletRecordMapper userWalletRecordMapper;
        private UserWalletServiceImpl walletService;

        @BeforeEach
        void setUp() {
            walletService = spy(new UserWalletServiceImpl(userWalletMapper, userWalletRecordMapper));
            ReflectionTestUtils.setField(walletService, "baseMapper", userWalletMapper);
        }

        @Test
        @DisplayName("getBalance-钱包不存在返回0")
        void getBalance_noWallet_returnsZero() {
            when(userWalletMapper.selectOne(any(), eq(false))).thenReturn(null);
            assertEquals(BigDecimal.ZERO, walletService.getBalance("user001"));
        }

        @Test
        @DisplayName("getBalance-余额为null返回0")
        void getBalance_nullBalance_returnsZero() {
            UserWallet wallet = new UserWallet();
            wallet.setBalance(null);
            when(userWalletMapper.selectOne(any(), eq(false))).thenReturn(wallet);
            assertEquals(BigDecimal.ZERO, walletService.getBalance("user001"));
        }

        @Test
        @DisplayName("getBalance-正常返回余额")
        void getBalance_normal_returnsBalance() {
            UserWallet wallet = new UserWallet();
            wallet.setBalance(new BigDecimal("100.50"));
            when(userWalletMapper.selectOne(any(), eq(false))).thenReturn(wallet);
            assertEquals(new BigDecimal("100.50"), walletService.getBalance("user001"));
        }

        @Test
        @DisplayName("addBalance-金额为0抛出异常")
        void addBalance_zeroAmount_throws() {
            assertThrows(BusinessException.class,
                    () -> walletService.addBalance("user001", BigDecimal.ZERO, 1, "r001", "test"));
        }

        @Test
        @DisplayName("addBalance-金额为null抛出异常")
        void addBalance_nullAmount_throws() {
            assertThrows(BusinessException.class,
                    () -> walletService.addBalance("user001", null, 1, "r001", "test"));
        }

        @Test
        @DisplayName("addBalance-正常入账成功")
        void addBalance_normal_success() {
            UserWallet wallet = new UserWallet();
            wallet.setId(1L);
            when(userWalletMapper.selectOne(any(), eq(false))).thenReturn(wallet);
            when(userWalletMapper.update(any(), any())).thenReturn(1);
            UserWallet updated = new UserWallet();
            updated.setBalance(new BigDecimal("110"));
            when(userWalletMapper.selectById(1L)).thenReturn(updated);
            when(userWalletRecordMapper.insert(any(UserWalletRecord.class))).thenReturn(1);
            assertDoesNotThrow(() -> walletService.addBalance("user001", new BigDecimal("10"), 1, "r001", "test"));
        }

        @Test
        @DisplayName("freezeBalance-余额不足返回false")
        void freezeBalance_insufficientBalance_returnsFalse() {
            UserWallet wallet = new UserWallet();
            wallet.setId(1L);
            when(userWalletMapper.selectOne(any(), eq(false))).thenReturn(wallet);
            when(userWalletMapper.update(any(), any())).thenReturn(0);
            assertFalse(walletService.freezeBalance("user001", new BigDecimal("100")));
        }

        @Test
        @DisplayName("freezeBalance-金额为0抛出异常")
        void freezeBalance_zeroAmount_throws() {
            assertThrows(BusinessException.class,
                    () -> walletService.freezeBalance("user001", BigDecimal.ZERO));
        }

        @Test
        @DisplayName("unfreezeBalance-金额为0直接返回")
        void unfreezeBalance_zeroAmount_returns() {
            when(userWalletMapper.selectOne(any(), eq(false))).thenReturn(new UserWallet());
            assertDoesNotThrow(() -> walletService.unfreezeBalance("user001", BigDecimal.ZERO));
        }

        @Test
        @DisplayName("unfreezeBalance-解冻失败抛出异常")
        void unfreezeBalance_fail_throws() {
            UserWallet wallet = new UserWallet();
            wallet.setId(1L);
            when(userWalletMapper.selectOne(any(), eq(false))).thenReturn(wallet);
            when(userWalletMapper.update(any(), any())).thenReturn(0);
            assertThrows(BusinessException.class,
                    () -> walletService.unfreezeBalance("user001", new BigDecimal("10")));
        }

        @Test
        @DisplayName("confirmFrozenOut-金额为0直接返回")
        void confirmFrozenOut_zeroAmount_returns() {
            when(userWalletMapper.selectOne(any(), eq(false))).thenReturn(new UserWallet());
            assertDoesNotThrow(() -> walletService.confirmFrozenOut("user001", BigDecimal.ZERO, "r001", "test"));
        }

        @Test
        @DisplayName("confirmFrozenOut-正常确认出账成功")
        void confirmFrozenOut_normal_success() {
            UserWallet wallet = new UserWallet();
            wallet.setId(1L);
            when(userWalletMapper.selectOne(any(), eq(false))).thenReturn(wallet);
            when(userWalletMapper.update(any(), any())).thenReturn(1);
            UserWallet updated = new UserWallet();
            updated.setBalance(new BigDecimal("90"));
            when(userWalletMapper.selectById(1L)).thenReturn(updated);
            when(userWalletRecordMapper.insert(any(UserWalletRecord.class))).thenReturn(1);
            assertDoesNotThrow(() -> walletService.confirmFrozenOut("user001", new BigDecimal("10"), "r001", "withdraw"));
        }
    }

    // ==================== ActivityOwnerServiceImpl ====================

    @Nested
    @DisplayName("ActivityOwnerServiceImpl 活动主办方服务")
    class ActivityOwnerServiceImplTest {

        @Mock private ActivityOwnerMapper activityOwnerMapper;
        private ActivityOwnerServiceImpl activityOwnerService;

        @BeforeEach
        void setUp() {
            activityOwnerService = spy(new ActivityOwnerServiceImpl());
            ReflectionTestUtils.setField(activityOwnerService, "baseMapper", activityOwnerMapper);
        }

        @Test
        @DisplayName("applyOwner-用户ID为空抛出异常")
        void applyOwner_emptyUserId_throws() {
            assertThrows(BusinessException.class,
                    () -> activityOwnerService.applyOwner("", "name", 1, "contact", 1));
        }

        @Test
        @DisplayName("applyOwner-主办方名称为空抛出异常")
        void applyOwner_emptyName_throws() {
            assertThrows(BusinessException.class,
                    () -> activityOwnerService.applyOwner("user001", "", 1, "contact", 1));
        }

        @Test
        @DisplayName("applyOwner-已有待审核申请抛出异常")
        void applyOwner_pendingApplication_throws() {
            ActivityOwner existing = new ActivityOwner();
            existing.setState(0);
            doReturn(existing).when(activityOwnerService).getOne(any(), eq(false));
            assertThrows(BusinessException.class,
                    () -> activityOwnerService.applyOwner("user001", "name", 1, "contact", 1));
        }

        @Test
        @DisplayName("applyOwner-已是认证主办方抛出异常")
        void applyOwner_alreadyApproved_throws() {
            ActivityOwner existing = new ActivityOwner();
            existing.setState(1);
            doReturn(existing).when(activityOwnerService).getOne(any(), eq(false));
            assertThrows(BusinessException.class,
                    () -> activityOwnerService.applyOwner("user001", "name", 1, "contact", 1));
        }

        @Test
        @DisplayName("applyOwner-正常申请成功")
        void applyOwner_normal_success() {
            doReturn(null).when(activityOwnerService).getOne(any(), eq(false));
            doReturn(true).when(activityOwnerService).save(any(ActivityOwner.class));
            ActivityOwner result = activityOwnerService.applyOwner("user001", "nameA", 2, "qq123", 1);
            assertNotNull(result);
            assertEquals(0, result.getState());
        }

        @Test
        @DisplayName("getMyOwnerInfo-正常返回信息")
        void getMyOwnerInfo_normal() {
            ActivityOwner owner = new ActivityOwner();
            owner.setUserId("user001");
            doReturn(owner).when(activityOwnerService).getOne(any(), eq(false));
            assertNotNull(activityOwnerService.getMyOwnerInfo("user001"));
        }

        @Test
        @DisplayName("reviewOwner-记录不存在抛出异常")
        void reviewOwner_notFound_throws() {
            doReturn(null).when(activityOwnerService).getById("nonexistent");
            assertThrows(BusinessException.class,
                    () -> activityOwnerService.reviewOwner("nonexistent", true, null));
        }

        @Test
        @DisplayName("reviewOwner-已审核记录抛出异常")
        void reviewOwner_alreadyReviewed_throws() {
            ActivityOwner owner = new ActivityOwner();
            owner.setState(1);
            doReturn(owner).when(activityOwnerService).getById("ao001");
            assertThrows(BusinessException.class,
                    () -> activityOwnerService.reviewOwner("ao001", true, null));
        }

        @Test
        @DisplayName("pageOwners-带筛选条件分页查询")
        void pageOwners_withFilters() {
            Page<ActivityOwner> mockPage = new Page<>(1, 10);
            doReturn(mockPage).when(activityOwnerService).page(any(), any());
            assertNotNull(activityOwnerService.pageOwners(1, 10, 1, 0));
        }

        @Test
        @DisplayName("reviewOwner-审核通过CAS成功")
        void reviewOwner_approve_success() {
            ActivityOwner owner = new ActivityOwner();
            owner.setState(0);
            doReturn(owner).when(activityOwnerService).getById("ao001");
            when(activityOwnerMapper.update(any(), any())).thenReturn(1);
            assertDoesNotThrow(() -> activityOwnerService.reviewOwner("ao001", true, null));
        }

        @Test
        @DisplayName("reviewOwner-审核拒绝CAS成功")
        void reviewOwner_reject_success() {
            ActivityOwner owner = new ActivityOwner();
            owner.setState(0);
            doReturn(owner).when(activityOwnerService).getById("ao001");
            when(activityOwnerMapper.update(any(), any())).thenReturn(1);
            assertDoesNotThrow(() -> activityOwnerService.reviewOwner("ao001", false, "reason"));
        }
    }

    // ==================== CheckRecordServiceImpl ====================

    @Nested
    @DisplayName("CheckRecordServiceImpl 内容审核服务")
    class CheckRecordServiceImplTest {

        @Mock private CheckRecordMapper checkRecordMapper;
        @Mock private ContentService contentService;
        @Mock private WeChatContentModerationService moderationService;
        private CheckRecordServiceImpl checkRecordService;

        @BeforeEach
        void setUp() {
            checkRecordService = spy(new CheckRecordServiceImpl(contentService, moderationService));
            ReflectionTestUtils.setField(checkRecordService, "baseMapper", checkRecordMapper);
        }

        @Test
        @DisplayName("checkContent-帖子不存在抛出异常")
        void checkContent_contentNotFound_throws() {
            when(contentService.getById("c001")).thenReturn(null);
            assertThrows(BusinessException.class,
                    () -> checkRecordService.checkContent("c001", "user001", 1));
        }

        @Test
        @DisplayName("checkContent-审核通过")
        void checkContent_passed_success() {
            Content content = new Content();
            content.setContentId("c001");
            content.setTitle("normal title");
            content.setContentText("normal content");
            content.setUserId("user001");
            when(contentService.getById("c001")).thenReturn(content);
            WeChatContentModerationService.ModerationResult passResult =
                    new WeChatContentModerationService.ModerationResult(true, "pass", null);
            when(moderationService.checkText(anyString(), anyString())).thenReturn(passResult);
            doReturn(true).when(checkRecordService).save(any(CheckRecord.class));

            CheckRecord result = checkRecordService.checkContent("c001", "user001", 1);
            assertNotNull(result);
            assertEquals(1, result.getCheckState());
        }

        @Test
        @DisplayName("checkContent-审核不通过设置违规")
        void checkContent_notPassed_setsViolation() {
            Content content = new Content();
            content.setContentId("c001");
            content.setTitle("bad title");
            content.setContentText("bad content");
            content.setUserId("user001");
            when(contentService.getById("c001")).thenReturn(content);
            WeChatContentModerationService.ModerationResult failResult =
                    new WeChatContentModerationService.ModerationResult(false, "sensitive", "politics");
            when(moderationService.checkText(anyString(), anyString())).thenReturn(failResult);
            doReturn(true).when(checkRecordService).save(any(CheckRecord.class));

            CheckRecord result = checkRecordService.checkContent("c001", "user001", 1);
            assertNotNull(result);
            assertEquals(2, result.getCheckState());
            assertEquals(1, result.getBreakRuleState());
        }

        @Test
        @DisplayName("checkContent-审核异常默认待人工审核")
        void checkContent_exception_pendingManual() {
            Content content = new Content();
            content.setContentId("c001");
            content.setTitle("test");
            content.setContentText("content");
            content.setUserId("user001");
            when(contentService.getById("c001")).thenReturn(content);
            when(moderationService.checkText(anyString(), anyString())).thenThrow(new RuntimeException("API error"));
            doReturn(true).when(checkRecordService).save(any(CheckRecord.class));

            CheckRecord result = checkRecordService.checkContent("c001", "user001", 1);
            assertNotNull(result);
            assertEquals(0, result.getCheckState());
            assertEquals(0, result.getBreakRuleState());
        }
    }

    // ==================== SignServiceImpl ====================

    @Nested
    @DisplayName("SignServiceImpl 签到打卡服务")
    class SignServiceImplTest {

        @Mock private SignMapper signMapper;
        @Mock private ScoreRecordService scoreRecordService;
        @Mock private com.feige.service.domain.user.service.UserLevelService userLevelService;
        private SignServiceImpl signService;

        @BeforeEach
        void setUp() {
            // BUG-6修复: SignServiceImpl 新增 StringRedisTemplate 构造参数（当日签到原子标记）；
            // SET NX EX 占位必须显式桩化为 true — Mockito 对 Boolean 默认返回 false 会被判为"今日已签到"
            org.springframework.data.redis.core.StringRedisTemplate redisMock =
                    mock(org.springframework.data.redis.core.StringRedisTemplate.class);
            org.springframework.data.redis.core.ValueOperations<String, String> vo =
                    mock(org.springframework.data.redis.core.ValueOperations.class);
            when(redisMock.opsForValue()).thenReturn(vo);
            when(vo.setIfAbsent(any(), any(), any(java.time.Duration.class))).thenReturn(true);
            signService = spy(new SignServiceImpl(scoreRecordService, userLevelService, redisMock));
            ReflectionTestUtils.setField(signService, "baseMapper", signMapper);
        }

        @Test
        @DisplayName("dailySign-今日已签到抛出异常")
        void dailySign_alreadySigned_throws() {
            Sign todaySign = new Sign();
            doReturn(todaySign).when(signService).getOne(any());
            assertThrows(BusinessException.class, () -> signService.dailySign("user001"));
        }

        @Test
        @DisplayName("dailySign-首次签到连续天数为1")
        void dailySign_firstSign_day1() {
            doReturn(null).when(signService).getOne(any());
            doReturn(true).when(signService).save(any(Sign.class));
            Map<String, Object> result = signService.dailySign("user001");
            assertEquals(1, result.get("consecutiveDays"));
            assertEquals(1, result.get("rewardScore"));
        }

        @Test
        @DisplayName("dailySign-连续3天签到奖励2分")
        void dailySign_consecutive3_reward2() {
            Sign yesterdaySign = new Sign();
            yesterdaySign.setConsecutiveDays(2);
            doReturn(null).doReturn(yesterdaySign).when(signService).getOne(any());
            doReturn(true).when(signService).save(any(Sign.class));
            Map<String, Object> result = signService.dailySign("user001");
            assertEquals(3, result.get("consecutiveDays"));
            assertEquals(2, result.get("rewardScore"));
        }

        @Test
        @DisplayName("dailySign-连续7天签到奖励3分")
        void dailySign_consecutive7_reward3() {
            Sign yesterdaySign = new Sign();
            yesterdaySign.setConsecutiveDays(6);
            doReturn(null).doReturn(yesterdaySign).when(signService).getOne(any());
            doReturn(true).when(signService).save(any(Sign.class));
            Map<String, Object> result = signService.dailySign("user001");
            assertEquals(7, result.get("consecutiveDays"));
            assertEquals(3, result.get("rewardScore"));
        }

        @Test
        @DisplayName("dailySign-昨日记录consecutiveDays为null默认为1")
        void dailySign_yesterdayNullConsecutive_default1() {
            Sign yesterdaySign = new Sign();
            yesterdaySign.setConsecutiveDays(null);
            doReturn(null).doReturn(yesterdaySign).when(signService).getOne(any());
            doReturn(true).when(signService).save(any(Sign.class));
            Map<String, Object> result = signService.dailySign("user001");
            assertEquals(1, result.get("consecutiveDays"));
        }

        @Test
        @DisplayName("getSignStatus-未签到返回signedToday=false")
        void getSignStatus_notSigned_returnsFalse() {
            doReturn(null).doReturn(null).when(signService).getOne(any());
            Map<String, Object> result = signService.getSignStatus("user001");
            assertEquals(false, result.get("signedToday"));
            assertEquals(0, result.get("consecutiveDays"));
        }

        @Test
        @DisplayName("getSignStatus-已签到返回signedToday=true")
        void getSignStatus_signed_returnsTrue() {
            Sign todaySign = new Sign();
            todaySign.setConsecutiveDays(5);
            doReturn(todaySign).doReturn(todaySign).when(signService).getOne(any());
            Map<String, Object> result = signService.getSignStatus("user001");
            assertEquals(true, result.get("signedToday"));
            assertEquals(5, result.get("consecutiveDays"));
        }

        @Test
        @DisplayName("pageSignRecords-正常分页查询")
        void pageSignRecords_normal() {
            Page<Sign> mockPage = new Page<>(1, 10);
            doReturn(mockPage).when(signService).page(any(), any());
            assertNotNull(signService.pageSignRecords(1, 10, "user001"));
        }

        @Test
        @DisplayName("dailySign-并发签到唯一约束冲突抛出异常")
        void dailySign_concurrentDuplicate_throws() {
            doReturn(null).when(signService).getOne(any());
            doThrow(new org.springframework.dao.DuplicateKeyException("duplicate"))
                    .when(signService).save(any(Sign.class));
            assertThrows(BusinessException.class, () -> signService.dailySign("user001"));
        }
    }

    // ==================== InfoCardServiceImpl ====================

    @Nested
    @DisplayName("InfoCardServiceImpl 信息卡片服务")
    class InfoCardServiceImplTest {

        @Mock private InfoCardMapper infoCardMapper;
        private InfoCardServiceImpl infoCardService;

        @BeforeEach
        void setUp() {
            infoCardService = new InfoCardServiceImpl(infoCardMapper);
        }

        @Test
        @DisplayName("listBySchool-带kind筛选")
        void listBySchool_withKind() {
            InfoCard card = new InfoCard();
            card.setId(1);
            card.setTitle("card1");
            when(infoCardMapper.selectList(any())).thenReturn(List.of(card));
            List<InfoCard> result = infoCardService.listBySchool(1, 1);
            assertNotNull(result);
            assertEquals(1, result.size());
        }

        @Test
        @DisplayName("listBySchool-kind为null不筛选")
        void listBySchool_nullKind() {
            when(infoCardMapper.selectList(any())).thenReturn(Collections.emptyList());
            assertNotNull(infoCardService.listBySchool(1, null));
        }

        @Test
        @DisplayName("create-isShow为null默认1")
        void create_nullIsShow_default1() {
            InfoCard card = new InfoCard();
            card.setTitle("card");
            when(infoCardMapper.insert(any(InfoCard.class))).thenReturn(1);
            InfoCard result = infoCardService.create(card);
            assertNotNull(result);
            assertEquals(1, card.getIsShow());
        }

        @Test
        @DisplayName("create-sortOrder为null默认0")
        void create_nullSortOrder_default0() {
            InfoCard card = new InfoCard();
            card.setTitle("card");
            when(infoCardMapper.insert(any(InfoCard.class))).thenReturn(1);
            InfoCard result = infoCardService.create(card);
            assertNotNull(result);
            assertEquals(0, card.getSortOrder());
        }

        @Test
        @DisplayName("create-正常创建成功")
        void create_normal_success() {
            InfoCard card = new InfoCard();
            card.setTitle("card");
            card.setIsShow(0);
            card.setSortOrder(5);
            when(infoCardMapper.insert(any(InfoCard.class))).thenReturn(1);
            InfoCard result = infoCardService.create(card);
            assertNotNull(result);
            assertEquals(0, card.getIsShow());
            assertEquals(5, card.getSortOrder());
        }

        @Test
        @DisplayName("update-正常更新")
        void update_normal() {
            InfoCard card = new InfoCard();
            card.setTitle("updated");
            when(infoCardMapper.updateById(any(InfoCard.class))).thenReturn(1);
            assertDoesNotThrow(() -> infoCardService.update(1, card));
            assertEquals(1, card.getId());
        }

        @Test
        @DisplayName("delete-正常删除")
        void delete_normal() {
            when(infoCardMapper.deleteById(1)).thenReturn(1);
            assertDoesNotThrow(() -> infoCardService.delete(1));
        }
    }

    // ==================== PayConfigServiceImpl ====================

    @Nested
    @DisplayName("PayConfigServiceImpl 支付配置服务")
    class PayConfigServiceImplTest {

        @Mock private PayConfigMapper payConfigMapper;
        private PayConfigServiceImpl payConfigService;

        @BeforeEach
        void setUp() {
            payConfigService = spy(new PayConfigServiceImpl());
            ReflectionTestUtils.setField(payConfigService, "baseMapper", payConfigMapper);
        }

        @Test
        @DisplayName("getConfig-正常返回配置")
        void getConfig_normal() {
            PayConfig config = new PayConfig();
            config.setConfigType("wechat");
            config.setEnabled(1);
            doReturn(config).when(payConfigService).getOne(any(), eq(false));
            assertNotNull(payConfigService.getConfig("wechat"));
        }

        @Test
        @DisplayName("getConfig-不存在返回null")
        void getConfig_notFound() {
            doReturn(null).when(payConfigService).getOne(any(), eq(false));
            assertNull(payConfigService.getConfig("nonexistent"));
        }

        @Test
        @DisplayName("saveConfig-新建配置")
        void saveConfig_new() {
            PayConfig config = new PayConfig();
            config.setConfigType("wechat");
            doReturn(null).when(payConfigService).getConfig("wechat");
            doReturn(true).when(payConfigService).save(any(PayConfig.class));
            PayConfig result = payConfigService.saveConfig(config);
            assertNotNull(result);
        }

        @Test
        @DisplayName("saveConfig-更新已有配置")
        void saveConfig_update() {
            PayConfig existing = new PayConfig();
            existing.setId(1L);
            existing.setConfigType("wechat");
            PayConfig config = new PayConfig();
            config.setConfigType("wechat");
            doReturn(existing).when(payConfigService).getConfig("wechat");
            doReturn(true).when(payConfigService).updateById(any(PayConfig.class));
            PayConfig result = payConfigService.saveConfig(config);
            assertNotNull(result);
            assertEquals(1L, config.getId());
        }

        @Test
        @DisplayName("getActivePayway-微信启用返回wechat")
        void getActivePayway_wechatEnabled() {
            PayConfig wechat = new PayConfig();
            wechat.setEnabled(1);
            doReturn(wechat).when(payConfigService).getConfig("wechat");
            assertEquals("wechat", payConfigService.getActivePayway());
        }

        @Test
        @DisplayName("getActivePayway-微信未启用天趣启用返回tianque")
        void getActivePayway_tianqueEnabled() {
            PayConfig wechat = new PayConfig();
            wechat.setEnabled(0);
            PayConfig tianque = new PayConfig();
            tianque.setEnabled(1);
            doReturn(wechat).when(payConfigService).getConfig("wechat");
            doReturn(tianque).when(payConfigService).getConfig("tianque");
            assertEquals("tianque", payConfigService.getActivePayway());
        }

        @Test
        @DisplayName("getActivePayway-都未启用默认返回wechat")
        void getActivePayway_noneEnabled_defaultWechat() {
            doReturn(null).when(payConfigService).getConfig("wechat");
            doReturn(null).when(payConfigService).getConfig("tianque");
            assertEquals("wechat", payConfigService.getActivePayway());
        }

        @Test
        @DisplayName("getVipPrices-无配置返回默认价格")
        void getVipPrices_noConfig_returnsDefault() {
            doReturn(null).when(payConfigService).getConfig("vip");
            BigDecimal[] prices = payConfigService.getVipPrices();
            assertEquals(new BigDecimal("9.90"), prices[1]);
            assertEquals(new BigDecimal("25.90"), prices[2]);
            assertEquals(new BigDecimal("88.00"), prices[3]);
        }

        @Test
        @DisplayName("getVipPrices-有配置返回自定义价格")
        void getVipPrices_withConfig_returnsCustom() {
            PayConfig config = new PayConfig();
            config.setPrivateKeyContent("{\"1\":12.00,\"2\":30.00,\"3\":99.00}");
            doReturn(config).when(payConfigService).getConfig("vip");
            BigDecimal[] prices = payConfigService.getVipPrices();
            assertEquals(0, new BigDecimal("12.00").compareTo(prices[1]));
            assertEquals(0, new BigDecimal("30.00").compareTo(prices[2]));
            assertEquals(0, new BigDecimal("99.00").compareTo(prices[3]));
        }

        @Test
        @DisplayName("getActivePayway-微信enabled为null跳过")
        void getActivePayway_wechatNullEnabled() {
            PayConfig wechat = new PayConfig();
            wechat.setEnabled(null);
            doReturn(wechat).when(payConfigService).getConfig("wechat");
            doReturn(null).when(payConfigService).getConfig("tianque");
            assertEquals("wechat", payConfigService.getActivePayway());
        }
    }

    // ==================== PayRecordServiceImpl ====================

    @Nested
    @DisplayName("PayRecordServiceImpl 支付记录服务")
    class PayRecordServiceImplTest {

        @Mock private PayRecordMapper payRecordMapper;
        private PayRecordServiceImpl payRecordService;

        @BeforeEach
        void setUp() {
            payRecordService = new PayRecordServiceImpl(payRecordMapper);
        }

        @Test
        @DisplayName("getByOrderNum-正常返回记录")
        void getByOrderNum_normal() {
            PayRecord record = new PayRecord();
            record.setOrderNum("order001");
            when(payRecordMapper.selectOne(any())).thenReturn(record);
            assertNotNull(payRecordService.getByOrderNum("order001", "user001"));
        }

        @Test
        @DisplayName("getByOrderNum-不存在返回null")
        void getByOrderNum_notFound() {
            when(payRecordMapper.selectOne(any())).thenReturn(null);
            assertNull(payRecordService.getByOrderNum("nonexistent", "user001"));
        }

        @Test
        @DisplayName("claimIfUnused-抢占成功返回true")
        void claimIfUnused_success_returnsTrue() {
            when(payRecordMapper.update(any(), any())).thenReturn(1);
            assertTrue(payRecordService.claimIfUnused("order001", "user001", "claim001"));
        }

        @Test
        @DisplayName("claimIfUnused-已被抢占返回false")
        void claimIfUnused_alreadyClaimed_returnsFalse() {
            when(payRecordMapper.update(any(), any())).thenReturn(0);
            assertFalse(payRecordService.claimIfUnused("order001", "user001", "claim001"));
        }

        @Test
        @DisplayName("saveRelatedId-正常保存")
        void saveRelatedId_normal() {
            PayRecord record = new PayRecord();
            record.setId(1L);
            when(payRecordMapper.updateById(any(PayRecord.class))).thenReturn(1);
            assertDoesNotThrow(() -> payRecordService.saveRelatedId(record));
        }
    }

    // ==================== PopupNoRemindServiceImpl ====================

    @Nested
    @DisplayName("PopupNoRemindServiceImpl 弹窗不再提醒服务")
    class PopupNoRemindServiceImplTest {

        @Mock private PopupNoRemindMapper popupNoRemindMapper;
        private PopupNoRemindServiceImpl popupNoRemindService;

        @BeforeEach
        void setUp() {
            popupNoRemindService = new PopupNoRemindServiceImpl(popupNoRemindMapper);
        }

        @Test
        @DisplayName("hasNoRemind-已设置返回true")
        void hasNoRemind_exists_returnsTrue() {
            PopupNoRemind record = new PopupNoRemind();
            record.setUserId("user001");
            when(popupNoRemindMapper.selectOne(any())).thenReturn(record);
            assertTrue(popupNoRemindService.hasNoRemind("user001", "group_join", 1L));
        }

        @Test
        @DisplayName("hasNoRemind-未设置返回false")
        void hasNoRemind_notExists_returnsFalse() {
            when(popupNoRemindMapper.selectOne(any())).thenReturn(null);
            assertFalse(popupNoRemindService.hasNoRemind("user001", "activity_remind", 1L));
        }

        @Test
        @DisplayName("setNoRemind-无效弹窗类型抛出异常")
        void setNoRemind_invalidType_throws() {
            assertThrows(BusinessException.class,
                    () -> popupNoRemindService.setNoRemind("user001", "invalid_type", 1L));
        }

        @Test
        @DisplayName("setNoRemind-已存在幂等忽略")
        void setNoRemind_alreadyExists_idempotent() {
            PopupNoRemind record = new PopupNoRemind();
            when(popupNoRemindMapper.selectOne(any())).thenReturn(record);
            assertDoesNotThrow(() -> popupNoRemindService.setNoRemind("user001", "group_join", 1L));
            verify(popupNoRemindMapper, never()).insert(any(PopupNoRemind.class));
        }

        @Test
        @DisplayName("setNoRemind-正常设置成功")
        void setNoRemind_normal_success() {
            when(popupNoRemindMapper.selectOne(any())).thenReturn(null);
            when(popupNoRemindMapper.insert(any(PopupNoRemind.class))).thenReturn(1);
            assertDoesNotThrow(() -> popupNoRemindService.setNoRemind("user001", "system_notice", 1L));
        }

        @Test
        @DisplayName("setNoRemind-activity_remind类型成功")
        void setNoRemind_activityRemind_success() {
            when(popupNoRemindMapper.selectOne(any())).thenReturn(null);
            when(popupNoRemindMapper.insert(any(PopupNoRemind.class))).thenReturn(1);
            assertDoesNotThrow(() -> popupNoRemindService.setNoRemind("user002", "activity_remind", 2L));
        }
    }
}
