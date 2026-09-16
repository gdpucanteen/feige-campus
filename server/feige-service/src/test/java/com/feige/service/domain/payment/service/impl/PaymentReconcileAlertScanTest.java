package com.feige.service.domain.payment.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.event.DomainEventPublisher;
import com.feige.service.MybatisPlusTestBase;
import com.feige.service.config.WeChatPayConfig;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import com.feige.service.domain.payment.service.UserWalletService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.service.SecondhandService;
import com.feige.service.domain.user.service.MinorProtectionService;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.user.service.VirtualPaymentComplianceService;
import com.feige.service.mq.MessageProducer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * D3-08 告警型对账单元测试 — 提现 REFUNDING 超时 + 二手担保 escrow=0 未推进
 *
 * 覆盖两个纯告警对账方法的（各有匹配/无匹配/异常契约 + 查询语义）:
 *  1. 查询语义 — payState/orderType/createTime（V38 idx_pay_state_type_time 前缀对齐）
 *     与 order_state/escrow_state/(finish_time, update_time) 条件（与 autoConfirmEscrow 时间基准对齐）
 *  2. 有匹配 — 逐条告警并返回笔数，且<b>不触发任何资金动作</b>
 *     （不落补偿表 — status=0 补偿会被 retryCompensations 自动重放；不改订单/支付单状态）
 *  3. 无匹配 — 直接返回 0，零副作用
 *  4. 异常契约 — 扫描异常向上传播，由任务层 catch（PaymentScheduledTasksTest 覆盖不逃逸）
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("D3-08 告警型对账 — 提现 REFUNDING 超时 / 二手担保未入账")
class PaymentReconcileAlertScanTest extends MybatisPlusTestBase {

    @Mock private PayRecordMapper payRecordMapper;
    @Mock private UserService userService;
    @Mock private WeChatPayConfig weChatPayConfig;
    @Mock private ErrandOrderService errandOrderService;
    @Mock private SecondhandService secondhandService;
    @Mock private WalletService walletService;
    @Mock private UserWalletService userWalletService;
    @Mock private PaymentCompensationService paymentCompensationService;
    @Mock private DomainEventPublisher eventPublisher;
    @Mock private MessageProducer messageProducer;
    @Mock private ObjectMapper objectMapper;
    @Mock private VirtualPaymentComplianceService virtualPaymentComplianceService;
    @Mock private StringRedisTemplate stringRedisTemplate;
    @Mock private MinorProtectionService minorProtectionService;

    private PaymentServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new PaymentServiceImpl(userService, weChatPayConfig, errandOrderService, secondhandService,
                walletService, userWalletService, paymentCompensationService, eventPublisher, messageProducer,
                objectMapper, virtualPaymentComplianceService, stringRedisTemplate, minorProtectionService);
        ReflectionTestUtils.setField(service, "baseMapper", payRecordMapper);
    }

    // ==================== (a) 提现 REFUNDING 超时 ====================

    @Test
    @DisplayName("(a) 查询语义 — REFUNDING + WITHDRAW + createTime 阈值 + id 升序，阈值参数正确")
    void stuckWithdrawalWrapper_semantics() {
        LocalDateTime threshold = LocalDateTime.now().minusMinutes(PaymentServiceImpl.WITHDRAW_STUCK_THRESHOLD_MINUTES);
        LambdaQueryWrapper<PayRecord> wrapper = service.buildStuckWithdrawalWrapper(threshold);

        String sql = wrapper.getSqlSegment().toUpperCase();
        assertTrue(sql.contains("PAYSTATE ="), "应过滤 REFUNDING: " + sql);
        assertTrue(sql.contains("ORDERTYPE ="), "应限定提现单 WITHDRAW: " + sql);
        assertTrue(sql.contains("CREATETIME <"), "应包含超时阈值上界（走 idx_pay_state_type_time 范围列）: " + sql);
        assertTrue(sql.contains("ORDER BY ID ASC"), "应按 id 升序最旧优先: " + sql);

        var params = wrapper.getParamNameValuePairs().values();
        assertTrue(params.contains(com.feige.common.enums.PayState.REFUNDING.getCode()), "应包含 REFUNDING(3) 参数: " + params);
        assertTrue(params.contains(threshold), "应包含阈值参数: " + params);
    }

    @Test
    @DisplayName("(a) 有匹配 — 逐条告警返回笔数，且不落补偿表/不动钱包/不改支付单状态（不自动操作资金）")
    void reconcileStuckWithdrawals_withMatches_alertsOnly() {
        Page<PayRecord> page = new Page<>(1, PaymentServiceImpl.RECONCILE_ALERT_BATCH_LIMIT, false);
        page.setRecords(List.of(
                new PayRecord().setId(1L).setOrderNum("WD_1").setUserId("u1")
                        .setAmount(new BigDecimal("10.00")).setTransferBatchNum("BATCH_WD_1"),
                new PayRecord().setId(2L).setOrderNum("WD_2").setUserId("u2")
                        .setAmount(new BigDecimal("88.50")).setTransferBatchNum("BATCH_WD_2")));
        when(payRecordMapper.selectPage(any(Page.class), any(Wrapper.class))).thenReturn(page);

        int alerted = service.reconcileStuckRefundingWithdrawals();

        assertEquals(2, alerted);
        // 保守设计: 纯告警 — 补偿表写入会被 retryCompensations 自动重放（=自动操作资金），禁止
        verifyNoInteractions(paymentCompensationService, walletService, userWalletService, errandOrderService);
        // 不改支付单状态: 除扫描外无任何 update 调用
        verify(payRecordMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("(a) 无匹配 — 返回 0，零副作用")
    void reconcileStuckWithdrawals_noMatch_returnsZero() {
        Page<PayRecord> empty = new Page<>(1, PaymentServiceImpl.RECONCILE_ALERT_BATCH_LIMIT, false);
        empty.setRecords(List.of());
        when(payRecordMapper.selectPage(any(Page.class), any(Wrapper.class))).thenReturn(empty);

        assertEquals(0, service.reconcileStuckRefundingWithdrawals());
        verifyNoInteractions(paymentCompensationService, walletService);
    }

    @Test
    @DisplayName("(a) 异常契约 — 扫描异常向上传播，由任务层 catch 不逃逸（任务层用例见 PaymentScheduledTasksTest）")
    void reconcileStuckWithdrawals_scanException_propagatesToTaskLayer() {
        when(payRecordMapper.selectPage(any(Page.class), any(Wrapper.class)))
                .thenThrow(new RuntimeException("db down"));

        assertThrows(RuntimeException.class, () -> service.reconcileStuckRefundingWithdrawals());
    }

    // ==================== (b) 二手担保 escrow=0 未推进 ====================

    @Test
    @DisplayName("(b) 查询语义 — order_state=2 + escrow_state=0 + finish_time/update_time 双基准 + id 升序")
    void escrowUnsettledWrapper_semantics() {
        LocalDateTime threshold = LocalDateTime.now().minusDays(PaymentServiceImpl.ESCROW_UNSETTLED_THRESHOLD_DAYS);
        LambdaQueryWrapper<Secondhand> wrapper = service.buildEscrowUnsettledWrapper(threshold);

        String sql = wrapper.getSqlSegment().toUpperCase();
        assertTrue(sql.contains("ORDER_STATE ="), "应限定已成交: " + sql);
        assertTrue(sql.contains("ESCROW_STATE ="), "应限定托管中: " + sql);
        assertTrue(sql.contains("FINISH_TIME <"), "应包含 finish_time 主基准: " + sql);
        assertTrue(sql.contains("OR"), "finish_time 为 NULL 时应回退 update_time: " + sql);
        assertTrue(sql.contains("UPDATE_TIME <"), "应包含 update_time 回退基准: " + sql);
        assertTrue(sql.contains("ORDER BY ID ASC"), "应按 id 升序最旧优先: " + sql);

        var params = wrapper.getParamNameValuePairs().values();
        assertTrue(params.contains(2), "应包含已成交(2)参数: " + params);
        assertTrue(params.contains(0), "应包含托管中(0)参数: " + params);
        assertTrue(params.contains(threshold), "应包含阈值参数: " + params);
    }

    @Test
    @DisplayName("(b) 有匹配 — 逐条告警返回笔数，且不自动确认/不打款/不改订单状态（不自动操作资金）")
    void reconcileEscrowUnsettled_withMatches_alertsOnly() {
        Page<Secondhand> page = new Page<>(1, PaymentServiceImpl.RECONCILE_ALERT_BATCH_LIMIT, false);
        page.setRecords(List.of(
                new Secondhand().setId("o1").setPublisherId("seller1").setApplicantId("buyer1")
                        .setOrderTitle("旧手机").setOrderCost(new BigDecimal("199.00")),
                new Secondhand().setId("o2").setPublisherId("seller2").setApplicantId("buyer2")
                        .setOrderTitle("自行车").setOrderCost(new BigDecimal("350.00"))));
        when(secondhandService.page(any(Page.class), any(Wrapper.class))).thenReturn(page);

        int alerted = service.reconcileEscrowUnsettledOrders();

        assertEquals(2, alerted);
        // 保守设计: 纯告警 — 不自动确认收货(0→1)、不打款、不落补偿表
        verifyNoInteractions(paymentCompensationService, walletService);
        // 不改订单状态: SecondhandService 除分页扫描外无任何写调用
        verify(secondhandService).page(any(Page.class), any(Wrapper.class));
        verifyNoMoreInteractions(secondhandService);
    }

    @Test
    @DisplayName("(b) 无匹配 — 返回 0，零副作用")
    void reconcileEscrowUnsettled_noMatch_returnsZero() {
        Page<Secondhand> empty = new Page<>(1, PaymentServiceImpl.RECONCILE_ALERT_BATCH_LIMIT, false);
        empty.setRecords(List.of());
        when(secondhandService.page(any(Page.class), any(Wrapper.class))).thenReturn(empty);

        assertEquals(0, service.reconcileEscrowUnsettledOrders());
        verifyNoInteractions(paymentCompensationService, walletService);
    }

    @Test
    @DisplayName("(b) 异常契约 — 扫描异常向上传播，由任务层 catch 不逃逸（任务层用例见 PaymentScheduledTasksTest）")
    void reconcileEscrowUnsettled_scanException_propagatesToTaskLayer() {
        when(secondhandService.page(any(Page.class), any(Wrapper.class)))
                .thenThrow(new IllegalStateException("trade db down"));

        assertThrows(IllegalStateException.class, () -> service.reconcileEscrowUnsettledOrders());
    }

    @Test
    @DisplayName("单轮有界 — 扫描 LIMIT = RECONCILE_ALERT_BATCH_LIMIT 且不发 COUNT（防告警洪泛）")
    void alertScan_isBounded() {
        Page<PayRecord> page = new Page<>(1, PaymentServiceImpl.RECONCILE_ALERT_BATCH_LIMIT, false);
        page.setRecords(List.of());
        when(payRecordMapper.selectPage(any(Page.class), any(Wrapper.class))).thenReturn(page);

        service.reconcileStuckRefundingWithdrawals();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Page<PayRecord>> pageCaptor = ArgumentCaptor.forClass(Page.class);
        verify(payRecordMapper).selectPage(pageCaptor.capture(), any(Wrapper.class));
        assertEquals(PaymentServiceImpl.RECONCILE_ALERT_BATCH_LIMIT, pageCaptor.getValue().getSize(), "单轮上限");
        assertFalse(pageCaptor.getValue().searchCount(), "扫描不发 COUNT");
    }
}
