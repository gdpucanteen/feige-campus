package com.feige.service;

import com.feige.common.enums.ErrandOrderState;
import com.feige.common.enums.PayState;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.entity.ErrandRider;
import com.feige.service.domain.errand.mapper.ErrandOrderMapper;
import com.feige.service.domain.errand.mapper.ErrandRiderMapper;
import com.feige.service.domain.errand.service.ErrandRiderService;
import com.feige.service.domain.errand.service.impl.ErrandOrderServiceImpl;
import com.feige.service.domain.errand.service.impl.ErrandRiderServiceImpl;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.mq.MessageProducer;
import com.feige.service.mq.NotificationMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * P0 修复回归测试 — 跑腿取消退款 / 申诉仲裁 / 通知接线
 *
 * 覆盖:
 *  - P0-2: cancelErrand 已支付订单自动原路退款（幂等、finishTime 守卫、金额封顶）
 *  - P0-2: cancelExpiredOrders 对"已支付但履约未达"的 PENDING 单超时取消后退款
 *  - P0-6: arbitrateErrand 仲裁 7→10(退款) / 7→5(结算骑手) / 状态守卫 / CAS 冲突
 *  - P0-3: 通知失败不影响主流程（accept 时 MQ 故障仍接单成功）
 *  - P0-3: 骑手审核结果通知
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class ErrandPartyP0FixesTest extends MybatisPlusTestBase {

    @Mock private ErrandOrderMapper errandOrderMapper;
    @Mock private WalletService walletService;
    @Mock private MessageProducer messageProducer;
    @Mock private ErrandRiderService errandRiderService;
    @Mock private PaymentService paymentService;

    @InjectMocks
    private ErrandOrderServiceImpl errandOrderService;

    private ErrandRiderServiceImpl riderService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(errandOrderService, "baseMapper", errandOrderMapper);
        ReflectionTestUtils.setField(errandOrderService, "walletService", walletService);
        ReflectionTestUtils.setField(errandOrderService, "messageProducer", messageProducer);
        ReflectionTestUtils.setField(errandOrderService, "errandRiderService", errandRiderService);
        ReflectionTestUtils.setField(errandOrderService, "paymentService", paymentService);

        riderService = new ErrandRiderServiceImpl();
        ReflectionTestUtils.setField(riderService, "baseMapper",
                org.mockito.Mockito.mock(com.feige.service.domain.errand.mapper.ErrandRiderMapper.class));
        ReflectionTestUtils.setField(riderService, "messageProducer", messageProducer);
    }

    /** 构造已支付支付记录(relatedId=orderId) */
    private PayRecord paidRecord(String orderId, BigDecimal amount) {
        return new PayRecord().setOrderNum("pay-" + orderId).setRelatedId(orderId)
                .setOrderType("ERRAND").setPayState(PayState.PAID.getCode()).setAmount(amount);
    }

    private ErrandOrder paidOrder(String id) {
        return new ErrandOrder().setId(id)
                .setPublisherId("publisher-1")
                .setApplicantId("rider-1")
                .setOrderState(ErrandOrderState.PAID.getCode())
                .setOrderTitle("帮取快递")
                .setOrderCost(new BigDecimal("10.00"))
                .setOrderPayNumber("pay-" + id);
    }

    // ==================== P0-2: cancelErrand 自动退款 ====================

    @Test
    @DisplayName("P0-2: 取消已支付订单后自动发起原路退款")
    void cancelErrand_paidOrder_triggersRefund() {
        ErrandOrder order = paidOrder("o1");
        when(errandOrderMapper.selectById("o1")).thenReturn(order);
        when(errandOrderMapper.update(isNull(), any())).thenReturn(1);
        when(paymentService.getOne(any(), anyBoolean())).thenReturn(paidRecord("o1", new BigDecimal("10.00")));
        when(paymentService.refundWithOrderNum(any(BigDecimal.class), anyString())).thenReturn(1);

        assertDoesNotThrow(() -> errandOrderService.cancelErrand("o1", "publisher-1"));

        verify(paymentService).refundWithOrderNum(new BigDecimal("10.00"), "pay-o1");
    }

    @Test
    @DisplayName("P0-2: 取消未支付订单不退款")
    void cancelErrand_unpaidOrder_noRefund() {
        ErrandOrder order = paidOrder("o2").setOrderState(ErrandOrderState.PENDING.getCode());
        when(errandOrderMapper.selectById("o2")).thenReturn(order);
        when(errandOrderMapper.update(isNull(), any())).thenReturn(1);

        assertDoesNotThrow(() -> errandOrderService.cancelErrand("o2", "publisher-1"));

        verify(paymentService, never()).refundWithOrderNum(any(BigDecimal.class), anyString());
    }

    @Test
    @DisplayName("V3-R1-3: 申诉仲裁中(APPEALING)发布者不能直接取消 — 仲裁案只能由 arbitrateErrand 裁决")
    void cancelErrand_appealing_rejected() {
        // 场景1: 骑手接单后申诉(finishTime为空)待仲裁 — 原实现可取消并自动退款(骑手白干)
        ErrandOrder appealing = paidOrder("o3").setOrderState(ErrandOrderState.APPEALING.getCode());
        when(errandOrderMapper.selectById("o3")).thenReturn(appealing);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> errandOrderService.cancelErrand("o3", "publisher-1"));
        assertTrue(ex.getMessage().contains("仲裁"));
        verify(errandOrderMapper, never()).update(isNull(), any());
        verify(paymentService, never()).refundWithOrderNum(any(BigDecimal.class), anyString());

        // 场景2: 完成后申诉再取消 — 同样被拒绝（原实现靠 finishTime 守卫免退款，但仲裁案仍被吞）
        ErrandOrder finishedAppeal = paidOrder("o3b").setOrderState(ErrandOrderState.APPEALING.getCode())
                .setFinishTime(java.time.LocalDateTime.now());
        when(errandOrderMapper.selectById("o3b")).thenReturn(finishedAppeal);
        assertThrows(BusinessException.class, () -> errandOrderService.cancelErrand("o3b", "publisher-1"));
        verify(paymentService, never()).refundWithOrderNum(any(BigDecimal.class), anyString());
    }

    @Test
    @DisplayName("P0-2: 已全额退款的订单再次取消不重复退款(幂等)")
    void cancelErrand_alreadyRefunded_noDoubleRefund() {
        ErrandOrder order = paidOrder("o4");
        PayRecord refunded = paidRecord("o4", new BigDecimal("10.00"))
                .setPayState(PayState.REFUNDED.getCode())
                .setRefundAmount(new BigDecimal("10.00"));
        when(errandOrderMapper.selectById("o4")).thenReturn(order);
        when(errandOrderMapper.update(isNull(), any())).thenReturn(1);
        when(paymentService.getOne(any(), anyBoolean())).thenReturn(refunded);

        assertDoesNotThrow(() -> errandOrderService.cancelErrand("o4", "publisher-1"));

        verify(paymentService, never()).refundWithOrderNum(any(BigDecimal.class), anyString());
    }

    @Test
    @DisplayName("P0-2: 退款金额以渠道剩余可退封顶 — orderCost 超额时按剩余退")
    void cancelErrand_costExceedsRecord_refundCapped() {
        ErrandOrder order = paidOrder("o5").setOrderCost(new BigDecimal("99.00"));
        when(errandOrderMapper.selectById("o5")).thenReturn(order);
        when(errandOrderMapper.update(isNull(), any())).thenReturn(1);
        when(paymentService.getOne(any(), anyBoolean())).thenReturn(paidRecord("o5", new BigDecimal("10.00")));
        when(paymentService.refundWithOrderNum(any(BigDecimal.class), anyString())).thenReturn(1);

        errandOrderService.cancelErrand("o5", "publisher-1");

        verify(paymentService).refundWithOrderNum(new BigDecimal("10.00"), "pay-o5");
    }

    // ==================== V4-R1-1: 管理端取消收敛到用户取消退款语义 ====================

    @Test
    @DisplayName("V4-R1-1: 管理端取消拒绝 APPEALING — 申诉案唯一出口是仲裁，不再被裸 UPDATE 吞掉")
    void adminCancelErrand_appealing_rejected() {
        ErrandOrder appealing = paidOrder("o30").setOrderState(ErrandOrderState.APPEALING.getCode());
        when(errandOrderMapper.selectById("o30")).thenReturn(appealing);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> errandOrderService.adminCancelErrand("o30", "admin-1"));

        assertTrue(ex.getMessage().contains("申诉处理中，请先仲裁"));
        verify(errandOrderMapper, never()).update(isNull(), any());
        verify(paymentService, never()).refundWithOrderNum(any(BigDecimal.class), anyString());
    }

    @Test
    @DisplayName("V4-R1-1: 管理端取消已支付订单 — 复用用户取消语义: CAS 置 CANCELLED + 通知骑手 + 原路退款")
    void adminCancelErrand_paidOrder_refundsAndNotifiesRider() {
        ErrandOrder order = paidOrder("o31");
        when(errandOrderMapper.selectById("o31")).thenReturn(order);
        when(errandOrderMapper.update(isNull(), any())).thenReturn(1);
        when(paymentService.getOne(any(), anyBoolean())).thenReturn(paidRecord("o31", new BigDecimal("10.00")));
        when(paymentService.refundWithOrderNum(any(BigDecimal.class), anyString())).thenReturn(1);

        assertDoesNotThrow(() -> errandOrderService.adminCancelErrand("o31", "admin-1"));

        verify(errandOrderMapper).update(isNull(), any());
        verify(paymentService).refundWithOrderNum(new BigDecimal("10.00"), "pay-o31");
        // 骑手收到取消通知
        ArgumentCaptor<NotificationMessage> captor = ArgumentCaptor.forClass(NotificationMessage.class);
        verify(messageProducer, atLeastOnce()).sendNotification(captor.capture());
        assertTrue(captor.getAllValues().stream().anyMatch(m -> "rider-1".equals(m.getToUserId())
                && m.getTitle().contains("取消")));
        verify(paymentService, never()).refundWithOrderNum(any(BigDecimal.class), anyString(), anyBoolean());
    }

    @Test
    @DisplayName("V4-R1-1: 管理端取消拒绝 FINISHED/EXCEPTION — canCancel 白名单与用户侧对齐")
    void adminCancelErrand_finishedAndException_rejected() {
        ErrandOrder finished = paidOrder("o32").setOrderState(ErrandOrderState.FINISHED.getCode());
        when(errandOrderMapper.selectById("o32")).thenReturn(finished);
        assertThrows(BusinessException.class, () -> errandOrderService.adminCancelErrand("o32", "admin-1"));

        ErrandOrder exception = paidOrder("o33").setOrderState(ErrandOrderState.EXCEPTION.getCode());
        when(errandOrderMapper.selectById("o33")).thenReturn(exception);
        assertThrows(BusinessException.class, () -> errandOrderService.adminCancelErrand("o33", "admin-1"));

        verify(errandOrderMapper, never()).update(isNull(), any());
        verify(paymentService, never()).refundWithOrderNum(any(BigDecimal.class), anyString());
    }

    @Test
    @DisplayName("V4-R1-1: 管理端取消不存在的订单抛 ERRAND_NOT_FOUND")
    void adminCancelErrand_missing_throwsNotFound() {
        when(errandOrderMapper.selectById("missing")).thenReturn(null);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> errandOrderService.adminCancelErrand("missing", "admin-1"));
        assertEquals(ErrorCode.ERRAND_NOT_FOUND.getCode(), ex.getCode());
    }

    // ==================== V4-R1-2: 补退对账任务排序轮转 ====================

    @Test
    @DisplayName("V4-R1-2: 扫描按 update_time ASC 轮转 — 已退全款旧单排最前也不饿死，新待退单仍被补退")
    void retryCancelledRefunds_ascendingOrder_refundedFirstStillProcessesNewer() {
        // 已退全款的旧单（updateTime 更早 → ASC 排最前，恰为原 DESC 饿死场景的镜像）
        ErrandOrder refundedOld = paidOrder("o20").setOrderState(ErrandOrderState.CANCELLED.getCode())
                .setUpdateTime(LocalDateTime.now().minusDays(10));
        ErrandOrder pendingNew = paidOrder("o21").setOrderState(ErrandOrderState.CANCELLED.getCode())
                .setUpdateTime(LocalDateTime.now().minusHours(1));
        // 模拟 DB 按 update_time ASC LIMIT 50 返回: 已退全款旧单排第一
        when(errandOrderMapper.selectList(any()))
                .thenReturn(List.of(refundedOld, pendingNew));
        when(paymentService.getOne(any(), anyBoolean()))
                .thenReturn(paidRecord("o20", new BigDecimal("10.00"))
                        .setPayState(PayState.REFUNDED.getCode()).setRefundAmount(new BigDecimal("10.00")))
                .thenReturn(paidRecord("o21", new BigDecimal("10.00")));
        when(paymentService.refundWithOrderNum(any(BigDecimal.class), anyString())).thenReturn(1);

        int refunded = errandOrderService.retryCancelledRefunds();

        assertEquals(1, refunded);
        // 新单被补退，旧已退全款单不再重复退款
        verify(paymentService).refundWithOrderNum(new BigDecimal("10.00"), "pay-o21");
        verify(paymentService, never()).refundWithOrderNum(new BigDecimal("10.00"), "pay-o20");
    }

    @Test
    @DisplayName("V4-R1-2: 查询条件为 30 天窗口 + update_time ASC + LIMIT 50（防饿死的排序固定）")
    void retryCancelledRefunds_queryWrapperOrderedAscending() {
        when(errandOrderMapper.selectList(any())).thenReturn(List.of());

        assertEquals(0, errandOrderService.retryCancelledRefunds());

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.Wrapper<ErrandOrder>> captor =
                org.mockito.ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.Wrapper.class);
        verify(errandOrderMapper).selectList(captor.capture());
        String sqlSegment = captor.getValue().getSqlSegment().toUpperCase();
        org.junit.jupiter.api.Assertions.assertTrue(
                sqlSegment.contains("ORDER BY UPDATE_TIME ASC"),
                "扫描必须按 update_time ASC（最旧优先轮转），实际: " + sqlSegment);
        org.junit.jupiter.api.Assertions.assertTrue(sqlSegment.contains("LIMIT 50"));
        org.junit.jupiter.api.Assertions.assertTrue(sqlSegment.contains("UPDATE_TIME >="));
    }

    // ==================== P0-2: 超时取消兜底退款 ====================

    @Test
    @DisplayName("P0-2: 超时取消的PENDING单若存在已支付记录则自动退款(履约回调丢失场景)")
    void cancelExpiredOrders_paidPendingOrder_refunds() {
        ErrandOrder expired = paidOrder("o6").setOrderState(ErrandOrderState.PENDING.getCode());
        when(errandOrderMapper.selectList(any())).thenReturn(List.of(expired));
        when(errandOrderMapper.update(isNull(), any())).thenReturn(1);
        when(paymentService.getOne(any(), anyBoolean())).thenReturn(paidRecord("o6", new BigDecimal("10.00")));
        when(paymentService.refundWithOrderNum(any(BigDecimal.class), anyString())).thenReturn(1);

        int cancelled = errandOrderService.cancelExpiredOrders();

        assertEquals(1, cancelled);
        verify(paymentService).refundWithOrderNum(new BigDecimal("10.00"), "pay-o6");
    }

    @Test
    @DisplayName("P0-2: 超时取消普通未支付PENDING单不触发退款")
    void cancelExpiredOrders_unpaidPendingOrder_noRefund() {
        ErrandOrder expired = paidOrder("o7").setOrderState(ErrandOrderState.PENDING.getCode());
        when(errandOrderMapper.selectList(any())).thenReturn(List.of(expired));
        when(errandOrderMapper.update(isNull(), any())).thenReturn(1);
        when(paymentService.getOne(any(), anyBoolean())).thenReturn(null);

        assertEquals(1, errandOrderService.cancelExpiredOrders());

        verify(paymentService, never()).refundWithOrderNum(any(BigDecimal.class), anyString());
    }

    // ==================== P0-6: 申诉仲裁 ====================

    @Test
    @DisplayName("P0-6: 仲裁判退款 — CAS 7→10 并自动原路退款+通知双方")
    void arbitrateRefund_casAndRefundAndNotify() {
        ErrandOrder order = paidOrder("o8").setOrderState(ErrandOrderState.APPEALING.getCode())
                .setAppealReason("骑手未送达");
        when(errandOrderMapper.selectById("o8")).thenReturn(order);
        when(errandOrderMapper.update(isNull(), any())).thenReturn(1);
        when(paymentService.getOne(any(), anyBoolean())).thenReturn(paidRecord("o8", new BigDecimal("10.00")));
        when(paymentService.refundWithOrderNum(any(BigDecimal.class), anyString())).thenReturn(1);

        boolean result = errandOrderService.arbitrateErrand("o8", true, "admin-1", "情况属实，判退款");

        assertTrue(result);
        verify(paymentService).refundWithOrderNum(new BigDecimal("10.00"), "pay-o8");
        // 通知发布者与骑手双方
        ArgumentCaptor<NotificationMessage> captor = ArgumentCaptor.forClass(NotificationMessage.class);
        verify(messageProducer, atLeast(2)).sendNotification(captor.capture());
        List<NotificationMessage> sent = captor.getAllValues();
        assertTrue(sent.stream().anyMatch(m -> "publisher-1".equals(m.getToUserId())));
        assertTrue(sent.stream().anyMatch(m -> "rider-1".equals(m.getToUserId())));
    }

    @Test
    @DisplayName("P0-6: 仲裁判继续履行 — CAS 7→5 并结算骑手收益")
    void arbitrateFinish_settlesRiderIncome() {
        ErrandOrder order = paidOrder("o9").setOrderState(ErrandOrderState.APPEALING.getCode());
        when(errandOrderMapper.selectById("o9")).thenReturn(order);
        when(errandOrderMapper.update(isNull(), any())).thenReturn(1);
        when(paymentService.getOne(any(), anyBoolean())).thenReturn(paidRecord("o9", new BigDecimal("10.00")));
        when(errandRiderService.getRiderByUserId("rider-1"))
                .thenReturn(new ErrandRider().setId("r1").setUserId("rider-1").setAuditState(1).setIsBanned(0));

        boolean result = errandOrderService.arbitrateErrand("o9", false, "admin-1", "骑手已完成配送");

        assertTrue(result);
        verify(walletService).addIncome(eq("rider-1"), eq("o9"), eq(new BigDecimal("10.00")), anyString());
        verify(paymentService, never()).refundWithOrderNum(any(BigDecimal.class), anyString());
    }

    @Test
    @DisplayName("P0-6: 非申诉中订单不可仲裁")
    void arbitrate_nonAppealingState_throws() {
        ErrandOrder order = paidOrder("o10").setOrderState(ErrandOrderState.ACCEPTED.getCode());
        when(errandOrderMapper.selectById("o10")).thenReturn(order);

        assertThrows(BusinessException.class,
                () -> errandOrderService.arbitrateErrand("o10", true, "admin-1", null));
    }

    @Test
    @DisplayName("P0-6: CAS 并发冲突时仲裁返回false")
    void arbitrate_casConflict_returnsFalse() {
        ErrandOrder order = paidOrder("o11").setOrderState(ErrandOrderState.APPEALING.getCode());
        when(errandOrderMapper.selectById("o11")).thenReturn(order);
        when(errandOrderMapper.update(isNull(), any())).thenReturn(0);

        assertFalse(errandOrderService.arbitrateErrand("o11", true, "admin-1", null));
    }

    // ==================== P0-3: 通知失败不影响主流程 ====================

    @Test
    @DisplayName("P0-3: 接单时MQ通知故障不影响接单成功")
    void acceptErrand_notificationFailure_doesNotBreakAccept() {
        ErrandOrder order = paidOrder("o12");
        when(errandOrderMapper.selectById("o12")).thenReturn(order);
        when(errandRiderService.getRiderByUserId("rider-1"))
                .thenReturn(new ErrandRider().setId("r2").setUserId("rider-1").setAuditState(1).setIsBanned(0));
        when(errandOrderMapper.update(isNull(), any())).thenReturn(1);
        doThrow(new RuntimeException("MQ down")).when(messageProducer).sendNotification(any(NotificationMessage.class));

        assertDoesNotThrow(() -> errandOrderService.acceptErrand("o12", "rider-1"));
        verify(errandOrderMapper).update(isNull(), any());
    }

    @Test
    @DisplayName("P0-3: 接单成功后通知发布者(ERRAND类型)")
    void acceptErrand_notifiesPublisher() {
        ErrandOrder order = paidOrder("o13");
        when(errandOrderMapper.selectById("o13")).thenReturn(order);
        when(errandRiderService.getRiderByUserId("rider-1"))
                .thenReturn(new ErrandRider().setId("r3").setUserId("rider-1").setAuditState(1).setIsBanned(0));
        when(errandOrderMapper.update(isNull(), any())).thenReturn(1);

        errandOrderService.acceptErrand("o13", "rider-1");

        ArgumentCaptor<NotificationMessage> captor = ArgumentCaptor.forClass(NotificationMessage.class);
        verify(messageProducer).sendNotification(captor.capture());
        NotificationMessage msg = captor.getValue();
        assertEquals(NotificationMessage.NotificationType.ERRAND, msg.getType());
        assertEquals("publisher-1", msg.getToUserId());
        assertEquals("o13", msg.getBizId());
    }

    // ==================== P0-3: 骑手审核结果通知 ====================

    @Test
    @DisplayName("P0-3: 骑手审核通过发送通知")
    void auditRider_approved_sendsNotification() {
        ErrandRider rider = new ErrandRider().setId("rider-row-1").setUserId("user-9").setAuditState(0);
        when(errandRiderService.getById("rider-row-1")).thenReturn(rider);
        // 直接走 riderService 的依赖: getById 来自 IService → baseMapper.selectById
        ErrandRiderMapper riderMapper = (ErrandRiderMapper) ReflectionTestUtils.getField(riderService, "baseMapper");
        when(riderMapper.selectById("rider-row-1")).thenReturn(rider);
        when(riderMapper.update(isNull(), any())).thenReturn(1);

        riderService.auditRider("rider-row-1", 1, "ok");

        ArgumentCaptor<NotificationMessage> captor = ArgumentCaptor.forClass(NotificationMessage.class);
        verify(messageProducer).sendNotification(captor.capture());
        NotificationMessage msg = captor.getValue();
        assertEquals("user-9", msg.getToUserId());
        assertTrue(msg.getTitle().contains("通过"));
    }

    @Test
    @DisplayName("P0-3: 骑手审核通知故障不影响审核主流程")
    void auditRider_notificationFailure_doesNotBreakAudit() {
        ErrandRider rider = new ErrandRider().setId("rider-row-2").setUserId("user-10").setAuditState(0);
        ErrandRiderMapper riderMapper = (ErrandRiderMapper) ReflectionTestUtils.getField(riderService, "baseMapper");
        when(riderMapper.selectById("rider-row-2")).thenReturn(rider);
        when(riderMapper.update(isNull(), any())).thenReturn(1);
        doThrow(new RuntimeException("MQ down")).when(messageProducer).sendNotification(any(NotificationMessage.class));

        assertDoesNotThrow(() -> riderService.auditRider("rider-row-2", 2, "材料不全"));
    }

    // ==================== P0-4 / P0-3: 组局 hasJoined + 加入通知 ====================

    @org.junit.jupiter.api.Nested
    class PartyP0Tests {

        @Mock com.feige.service.domain.social.mapper.PartyMapper partyMapper;
        @Mock com.feige.service.domain.social.mapper.PartyJoinMapper partyJoinMapper;
        @Mock com.feige.service.domain.social.mapper.PartyKindMapper partyKindMapper;
        @Mock org.springframework.data.redis.core.StringRedisTemplate redis;
        @Mock org.springframework.data.redis.core.SetOperations<String, String> sets;
        @Mock com.feige.service.domain.user.service.UserService users;

        private com.feige.service.domain.social.service.impl.PartyServiceImpl partyService;

        @org.junit.jupiter.api.BeforeEach
        void setUp() {
            partyService = new com.feige.service.domain.social.service.impl.PartyServiceImpl(
                    redis, partyKindMapper, partyJoinMapper, users);
            ReflectionTestUtils.setField(partyService, "baseMapper", partyMapper);
            ReflectionTestUtils.setField(partyService, "messageProducer", messageProducer);
        }

        @Test
        @DisplayName("P0-4: hasJoined — state=1/2 视为已加入, state=0(退出/被踢)与未加入为false")
        void hasJoined_stateSemantics() {
            when(partyJoinMapper.selectOne(any())).thenReturn(
                    new com.feige.service.domain.social.entity.PartyJoin().setId("j1").setState(1));
            assertTrue(partyService.hasJoined("p1", "u1"));

            when(partyJoinMapper.selectOne(any())).thenReturn(
                    new com.feige.service.domain.social.entity.PartyJoin().setId("j2").setState(2));
            assertTrue(partyService.hasJoined("p1", "u1"));

            when(partyJoinMapper.selectOne(any())).thenReturn(
                    new com.feige.service.domain.social.entity.PartyJoin().setId("j3").setState(0));
            assertFalse(partyService.hasJoined("p1", "u1"));

            when(partyJoinMapper.selectOne(any())).thenReturn(null);
            assertFalse(partyService.hasJoined("p1", "u1"));

            assertFalse(partyService.hasJoined("p1", ""));
        }

        @Test
        @DisplayName("P0-3: 加入组局成功后通知创建者(自己加入自己的组局不通知)")
        void joinParty_notifiesCreator() {
            org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
            try {
                when(redis.opsForSet()).thenReturn(sets);
                com.feige.service.domain.social.entity.Party party =
                        new com.feige.service.domain.social.entity.Party()
                                .setId(1).setStatus(1).setNum(5).setNumJoin(0)
                                .setSexId(0).setUserId("creator-1").setTitle("周末爬山");
                when(partyMapper.selectById("1")).thenReturn(party);
                when(partyJoinMapper.selectOne(any())).thenReturn(null);
                when(partyJoinMapper.insert(any(com.feige.service.domain.social.entity.PartyJoin.class))).thenReturn(1);
                when(partyMapper.update(isNull(), any())).thenReturn(1);

                partyService.joinParty("1", "joiner-1");

                ArgumentCaptor<NotificationMessage> captor = ArgumentCaptor.forClass(NotificationMessage.class);
                verify(messageProducer).sendNotification(captor.capture());
                NotificationMessage msg = captor.getValue();
                assertEquals("creator-1", msg.getToUserId());
                assertEquals("joiner-1", msg.getFromUserId());
            } finally {
                if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
                    org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
                }
            }
        }

        @Test
        @DisplayName("P0-3: 踢出成员后通知被踢用户")
        void kickMember_notifiesKickedUser() {
            org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
            try {
                when(redis.opsForSet()).thenReturn(sets);
                com.feige.service.domain.social.entity.Party party =
                        new com.feige.service.domain.social.entity.Party()
                                .setId(2).setStatus(1).setUserId("creator-1").setTitle("周末爬山");
                when(partyMapper.selectById("2")).thenReturn(party);
                when(partyJoinMapper.update(isNull(), any())).thenReturn(1);
                when(partyMapper.update(isNull(), any())).thenReturn(1);

                partyService.updateJoinState("2", "kicked-1", 0, "creator-1");

                ArgumentCaptor<NotificationMessage> captor = ArgumentCaptor.forClass(NotificationMessage.class);
                verify(messageProducer).sendNotification(captor.capture());
                assertEquals("kicked-1", captor.getValue().getToUserId());
            } finally {
                if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
                    org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
                }
            }
        }
    }
}
