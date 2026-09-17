package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.feige.common.exception.BusinessException;
import com.feige.service.config.BusinessMetrics;
import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.content.service.BlockRecordService;
import com.feige.service.domain.content.service.InformService;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.social.service.WeChatSubscribeService;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.mapper.SecondhandMapper;
import com.feige.service.domain.trade.service.impl.SecondhandServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SecondhandServiceEscrowTest extends MybatisPlusTestBase {
    @Mock private SecondhandMapper mapper;
    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> values;
    @Mock private WalletService wallet;
    @Mock private PaymentCompensationService compensation;
    @Mock private PaymentService payment;
    @Mock private WeChatSubscribeService subscribe;
    @Mock private BlockRecordService blockRecord;
    @Mock private InformService inform;
    @Mock private BusinessMetrics metrics;
    @Mock private com.feige.service.domain.trade.mapper.SecondhandFavoriteMapper favoriteMapper;
    @Mock private com.feige.service.domain.trade.mapper.SecondhandViewHistoryMapper viewHistoryMapper;

    private SecondhandServiceImpl service;

    @BeforeEach
    void setUp() {
        service = org.mockito.Mockito.spy(new SecondhandServiceImpl(redis, wallet, compensation, payment, subscribe,
                blockRecord, inform, metrics));
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        ReflectionTestUtils.setField(service, "favoriteMapper", favoriteMapper);
        ReflectionTestUtils.setField(service, "viewHistoryMapper", viewHistoryMapper);
        lenient().when(redis.opsForValue()).thenReturn(values);
    }

    @Test
    void confirmReceiptValidatesBuyerEscrowAndReleasesFunds() {
        Secondhand item = new Secondhand().setId("i1").setApplicantId("buyer")
                .setPublisherId("seller").setOrderTitle("book").setOrderCost(new BigDecimal("12.50"))
                .setEscrowState(0).setDeliveryNo("SF0001");
        when(mapper.selectById("i1")).thenReturn(item);
        when(mapper.update(isNull(), any())).thenReturn(1);

        service.confirmReceipt("i1", "buyer");
        verify(wallet).addBalanceInternal(eq("seller"), eq(new BigDecimal("12.50")), anyString(), eq("SECONDHAND_ESCROW"));
        verify(subscribe).sendFinishRemind(eq("seller"), anyString(), anyString(), anyString());

        item.setEscrowState(1);
        assertThrows(BusinessException.class, () -> service.confirmReceipt("i1", "buyer"));
        assertThrows(BusinessException.class, () -> service.confirmReceipt("i1", "other"));
        when(mapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.confirmReceipt("missing", "buyer"));
    }

    @Test
    void confirmReceiptRecordsCompensationWhenWalletFails() {
        Secondhand item = new Secondhand().setId("i1").setApplicantId("buyer")
                .setPublisherId("seller").setOrderCost(BigDecimal.ONE).setEscrowState(0).setDeliveryNo("SF0002");
        when(mapper.selectById("i1")).thenReturn(item);
        when(mapper.update(isNull(), any())).thenReturn(1);
        doThrow(new RuntimeException("wallet down")).when(wallet)
                .addBalanceInternal(anyString(), any(), anyString(), eq("SECONDHAND_ESCROW"));
        service.confirmReceipt("i1", "buyer");
        verify(compensation).recordCompensation(eq("i1"), eq("seller"), eq(BigDecimal.ONE),
                eq("ESCROW_RELEASE"), eq("i1"), anyString());
    }

    @Test
    void confirmReceiptDoesNotReleaseFundsWhenEscrowCasLosesTheRace() {
        Secondhand item = new Secondhand().setId("i1").setApplicantId("buyer")
                .setPublisherId("seller").setOrderCost(BigDecimal.ONE).setEscrowState(0).setDeliveryNo("SF0003");
        when(mapper.selectById("i1")).thenReturn(item);
        when(mapper.update(isNull(), any())).thenReturn(0);

        assertThrows(BusinessException.class, () -> service.confirmReceipt("i1", "buyer"));

        org.mockito.Mockito.verifyNoInteractions(wallet, compensation, subscribe);
    }

    @Test
    void confirmReceiptRejectsUndeliveredOrder() {
        // 审计V9-R0-1b: 担保必须"发货→收货→放款"有序，未发货确认收货直接拒绝且不触发任何打款
        Secondhand item = new Secondhand().setId("i1").setApplicantId("buyer")
                .setPublisherId("seller").setOrderCost(BigDecimal.ONE).setEscrowState(0);
        when(mapper.selectById("i1")).thenReturn(item);

        BusinessException ex = assertThrows(BusinessException.class, () -> service.confirmReceipt("i1", "buyer"));
        assertTrue(ex.getMessage() != null && ex.getMessage().contains("尚未发货"));
        org.mockito.Mockito.verifyNoInteractions(wallet, compensation, subscribe);
    }

    @Test
    void scheduledEscrowAndReleaseJobsReturnAffectedCounts() {
        Secondhand escrow = new Secondhand().setId("i1").setPublisherId("seller")
                .setOrderCost(BigDecimal.TEN).setEscrowState(0).setOrderState(2);
        doReturn(List.of()).when(service).list(any(LambdaQueryWrapper.class));
        assertEquals(0, service.autoConfirmEscrow());
        doReturn(List.of(escrow)).when(service).list(any(LambdaQueryWrapper.class));
        when(mapper.update(isNull(), any())).thenReturn(1);
        assertEquals(1, service.autoConfirmEscrow());
        verify(wallet).addBalanceInternal(eq("seller"), eq(BigDecimal.TEN), anyString(), eq("SECONDHAND_ESCROW_AUTO"));

        Secondhand pending = new Secondhand().setId("i2").setOrderState(1).setEscrowState(null)
                .setApplicantId("buyer");
        doReturn(List.of(pending)).when(service).list(any(LambdaQueryWrapper.class));
        when(mapper.update(isNull(), any())).thenReturn(1);
        assertEquals(1, service.releaseExpiredOrders());
    }

    @Test
    void automaticEscrowConfirmationRecordsCompensationWhenSellerPayoutFails() {
        Secondhand escrow = new Secondhand().setId("i1").setPublisherId("seller")
                .setOrderCost(BigDecimal.TEN).setEscrowState(0).setOrderState(2);
        doReturn(List.of(escrow)).when(service).list(any(LambdaQueryWrapper.class));
        when(mapper.update(isNull(), any())).thenReturn(1);
        doThrow(new RuntimeException("wallet down")).when(wallet)
                .addBalanceInternal(anyString(), any(), anyString(), eq("SECONDHAND_ESCROW_AUTO"));

        assertEquals(1, service.autoConfirmEscrow());

        verify(compensation).recordCompensation(eq("i1"), eq("seller"), eq(BigDecimal.TEN),
                eq("ESCROW_RELEASE"), eq("i1"), anyString());
    }

    @Test
    void refundLifecycleValidatesRolesAndCallsPaymentProvider() {
        Secondhand item = new Secondhand().setId("i1").setApplicantId("buyer").setPublisherId("seller")
                .setOrderTitle("book").setOrderCost(BigDecimal.TEN).setOrderPayNumber("pay-1")
                .setOrderState(2).setEscrowState(0);
        when(mapper.selectById("i1")).thenReturn(item);
        when(mapper.update(isNull(), any())).thenReturn(1);
        service.requestRefund("i1", "buyer", "not as described");
        verify(subscribe).sendFinishRemind(eq("seller"), anyString(), anyString(), anyString());

        item.setEscrowState(3);
        // V3-R1-2配套: 渠道退款受理成功(返回1)后才允许置"已退款"
        when(payment.refundWithOrderNum(eq(BigDecimal.TEN), eq("pay-1"))).thenReturn(1);
        service.approveRefund("i1", "seller");
        verify(payment).refundWithOrderNum(eq(BigDecimal.TEN), eq("pay-1"));
        service.rejectRefund("i1", "seller", "evidence insufficient");

        item.setEscrowState(0);
        assertThrows(BusinessException.class, () -> service.requestRefund("i1", "other", "reason"));
        assertThrows(BusinessException.class, () -> service.requestRefund("i1", "buyer", ""));
        item.setEscrowState(3);
        item.setOrderPayNumber("");
        assertThrows(BusinessException.class, () -> service.approveRefund("i1", "seller"));
        assertThrows(BusinessException.class, () -> service.rejectRefund("i1", "other", "reason"));
    }

    @Test
    void autoApproveRefundSkipsMissingPayNumberAndCountsSuccessfulCas() {
        Secondhand missing = new Secondhand().setId("i1").setEscrowState(3).setOrderPayNumber("");
        Secondhand valid = new Secondhand().setId("i2").setEscrowState(3).setOrderPayNumber("pay-2")
                .setOrderCost(BigDecimal.ONE);
        doReturn(List.of(missing, valid)).when(service).list(any(LambdaQueryWrapper.class));
        when(mapper.update(isNull(), any())).thenReturn(1);
        // V3-R1-2配套: 渠道受理成功(返回1)才置"已退款"
        when(payment.refundWithOrderNum(any(), anyString())).thenReturn(1);
        assertEquals(1, service.autoApproveRefund());
        verify(payment).refundWithOrderNum(eq(BigDecimal.ONE), eq("pay-2"));

        doThrow(new RuntimeException("refund down")).when(payment).refundWithOrderNum(any(), eq("pay-2"));
        assertEquals(0, service.autoApproveRefund());
    }

    @Test
    void autoApproveRefundRejectedByChannelKeepsEscrowAndRecordsManualCompensation() {
        // V3-R1-2配套(退款侧防御): refundWithOrderNum 返回 0 = 渠道无可退金额（常见: orderCost
        // 与实付不一致）— 严禁置"已退款"，保持 escrowState=3 下一轮重试，并落 ESCROW_REFUND 人工补偿
        Secondhand rejected = new Secondhand().setId("i9").setEscrowState(3).setOrderPayNumber("pay-9")
                .setApplicantId("buyer").setOrderCost(new BigDecimal("88.50"));
        doReturn(List.of(rejected)).when(service).list(any(LambdaQueryWrapper.class));
        when(payment.refundWithOrderNum(any(), anyString())).thenReturn(0);
        when(compensation.count(any(LambdaQueryWrapper.class))).thenReturn(0L);

        assertEquals(0, service.autoApproveRefund());
        verify(payment).refundWithOrderNum(new BigDecimal("88.50"), "pay-9");
        // CAS 未执行（escrow 保持 3）
        verify(mapper, never()).update(isNull(), any());
        verify(compensation).recordCompensation(eq("pay-9"), eq("buyer"), eq(new BigDecimal("88.50")),
                eq("ESCROW_REFUND"), eq("i9"), anyString());

        // 已存在同单待处理人工补偿时不重复落表
        when(compensation.count(any(LambdaQueryWrapper.class))).thenReturn(1L);
        assertEquals(0, service.autoApproveRefund());
        verify(compensation, times(1)).recordCompensation(any(), any(), any(), any(), any(), any());
    }

    @Test
    void favoriteLifecycleUsesDbSourceOfTruthWithRedisCountCache() {
        // P0-6: 收藏事实源为 DB（bbs_secondhand_favorite），Redis 仅 favcount 计数缓存
        Secondhand item = new Secondhand().setId("i1").setPublisherId("seller").setOrderState(0);
        when(mapper.selectById("i1")).thenReturn(item);
        // 未收藏 → DELETE 未命中 → INSERT 收藏
        when(favoriteMapper.delete(any(com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper.class))).thenReturn(0, 1);
        when(favoriteMapper.insert(any(com.feige.service.domain.trade.entity.SecondhandFavorite.class))).thenReturn(1);
        assertTrue(service.toggleFavorite("i1", "u1"));
        verify(values).increment(org.mockito.ArgumentMatchers.contains("favcount"), eq(1L));
        // 已收藏 → DELETE 命中 → 取消收藏
        assertFalse(service.toggleFavorite("i1", "u1"));
        verify(values).decrement(org.mockito.ArgumentMatchers.contains("favcount"), eq(1L));

        // 已收藏状态查询走 DB count
        when(favoriteMapper.selectCount(any())).thenReturn(1L, 0L);
        assertTrue(service.isFavorited("i1", "u1"));
        assertFalse(service.isFavorited("i1", "u1"));

        // 收藏列表: 分页查收藏表 → 批量取商品按收藏序回填
        com.baomidou.mybatisplus.extension.plugins.pagination.Page<com.feige.service.domain.trade.entity.SecondhandFavorite> favPage =
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 10);
        favPage.setRecords(List.of(
                new com.feige.service.domain.trade.entity.SecondhandFavorite().setItemId("i1"),
                new com.feige.service.domain.trade.entity.SecondhandFavorite().setItemId("i2")));
        favPage.setTotal(2);
        when(favoriteMapper.selectPage(any(), any())).thenReturn(favPage);
        org.mockito.Mockito.doReturn(List.of(new Secondhand().setId("i1")))
                .when(service).list(any(LambdaQueryWrapper.class));
        var favorites = service.pageUserFavorites(1, 10, "u1");
        assertEquals(2, favorites.getTotal());
        assertEquals(1, favorites.getRecords().size());
        assertEquals("i1", favorites.getRecords().get(0).getId());

        // 收藏数走 DB count
        when(favoriteMapper.selectCount(any())).thenReturn(3L);
        assertEquals(3L, service.countItemFavorites("i1"));

        // 商品不存在 → 拒绝收藏
        when(mapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.toggleFavorite("missing", "u1"));
    }
}
