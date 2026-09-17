package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.feige.common.enums.ErrandOrderState;
import com.feige.common.enums.PayState;
import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.mapper.ErrandOrderMapper;
import com.feige.service.domain.errand.mapper.ErrandRatingMapper;
import com.feige.service.domain.errand.service.ErrandRiderService;
import com.feige.service.domain.errand.service.impl.ErrandOrderServiceImpl;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.social.entity.Party;
import com.feige.service.domain.social.entity.SignUpActivity;
import com.feige.service.domain.social.mapper.PartyJoinMapper;
import com.feige.service.domain.social.mapper.PartyKindMapper;
import com.feige.service.domain.social.mapper.PartyMapper;
import com.feige.service.domain.social.mapper.SignUpActivityMapper;
import com.feige.service.domain.social.mapper.SignUpInfoMapper;
import com.feige.service.domain.social.service.impl.PartyServiceImpl;
import com.feige.service.domain.social.service.impl.SignUpServiceImpl;
import com.feige.service.domain.trade.mapper.SecondhandMapper;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.service.impl.SecondhandServiceImpl;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.mapper.SchoolMapper;
import com.feige.service.domain.user.mapper.UserMapper;
import com.feige.service.domain.user.service.SmsService;
import com.feige.service.domain.user.service.UserLevelService;
import com.feige.service.domain.user.service.impl.UserServiceImpl;
import com.feige.service.mq.MessageProducer;
import com.feige.service.mq.NotificationMessage;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * DIMC-03 (dim-consistency B-3/B-4/B-5) 注销用户在途单清理 单元测试：
 *  - 跑腿: 发布者 PENDING/PAID 自动取消（PAID 含退款）、ACCEPTED 转平台代管仲裁、
 *          骑手侧 ACCEPTED 取消并退款发布者、单笔冲突不阻断其余订单；
 *  - 二手: 在售商品批量下架 + ES 索引删除、空集不触发 UPDATE、异常不抛出；
 *  - 组局/报名活动: 批量 CAS 终态、幂等与异常吞并；
 *  - deleteAccount 接线: 四域清理各调用一次、单域异常不阻塞注销主流程、未注入依赖时跳过。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class AccountDeletionInFlightCleanupTest extends MybatisPlusTestBase {

    // ==================== 跑腿清理 ====================

    @Nested
    @DisplayName("DIMC-03: 跑腿在途单清理")
    class ErrandCleanupTests {

        @Mock private ErrandOrderMapper errandOrderMapper;
        @Mock private WalletService walletService;
        @Mock private MessageProducer messageProducer;
        @Mock private ErrandRatingMapper errandRatingMapper;
        @Mock private ErrandRiderService errandRiderService;
        @Mock private PaymentService paymentService;

        @InjectMocks
        private ErrandOrderServiceImpl errandOrderService;

        @BeforeEach
        void setUp() {
            ReflectionTestUtils.setField(errandOrderService, "baseMapper", errandOrderMapper);
            ReflectionTestUtils.setField(errandOrderService, "messageProducer", messageProducer);
            ReflectionTestUtils.setField(errandOrderService, "paymentService", paymentService);
        }

        private ErrandOrder order(String id, int state, String publisherId, String riderId) {
            ErrandOrder o = new ErrandOrder();
            o.setId(id);
            o.setOrderState(state);
            o.setPublisherId(publisherId);
            o.setApplicantId(riderId);
            o.setOrderTitle("帮取快递");
            o.setOrderCost(new BigDecimal("10.00"));
            return o;
        }

        @Test
        @DisplayName("发布者PENDING单: CAS置CANCELLED，未支付不触发退款")
        void publisherPendingOrder_cancelled_noRefund() {
            // 第一次selectList=发布者侧查询，第二次=骑手侧查询(空)
            when(errandOrderMapper.selectList(any(Wrapper.class)))
                    .thenReturn(List.of(order("o1", ErrandOrderState.PENDING.getCode(), "u1", null)),
                            Collections.emptyList());
            when(errandOrderMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

            int handled = errandOrderService.cleanupInFlightOrdersForDeletion("u1");

            assertEquals(1, handled);
            verify(errandOrderMapper).update(isNull(), any(LambdaUpdateWrapper.class));
            // PENDING 单 wasPaid=false → 不查支付记录不退款
            verify(paymentService, never()).getOne(any(Wrapper.class), anyBoolean());
        }

        @Test
        @DisplayName("发布者PAID单: 取消并同步原路退款（单测无事务上下文=立即执行）")
        void publisherPaidOrder_cancelled_withRefund() {
            ErrandOrder paid = order("o2", ErrandOrderState.PAID.getCode(), "u1", "rider1");
            paid.setOrderPayNumber("pay-o2");
            when(errandOrderMapper.selectList(any(Wrapper.class)))
                    .thenReturn(List.of(paid), Collections.emptyList());
            when(errandOrderMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
            when(paymentService.getOne(any(Wrapper.class), anyBoolean())).thenReturn(
                    new PayRecord().setOrderNum("pay-o2").setRelatedId("o2")
                            .setPayState(PayState.PAID.getCode()).setAmount(new BigDecimal("10.00")));
            when(paymentService.refundWithOrderNum(any(BigDecimal.class), anyString())).thenReturn(1);

            int handled = errandOrderService.cleanupInFlightOrdersForDeletion("u1");

            assertEquals(1, handled);
            verify(paymentService).refundWithOrderNum(new BigDecimal("10.00"), "pay-o2");
        }

        @Test
        @DisplayName("发布者ACCEPTED单: 转平台代管仲裁(APPEALING=7)而非取消，通知骑手")
        void publisherAcceptedOrder_transferredToArbitration() {
            when(errandOrderMapper.selectList(any(Wrapper.class)))
                    .thenReturn(List.of(order("o3", ErrandOrderState.ACCEPTED.getCode(), "u1", "rider1")),
                            Collections.emptyList());
            when(errandOrderMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

            int handled = errandOrderService.cleanupInFlightOrdersForDeletion("u1");

            assertEquals(1, handled);
            @SuppressWarnings("unchecked")
            ArgumentCaptor<LambdaUpdateWrapper<ErrandOrder>> captor =
                    ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
            verify(errandOrderMapper).update(isNull(), captor.capture());
            LambdaUpdateWrapper<ErrandOrder> wrapper = captor.getValue();
            String sqlSet = wrapper.getSqlSet().toLowerCase();
            assertTrue(sqlSet.contains("order_state"), "必须推进 order_state");
            assertTrue(sqlSet.contains("appeal_reason"), "必须写入平台代管标注");
            assertTrue(wrapper.getParamNameValuePairs().containsValue(ErrandOrderState.APPEALING.getCode()),
                    "目标状态必须是 APPEALING(7) 平台代管仲裁");
            // 骑手收到转平台通知
            ArgumentCaptor<NotificationMessage> notifyCaptor =
                    ArgumentCaptor.forClass(NotificationMessage.class);
            verify(messageProducer).sendNotification(notifyCaptor.capture());
            assertEquals("rider1", notifyCaptor.getValue().getToUserId());
        }

        @Test
        @DisplayName("骑手侧ACCEPTED单: 取消并退款发布者，发布者收到通知")
        void riderSideAcceptedOrder_cancelled_publisherNotified() {
            // 第一次查询(publisher侧)返回空，第二次查询(rider侧)返回在途单
            when(errandOrderMapper.selectList(any(Wrapper.class)))
                    .thenReturn(Collections.emptyList(),
                            List.of(order("o4", ErrandOrderState.ACCEPTED.getCode(), "pub1", "u1")));
            when(errandOrderMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
            when(paymentService.getOne(any(Wrapper.class), anyBoolean())).thenReturn(null);

            int handled = errandOrderService.cleanupInFlightOrdersForDeletion("u1");

            assertEquals(1, handled);
            // 共2条通知: doCancelWithRefund 通知骑手(注销人) + 显式通知发布者退款安排
            ArgumentCaptor<NotificationMessage> notifyCaptor =
                    ArgumentCaptor.forClass(NotificationMessage.class);
            verify(messageProducer, times(2)).sendNotification(notifyCaptor.capture());
            List<NotificationMessage> notifications = notifyCaptor.getAllValues();
            assertEquals("u1", notifications.get(0).getToUserId(), "第一条通知骑手(注销人)");
            assertEquals("pub1", notifications.get(1).getToUserId(), "第二条通知发布者");
            assertTrue(notifications.get(1).getContent().contains("注销"));
        }

        @Test
        @DisplayName("单笔CAS冲突: 该单跳过留人工兜底，其余订单继续处理，方法不抛异常")
        void conflictOnOneOrder_doesNotBlockOthers() {
            when(errandOrderMapper.selectList(any(Wrapper.class)))
                    .thenReturn(List.of(
                            order("o5", ErrandOrderState.PENDING.getCode(), "u1", null),
                            order("o6", ErrandOrderState.PENDING.getCode(), "u1", null)),
                            Collections.emptyList());
            // 第一单 CAS affected=0（并发已被取消）→ doCancelWithRefund 抛 BusinessException
            when(errandOrderMapper.update(isNull(), any(Wrapper.class))).thenReturn(0, 1);

            int handled = assertDoesNotThrow(
                    () -> errandOrderService.cleanupInFlightOrdersForDeletion("u1"));

            assertEquals(1, handled);
            verify(errandOrderMapper, times(2)).update(isNull(), any(Wrapper.class));
        }

        @Test
        @DisplayName("userId为空: 直接返回0，不触发任何查询")
        void blankUserId_noop() {
            assertEquals(0, errandOrderService.cleanupInFlightOrdersForDeletion(""));
            assertEquals(0, errandOrderService.cleanupInFlightOrdersForDeletion(null));
            verify(errandOrderMapper, never()).selectList(any(Wrapper.class));
        }
    }

    // ==================== 二手清理 ====================

    @Nested
    @DisplayName("DIMC-03: 卖家在售商品批量下架")
    class SecondhandCleanupTests {

        @Mock private StringRedisTemplate redisTemplate;
        @Mock private WalletService walletService;
        @Mock private com.feige.service.domain.payment.service.PaymentCompensationService paymentCompensationService;
        @Mock private PaymentService paymentService;
        @Mock private com.feige.service.domain.social.service.WeChatSubscribeService subscribeService;
        @Mock private com.feige.service.domain.content.service.BlockRecordService blockRecordService;
        @Mock private com.feige.service.domain.content.service.InformService informService;
        @Mock private com.feige.service.config.BusinessMetrics businessMetrics;
        @Mock private SecondhandMapper secondhandMapper;
        @Mock private EsSearchService esSearchService;

        private SecondhandServiceImpl secondhandService;

        @BeforeEach
        void setUp() {
            secondhandService = new SecondhandServiceImpl(redisTemplate, walletService,
                    paymentCompensationService, paymentService, subscribeService,
                    blockRecordService, informService, businessMetrics);
            ReflectionTestUtils.setField(secondhandService, "baseMapper", secondhandMapper);
            ReflectionTestUtils.setField(secondhandService, "esSearchService", esSearchService);
        }

        private Secondhand item(String id) {
            Secondhand s = new Secondhand();
            s.setId(id);
            s.setOrderState(0);
            s.setPublisherId("seller1");
            return s;
        }

        @Test
        @DisplayName("在售商品批量下架: orderState 0→3，并逐个删除ES索引")
        void onSaleItems_delisted_withEsRemoval() {
            when(secondhandMapper.selectList(any(Wrapper.class)))
                    .thenReturn(List.of(item("s1"), item("s2")));
            when(secondhandMapper.update(isNull(), any(Wrapper.class))).thenReturn(2);

            int delisted = secondhandService.delistOnSaleItemsForDeletion("seller1");

            assertEquals(2, delisted);
            verify(esSearchService).deleteSecondhand("s1");
            verify(esSearchService).deleteSecondhand("s2");
        }

        @Test
        @DisplayName("无在售商品: 返回0，不触发CAS UPDATE")
        void noOnSaleItems_noop() {
            when(secondhandMapper.selectList(any(Wrapper.class))).thenReturn(Collections.emptyList());

            assertEquals(0, secondhandService.delistOnSaleItemsForDeletion("seller1"));
            verify(secondhandMapper, never()).update(isNull(), any(Wrapper.class));
        }

        @Test
        @DisplayName("查询异常: 吞并异常返回0（不阻塞注销主流程）")
        void exception_swallowed() {
            when(secondhandMapper.selectList(any(Wrapper.class)))
                    .thenThrow(new RuntimeException("db down"));

            assertEquals(0, assertDoesNotThrow(
                    () -> secondhandService.delistOnSaleItemsForDeletion("seller1")));
        }
    }

    // ==================== 组局 / 报名活动清理 ====================

    @Nested
    @DisplayName("DIMC-03: 组局与报名活动批量终态")
    class PartyAndSignUpCleanupTests {

        @Mock private StringRedisTemplate redisTemplate;
        @Mock private PartyKindMapper partyKindMapper;
        @Mock private PartyJoinMapper partyJoinMapper;
        @Mock private com.feige.service.domain.user.service.UserService userService;
        @Mock private PartyMapper partyMapper;
        @Mock private SignUpInfoMapper signUpInfoMapper;
        @Mock private com.feige.service.domain.payment.service.PayRecordService payRecordService;
        @Mock private SignUpActivityMapper signUpActivityMapper;

        private PartyServiceImpl partyService;
        private SignUpServiceImpl signUpService;

        @BeforeEach
        void setUp() {
            partyService = new PartyServiceImpl(redisTemplate, partyKindMapper, partyJoinMapper, userService);
            ReflectionTestUtils.setField(partyService, "baseMapper", partyMapper);
            signUpService = new SignUpServiceImpl(signUpInfoMapper, payRecordService);
            ReflectionTestUtils.setField(signUpService, "baseMapper", signUpActivityMapper);
        }

        @Test
        @DisplayName("组局: 进行中(status=1)批量CAS置已结束(2)，返回affected数")
        void openParties_ended() {
            when(partyMapper.update(isNull(), any(Wrapper.class))).thenReturn(3);

            assertEquals(3, partyService.endOpenPartiesForDeletion("organizer1"));
            verify(partyMapper).update(isNull(), any(LambdaUpdateWrapper.class));
        }

        @Test
        @DisplayName("组局: 空userId/查询异常 → 0 且不抛异常")
        void openParties_edgeCases() {
            assertEquals(0, partyService.endOpenPartiesForDeletion(""));
            when(partyMapper.update(isNull(), any(Wrapper.class)))
                    .thenThrow(new RuntimeException("db down"));
            assertEquals(0, assertDoesNotThrow(
                    () -> partyService.endOpenPartiesForDeletion("organizer1")));
        }

        @Test
        @DisplayName("报名活动: 报名中(state=0)批量CAS置已结束(1)")
        void openActivities_closed() {
            when(signUpActivityMapper.update(isNull(), any(Wrapper.class))).thenReturn(2);

            assertEquals(2, signUpService.closeOpenActivitiesForDeletion("owner1"));

            ArgumentCaptor<LambdaUpdateWrapper<SignUpActivity>> captor =
                    ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
            verify(signUpActivityMapper).update(isNull(), captor.capture());
            String sqlSet = captor.getValue().getSqlSet().toLowerCase();
            assertTrue(sqlSet.contains("state"), "必须推进 state 列");
        }

        @Test
        @DisplayName("报名活动: 空userId → 0；CAS affected=0(并发已关/无活动) → 幂等返回0")
        void openActivities_idempotent() {
            assertEquals(0, signUpService.closeOpenActivitiesForDeletion(null));
            when(signUpActivityMapper.update(isNull(), any(Wrapper.class))).thenReturn(0);
            assertEquals(0, signUpService.closeOpenActivitiesForDeletion("owner1"));
        }
    }

    // ==================== deleteAccount 接线 ====================

    @Nested
    @DisplayName("DIMC-03: deleteAccount 注销主流程接线")
    class DeleteAccountWiringTests {

        @Mock private UserMapper userMapper;
        @Mock private com.feige.common.security.JwtUtils jwtUtils;
        @Mock private com.feige.common.security.RsaUtils rsaUtils;
        @Mock private StringRedisTemplate redisTemplate;
        @Mock private ObjectMapper objectMapper;
        @Mock private SchoolMapper schoolMapper;
        @Mock private SmsService smsService;
        @Mock private UserLevelService userLevelService;
        @Mock private com.feige.service.config.BusinessMetrics businessMetrics;
        @Mock private com.feige.service.domain.errand.service.ErrandOrderService errandOrderService;
        @Mock private com.feige.service.domain.trade.service.SecondhandService secondhandService;
        @Mock private com.feige.service.domain.social.service.PartyService partyService;
        @Mock private com.feige.service.domain.social.service.SignUpService signUpService;

        private UserServiceImpl userService;

        @BeforeEach
        void setUp() {
            userService = spy(new UserServiceImpl(jwtUtils, rsaUtils, redisTemplate, objectMapper,
                    schoolMapper, smsService, userLevelService, businessMetrics));
            ReflectionTestUtils.setField(userService, "baseMapper", userMapper);
            ReflectionTestUtils.setField(userService, "phoneHmacSecret", "test-hmac-secret-key-32chars!!!");
            ReflectionTestUtils.setField(userService, "errandOrderService", errandOrderService);
            ReflectionTestUtils.setField(userService, "secondhandService", secondhandService);
            ReflectionTestUtils.setField(userService, "partyService", partyService);
            ReflectionTestUtils.setField(userService, "signUpService", signUpService);
        }

        private User activeUser() {
            User user = new User();
            user.setUserId("u1");
            user.setNickName("张三");
            user.setUserState(0);
            return user;
        }

        private void stubHappyPath() {
            when(userMapper.selectById("u1")).thenReturn(activeUser());
            when(userMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
            when(errandOrderService.cleanupInFlightOrdersForDeletion("u1")).thenReturn(2);
            when(secondhandService.delistOnSaleItemsForDeletion("u1")).thenReturn(1);
            when(partyService.endOpenPartiesForDeletion("u1")).thenReturn(1);
            when(signUpService.closeOpenActivitiesForDeletion("u1")).thenReturn(1);
        }

        @Test
        @DisplayName("注销时四域在途单清理各被调用一次，PII匿名化照常执行")
        void deleteAccount_triggersAllDomainCleanups_thenAnonymizes() {
            stubHappyPath();

            assertDoesNotThrow(() -> userService.deleteAccount("u1"));

            verify(errandOrderService).cleanupInFlightOrdersForDeletion("u1");
            verify(secondhandService).delistOnSaleItemsForDeletion("u1");
            verify(partyService).endOpenPartiesForDeletion("u1");
            verify(signUpService).closeOpenActivitiesForDeletion("u1");
            // PII 匿名化主流程不受影响
            verify(userMapper).update(isNull(), any(Wrapper.class));
        }

        @Test
        @DisplayName("清理域抛异常: 不阻塞注销，PII匿名化照常完成")
        void deleteAccount_cleanupFailure_doesNotBlockDeletion() {
            stubHappyPath();
            when(errandOrderService.cleanupInFlightOrdersForDeletion("u1"))
                    .thenThrow(new RuntimeException("errand domain boom"));

            assertDoesNotThrow(() -> userService.deleteAccount("u1"));

            verify(userMapper).update(isNull(), any(Wrapper.class));
            // 其余域继续执行
            verify(secondhandService).delistOnSaleItemsForDeletion("u1");
            verify(partyService).endOpenPartiesForDeletion("u1");
            verify(signUpService).closeOpenActivitiesForDeletion("u1");
        }

        @Test
        @DisplayName("跨域服务未注入(单测上下文): 清理整段跳过，注销照常成功")
        void deleteAccount_withoutInjectedServices_stillWorks() {
            UserServiceImpl bare = spy(new UserServiceImpl(jwtUtils, rsaUtils, redisTemplate,
                    objectMapper, schoolMapper, smsService, userLevelService, businessMetrics));
            ReflectionTestUtils.setField(bare, "baseMapper", userMapper);
            ReflectionTestUtils.setField(bare, "phoneHmacSecret", "test-hmac-secret-key-32chars!!!");
            when(userMapper.selectById("u1")).thenReturn(activeUser());
            when(userMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

            assertDoesNotThrow(() -> bare.deleteAccount("u1"));
            verify(userMapper).update(isNull(), any(Wrapper.class));
            verifyNoInteractions(errandOrderService, secondhandService, partyService, signUpService);
        }
    }
}
