package com.feige.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.exception.BusinessException;
import com.feige.common.event.DomainEventPublisher;
import com.feige.service.config.WeChatPayConfig;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import com.feige.service.domain.payment.service.UserWalletService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.payment.service.impl.PaymentServiceImpl;
import com.feige.service.domain.trade.service.SecondhandService;
import com.feige.service.domain.user.service.MinorProtectionService;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.user.service.VirtualPaymentComplianceService;
import com.feige.service.mq.MessageProducer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BUG-1(P0)修复专项: 非二手订单退款必须回收已入账资金，防止"充值→退款"套现。
 * <p>
 * 覆盖:
 * - RECHARGE 退款: 先从用户钱包 CAS 扣回退款额，再发起微信退款；状态回写走定向 UPDATE
 *   （不再 updateById 全量覆盖实体，防止把 CAS 刚累加的 refundAmount 写回旧值）
 * - RECHARGE 退款且钱包余额不足: 直接拒绝退款（不发起微信退款）
 * - CLOCK_IN 退款: 奖励已发放，直接禁止
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class PaymentRefundRecoveryTest extends MybatisPlusTestBase {

    @Mock private PayRecordMapper mapper;
    @Mock private UserService userService;
    @Mock private WeChatPayConfig payConfig;
    @Mock private ErrandOrderService errandService;
    @Mock private SecondhandService secondhandService;
    @Mock private WalletService walletService;
    @Mock private UserWalletService userWalletService;
    @Mock private PaymentCompensationService compensationService;
    @Mock private DomainEventPublisher eventPublisher;
    @Mock private MessageProducer messageProducer;
    @Mock private VirtualPaymentComplianceService complianceService;
    @Mock private StringRedisTemplate redis;
    @Mock private MinorProtectionService minorProtectionService;

    private PaymentServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new PaymentServiceImpl(userService, payConfig, errandService, secondhandService,
                walletService, userWalletService, compensationService, eventPublisher, messageProducer,
                new ObjectMapper(), complianceService, redis, minorProtectionService);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
    }

    @Test
    @DisplayName("RECHARGE退款: refundAmount CAS 命中后先从钱包扣回再发起微信退款")
    void rechargeRefundDeductsWalletBeforeWechatRefund() {
        PayRecord record = new PayRecord().setId(1L).setOrderNum("recharge_o1").setUserId("u1")
                .setAmount(new BigDecimal("100")).setRefundAmount(BigDecimal.ZERO)
                .setOrderType("RECHARGE");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(1);
        when(userWalletService.deductBalance(eq("u1"), eq(new BigDecimal("30")), eq(7),
                eq("recharge_o1"), anyString())).thenReturn(true);
        com.wechat.pay.java.service.refund.RefundService refundService =
                mock(com.wechat.pay.java.service.refund.RefundService.class);
        when(payConfig.getRefundService()).thenReturn(refundService);

        int result = service.refundWithOrderNum(new BigDecimal("30"), "recharge_o1");

        assertEquals(1, result);
        verify(userWalletService).deductBalance(eq("u1"), eq(new BigDecimal("30")), eq(7),
                eq("recharge_o1"), anyString());
        verify(refundService).create(any());
        // CAS(可退额度) + 定向状态回写，共 2 次 update；不得再出现 updateById 全量覆盖
        verify(mapper, times(2)).update(isNull(), any());
        verify(mapper, never()).updateById(any(PayRecord.class));
    }

    @Test
    @DisplayName("RECHARGE退款: 钱包余额不足(防套现)直接拒绝，不发起微信退款")
    void rechargeRefundRejectedWhenWalletInsufficient() {
        PayRecord record = new PayRecord().setId(2L).setOrderNum("recharge_o2").setUserId("u2")
                .setAmount(new BigDecimal("100")).setRefundAmount(BigDecimal.ZERO)
                .setOrderType("RECHARGE");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(1);
        when(userWalletService.deductBalance(anyString(), any(), eq(7), anyString(), anyString()))
                .thenReturn(false);

        // 生产环境由 @Transactional 回滚已累加的 refundAmount 与钱包扣减
        assertThrows(BusinessException.class,
                () -> service.refundWithOrderNum(new BigDecimal("30"), "recharge_o2"));
        verify(payConfig, never()).getRefundService();
    }

    @Test
    @DisplayName("CLOCK_IN退款: 奖励已发放，直接禁止退款")
    void clockInRefundForbidden() {
        PayRecord record = new PayRecord().setId(3L).setOrderNum("clockIn_o3").setUserId("u3")
                .setAmount(new BigDecimal("10")).setRefundAmount(BigDecimal.ZERO)
                .setOrderType("CLOCK_IN");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        // BUG-1修复: 退款先走 refundAmount CAS，命中后才进入 CLOCK_IN 回收入账检查并抛出禁止
        when(mapper.update(isNull(), any())).thenReturn(1);

        assertThrows(BusinessException.class,
                () -> service.refundWithOrderNum(BigDecimal.ONE, "clockIn_o3"));
        verify(userWalletService, never()).deductBalance(anyString(), any(), org.mockito.ArgumentMatchers.anyInt(),
                anyString(), anyString());
        verify(payConfig, never()).getRefundService();
    }
}
